package com.example.georeminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.example.georeminder.data.ReminderRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                // El sistema cancela los PendingIntent registrados al reiniciar.
                reregisterIfNeeded(context, "boot/update")
            }
            Intent.ACTION_USER_PRESENT -> {
                // El usuario ha desbloqueado el teléfono.
                reregisterIfNeeded(context, "desbloqueo")
            }
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isPowerSaveMode) {
                    // Ahorro de batería desactivado → re-registrar.
                    reregisterIfNeeded(context, "fin-ahorro-batería")
                }
            }
            PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                if (!pm.isDeviceIdleMode) {
                    // Doze desactivado → re-registrar.
                    reregisterIfNeeded(context, "fin-doze")
                }
            }
        }
    }

    private fun reregisterIfNeeded(context: Context, trigger: String) {
        val repository = ReminderRepository(context)
        if (repository.getEnabledReminders().isNotEmpty()) {
            DebugLogStore.append(context, "⚙️ Re-registro GPS · motivo=$trigger")
            LocationRegistrar.register(context)
        }
    }
}
