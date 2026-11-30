package io.github.bencorb.shieldos.airplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import io.github.jqssun.airplay.bridge.LogListener
import io.github.jqssun.airplay.bridge.NativeBridge
import io.github.jqssun.airplay.bridge.RaopCallbackHandler
import io.github.jqssun.airplay.discovery.MdnsService
import io.github.jqssun.airplay.discovery.NsdServiceManager
import io.github.jqssun.airplay.renderer.AudioRenderer
import io.github.jqssun.airplay.renderer.VideoRenderer
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.pow

/**
 * The AirPlay receiver: always running in the background, no UI of its own. Screen mirroring
 * shows [MirrorOverlay] from its first frame to its last; music plays with nothing on screen.
 *
 * Native callbacks arrive on native threads; overlay and session state live on the main thread.
 */
class ReceiverService : Service(), RaopCallbackHandler, LogListener {

    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }

    private val videoRenderer by lazy { VideoRenderer(this) }
    private val audioRenderer = AudioRenderer()
    private val overlay by lazy { MirrorOverlay(this, videoRenderer, ::onBack, ::onOnScreen) }
    private val session = MirrorSession()

    private var handle = 0L
    private var nsd: NsdServiceManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val connections = AtomicInteger(0)
    private val timing = StartTiming()
    @Volatile private var clientDb = 0f

    // set when a mirroring session starts, cleared by its first frame (GL thread)
    private val awaitingFrame = AtomicBoolean(false)
    private val awaitingData = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_MIN)
        )
        startForeground(
            1,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_slideshow)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.notification_text))
                .build(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        videoRenderer.onFrame = {
            if (awaitingFrame.compareAndSet(true, false)) {
                timing.mark(StartTiming.FIRST_FRAME, SystemClock.elapsedRealtime())
                main.post(::onFirstFrame)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.getBooleanExtra(EXTRA_RESTART, false) == true) shutdown()
        if (handle == 0L && !startServer()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        shutdown()
        videoRenderer.release()
        super.onDestroy()
    }

    // ---- server ----

    private fun startServer(): Boolean {
        val name = prefs.getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: deviceName()
        val port = prefs.getInt(KEY_PORT, DEFAULT_PORT)

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shieldos-airplay:server").apply { acquire() }
        nsd = NsdServiceManager(this).apply { acquireMulticastLock() }

        NativeBridge.nativeSetDefaultStreamValues(
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 0,
            audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 0,
        )
        val keyFile = filesDir.resolve("airplay.pem").absolutePath
        handle = NativeBridge.nativeInit(this, hwAddr(), name, keyFile, /* nohold */ true, /* requirePin */ false)
        if (handle == 0L) {
            Log.e(TAG, "native init failed")
            shutdown()
            return false
        }
        audioRenderer.attachEngine(handle)

        val (screenW, screenH) = screenSize()
        val h265 = videoRenderer.selectDecoders(screenW, screenH, MAX_FPS, null)
        val (maxW, maxH) = videoRenderer.maxResolution()
        val w = screenW.coerceAtMost(maxW)
        val h = screenH.coerceAtMost(maxH)
        NativeBridge.nativeSetH265Enabled(handle, h265)
        NativeBridge.nativeSetCodecs(handle, /* alac */ false, /* aac */ true)
        // AirPlay video (a URL the TV plays itself) needs a player UI: not offered, so senders mirror instead.
        NativeBridge.nativeSetHlsEnabled(handle, false)
        NativeBridge.nativeSetLang(handle, resources.configuration.locales.toLanguageTags().replace(',', ':'))
        NativeBridge.nativeSetFeature(handle, NativeBridge.FT_MIRROR, true)
        NativeBridge.nativeSetFeature(handle, NativeBridge.FT_AUDIO, true)
        NativeBridge.nativeSetPlist(handle, "maxFPS", MAX_FPS)
        NativeBridge.nativeSetPlist(handle, "overscanned", 0)
        videoRenderer.setResolution(w, h)
        NativeBridge.nativeSetDisplaySize(handle, w, h, MAX_FPS)

        val bound = NativeBridge.nativeStart(handle, port)
        if (bound < 0) {
            Log.e(TAG, "cannot listen on port $port (another AirPlay receiver running?)")
            shutdown()
            return false
        }
        val raopTxt = NativeBridge.nativeGetRaopTxtRecords(handle) ?: emptyMap()
        val airplayTxt = NativeBridge.nativeGetAirplayTxtRecords(handle) ?: emptyMap()
        val raopName = NativeBridge.nativeGetRaopServiceName(handle) ?: name
        val serverName = NativeBridge.nativeGetServerName(handle) ?: name
        nsd?.register(
            listOf(
                MdnsService(raopName, "_raop._tcp", bound, raopTxt),
                MdnsService(serverName, "_airplay._tcp", bound, airplayTxt),
            )
        )
        Log.i(TAG, "AirPlay receiver \"$serverName\" on port $bound, ${w}x$h, h265=$h265")
        return true
    }

    private fun shutdown() {
        main.post { endMirroring() }
        awaitingFrame.set(false)
        audioRenderer.detachEngine()
        if (handle != 0L) {
            NativeBridge.nativeStop(handle)
            NativeBridge.nativeDestroy(handle)
            handle = 0L
        }
        nsd?.release()
        nsd = null
        wakeLock?.release()
        wakeLock = null
    }

    // ---- overlay (main thread) ----

    private fun onFirstFrame() {
        if (!session.firstFrame()) return
        wakeScreen()
        overlay.reveal()
    }

    private fun onOnScreen() {
        timing.mark(StartTiming.ON_SCREEN, SystemClock.elapsedRealtime())?.let { Log.i(TAG, it) }
    }

    private fun onBack() {
        if (session.dismiss()) overlay.hide()
    }

    private fun endMirroring() {
        session.stop()
        overlay.hide()
    }

    /** Wake the TV from the screen saver or sleep, as Cast does when a stream starts. */
    @Suppress("DEPRECATION")
    private fun wakeScreen() {
        getSystemService(PowerManager::class.java)
            .newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "shieldos-airplay:wake",
            )
            .acquire(WAKE_MS)
    }

    // ---- RaopCallbackHandler (native threads) ----

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, isH265: Boolean) {
        if (awaitingData.compareAndSet(true, false)) timing.mark(StartTiming.FIRST_DATA, SystemClock.elapsedRealtime())
        videoRenderer.feedFrame(data, ntpTimeNs, isH265)
    }

    override fun onVideoSize(srcW: Float, srcH: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        videoRenderer.setResolution(w.toInt(), h.toInt())
        main.post { overlay.setAspect(w / h) }
    }

    override fun onMirrorRunning(running: Boolean) {
        if (running) {
            timing.mark(StartTiming.MIRROR, SystemClock.elapsedRealtime())
            videoRenderer.startSession()
            main.post {
                session.start()
                overlay.prepare()
            }
            awaitingData.set(true)
            awaitingFrame.set(true)
        } else {
            awaitingFrame.set(false)
            awaitingData.set(false)
            main.post { endMirroring() }
            releaseVideo()
        }
    }

    override fun onAudioFormat(ct: Int, spf: Int, usingScreen: Boolean) {
        audioRenderer.start()
        audioRenderer.setFormat(ct, spf)
    }

    override fun onClientVolume(db: Float) {
        clientDb = db
        audioRenderer.setClientGain(gainFromDb(db))
    }

    override fun onClientVolumeQuery(): Float = clientDb

    override fun onConnectionInit() {
        if (connections.getAndIncrement() == 0) timing.start(SystemClock.elapsedRealtime())
    }

    override fun onConnectionDestroy() {
        if (connections.updateAndGet { (it - 1).coerceAtLeast(0) } != 0) return
        awaitingFrame.set(false)
        awaitingData.set(false)
        audioRenderer.stop() // frees the audio output while idle
        main.post { endMirroring() }
        releaseVideo()
    }

    /**
     * Between sessions, give back the decoder, the GL context and the last frame, which the
     * receiver would otherwise hold while idle (12 MB of GPU memory on a SHIELD). The next session builds them again.
     * Native thread; the overlay has already let go of its surface or is about to (clearSurface is a no-op then).
     */
    private fun releaseVideo() {
        videoRenderer.release()
    }

    override fun onAudioTeardown() {}
    override fun onConnectionReset(reason: Int) {
        Log.i(TAG, "connection reset: $reason")
    }
    override fun onDisplayPin(pin: String) {}
    override fun onMetadata(data: ByteArray) {}
    override fun onCoverArt(data: ByteArray) {}
    override fun onProgress(start: Long, curr: Long, end: Long) {}
    override fun onDacpId(dacpId: String, activeRemote: String) {}
    override fun onVideoPlay(location: String, startPositionSeconds: Float) {}
    override fun onVideoScrub(positionSeconds: Float) {}
    override fun onVideoRate(rate: Float) {}
    override fun onVideoStop() {}
    override fun onVideoSessionPoll() {}

    override fun onLog(msg: String) {
        Log.d(TAG, msg)
    }

    // ---- device ----

    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun screenSize(): Pair<Int, Int> {
        val mode = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        val (w, h) = if (mode != null) mode.physicalWidth to mode.physicalHeight
        else resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        return maxOf(w, h) to minOf(w, h) // a TV is landscape
    }

    /** The Ethernet or Wi-Fi MAC, else a random one kept for this install. */
    private fun hwAddr(): ByteArray {
        try {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.name.startsWith("eth") && !iface.name.startsWith("wlan")) continue
                val mac = iface.hardwareAddress
                if (mac != null && mac.size == 6 && mac.any { it != 0.toByte() }) return mac
            }
        } catch (e: Exception) {
            Log.w(TAG, "no hardware address", e)
        }
        prefs.getString(KEY_MAC, null)?.let { s ->
            runCatching { s.split(":").map { it.toInt(16).toByte() }.toByteArray() }.getOrNull()
                ?.takeIf { it.size == 6 }?.let { return it }
        }
        val mac = ByteArray(6).also { SecureRandom().nextBytes(it) }
        mac[0] = ((mac[0].toInt() and 0xF0) or 0x0A).toByte() // locally administered, unicast
        prefs.edit().putString(KEY_MAC, mac.joinToString(":") { "%02x".format(it) }).apply()
        return mac
    }

    companion object {
        private const val TAG = "ShieldAirPlay"
        private const val CHANNEL = "receiver"
        const val PREFS = "receiver"
        const val KEY_NAME = "name"
        const val KEY_PORT = "port"
        private const val KEY_MAC = "fallback_mac"
        const val DEFAULT_PORT = 7000
        const val ACTION_STOP = "stop"
        const val EXTRA_RESTART = "restart"
        private const val MAX_FPS = 60
        private const val WAKE_MS = 3_000L

        // AirPlay volume is -30..0 dB along the sender's slider, -144 = mute
        fun gainFromDb(db: Float): Float = if (db <= -144f) 0f else 10f.pow(db.coerceIn(-30f, 0f) / 20f)
    }
}
