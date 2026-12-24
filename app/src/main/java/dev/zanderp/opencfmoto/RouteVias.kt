// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 Alexandru <https://alexandru.rocks> and the OpenCfMoto contributors.
// Part of OpenCfMoto. Free software under the GNU AGPL v3 or later; see LICENSE and NOTICE.
package dev.zanderp.opencfmoto

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Points beside the direct line, to pull a second and third route out of routers that only return one. */
object RouteVias {
    data class LatLon(val lat: Double, val lon: Double)

    /**
     * Milder corridor offsets to force Google-style alternative A→B options when the router
     * only returns one geometry.
     */
    fun altViaSets(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): List<List<LatLon>> {
        val distKm = haversineKm(fromLat, fromLon, toLat, toLon).coerceAtLeast(1.0)
        val offsetKm = (distKm * 0.10).coerceIn(1.5, 12.0)
        val midL = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.40, sideKm = offsetKm)
        val midR = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.60, sideKm = -offsetKm)
        val farL = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.50, sideKm = offsetKm * 1.6)
        return listOf(listOf(midL), listOf(midR), listOf(farL))
    }

    /**
     * Tiny left/right offsets for short hops so we can still offer an alternative without
     * yanking the rider into a dead-end spur.
     */
    fun shortViaSets(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): List<List<LatLon>> {
        val distKm = haversineKm(fromLat, fromLon, toLat, toLon).coerceAtLeast(0.4)
        val offsetKm = (distKm * 0.14).coerceIn(0.35, 2.8)
        val midL = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.45, sideKm = offsetKm)
        val midR = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.55, sideKm = -offsetKm)
        val midL2 = offsetPoint(fromLat, fromLon, toLat, toLon, fraction = 0.35, sideKm = offsetKm * 1.35)
        return listOf(listOf(midL), listOf(midR), listOf(midL2))
    }

    private fun offsetPoint(
        fromLat: Double,
        fromLon: Double,
        toLat: Double,
        toLon: Double,
        fraction: Double,
        sideKm: Double,
    ): LatLon {
        val lat = fromLat + (toLat - fromLat) * fraction
        val lon = fromLon + (toLon - fromLon) * fraction
        val brg = bearingDeg(fromLat, fromLon, toLat, toLon)
        return destinationPoint(lat, lon, kotlin.math.abs(sideKm), brg + if (sideKm >= 0) 90.0 else -90.0)
    }

    private fun destinationPoint(lat: Double, lon: Double, distanceKm: Double, bearingDeg: Double): LatLon {
        val r = 6371.0
        val d = distanceKm / r
        val br = Math.toRadians(bearingDeg)
        val lat1 = Math.toRadians(lat)
        val lon1 = Math.toRadians(lon)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(br))
        val lon2 = lon1 + atan2(sin(br) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return LatLon(Math.toDegrees(lat2), Math.toDegrees(lon2))
    }

    private fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val φ1 = Math.toRadians(lat1)
        val φ2 = Math.toRadians(lat2)
        val Δλ = Math.toRadians(lon2 - lon1)
        val y = sin(Δλ) * cos(φ2)
        val x = cos(φ1) * sin(φ2) - sin(φ1) * cos(φ2) * cos(Δλ)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
        return 2 * r * asinSafe(sqrt(a))
    }

    private fun asinSafe(x: Double) = kotlin.math.asin(x.coerceIn(-1.0, 1.0))
}
