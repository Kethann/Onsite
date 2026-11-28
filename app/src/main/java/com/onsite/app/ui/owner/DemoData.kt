package com.onsite.app.ui.owner

import com.onsite.app.data.local.AlertEventEntity
import com.onsite.app.data.local.AlertType
import com.onsite.app.data.local.OnSiteDatabase
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.data.local.WorkerEntity
import com.onsite.app.data.local.ZoneStatus
import com.onsite.app.data.remote.OwnerRepository.Companion.DEMO_OWNER
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath

/** Local-only sample data so the owner dashboard can be explored without Firebase. */
object DemoData {
    suspend fun seed(db: OnSiteDatabase) {
        val now = System.currentTimeMillis()
        val towerCenter = GeoPoint(17.4435, 78.3772)
        // Irregular "hand-drawn" outer layers around the tower.
        fun blob(radii: List<Double>) = radii.mapIndexed { i, r -> GeofenceMath.destination(towerCenter, 360.0 * i / radii.size, r) }
        val tower = SiteEntity(
            id = "demo-tower", ownerId = DEMO_OWNER, name = "Hitech Tower A", type = SiteType.CIRCLE,
            centerLat = towerCenter.lat, centerLng = towerCenter.lng, radiusM = 180.0, bufferM = 25.0,
            polygon = emptyList(), shiftStartMin = 0, shiftEndMin = 0, updatedAt = now,
            layer2 = blob(listOf(420.0, 380.0, 450.0, 400.0, 360.0, 430.0, 390.0, 440.0)),
            layer3 = blob(listOf(900.0, 820.0, 950.0, 870.0, 800.0, 920.0, 860.0, 940.0, 880.0, 910.0)),
        )
        val yard = SiteEntity(
            id = "demo-yard", ownerId = DEMO_OWNER, name = "Gachibowli Yard", type = SiteType.POLYGON,
            centerLat = 0.0, centerLng = 0.0, radiusM = 0.0, bufferM = 20.0,
            polygon = listOf(
                GeoPoint(17.4401, 78.3489), GeoPoint(17.4404, 78.3512), GeoPoint(17.4386, 78.3516),
                GeoPoint(17.4380, 78.3497), GeoPoint(17.4389, 78.3486),
            ),
            shiftStartMin = 0, shiftEndMin = 0, updatedAt = now,
        )
        db.siteDao().upsertAll(listOf(tower, yard))

        fun at(site: GeoPoint, bearing: Double, m: Double) = GeofenceMath.destination(site, bearing, m)
        val yardC = GeofenceMath.centroid(yard.polygon)
        val p1 = at(towerCenter, 40.0, 60.0)
        val p2 = at(towerCenter, 120.0, 195.0)
        val p3 = at(towerCenter, 250.0, 520.0)
        val p4 = at(yardC, 0.0, 30.0)
        val p5 = at(yardC, 90.0, 40.0)
        val workers = listOf(
            WorkerEntity("demo-w1", DEMO_OWNER, "Ravi Kumar", "+91 90000 00001", tower.id, "EMP101-7KQ2MX", "d1", now,
                p1.lat, p1.lng, 30f, 76, false, ZoneStatus.INSIDE, 120.0, now - 3 * 60_000, true, 10, 1),
            WorkerEntity("demo-w2", DEMO_OWNER, "Suresh Reddy", "+91 90000 00002", tower.id, "EMP102-H4PZ9C", "d2", now,
                p2.lat, p2.lng, 45f, 54, false, ZoneStatus.NEAR_BOUNDARY, 15.0, now - 6 * 60_000, true, 10, 1),
            WorkerEntity("demo-w3", DEMO_OWNER, "Anil Babu", "+91 90000 00003", tower.id, "EMP103-WN3RTE", "d3", now,
                p3.lat, p3.lng, 60f, 41, false, ZoneStatus.OUTSIDE, 340.0, now - 9 * 60_000, true, 10, 1),
            WorkerEntity("demo-w4", DEMO_OWNER, "Lakshmi Devi", "+91 90000 00004", yard.id, "EMP104-QX8YBA", "d4", now,
                p4.lat, p4.lng, 25f, 12, false, ZoneStatus.INSIDE, 60.0, now - 4 * 60_000, true, 20, 1),
            WorkerEntity("demo-w5", DEMO_OWNER, "Mohammed Irfan", "+91 90000 00005", yard.id, "EMP105-KD5MUV", "d5", now,
                p5.lat, p5.lng, 30f, 88, true, ZoneStatus.INSIDE, 45.0, now - 52 * 60_000, true, 10, 1),
            WorkerEntity("demo-w6", DEMO_OWNER, "Priya Sharma", "", yard.id, "EMP106-ZR2GHN", null, null),
        )
        db.workerDao().upsertAll(workers)

        fun alert(id: String, w: WorkerEntity, type: AlertType, minsAgo: Long, detail: String? = null, read: Boolean = false) =
            AlertEventEntity(
                id = id, ownerId = DEMO_OWNER, workerId = w.id, workerName = w.name, siteId = w.siteId,
                type = type, severity = type.severity,
                message = listOfNotNull("${w.name}: ${type.label}", detail).joinToString(" — "),
                createdAt = now - minsAgo * 60_000, lat = w.lastLat, lng = w.lastLng, synced = true, read = read,
            )
        db.alertDao().upsertAll(listOf(
            alert("demo-a1", workers[2], AlertType.LAYER_3, 9, "340 m from site"),
            alert("demo-a8", workers[2], AlertType.LAYER_2, 14, "160 m from site", read = true),
            alert("demo-a2", workers[3], AlertType.BATTERY_CRITICAL, 25, "12%"),
            alert("demo-a3", workers[4], AlertType.DEVICE_OFFLINE, 20, "No update for 30 min"),
            alert("demo-a4", workers[0], AlertType.GPS_DISABLED, 60 * 3, read = true),
            alert("demo-a5", workers[0], AlertType.GPS_ENABLED, 60 * 3 - 4, read = true),
            alert("demo-a6", workers[1], AlertType.DEVICE_REBOOTED, 60 * 26, "Was off since 07:42", read = true),
            alert("demo-a7", workers[2], AlertType.ZONE_ENTER, 60 * 27, read = true),
        ))
    }
}
