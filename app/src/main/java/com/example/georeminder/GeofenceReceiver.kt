package com.example.georeminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Receptor de eventos de geofence del sistema Android.
 * Ya no se usan geofences del sistema; este receiver se mantiene sólo para
 * conservar la constante ACTION_GEOFENCE_ENTERED que usa la UI.
 */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Sin uso: la detección se hace ahora en LocationMonitorService via getLastLocation().
    }

    companion object {
        const val ACTION_GEOFENCE_ENTERED = "com.example.georeminder.ACTION_GEOFENCE_ENTERED"
        const val EXTRA_NOTE_ID = "extra_note_id"
    }
}
