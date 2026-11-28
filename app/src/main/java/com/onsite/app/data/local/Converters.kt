package com.onsite.app.data.local

import androidx.room.TypeConverter
import com.onsite.app.geo.GeoPoint
import java.util.Locale

class Converters {
    @TypeConverter fun siteTypeToString(v: SiteType): String = v.name
    @TypeConverter fun stringToSiteType(v: String): SiteType = SiteType.valueOf(v)

    @TypeConverter fun zoneToString(v: ZoneStatus): String = v.name
    @TypeConverter fun stringToZone(v: String): ZoneStatus =
        runCatching { ZoneStatus.valueOf(v) }.getOrDefault(ZoneStatus.UNKNOWN)

    @TypeConverter fun alertTypeToString(v: AlertType): String = v.name
    @TypeConverter fun stringToAlertType(v: String): AlertType =
        AlertType.from(v) ?: AlertType.DEVICE_OFFLINE

    @TypeConverter fun severityToString(v: AlertSeverity): String = v.name
    @TypeConverter fun stringToSeverity(v: String): AlertSeverity =
        runCatching { AlertSeverity.valueOf(v) }.getOrDefault(AlertSeverity.INFO)

    /** Polygon encoded as "lat,lng;lat,lng;..." — compact and locale-independent. */
    @TypeConverter fun pointsToString(points: List<GeoPoint>): String = encodePoints(points)
    @TypeConverter fun stringToPoints(v: String): List<GeoPoint> = decodePoints(v)

    companion object {
        fun encodePoints(points: List<GeoPoint>): String =
            points.joinToString(";") { String.format(Locale.US, "%.7f,%.7f", it.lat, it.lng) }

        fun decodePoints(v: String): List<GeoPoint> =
            if (v.isBlank()) emptyList()
            else v.split(';').mapNotNull { pair ->
                val parts = pair.split(',')
                if (parts.size != 2) null
                else {
                    val lat = parts[0].toDoubleOrNull()
                    val lng = parts[1].toDoubleOrNull()
                    if (lat == null || lng == null) null else GeoPoint(lat, lng)
                }
            }
    }
}
