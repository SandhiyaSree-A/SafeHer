package com.safeher.app.data.model

data class SosHotspot(
    val cellId: String = "",
    val centerLat: Double = 0.0,
    val centerLng: Double = 0.0,
    val alertCount: Int = 0,
    val uniqueUserCount: Int = 0,
    val nightCount: Int = 0,
    val recentCount90d: Int = 0,
    val lastAlertAt: Long = 0L,
    val isFalseAlarm: Boolean = false
) {
    val meetsThreshold: Boolean
        get() = alertCount >= MIN_ALERT_COUNT && uniqueUserCount >= MIN_UNIQUE_USERS

    companion object {
        const val MIN_ALERT_COUNT = 3
        const val MIN_UNIQUE_USERS = 2
        const val CELL_RADIUS_METERS = 75.0 // ~150 m grid cell
    }
}

