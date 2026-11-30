package com.onsite.app.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.onsite.app.core.L
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class Fix(
    val lat: Double,
    val lng: Double,
    val accuracyM: Float,
    val provider: String,
    val timeMillis: Long,
    /** True when a "mock location" app is feeding the phone fake positions. */
    val mock: Boolean = false,
)

/**
 * One-shot location fixes. Uses FusedLocationProviderClient (balanced power)
 * when Google Play Services is present; otherwise — or if Fused returns
 * nothing — races the platform GPS and NETWORK providers.
 */
class LocationProvider(private val context: Context) {

    private val lm = context.getSystemService(LocationManager::class.java)

    val hasPlayServices: Boolean by lazy {
        runCatching {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        }.getOrDefault(false)
    }

    private val fused by lazy { LocationServices.getFusedLocationProviderClient(context) }

    fun hasForegroundPermission(): Boolean =
        granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBackgroundPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    fun isLocationEnabled(): Boolean = lm != null && LocationManagerCompat.isLocationEnabled(lm)

    private fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun currentFix(timeoutMs: Long = 45_000): Fix? {
        if (!hasForegroundPermission()) return null
        if (hasPlayServices) {
            val loc = runCatching {
                val cts = CancellationTokenSource()
                val req = CurrentLocationRequest.Builder()
                    .setPriority(Priority.PRIORITY_BALANCED_POWER_ACCURACY)
                    .setMaxUpdateAgeMillis(2 * 60_000L)
                    .setDurationMillis(timeoutMs)
                    .build()
                withTimeoutOrNull(timeoutMs + 5_000) {
                    try { fused.getCurrentLocation(req, cts.token).await() } finally { cts.cancel() }
                }
            }.onFailure { L.w("Fused location failed, falling back", it) }.getOrNull()
            if (loc != null) return loc.toFix("fused")
        }
        return nativeFix(timeoutMs)
    }

    /** Races GPS and NETWORK; first non-null fix wins. Falls back to a recent last-known fix. */
    @SuppressLint("MissingPermission")
    private suspend fun nativeFix(timeoutMs: Long): Fix? {
        val manager = lm ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isNotEmpty()) {
            val winner = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val result = CompletableDeferred<Location?>()
                    var remaining = providers.size
                    val jobs = providers.map { p ->
                        launch {
                            val l = singleFix(manager, p)
                            if (l != null) result.complete(l)
                            else if (--remaining == 0) result.complete(null)
                        }
                    }
                    result.await().also { jobs.forEach { it.cancel() } }
                }
            }
            if (winner != null) return winner.toFix(winner.provider ?: "native")
        }
        // Last resort: a last-known fix no older than 15 minutes.
        val cutoff = System.currentTimeMillis() - 15 * 60_000L
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { it.time >= cutoff }
            .minByOrNull { it.accuracy }
            ?.toFix("last-known")
    }

    @SuppressLint("MissingPermission")
    private suspend fun singleFix(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            try {
                LocationManagerCompat.getCurrentLocation(
                    manager, provider, signal, ContextCompat.getMainExecutor(context),
                ) { loc -> if (cont.isActive) cont.resume(loc) }
            } catch (e: Exception) {
                L.w("native $provider failed", e)
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun Location.toFix(source: String) = Fix(
        latitude, longitude, accuracy, source, time,
        mock = if (Build.VERSION.SDK_INT >= 31) isMock else @Suppress("DEPRECATION") isFromMockProvider,
    )
}
