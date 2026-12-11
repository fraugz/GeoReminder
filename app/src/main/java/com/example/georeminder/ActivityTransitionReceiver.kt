package com.example.georeminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Ya no se usa Activity Recognition. Se conserva el receiver vacío porque
 * puede quedar registrado en el sistema desde versiones anteriores instaladas.
 */
class ActivityTransitionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Sin uso en el nuevo flujo simplificado
    }
}
