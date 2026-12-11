package com.example.georeminder.data

import android.content.Context
import com.example.georeminder.model.ReminderNote
import org.json.JSONArray
import org.json.JSONObject

class ReminderRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun addReminder(
        title: String,
        content: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Float,
        colorHex: String,
        repeatCount: Int,
        alertMode: String,
        vibrationStrength: String
    ): ReminderNote {
        val nextId = prefs.getLong(KEY_NEXT_ID, 1L)
        val reminder = ReminderNote(
            id = nextId,
            title = title,
            content = content,
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            colorHex = colorHex,
            repeatCount = repeatCount,
            alertMode = alertMode,
            vibrationStrength = vibrationStrength,
            createdAt = System.currentTimeMillis()
        )

        val notes = getAllRemindersMutable()
        notes.add(reminder)
        saveNotes(notes)

        prefs.edit().putLong(KEY_NEXT_ID, nextId + 1L).apply()
        return reminder
    }

    fun getAllReminders(): List<ReminderNote> {
        return getAllRemindersMutable().sortedByDescending { it.createdAt }
    }

    fun getEnabledReminders(): List<ReminderNote> {
        return getAllReminders().filter { it.isEnabled }
    }

    fun getReminderById(id: Long): ReminderNote? {
        return getAllRemindersMutable().firstOrNull { it.id == id }
    }

    fun updateReminder(
        noteId: Long,
        title: String,
        content: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Float,
        colorHex: String,
        repeatCount: Int,
        alertMode: String,
        vibrationStrength: String
    ): ReminderNote? {
        val notes = getAllRemindersMutable()
        val index = notes.indexOfFirst { it.id == noteId }
        if (index == -1) return null

        val previous = notes[index]
        val updated = previous.copy(
            title = title,
            content = content,
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            colorHex = colorHex,
            repeatCount = repeatCount,
            alertMode = alertMode,
            vibrationStrength = vibrationStrength
        )

        notes[index] = updated
        saveNotes(notes)
        resetNotificationDispatch(noteId)
        return updated
    }

    fun deleteReminder(noteId: Long): ReminderNote? {
        val notes = getAllRemindersMutable()
        val index = notes.indexOfFirst { it.id == noteId }
        if (index == -1) return null

        val removed = notes.removeAt(index)
        saveNotes(notes)

        removeFromActiveReminderIds(noteId)
        clearNotificationDispatchData(noteId)

        return removed
    }

    fun search(query: String): List<ReminderNote> {
        val q = query.trim()
        if (q.isBlank()) return getAllReminders()

        return getAllReminders().filter {
            it.title.contains(q, ignoreCase = true) ||
                it.content.contains(q, ignoreCase = true)
        }
    }

    fun setActiveReminderId(reminderId: Long?) {
        setActiveReminderIds(setOfNotNull(reminderId))
    }

    fun getActiveReminderId(): Long? = getActiveReminderIds().firstOrNull()

    fun getActiveReminderIds(): Set<Long> {
        val raw = prefs.getString(KEY_ACTIVE_REMINDER_IDS, "").orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(",").mapNotNull { it.trim().toLongOrNull() }.toSet()
    }

    fun setActiveReminderIds(ids: Set<Long>) {
        prefs.edit().putString(KEY_ACTIVE_REMINDER_IDS, ids.joinToString(",")).apply()
    }

    fun removeFromActiveReminderIds(noteId: Long) {
        setActiveReminderIds(getActiveReminderIds() - noteId)
    }

    fun setReminderEnabled(noteId: Long, enabled: Boolean): ReminderNote? {
        val notes = getAllRemindersMutable()
        val index = notes.indexOfFirst { it.id == noteId }
        if (index == -1) return null

        val updated = notes[index].copy(isEnabled = enabled)
        notes[index] = updated
        saveNotes(notes)

        if (!enabled) {
            removeFromActiveReminderIds(noteId)
        }

        if (enabled) {
            resetNotificationDispatch(noteId)
        }

        return updated
    }

    fun tryConsumeNotificationAllowance(noteId: Long, maxCount: Int, minGapMs: Long): NotificationAllowanceDecision {
        val safeMax = maxCount.coerceAtLeast(1)
        val countKey = notificationCountKey(noteId)
        val lastKey = notificationLastAtKey(noteId)
        val now = System.currentTimeMillis()

        val sentCount = prefs.getInt(countKey, 0)
        if (sentCount >= safeMax) return NotificationAllowanceDecision.LIMIT_REACHED

        val lastAt = prefs.getLong(lastKey, 0L)
        if (lastAt > 0L && now - lastAt < minGapMs) return NotificationAllowanceDecision.COOLDOWN

        prefs.edit()
            .putInt(countKey, sentCount + 1)
            .putLong(lastKey, now)
            .apply()

        return NotificationAllowanceDecision.ALLOWED
    }

    /**
     * Checks cooldown and limit without incrementing the counter.
     * Used for pass-through ("line_crossing") notifications that should fire
     * but not consume a repeat slot.
     */
    fun checkNotificationAllowanceWithoutConsuming(noteId: Long, maxCount: Int, minGapMs: Long): NotificationAllowanceDecision {
        val safeMax = maxCount.coerceAtLeast(1)
        val now = System.currentTimeMillis()

        val sentCount = prefs.getInt(notificationCountKey(noteId), 0)
        if (sentCount >= safeMax) return NotificationAllowanceDecision.LIMIT_REACHED

        val lastAt = prefs.getLong(notificationLastAtKey(noteId), 0L)
        if (lastAt > 0L && now - lastAt < minGapMs) return NotificationAllowanceDecision.COOLDOWN

        // Update lastAt so cooldown applies to subsequent pass-throughs, but don't increment count
        prefs.edit().putLong(notificationLastAtKey(noteId), now).apply()

        return NotificationAllowanceDecision.ALLOWED
    }

    data class HistoryEntry(val timestamp: Long, val isPassThrough: Boolean)

    data class GlobalHistoryEntry(val noteId: Long, val noteTitle: String, val timestamp: Long, val isPassThrough: Boolean)

    /**
     * Records a notification dispatch.
     * Stored as "timestamp:in" (physical entry) or "timestamp:lc" (line_crossing pass-through).
     * Old entries without a suffix are treated as physical entries for backward compatibility.
     */
    fun recordNotificationFired(noteId: Long, isPassThrough: Boolean) {
        val key = notificationHistoryKey(noteId)
        val existing = prefs.getString(key, null)
        val array = if (existing != null) {
            try { JSONArray(existing) } catch (_: Exception) { JSONArray() }
        } else JSONArray()

        val suffix = if (isPassThrough) "lc" else "in"
        array.put("${System.currentTimeMillis()}:$suffix")

        // Keep at most MAX_HISTORY entries (oldest first, trim from the front)
        val trimmed = if (array.length() > MAX_HISTORY) {
            JSONArray().also { t ->
                for (i in (array.length() - MAX_HISTORY) until array.length()) t.put(array.get(i))
            }
        } else array

        prefs.edit().putString(key, trimmed.toString()).apply()
    }

    /** Returns history entries sorted oldest→newest. Legacy plain-Long entries are treated as physical (isPassThrough=false). */
    fun getNotificationHistory(noteId: Long): List<HistoryEntry> {
        val raw = prefs.getString(notificationHistoryKey(noteId), null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val elem = arr.get(i).toString()
                if (elem.contains(':')) {
                    val parts = elem.split(':')
                    val ts = parts[0].toLongOrNull() ?: return@mapNotNull null
                    HistoryEntry(ts, parts[1] == "lc")
                } else {
                    // Legacy format: plain timestamp
                    HistoryEntry(elem.toLongOrNull() ?: return@mapNotNull null, false)
                }
            }
        } catch (_: Exception) { emptyList() }
    }

    fun resetNotificationDispatch(noteId: Long) {
        prefs.edit()
            .putInt(notificationCountKey(noteId), 0)
            .remove(notificationLastAtKey(noteId))
            .remove(notificationHistoryKey(noteId))
            .apply()
    }

    fun getNotificationDispatchCount(noteId: Long): Int {
        return prefs.getInt(notificationCountKey(noteId), 0)
    }

    fun getNotificationLastAt(noteId: Long): Long {
        return prefs.getLong(notificationLastAtKey(noteId), 0L)
    }

    fun recordGlobalNotificationFired(noteId: Long, noteTitle: String, isPassThrough: Boolean) {
        val existing = prefs.getString(KEY_GLOBAL_NOTIF_HISTORY, null)
        val array = if (existing != null) {
            try { JSONArray(existing) } catch (_: Exception) { JSONArray() }
        } else JSONArray()

        val obj = org.json.JSONObject()
        obj.put("ts", System.currentTimeMillis())
        obj.put("id", noteId)
        obj.put("t", noteTitle)
        obj.put("lc", isPassThrough)
        array.put(obj)

        val trimmed = if (array.length() > MAX_GLOBAL_HISTORY) {
            JSONArray().also { t ->
                for (i in (array.length() - MAX_GLOBAL_HISTORY) until array.length()) t.put(array.get(i))
            }
        } else array

        prefs.edit().putString(KEY_GLOBAL_NOTIF_HISTORY, trimmed.toString()).apply()
    }

    fun getGlobalNotificationHistory(): List<GlobalHistoryEntry> {
        val raw = prefs.getString(KEY_GLOBAL_NOTIF_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.getJSONObject(i)
                GlobalHistoryEntry(
                    noteId = obj.getLong("id"),
                    noteTitle = obj.getString("t"),
                    timestamp = obj.getLong("ts"),
                    isPassThrough = obj.optBoolean("lc", false)
                )
            }
        } catch (_: Exception) { emptyList() }
    }

    fun clearGlobalNotificationHistory() {
        prefs.edit().remove(KEY_GLOBAL_NOTIF_HISTORY).apply()
    }

    fun getNotificationCooldownRemainingMs(noteId: Long, minGapMs: Long): Long {
        val lastAt = getNotificationLastAt(noteId)
        if (lastAt <= 0L) return 0L

        val elapsed = System.currentTimeMillis() - lastAt
        return (minGapMs - elapsed).coerceAtLeast(0L)
    }

    fun setLastMapSelection(latitude: Double, longitude: Double, radiusMeters: Float) {
        prefs.edit()
            .putFloat(KEY_LAST_LATITUDE, latitude.toFloat())
            .putFloat(KEY_LAST_LONGITUDE, longitude.toFloat())
            .putFloat(KEY_LAST_RADIUS, radiusMeters)
            .apply()
    }

    fun getLastMapSelection(): LastMapSelection? {
        if (!prefs.contains(KEY_LAST_LATITUDE) || !prefs.contains(KEY_LAST_LONGITUDE)) {
            return null
        }

        return LastMapSelection(
            latitude = prefs.getFloat(KEY_LAST_LATITUDE, 0f).toDouble(),
            longitude = prefs.getFloat(KEY_LAST_LONGITUDE, 0f).toDouble(),
            radiusMeters = prefs.getFloat(KEY_LAST_RADIUS, 150f)
        )
    }

    data class PrevLocationPoint(val latitude: Double, val longitude: Double, val timestamp: Long)

    fun getPreviousLocationPoint(): PrevLocationPoint? {
        if (!prefs.contains(KEY_PREV_LOC_LAT)) return null
        return PrevLocationPoint(
            latitude = prefs.getFloat(KEY_PREV_LOC_LAT, 0f).toDouble(),
            longitude = prefs.getFloat(KEY_PREV_LOC_LON, 0f).toDouble(),
            timestamp = prefs.getLong(KEY_PREV_LOC_TIME, 0L)
        )
    }

    fun setPreviousLocationPoint(latitude: Double, longitude: Double, timestamp: Long) {
        prefs.edit()
            .putFloat(KEY_PREV_LOC_LAT, latitude.toFloat())
            .putFloat(KEY_PREV_LOC_LON, longitude.toFloat())
            .putLong(KEY_PREV_LOC_TIME, timestamp)
            .apply()
    }

    private fun getAllRemindersMutable(): MutableList<ReminderNote> {
        val raw = prefs.getString(KEY_NOTES_JSON, null) ?: return mutableListOf()
        val array = JSONArray(raw)

        val notes = mutableListOf<ReminderNote>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            notes.add(item.toReminderNote())
        }
        return notes
    }

    private fun saveNotes(notes: List<ReminderNote>) {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(note.toJson())
        }
        prefs.edit().putString(KEY_NOTES_JSON, array.toString()).apply()
    }

    private fun clearNotificationDispatchData(noteId: Long) {
        prefs.edit()
            .remove(notificationCountKey(noteId))
            .remove(notificationLastAtKey(noteId))
            .remove(notificationHistoryKey(noteId))
            .apply()
    }

    private fun notificationCountKey(noteId: Long): String = "$KEY_NOTIFICATION_COUNT_PREFIX$noteId"

    private fun notificationLastAtKey(noteId: Long): String = "$KEY_NOTIFICATION_LAST_AT_PREFIX$noteId"

    private fun notificationHistoryKey(noteId: Long): String = "$KEY_NOTIFICATION_HISTORY_PREFIX$noteId"

    private fun ReminderNote.toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("title", title)
            put("content", content)
            put("latitude", latitude)
            put("longitude", longitude)
            put("radiusMeters", radiusMeters.toDouble())
            put("colorHex", colorHex)
            put("repeatCount", repeatCount)
            put("alertMode", alertMode)
            put("vibrationStrength", vibrationStrength)
            put("createdAt", createdAt)
            put("isEnabled", isEnabled)
        }
    }

    private fun JSONObject.toReminderNote(): ReminderNote {
        return ReminderNote(
            id = getLong("id"),
            title = getString("title"),
            content = optString("content", ""),
            latitude = getDouble("latitude"),
            longitude = getDouble("longitude"),
            radiusMeters = getDouble("radiusMeters").toFloat(),
            colorHex = optString("colorHex", "#455A64"),
            repeatCount = optInt("repeatCount", 1),
            alertMode = optString("alertMode", "both"),
            vibrationStrength = optString("vibrationStrength", "low"),
            createdAt = optLong("createdAt", 0L),
            isEnabled = optBoolean("isEnabled", true)
        )
    }

    // ── Location track ──────────────────────────────────────────────────────

    fun addLocationTrackPoint(latitude: Double, longitude: Double, timestamp: Long, skipped: Boolean = false) {
        val points = getLocationTrackPointsMutable()
        points.add(LocationTrackPoint(latitude, longitude, timestamp, skipped))
        if (points.size > MAX_TRACK_POINTS) {
            points.subList(0, points.size - MAX_TRACK_POINTS).clear()
        }
        val array = JSONArray()
        points.forEach { p ->
            array.put(JSONObject().apply {
                put("lat", p.latitude)
                put("lon", p.longitude)
                put("ts", p.timestamp)
                put("skip", p.skipped)
            })
        }
        prefs.edit().putString(KEY_TRACK_POINTS_JSON, array.toString()).apply()
    }

    fun getLocationTrackPoints(): List<LocationTrackPoint> = getLocationTrackPointsMutable()

    fun clearLocationTrackPoints() {
        prefs.edit().remove(KEY_TRACK_POINTS_JSON).apply()
    }

    private fun getLocationTrackPointsMutable(): MutableList<LocationTrackPoint> {
        val raw = prefs.getString(KEY_TRACK_POINTS_JSON, null) ?: return mutableListOf()
        val array = JSONArray(raw)
        val points = mutableListOf<LocationTrackPoint>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            points.add(
                LocationTrackPoint(
                    latitude = obj.getDouble("lat"),
                    longitude = obj.getDouble("lon"),
                    timestamp = obj.getLong("ts"),
                    skipped = obj.optBoolean("skip", false)
                )
            )
        }
        return points
    }

    // ────────────────────────────────────────────────────────────────────────

    enum class NotificationAllowanceDecision {
        ALLOWED,
        COOLDOWN,
        LIMIT_REACHED
    }

    companion object {
        private const val PREFS_NAME = "geo_reminder_prefs"
        private const val KEY_NOTES_JSON = "notes_json"
        private const val KEY_NEXT_ID = "next_id"
        private const val KEY_ACTIVE_REMINDER_ID = "active_reminder_id"
        private const val KEY_ACTIVE_REMINDER_IDS = "active_reminder_ids"
        private const val KEY_LAST_LATITUDE = "last_latitude"
        private const val KEY_LAST_LONGITUDE = "last_longitude"
        private const val KEY_LAST_RADIUS = "last_radius"
        private const val KEY_NOTIFICATION_COUNT_PREFIX = "notif_count_"
        private const val KEY_NOTIFICATION_LAST_AT_PREFIX = "notif_last_at_"
        private const val KEY_NOTIFICATION_HISTORY_PREFIX = "notif_history_"
        private const val MAX_HISTORY = 50
        private const val KEY_GLOBAL_NOTIF_HISTORY = "global_notif_history"
        private const val MAX_GLOBAL_HISTORY = 100
        private const val KEY_TRACK_POINTS_JSON = "track_points_json"
        private const val MAX_TRACK_POINTS = 2000
        private const val KEY_PREV_LOC_LAT = "prev_loc_lat"
        private const val KEY_PREV_LOC_LON = "prev_loc_lon"
        private const val KEY_PREV_LOC_TIME = "prev_loc_time"
    }
}

data class LastMapSelection(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float
)

data class LocationTrackPoint(
    val latitude: Double,
    val longitude: Double,
    val timestamp: Long,
    val skipped: Boolean = false
)
