package com.onsite.app.data.remote

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertSeverity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.LocationEventEntity
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.data.local.ZoneStatus
import com.onsite.app.geo.GeoPoint

/**
 * Firestore layout (all per-owner data lives under owners/{ownerId}):
 *
 *   owners/{ownerId}                              owner profile (email, fcmTokens)
 *   owners/{ownerId}/meta/deviceConfig            smsNumber, offlineThresholdMin (readable by paired devices)
 *   owners/{ownerId}/sites/{siteId}
 *   owners/{ownerId}/workers/{workerId}           incl. deviceUid + last-known telemetry
 *   owners/{ownerId}/workers/{workerId}/locations/{uuid}
 *   owners/{ownerId}/alerts/{uuid}
 *   owners/{ownerId}/devices/{deviceUid}          { workerId } — proves a device is paired
 *   pairingCodes/{code}                           { ownerId, workerId } — get-only, never listable
 *   appConfig/latest                              { versionCode, apkUrl, notes }
 */
object Paths {
    fun owner(db: FirebaseFirestore, ownerId: String) = db.collection("owners").document(ownerId)
    fun sites(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("sites")
    fun workers(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("workers")
    fun alerts(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("alerts")
    fun devices(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("devices")
    fun schedule(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("meta").document("schedule")
    fun deviceConfig(db: FirebaseFirestore, ownerId: String) = owner(db, ownerId).collection("meta").document("deviceConfig")
    fun locations(db: FirebaseFirestore, ownerId: String, workerId: String) =
        workers(db, ownerId).document(workerId).collection("locations")
    fun workerPin(db: FirebaseFirestore, ownerId: String, workerId: String) =
        owner(db, ownerId).collection("workerPins").document(workerId)
    fun pairingCode(db: FirebaseFirestore, code: String) = db.collection("pairingCodes").document(code)
    fun appConfig(db: FirebaseFirestore) = db.collection("appConfig").document("latest")
}

/** Explicit map <-> entity mapping: no reflection, so R8 can't break it. */
object Mappers {

    fun siteToMap(s: SiteEntity): Map<String, Any?> = mapOf(
        "name" to s.name,
        "type" to s.type.name,
        "centerLat" to s.centerLat,
        "centerLng" to s.centerLng,
        "radiusM" to s.radiusM,
        "bufferM" to s.bufferM,
        "polygon" to s.polygon.map { mapOf("lat" to it.lat, "lng" to it.lng) },
        "layer2" to s.layer2.map { mapOf("lat" to it.lat, "lng" to it.lng) },
        "layer3" to s.layer3.map { mapOf("lat" to it.lat, "lng" to it.lng) },
        "shiftStartMin" to s.shiftStartMin,
        "shiftEndMin" to s.shiftEndMin,
        "updatedAt" to s.updatedAt,
    )

    private fun points(raw: Any?): List<GeoPoint> = (raw as? List<*>).orEmpty().mapNotNull {
        val m = it as? Map<*, *> ?: return@mapNotNull null
        val lat = (m["lat"] as? Number)?.toDouble()
        val lng = (m["lng"] as? Number)?.toDouble()
        if (lat == null || lng == null) null else GeoPoint(lat, lng)
    }

    fun siteFromDoc(ownerId: String, d: DocumentSnapshot): SiteEntity? {
        val name = d.getString("name") ?: return null
        val poly = points(d.get("polygon"))
        return SiteEntity(
            id = d.id,
            ownerId = ownerId,
            name = name,
            type = runCatching { SiteType.valueOf(d.getString("type") ?: "CIRCLE") }.getOrDefault(SiteType.CIRCLE),
            centerLat = d.getDouble("centerLat") ?: 0.0,
            centerLng = d.getDouble("centerLng") ?: 0.0,
            radiusM = d.getDouble("radiusM") ?: 100.0,
            bufferM = d.getDouble("bufferM") ?: 20.0,
            polygon = poly,
            layer2 = points(d.get("layer2")),
            layer3 = points(d.get("layer3")),
            shiftStartMin = d.getLong("shiftStartMin")?.toInt() ?: 8 * 60,
            shiftEndMin = d.getLong("shiftEndMin")?.toInt() ?: 17 * 60,
            updatedAt = d.getLong("updatedAt") ?: 0L,
        )
    }

    fun workerFromDoc(ownerId: String, d: DocumentSnapshot): WorkerEntity? {
        val name = d.getString("name") ?: return null
        return WorkerEntity(
            id = d.id,
            ownerId = ownerId,
            name = name,
            phone = d.getString("phone").orEmpty(),
            siteId = d.getString("siteId"),
            pairingCode = d.getString("pairingCode"),
            deviceUid = d.getString("deviceUid"),
            pairedAt = d.getLong("pairedAt"),
            lastLat = d.getDouble("lastLat"),
            lastLng = d.getDouble("lastLng"),
            lastAccuracyM = d.getDouble("lastAccuracy")?.toFloat(),
            lastBattery = d.getLong("lastBattery")?.toInt(),
            lastCharging = d.getBoolean("charging"),
            lastZoneStatus = runCatching { ZoneStatus.valueOf(d.getString("lastStatus") ?: "UNKNOWN") }
                .getOrDefault(ZoneStatus.UNKNOWN),
            lastDistanceM = d.getDouble("lastDistanceM"),
            lastUpdate = d.getLong("lastUpdate"),
            gpsEnabled = d.getBoolean("gpsEnabled"),
            intervalMin = d.getLong("intervalMin")?.toInt(),
            appVersion = d.getLong("appVersion")?.toInt(),
            tracking = com.onsite.app.schedule.WorkerTracking.from(d.getString("tracking")).name,
            trackingChangedAt = d.getLong("trackingChangedAt"),
            lastSmsAt = d.getLong("lastSmsAt"),
        )
    }

    fun locationToMap(e: LocationEventEntity): Map<String, Any?> = mapOf(
        "lat" to e.lat,
        "lng" to e.lng,
        "accuracy" to e.accuracyM.toDouble(),
        "provider" to e.provider,
        "battery" to e.battery,
        "charging" to e.charging,
        "zoneStatus" to e.zoneStatus.name,
        "distanceToBoundaryM" to e.distanceToBoundaryM,
        "siteId" to e.siteId,
        "recordedAt" to e.recordedAt,
    )

    /** Device-side alert write. `read` is deliberately absent so a retry can't un-read it. */
    fun alertToMap(a: AlertEventEntity): Map<String, Any?> = mapOf(
        "workerId" to a.workerId,
        "workerName" to a.workerName,
        "siteId" to a.siteId,
        "type" to a.type.name,
        "severity" to a.severity.name,
        "message" to a.message,
        "createdAt" to a.createdAt,
        "lat" to a.lat,
        "lng" to a.lng,
        "smsSent" to a.smsSent,
    )

    fun alertFromDoc(ownerId: String, d: DocumentSnapshot): AlertEventEntity? {
        val type = AlertType.from(d.getString("type")) ?: return null
        return AlertEventEntity(
            id = d.id,
            ownerId = ownerId,
            workerId = d.getString("workerId"),
            workerName = d.getString("workerName"),
            siteId = d.getString("siteId"),
            type = type,
            severity = runCatching { AlertSeverity.valueOf(d.getString("severity") ?: type.severity.name) }
                .getOrDefault(type.severity),
            message = d.getString("message").orEmpty(),
            createdAt = d.getLong("createdAt") ?: 0L,
            lat = d.getDouble("lat"),
            lng = d.getDouble("lng"),
            synced = true,
            smsSent = d.getBoolean("smsSent") ?: false,
            read = d.getBoolean("read") ?: false,
        )
    }
}
