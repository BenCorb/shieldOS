package io.github.bencorb.shieldos.airplay

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import io.github.jqssun.airplay.renderer.VideoRenderer

/**
 * The full-screen window that shows a mirrored screen above whatever is on the TV, owned by
 * the service. No activity, so no app switch, no window animation and no launcher pause.
 * Main thread only.
 */
internal class MirrorOverlay(
    private val ctx: Context,
    private val renderer: VideoRenderer,
    private val onBack: () -> Unit,
    private val onSurfaceReady: () -> Unit = {},
) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var root: Letterbox? = null
    private var aspect = 16f / 9f

    val showing get() = root != null

    fun canShow() = Settings.canDrawOverlays(ctx)

    fun show() {
        if (root != null) return
        if (!canShow()) {
            Log.w(TAG, "overlay not allowed: run `appops set <pkg> SYSTEM_ALERT_WINDOW allow`")
            return
        }
        val surface = SurfaceView(ctx)
        surface.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                renderer.setSurface(holder.surface)
                onSurfaceReady()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) =
                renderer.setSurface(holder.surface)
            override fun surfaceDestroyed(holder: SurfaceHolder) = renderer.clearSurface(holder.surface)
        })
        val box = Letterbox(ctx, surface, aspect, onBack)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.OPAQUE,
        ).apply {
            title = "AirPlay"
            windowAnimations = 0 // appear and vanish at once, like Cast
        }
        try {
            wm.addView(box, lp)
        } catch (e: Exception) {
            Log.w(TAG, "addView failed", e)
            return
        }
        box.requestFocus()
        root = box
    }

    fun hide() {
        val box = root ?: return
        root = null
        renderer.clearSurface(box.surface.holder.surface)
        try { wm.removeViewImmediate(box) } catch (_: Exception) {}
    }

    fun setAspect(a: Float) {
        if (a <= 0f || a == aspect) return
        aspect = a
        root?.let { it.aspect = a; it.requestLayout() }
    }

    /** Black frame that fits the video at its own aspect ratio and takes the remote's keys. */
    private class Letterbox(
        ctx: Context,
        val surface: SurfaceView,
        var aspect: Float,
        private val onBack: () -> Unit,
    ) : ViewGroup(ctx) {
        init {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = true
            systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            addView(surface)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = MeasureSpec.getSize(heightMeasureSpec)
            val (vw, vh) = fit(w, h, aspect)
            surface.measure(
                MeasureSpec.makeMeasureSpec(vw, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(vh, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(w, h)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val x = (r - l - surface.measuredWidth) / 2
            val y = (b - t - surface.measuredHeight) / 2
            surface.layout(x, y, x + surface.measuredWidth, y + surface.measuredHeight)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (event.action == KeyEvent.ACTION_UP) onBack()
                    return true
                }
                // let the system handle volume and power as usual
                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
                KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SLEEP -> return false
            }
            // keep the D-pad from moving focus in the app hidden underneath
            return true
        }
    }

    companion object {
        private const val TAG = "MirrorOverlay"

        /** Largest w×h of the given aspect ratio that fits in the screen. */
        fun fit(screenW: Int, screenH: Int, aspect: Float): Pair<Int, Int> {
            if (screenW <= 0 || screenH <= 0 || aspect <= 0f) return screenW to screenH
            return if (screenW.toFloat() / screenH > aspect) {
                Math.round(screenH * aspect) to screenH
            } else {
                screenW to Math.round(screenW / aspect)
            }
        }
    }
}
