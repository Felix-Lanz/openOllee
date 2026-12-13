package dev.openollee.app.integrations

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import dev.openollee.app.data.UserPreferences

data class ResolvedCoordinates(
    val latitude: Double,
    val longitude: Double,
    val source: String,
)

/**
 * Resolves coordinates using Android's platform [LocationManager] directly — zero Google Play Services,
 * works identically on stock Android, GrapheneOS, and LineageOS. Falls back cleanly to manual coordinates.
 */
object NativeLocationHelper {

    @SuppressLint("MissingPermission")
    fun resolve(context: Context, prefs: UserPreferences): ResolvedCoordinates {
        if (!prefs.useNativeGps) {
            return ResolvedCoordinates(prefs.manualLatitude, prefs.manualLongitude, "Manual")
        }

        val hasFine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            return ResolvedCoordinates(prefs.manualLatitude, prefs.manualLongitude, "Manual (no location permission)")
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return ResolvedCoordinates(prefs.manualLatitude, prefs.manualLongitude, "Manual")

        val providers = buildList {
            if (hasFine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
        }

        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }

        return if (best != null) {
            ResolvedCoordinates(best.latitude, best.longitude, "Native GPS (${best.provider})")
        } else {
            ResolvedCoordinates(prefs.manualLatitude, prefs.manualLongitude, "Manual fallback")
        }
    }
}
