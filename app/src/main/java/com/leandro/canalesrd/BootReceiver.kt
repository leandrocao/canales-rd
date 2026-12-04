package com.leandro.canalesrd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Abre la app al encender el TiVo (arranque completo, no al salir de reposo). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
        }
    }
}
