package com.onsite.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import com.onsite.app.geo.SiteGeometry

enum class SiteType { CIRCLE, POLYGON }

enum class ZoneStatus { INSIDE, NEAR_BOUNDARY, OUTSIDE, UNKNOWN }

enum class AlertSeverity { INFO, WARNING, CRITICAL }

/**
 * Alert types. [smsEligible] marks the short list of critical alerts that may
 * be sent by SMS when the device has cell signal but no data connection.
 */
enum class AlertType(val label: String, val severity: AlertSeverity, val smsEligible: Boolean) {
    ZONE_EXIT("Left site", AlertSeverity.CRITICAL, true),
    ZONE_ENTER("Returned to site", AlertSeverity.INFO, false),
    LAYER_2("Left the green zone (amber zone)", AlertSeverity.WARNING, false),
    LAYER_3("Entering the red zone", AlertSeverity.WARNING, false),
    BEYOND_LAYERS("Crossed the red line: live tracking on", AlertSeverity.CRITICAL, true),
    MASS_MOVEMENT("Possible escape: several workers left together", AlertSeverity.CRITICAL, false),
    GPS_DISABLED("Location turned off", AlertSeverity.CRITICAL, true),
    GPS_ENABLED("Location turned back on", AlertSeverity.INFO, false),
    PERMISSION_REVOKED("Location permission removed", AlertSeverity.CRITICAL, true),
    DEVICE_SHUTDOWN("Device powered off", AlertSeverity.CRITICAL, true),
    DEVICE_REBOOTED("Device restarted", AlertSeverity.WARNING, false),
    ADMIN_DISABLED("Device protection removed", AlertSeverity.CRITICAL, true),
    BATTERY_LOW("Battery low", AlertSeverity.WARNING, false),
    BATTERY_CRITICAL("Battery critical", AlertSeverity.CRITICAL, false),
    DEVICE_OFFLINE("Device offline", AlertSeverity.WARNING, false),
    LOCATION_UNAVAILABLE("Can't get a location (weak signal or GPS fault)", AlertSeverity.WARNING, false),
    MOCK_LOCATION("Fake location detected", AlertSeverity.CRITICAL, false),
    SETUP_DONE("Phone set up, tracking started", AlertSeverity.INFO, false),
    APP_UPDATED("App updated", AlertSeverity.INFO, false),
    UPDATES_BLOCKED("Automatic updates turned off", AlertSeverity.WARNING, false),
    BATTERY_RESTRICTED("Battery restriction turned on (tracking may stop)", AlertSeverity.WARNING, false),
    ;

    companion object {
        fun from(name: String?): AlertType? = entries.firstOrNull { it.name == name }
    }
}

@Entity(tableName = "sites")
data class SiteEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    val type: SiteType,
    val centerLat: Double,
    val centerLng: Double,
    val radiusM: Double,
    val bufferM: Double,
    val polygon: List<GeoPoint>,
    /** Minutes after local midnight. start == end means "all day". */
    val shiftStartMin: Int,
    val shiftEndMin: Int,
    val updatedAt: Long,
    /** Optional hand-drawn outer layer L2 (should enclose L1, the site boundary). Empty = not set. */
    val layer2: List<GeoPoint> = emptyList(),
    /** Optional hand-drawn outer layer L3 (should enclose L2). Empty = not set. */
    val layer3: List<GeoPoint> = emptyList(),
) {
    val hasLayers: Boolean get() = layer2.size >= 3 || layer3.size >= 3

    /**
     * Which layer a point falls in: 1 = inside the site boundary (L1), 2 = inside L2,
     * 3 = inside L3, 4 = beyond every layer. Null when the site has no L2/L3.
     */
    fun layerOf(lat: Double, lng: Double): Int? = if (!hasLayers) null else
        GeofenceMath.layerOf(GeoPoint(lat, lng), geometry(), listOf(layer2, layer3))

    fun geometry(): SiteGeometry = when (type) {
        SiteType.CIRCLE -> SiteGeometry.Circle(GeoPoint(centerLat, centerLng), radiusM)
        SiteType.POLYGON -> SiteGeometry.Polygon(polygon)
    }

    fun evaluate(lat: Double, lng: Double): GeofenceMath.Evaluation =
        GeofenceMath.evaluate(GeoPoint(lat, lng), geometry(), bufferM)
}

@Entity(tableName = "workers", indices = [Index("siteId")])
data class WorkerEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    val phone: String = "",
    val siteId: String? = null,
    val pairingCode: String? = null,
    val deviceUid: String? = null,
    val pairedAt: Long? = null,
    val lastLat: Double? = null,
    val lastLng: Double? = null,
    val lastAccuracyM: Float? = null,
    val lastBattery: Int? = null,
    val lastCharging: Boolean? = null,
    val lastZoneStatus: ZoneStatus = ZoneStatus.UNKNOWN,
    val lastDistanceM: Double? = null,
    val lastUpdate: Long? = null,
    val gpsEnabled: Boolean? = null,
    val intervalMin: Int? = null,
    val appVersion: Int? = null,
    /** The owner's per-worker switch: a [com.onsite.app.schedule.WorkerTracking] name ("AUTO", "ON", "OFF"). */
    @androidx.room.ColumnInfo(defaultValue = "AUTO") val tracking: String = "AUTO",
    /** When the owner last changed [tracking]: a phone just switched back on is not "offline" straight away. */
    val trackingChangedAt: Long? = null,
    /** Set (to the fix time) when the newest location came by SMS because the phone had no data. */
    val lastSmsAt: Long? = null,
)

val WorkerEntity.trackingSetting: com.onsite.app.schedule.WorkerTracking
    get() = com.onsite.app.schedule.WorkerTracking.from(tracking)

/** Outbox row: one location fix, queued until the sync worker uploads it. */
@Entity(
    tableName = "location_events",
    indices = [Index("synced"), Index("workerId"), Index("recordedAt")],
)
data class LocationEventEntity(
    /** Client-generated UUID; also the Firestore document id (idempotent upload). */
    @PrimaryKey val id: String,
    val ownerId: String,
    val workerId: String,
    val siteId: String?,
    val lat: Double,
    val lng: Double,
    val accuracyM: Float,
    val provider: String,
    val battery: Int,
    val charging: Boolean,
    val zoneStatus: ZoneStatus,
    val distanceToBoundaryM: Double?,
    val recordedAt: Long,
    val synced: Boolean = false,
    val syncedAt: Long? = null,
    val attempts: Int = 0,
)

/** Outbox row on the worker device; feed row on the owner device. */
@Entity(
    tableName = "alert_events",
    indices = [Index("synced"), Index("createdAt"), Index("read")],
)
data class AlertEventEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val workerId: String?,
    val workerName: String?,
    val siteId: String?,
    val type: AlertType,
    val severity: AlertSeverity,
    val message: String,
    val createdAt: Long,
    val lat: Double? = null,
    val lng: Double? = null,
    val synced: Boolean = false,
    val smsSent: Boolean = false,
    val read: Boolean = false,
    val attempts: Int = 0,
)
