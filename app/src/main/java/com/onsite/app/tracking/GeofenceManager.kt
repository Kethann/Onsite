package com.onsite.app.tracking

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.onsite.app.core.AppGraph
import com.onsite.app.core.L
import com.onsite.app.core.Role
import com.onsite.app.data.local.SiteEntity
import com.onsite.app.data.local.SiteType
import com.onsite.app.geo.GeoPoint
import com.onsite.app.geo.GeofenceMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Wakes the phone the moment the worker approaches or crosses the site border, using Android's own geofencing.
 *
 * The phone's location chip watches a few circles around the site, using almost no battery and working while the
 * phone is idle or the app is closed. When a circle is crossed the system calls [GeofenceReceiver], which takes a
 * precise fix at once, raises the alert and sends it to the owner. Three rings are watched:
 *  - approach: a little inside the border (the worker is heading for it),
 *  - edge: the border itself,
 *  - outer: a little outside it.
 * Circle sites use their exact circle. For a drawn shape the rings are built around its centre: the approach ring
 * fits inside it and the edge ring surrounds it, so an exit from either one is a real signal.
 * The finer, polygon-exact check still runs on every fix the soft watch takes.
 */
object GeofenceManager {
    private const val REQ = 4401
    private const val MIN_RADIUS_M = 100f

    data class Ring(val id: String, val centre: GeoPoint, val radiusM: Double)

    /** (Re)registers the rings for the worker's current site; removes them if there is nothing to watch. */
    @SuppressLint("MissingPermission")
    fun sync(context: Context) {
        val app = context.applicationContext
        val prefs = AppGraph.prefs
        if (prefs.role != Role.WORKER || !prefs.isPaired || prefs.unpairedRemotely) { clear(app); return }
        val loc = LocationProvider(app)
        if (!loc.hasPlayServices || !loc.hasForegroundPermission() || !loc.hasBackgroundPermission()) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val site = prefs.siteId?.let { AppGraph.db.siteDao().get(it) }
            if (site == null) { clear(app); return@launch }
            val rings = ringsFor(site)
            if (rings.isEmpty()) { clear(app); return@launch }
            val fences = rings.map {
                Geofence.Builder()
                    .setRequestId(it.id)
                    .setCircularRegion(it.centre.lat, it.centre.lng, it.radiusM.toFloat().coerceAtLeast(MIN_RADIUS_M))
                    .setExpirationDuration(Geofence.NEVER_EXPIRE)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .setNotificationResponsiveness(30_000)
                    .build()
            }
            val request = GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build()
            val client = LocationServices.getGeofencingClient(app)
            runCatching {
                client.removeGeofences(pending(app)).addOnCompleteListener {
                    runCatching {
                        client.addGeofences(request, pending(app))
                            .addOnSuccessListener { L.i("Geofences registered: ${rings.size}") }
                            .addOnFailureListener { L.w("Geofences failed", it) }
                    }
                }
            }.onFailure { L.w("Geofence sync failed", it) }
        }
    }

    fun clear(context: Context) {
        runCatching { LocationServices.getGeofencingClient(context.applicationContext).removeGeofences(pending(context.applicationContext)) }
    }

    /** The three rings for a site (pure maths, no Android calls, so it can be unit tested). */
    fun ringsFor(site: SiteEntity, nearM: Double = TrackingService.NEAR_BORDER_M): List<Ring> {
        val (centre, inner, outer) = when (site.type) {
            SiteType.CIRCLE -> Triple(GeoPoint(site.centerLat, site.centerLng), site.radiusM, site.radiusM)
            SiteType.POLYGON -> {
                val v = site.polygon
                if (v.size < 3) return emptyList()
                val c = GeofenceMath.centroid(v)
                val circumscribed = v.maxOf { GeofenceMath.haversineMeters(c, it) }
                val inscribed = GeofenceMath.distanceToPolygonEdgeMeters(c, v)
                Triple(c, inscribed, circumscribed)
            }
        }
        val approach = (inner - nearM).takeIf { it >= MIN_RADIUS_M } ?: (inner * 0.6).coerceAtLeast(MIN_RADIUS_M.toDouble())
        return listOf(
            Ring("approach", centre, approach),
            Ring("edge", centre, outer),
            Ring("outer", centre, outer + nearM),
        )
    }

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQ, Intent(context, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
    )
}

/** Called by the system when the worker crosses one of the rings. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) { L.w("Geofence error ${event.errorCode}"); return }
        val prefs = AppGraph.prefs
        if (prefs.role != Role.WORKER || !prefs.isPaired || prefs.unpairedRemotely || !prefs.setupComplete) return
        L.i("Geofence crossed: ${event.triggeringGeofences?.joinToString { it.requestId }}")
        // Any ring means "at the border": go live and take a precise fix now. Receiving a geofence event is one of the
        // cases where Android lets an app start its foreground service from the background.
        if (!TrackingService.start(context, TrackingService.ACTION_BORDER)) {
            HeartbeatScheduler.schedule(context, 5_000L)
        }
    }
}
