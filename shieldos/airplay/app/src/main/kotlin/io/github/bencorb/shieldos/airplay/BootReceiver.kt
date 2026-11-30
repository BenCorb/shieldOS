package io.github.bencorb.shieldos.airplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the receiver at boot and after an update, so AirPlay is always there, like Cast. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                ctx.startForegroundService(Intent(ctx, ReceiverService::class.java))
        }
    }
}
