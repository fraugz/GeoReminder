package com.example.georeminder

import android.content.Context
import android.util.Log
import com.example.georeminder.model.ReminderNote
import com.google.android.gms.location.LocationServices

/**
 * Ya no se registran geofences del sistema (la detección se hace mediante
 * getLastLocation() en LocationMonitorService). Se conserva unregister()
 * porque NotificationHelper lo llama al desactivar un recordatorio.
 */
object GeofenceScheduler {
    private const val TAG = "GeofenceScheduler"

    fun register(context: Context, note: ReminderNote) {
        // Sin uso en el nuevo flujo
    }

    fun unregister(context: Context, noteId: Long) {
        LocationServices.getGeofencingClient(context)
            .removeGeofences(listOf(noteId.toString()))
            .addOnFailureListener { e ->
                Log.e(TAG, "Error eliminando geofence $noteId: ${e.message}", e)
            }
    }

    fun reregister(context: Context, note: ReminderNote) {
        // Sin uso en el nuevo flujo
    }

    const val ACTION_GEOFENCE_EVENT = "com.example.georeminder.ACTION_GEOFENCE_EVENT"
}
