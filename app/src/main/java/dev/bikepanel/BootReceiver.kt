package dev.bikepanel

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Opens the dashboard when the phone finishes booting (also covered if it is set as the home screen). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val launch = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }
    }
}
