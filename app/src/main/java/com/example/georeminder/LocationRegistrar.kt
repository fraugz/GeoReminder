package com.example.georeminder

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority

/**
 * Registra y cancela la suscripción PASIVA de ubicación con FusedLocationProviderClient.
 *
 * PRIORITY_PASSIVE = la app nunca activa GPS ni red de localización.
 * Solo recibe fixes que generan otras apps o el propio sistema operativo.
 * El PendingIntent apunta a PassiveLocationReceiver (BroadcastReceiver registrado
 * en el Manifest), por lo que el registro sobrevive a que el proceso sea matado.
 */
object LocationRegistrar {

    private const val TAG = "LocationRegistrar"
    private const val PENDING_INTENT_REQUEST_CODE = 9030

    fun register(context: Context) {
        if (!hasFineLocation(context)) {
            Log.i(TAG, "Registro omitido: falta ACCESS_FINE_LOCATION")
            DebugLogStore.append(context, "⚙️ Registro GPS omitido · falta ACCESS_FINE_LOCATION")
            return
        }
        if (!hasBackgroundLocation(context)) {
            Log.i(TAG, "Registro omitido: falta ACCESS_BACKGROUND_LOCATION")
            DebugLogStore.append(context, "⚙️ Registro GPS omitido · falta ACCESS_BACKGROUND_LOCATION")
            return
        }

        val request = LocationRequest.Builder(Priority.PRIORITY_PASSIVE, 0)
            .setMinUpdateIntervalMillis(0)
            .build()

        LocationServices.getFusedLocationProviderClient(context)
            .requestLocationUpdates(request, buildPendingIntent(context))
            .addOnSuccessListener {
                Log.i(TAG, "Suscripción pasiva registrada")
                DebugLogStore.append(context, "⚙️ Receptor GPS pasivo activado")
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Error registrando suscripción pasiva: ${e.message}", e)
                DebugLogStore.append(context, "❌ Error al activar receptor GPS · ${e.message.orEmpty()}")
            }
    }

    fun unregister(context: Context) {
        LocationServices.getFusedLocationProviderClient(context)
            .removeLocationUpdates(buildPendingIntent(context))
            .addOnSuccessListener {
                Log.i(TAG, "Suscripción pasiva cancelada")
                DebugLogStore.append(context, "⚙️ Receptor GPS pasivo desactivado")
            }
    }

    private fun buildPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, PassiveLocationReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            PENDING_INTENT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    private fun hasFineLocation(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocation(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }
}
