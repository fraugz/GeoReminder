package com.example.georeminder.model

data class ReminderNote(
    val id: Long,
    val title: String,
    val content: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Float,
    val colorHex: String,
    val repeatCount: Int,
    val alertMode: String,
    val vibrationStrength: String,
    val createdAt: Long,
    val isEnabled: Boolean = true
)
