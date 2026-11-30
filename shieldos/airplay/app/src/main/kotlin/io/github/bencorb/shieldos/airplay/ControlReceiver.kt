package io.github.bencorb.shieldos.airplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * adb control, guarded by the DUMP permission that only the shell holds:
 *
 *   am broadcast -f 0x20 -n io.github.bencorb.shieldos.airplay/.ControlReceiver \
 *       -a io.github.bencorb.shieldos.airplay.START [--es name "Living room"] [--ei port 7000]
 *   am broadcast -n io.github.bencorb.shieldos.airplay/.ControlReceiver -a io.github.bencorb.shieldos.airplay.STOP
 *
 * A name or port given with START is kept and the server restarts with it. An empty name
 * goes back to the TV's own device name.
 */
class ControlReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val service = Intent(ctx, ReceiverService::class.java)
        when (intent.action) {
            ACTION_START -> {
                val prefs = ctx.getSharedPreferences(ReceiverService.PREFS, Context.MODE_PRIVATE).edit()
                var changed = false
                intent.getStringExtra("name")?.let { prefs.putString(ReceiverService.KEY_NAME, it.trim()); changed = true }
                if (intent.hasExtra("port")) {
                    val port = intent.getIntExtra("port", ReceiverService.DEFAULT_PORT)
                    if (port in 1..65535) { prefs.putInt(ReceiverService.KEY_PORT, port); changed = true }
                }
                prefs.commit()
                ctx.startForegroundService(service.putExtra(ReceiverService.EXTRA_RESTART, changed))
            }
            ACTION_STOP -> ctx.startService(service.setAction(ReceiverService.ACTION_STOP))
        }
    }

    companion object {
        const val ACTION_START = "io.github.bencorb.shieldos.airplay.START"
        const val ACTION_STOP = "io.github.bencorb.shieldos.airplay.STOP"
    }
}
