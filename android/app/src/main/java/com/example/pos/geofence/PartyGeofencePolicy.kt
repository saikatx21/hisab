package com.example.pos.geofence

import com.example.pos.data.CachedPartyEntity
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class NearbyPartyCandidate(
    val party: CachedPartyEntity,
    val distanceMeters: Int,
)

/** Distance and confidence rules shared by offline suggestions and geofence registration. */
object PartyGeofencePolicy {
    const val DEFAULT_RADIUS_METERS = 75
    const val MIN_RADIUS_METERS = 30
    const val MAX_RADIUS_METERS = 500
    const val MAX_REGISTERED_GEOFENCES = 100

    fun rankNearby(
        parties: List<CachedPartyEntity>,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
    ): List<NearbyPartyCandidate> {
        if (!latitude.isFinite() || latitude !in -90.0..90.0 ||
            !longitude.isFinite() || longitude !in -180.0..180.0 ||
            !accuracyMeters.isFinite() || accuracyMeters < 0f
        ) return emptyList()

        return parties.mapNotNull { party ->
            val latitudeE7 = party.latitudeE7 ?: return@mapNotNull null
            val longitudeE7 = party.longitudeE7 ?: return@mapNotNull null
            val radius = party.radiusM ?: return@mapNotNull null
            if (party.partyType != "customer" || radius !in MIN_RADIUS_METERS..MAX_RADIUS_METERS) {
                return@mapNotNull null
            }
            // Require the reported uncertainty circle to fit inside the saved fence.
            // This avoids claiming a precise match when GPS accuracy is too coarse.
            if (accuracyMeters > radius.toFloat()) return@mapNotNull null
            val distance = distanceMeters(
                latitude,
                longitude,
                latitudeE7 / 10_000_000.0,
                longitudeE7 / 10_000_000.0,
            )
            if (distance + accuracyMeters > radius) return@mapNotNull null
            NearbyPartyCandidate(party, distance.toInt())
        }.sortedWith(compareBy<NearbyPartyCandidate> { it.distanceMeters }.thenBy { it.party.name.lowercase() })
    }

    fun distanceMeters(latitude1: Double, longitude1: Double, latitude2: Double, longitude2: Double): Double {
        val earthRadiusMeters = 6_371_000.0
        val latDelta = Math.toRadians(latitude2 - latitude1)
        val lonDelta = Math.toRadians(longitude2 - longitude1)
        val a = sin(latDelta / 2) * sin(latDelta / 2) +
            cos(Math.toRadians(latitude1)) * cos(Math.toRadians(latitude2)) *
            sin(lonDelta / 2) * sin(lonDelta / 2)
        val bounded = a.coerceIn(0.0, 1.0)
        return earthRadiusMeters * 2 * atan2(sqrt(bounded), sqrt(1 - bounded))
    }
}
