package com.example.georeminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.georeminder.data.ReminderRepository
import com.example.georeminder.model.ReminderNote
import android.util.Log
import kotlin.math.max

object NotificationHelper {
    enum class ArrivalDispatchResult {
        SENT,
        SKIPPED_PERMISSION,
        SKIPPED_COOLDOWN,
        DISABLED_BY_LIMIT
    }

    fun createNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val soundAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val soundOnly = NotificationChannel(
            CHANNEL_SOUND_ONLY,
            "Recordatorios con sonido",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Aviso al entrar en zona con sonido"
            setSound(soundUri, soundAttrs)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val vibrationOnlyLow = NotificationChannel(
            CHANNEL_VIBRATION_ONLY_LOW,
            "Recordatorios con vibracion (suave)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Aviso al entrar en zona con vibracion suave"
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 140, 180, 140, 180)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val vibrationOnlyHigh = NotificationChannel(
            CHANNEL_VIBRATION_ONLY_HIGH,
            "Recordatorios con vibracion (fuerte)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Aviso al entrar en zona con vibracion fuerte"
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 120, 300, 120)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val bothLow = NotificationChannel(
            CHANNEL_BOTH_LOW,
            "Recordatorios sonido + vibracion (suave)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Aviso al entrar en zona con sonido y vibracion suave"
            setSound(soundUri, soundAttrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 140, 180, 140, 180)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val bothHigh = NotificationChannel(
            CHANNEL_BOTH_HIGH,
            "Recordatorios sonido + vibracion (fuerte)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Aviso al entrar en zona con sonido y vibracion fuerte"
            setSound(soundUri, soundAttrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 120, 300, 120)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        manager.createNotificationChannel(soundOnly)
        manager.createNotificationChannel(vibrationOnlyLow)
        manager.createNotificationChannel(vibrationOnlyHigh)
        manager.createNotificationChannel(bothLow)
        manager.createNotificationChannel(bothHigh)

        val monitorChannel = NotificationChannel(
            CHANNEL_MONITOR_SERVICE,
            "Monitorizacion de ubicacion",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Servicio activo para avisos de ubicacion con pantalla bloqueada"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        manager.createNotificationChannel(monitorChannel)
    }

    fun buildMonitorServiceNotification(context: Context): android.app.Notification {
        return NotificationCompat.Builder(context, CHANNEL_MONITOR_SERVICE)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle("GeoReminder activo")
            .setContentText("Monitorizando ubicacion para recordatorios")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
    }

    fun notifyArrival(
        context: Context,
        note: ReminderNote,
        source: String = "unspecified",
        triggerContext: String = "",
        titleOverride: String? = null,
        textOverride: String? = null,
        colorOverride: Int? = null,
        iconOverride: Int? = null
    ): ArrivalDispatchResult {
        val maxRepeats = max(1, note.repeatCount)
        val repository = ReminderRepository(context)
        val sentBefore = repository.getNotificationDispatchCount(note.id)

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            logI(context, "⚠️ Sin permiso de notificaciones  «${note.title}»  vía: $source  (enviadas: $sentBefore/$maxRepeats)")
            return ArrivalDispatchResult.SKIPPED_PERMISSION
        }

        // Pass-through notifications ("Se ha pasado por…") check cooldown but do NOT consume a repeat slot
        val isPassThrough = source == "line_crossing"
        val decision = if (isPassThrough) {
            repository.checkNotificationAllowanceWithoutConsuming(
                noteId = note.id,
                maxCount = maxRepeats,
                minGapMs = NOTIFICATION_MIN_GAP_MS
            )
        } else {
            repository.tryConsumeNotificationAllowance(
                noteId = note.id,
                maxCount = maxRepeats,
                minGapMs = NOTIFICATION_MIN_GAP_MS
            )
        }
        when (decision) {
            ReminderRepository.NotificationAllowanceDecision.COOLDOWN -> {
                val remainingMs = repository.getNotificationCooldownRemainingMs(note.id, NOTIFICATION_MIN_GAP_MS)
                logI(context, "⏳ Omitida por cooldown  «${note.title}»  enviadas: $sentBefore/$maxRepeats  espera: ${remainingMs / 1000}s")
                return ArrivalDispatchResult.SKIPPED_COOLDOWN
            }

            ReminderRepository.NotificationAllowanceDecision.LIMIT_REACHED -> {
                if (!isPassThrough) {
                    repository.setReminderEnabled(note.id, false)
                    GeofenceScheduler.unregister(context, note.id)
                    logI(context, "🚫 Límite alcanzado  «${note.title}»  enviadas: $sentBefore/$maxRepeats → área desactivada")
                } else {
                    logI(context, "🚫 Cruce omitido por límite alcanzado  «${note.title}»  enviadas: $sentBefore/$maxRepeats (paso sin consumir slot)")
                }
                return ArrivalDispatchResult.DISABLED_BY_LIMIT
            }

            ReminderRepository.NotificationAllowanceDecision.ALLOWED -> Unit
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_NOTE_ID, note.id)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            note.id.toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = titleOverride ?: note.title
        val text = textOverride ?: if (note.content.isBlank()) {
            "Ya estas en la zona de ${note.title}"
        } else {
            note.content
        }

        val channelId = resolveChannelId(note)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(iconOverride ?: android.R.drawable.ic_dialog_map)
            .apply { setColor(colorOverride ?: 0xFF1A73E8.toInt()) }
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .apply {
                // Pre-Oreo still uses per-notification settings.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    when (note.alertMode.lowercase()) {
                        "sound" -> {
                            setDefaults(NotificationCompat.DEFAULT_SOUND)
                        }

                        "vibration" -> {
                            setVibrate(buildVibrationPattern(note.vibrationStrength, note.repeatCount))
                            setSilent(true)
                        }

                        else -> {
                            setDefaults(NotificationCompat.DEFAULT_SOUND)
                            setVibrate(buildVibrationPattern(note.vibrationStrength, note.repeatCount))
                        }
                    }
                }
            }
            .build()

        NotificationManagerCompat.from(context).notify(note.id.toInt(), notification)
        repository.recordNotificationFired(note.id, isPassThrough)
        repository.recordGlobalNotificationFired(note.id, note.title, isPassThrough)
        val sentNow = repository.getNotificationDispatchCount(note.id)
        logI(
            context,
            (if (isPassThrough) "🚶 NOTIFICACIÓN CRUCE (sin consumir slot)  " else "🔔 NOTIFICACIÓN ENVIADA  ") +
                "«${note.title}»  enviadas: $sentNow/$maxRepeats  modo: ${note.alertMode}/${note.vibrationStrength}" +
                if (triggerContext.isNotBlank()) "  [$triggerContext]" else ""
        )
        if (!isPassThrough && sentNow >= maxRepeats) {
            repository.setReminderEnabled(note.id, false)
            GeofenceScheduler.unregister(context, note.id)
            logI(context, "🚫 Límite alcanzado  «${note.title}»  enviadas: $sentNow/$maxRepeats → área desactivada")
            return ArrivalDispatchResult.DISABLED_BY_LIMIT
        }
        return ArrivalDispatchResult.SENT
    }

    fun rearmArrival(context: Context, noteId: Long) {
        val repository = ReminderRepository(context)
        val beforeCount = repository.getNotificationDispatchCount(noteId)
        val note = repository.setReminderEnabled(noteId, true)
        repository.resetNotificationDispatch(noteId)
        if (note != null) {
            GeofenceScheduler.reregister(context, note)
        }
        logI(context, "↩️ Área reactivada  «${note?.title ?: "id=$noteId"}»  contador reiniciado")
    }

    private fun logI(context: Context, message: String) {
        Log.i("NotificationHelper", message)
        DebugLogStore.append(context, message)
    }

    private fun resolveChannelId(note: ReminderNote): String {
        val high = note.vibrationStrength.equals("high", ignoreCase = true)
        return when (note.alertMode.lowercase()) {
            "sound" -> CHANNEL_SOUND_ONLY
            "vibration" -> if (high) CHANNEL_VIBRATION_ONLY_HIGH else CHANNEL_VIBRATION_ONLY_LOW
            else -> if (high) CHANNEL_BOTH_HIGH else CHANNEL_BOTH_LOW
        }
    }

    const val EXTRA_OPEN_NOTE_ID = "open_note_id"
    private const val CHANNEL_SOUND_ONLY = "geo_arrivals_sound_v2"
    private const val CHANNEL_VIBRATION_ONLY_LOW = "geo_arrivals_vibration_low_v2"
    private const val CHANNEL_VIBRATION_ONLY_HIGH = "geo_arrivals_vibration_high_v2"
    private const val CHANNEL_BOTH_LOW = "geo_arrivals_both_low_v2"
    private const val CHANNEL_BOTH_HIGH = "geo_arrivals_both_high_v2"
    private const val CHANNEL_MONITOR_SERVICE = "geo_monitor_service_v1"
    private const val NOTIFICATION_MIN_GAP_MS = 15 * 60 * 1000L

    private fun buildVibrationPattern(strength: String, repeatCount: Int): LongArray {
        val repeats = max(1, repeatCount)
        val pulse = if (strength.equals("high", ignoreCase = true)) 300L else 140L
        val pause = if (strength.equals("high", ignoreCase = true)) 120L else 180L

        val pattern = mutableListOf<Long>()
        pattern.add(0L)
        repeat(repeats) {
            pattern.add(pulse)
            pattern.add(pause)
        }
        return pattern.toLongArray()
    }
}
