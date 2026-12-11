package com.example.georeminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Location
import android.util.Log
import com.example.georeminder.data.ReminderRepository
import com.google.android.gms.location.LocationResult
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Recibe actualizaciones de ubicación PASIVAS:
 * - NO enciende GPS ni red de localización.
 * - El sistema entrega aquí cada fix que genere cualquier otra app (Maps, OS, etc.).
 * - No necesita foreground service ni alarmas propias.
 * - Registrado vía PendingIntent → sobrevive a que el proceso sea matado.
 *
 * Detección: compara el punto GPS anterior con el nuevo para distinguir
 * entradas reales en una zona ("Ya estas en") frente a simples cruces del
 * trayecto por el área ("Se ha pasado por").
 */
class PassiveLocationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!LocationResult.hasResult(intent)) return
        val result = LocationResult.extractResult(intent) ?: return
        val location = result.lastLocation ?: return
        evaluateLocation(context, location)
    }

    private fun evaluateLocation(context: Context, location: Location) {
        val repository = ReminderRepository(context)

        // Determine throttle flag before persisting so the dot is coloured correctly
        val prevPointForFlag = repository.getPreviousLocationPoint()
        val timeDiffForFlag = if (prevPointForFlag != null && prevPointForFlag.timestamp > 0L)
            location.time - prevPointForFlag.timestamp else Long.MAX_VALUE
        val isThrottled = timeDiffForFlag < MIN_INTERVAL_MS

        // Obtener número de punto ANTES de agregarlo
        val pointNumber = repository.getLocationTrackPoints().size + 1
        repository.addLocationTrackPoint(location.latitude, location.longitude, location.time, skipped = isThrottled)

        val provider = when (location.provider) {
            "fused"   -> "fusionado (GPS+WiFi+red)"
            "gps"     -> "GPS"
            "network" -> "red"
            "passive" -> "pasivo"
            else      -> location.provider ?: "?"
        }
        logI(
            context,
            "📌 GPS #$pointNumber  lat=${"%.5f".format(location.latitude)},lon=${"%.5f".format(location.longitude)}" +
                "  precisión=${"%.0f".format(location.accuracy)}m  proveedor=$provider"
        )

        val notes = repository.getEnabledReminders()

        // prevPoint para análisis de segmento; sólo se actualiza cuando se evalúa
        val prevPoint = prevPointForFlag

        if (notes.isEmpty()) {
            repository.setPreviousLocationPoint(location.latitude, location.longitude, location.time)
            logI(context, "Sin áreas activas · punto #$pointNumber ignorado")
            return
        }

        val prevInsideIds = prevPoint?.let { previous ->
            notes.filter { note ->
                isPointInsideArea(
                    latitude = previous.latitude,
                    longitude = previous.longitude,
                    note = note
                )
            }.map { it.id }.toSet()
        }.orEmpty()

        // Actualizar "actualmente dentro de" para la UI (detección punto-en-círculo)
        val insideNotes = notes.filter { note ->
            isPointInsideArea(
                latitude = location.latitude,
                longitude = location.longitude,
                note = note
            )
        }
        val insideIds = insideNotes.map { it.id }.toSet()
        repository.setActiveReminderIds(insideIds)

        // ── FASE 1: comprobación punto-en-círculo (siempre, sin importar tiempo) ──────
        // Se compara el estado del punto previo evaluado (prevInsideIds) con el actual.
        // Esto detecta entradas reales aunque el fix llegue antes de los 60 s mínimos.

        if (prevPoint == null) {
            insideNotes.forEach { note ->
                NotificationHelper.createNotificationChannel(context)
                NotificationHelper.notifyArrival(
                    context = context,
                    note = note,
                    source = "point_inside_initial",
                    triggerContext = "proveedor=$provider",
                    titleOverride = "Ya estas en «${note.title}»"
                )
                context.sendBroadcast(Intent(GeofenceReceiver.ACTION_GEOFENCE_ENTERED).apply {
                    `package` = context.packageName
                    putExtra(GeofenceReceiver.EXTRA_NOTE_ID, note.id)
                })
                logI(context, "📍 DENTRO inicial #$pointNumber  «${note.title}»  sin trayecto previo")
            }
            repository.setPreviousLocationPoint(location.latitude, location.longitude, location.time)
            if (insideNotes.isEmpty()) {
                logI(context, "Primer fix #$pointNumber · sin trayecto anterior para analizar")
            }
            return
        }

        var notificationCount = 0
        for (note in notes) {
            val wasInside = note.id in prevInsideIds
            val isInside = note.id in insideIds
            if (!wasInside && isInside) {
                NotificationHelper.createNotificationChannel(context)
                NotificationHelper.notifyArrival(
                    context = context,
                    note = note,
                    source = "point_inside_enter",
                    triggerContext = "proveedor=$provider"
                )
                context.sendBroadcast(Intent(GeofenceReceiver.ACTION_GEOFENCE_ENTERED).apply {
                    `package` = context.packageName
                    putExtra(GeofenceReceiver.EXTRA_NOTE_ID, note.id)
                })
                logI(context, "📍 ENTRADA #$pointNumber  «${note.title}»  punto actual dentro del área")
                notificationCount++
            }
        }

        // ── FASE 2: intersección de segmento (solo si han pasado ≥ MIN_INTERVAL_MS) ──
        // El cálculo de la recta entre puntos solo tiene sentido con una separación
        // temporal suficiente. Si el fix llega antes, se omite solo esta fase;
        // prevPoint NO se actualiza para que el próximo segmento parta del mismo origen.

        val timeDiffMs = location.time - prevPoint.timestamp
        if (prevPoint.timestamp > 0L && timeDiffMs < MIN_INTERVAL_MS) {
            logI(context, "⏩ Cruce omitido #$pointNumber · diferencia de tiempo ${timeDiffMs / 1000}s < ${MIN_INTERVAL_MS / 1000}s")
            if (notificationCount == 0 && insideIds.isEmpty()) {
                logI(context, "  (sin entradas ni cruces en este punto)")
            }
            return
        }

        // Marcar este fix como punto de inicio para el siguiente segmento
        repository.setPreviousLocationPoint(location.latitude, location.longitude, location.time)

        val prevLat = prevPoint.latitude
        val prevLon = prevPoint.longitude
        logI(
            context,
            "📍 Trayecto #$pointNumber  [${"%.5f".format(prevLat)},${"%.5f".format(prevLon)}]" +
                " → [${"%.5f".format(location.latitude)},${"%.5f".format(location.longitude)}]"
        )

        for (note in notes) {
            val wasInside = note.id in prevInsideIds
            val isInside = note.id in insideIds
            // Solo notificar cruce si el punto actual queda fuera (si quedó dentro ya se notificó en Fase 1)
            if (!isInside && !wasInside && segmentCrossesCircle(
                    prevLat, prevLon,
                    location.latitude, location.longitude,
                    note.latitude, note.longitude,
                    note.radiusMeters.toDouble()
                )
            ) {
                NotificationHelper.createNotificationChannel(context)
                NotificationHelper.notifyArrival(
                    context = context,
                    note = note,
                    source = "line_crossing",
                    triggerContext = "proveedor=$provider",
                    titleOverride = "Se ha pasado por «${note.title}»",
                    textOverride = if (note.content.isBlank()) "Tu trayecto ha cruzado esta zona" else note.content,
                    colorOverride = 0xFFF29900.toInt(),
                    iconOverride = android.R.drawable.ic_menu_compass
                )
                context.sendBroadcast(Intent(GeofenceReceiver.ACTION_GEOFENCE_ENTERED).apply {
                    `package` = context.packageName
                    putExtra(GeofenceReceiver.EXTRA_NOTE_ID, note.id)
                })
                logI(context, "🚶 CRUCE #$pointNumber  «${note.title}»  trayecto cruza el área sin quedar dentro")
                notificationCount++
            }
        }

        if (notificationCount == 0) {
            val nearestNote = notes.minByOrNull { note ->
                FloatArray(1).also { d ->
                    Location.distanceBetween(
                        location.latitude, location.longitude,
                        note.latitude, note.longitude, d
                    )
                }[0]
            }
            if (nearestNote != null) {
                val dist = FloatArray(1)
                Location.distanceBetween(
                    location.latitude, location.longitude,
                    nearestNote.latitude, nearestNote.longitude, dist
                )
                logI(context, "Más próxima #$pointNumber: «${nearestNote.title}» a ${"%.0f".format(dist[0])}m  (sin cruce)")
            }
        }
    }

    /**
     * Devuelve true si el segmento desde (lat1,lon1) hasta (lat2,lon2) cruza
     * el borde del círculo centrado en (circleLat,circleLon) con [radiusMeters].
     *
     * Algoritmo: proyección plana local (tierra plana), válida para distancias < ~100 km.
     * Se resuelve la ecuación cuadrática |A + t·(B−A) − C|² = r² para t ∈ [0,1].
     */
    private fun segmentCrossesCircle(
        lat1: Double, lon1: Double,
        lat2: Double, lon2: Double,
        circleLat: Double, circleLon: Double,
        radiusMeters: Double
    ): Boolean {
        val refLat = Math.toRadians((lat1 + lat2) / 2.0)
        val mPerDegLat = 111320.0
        val mPerDegLon = 111320.0 * cos(refLat)

        // Plano local en metros: A = (0,0), B = (bx,by), C = (cx,cy)
        val bx = (lon2 - lon1) * mPerDegLon
        val by = (lat2 - lat1) * mPerDegLat
        val cx = (circleLon - lon1) * mPerDegLon
        val cy = (circleLat - lat1) * mPerDegLat

        // |t·B − C|² = r²  →  a·t² + b·t + c = 0
        val a = bx * bx + by * by
        if (a < 1e-6) return false  // segmento de longitud ~cero

        val b = -2.0 * (cx * bx + cy * by)
        val c = cx * cx + cy * cy - radiusMeters * radiusMeters

        val discriminant = b * b - 4.0 * a * c
        if (discriminant < 0) return false

        val sqrtDisc = sqrt(discriminant)
        val t1 = (-b - sqrtDisc) / (2.0 * a)
        val t2 = (-b + sqrtDisc) / (2.0 * a)

        return t1 in 0.0..1.0 || t2 in 0.0..1.0
    }

    private fun isPointInsideArea(
        latitude: Double,
        longitude: Double,
        note: com.example.georeminder.model.ReminderNote
    ): Boolean {
        val distance = FloatArray(1)
        Location.distanceBetween(
            latitude, longitude,
            note.latitude, note.longitude,
            distance
        )
        return distance[0] <= note.radiusMeters
    }

    private fun logI(context: Context, message: String) {
        Log.i(TAG, message)
        DebugLogStore.append(context, message)
    }

    companion object {
        private const val TAG = "PassiveLocationReceiver"
        private const val MIN_INTERVAL_MS = 60_000L  // 1 minuto mínimo entre cálculos de cruce
    }
}

