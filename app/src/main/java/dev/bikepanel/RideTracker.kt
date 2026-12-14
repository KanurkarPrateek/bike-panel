package dev.bikepanel

import android.content.Context
import android.location.Location

/**
 * Turns GPS fixes into ride numbers: speed, trip, odometer, max, average, moving time.
 * Trip and odometer survive app restarts.
 */
class RideTracker(context: Context) {

    private val prefs = context.getSharedPreferences("ride", Context.MODE_PRIVATE)

    var speedKmh = 0f; private set
    var tripKm = prefs.getFloat("trip", 0f); private set
    var odoKm = prefs.getFloat("odo", 0f); private set
    var maxKmh = prefs.getFloat("max", 0f); private set
    var movingMs = prefs.getLong("moving", 0L); private set
    var altitudeM: Double? = null; private set
    var bearing: Float? = null; private set
    var accuracyM = 999f; private set
    var lastFixAt = 0L; private set

    private var last: Location? = null
    private var lastSave = 0L

    val avgKmh: Float
        get() = if (movingMs < 10_000) 0f else tripKm / (movingMs / 3_600_000f)

    fun onLocation(loc: Location) {
        val now = System.currentTimeMillis()
        lastFixAt = now
        accuracyM = if (loc.hasAccuracy()) loc.accuracy else 999f
        if (loc.hasAltitude()) altitudeM = loc.altitude

        val prev = last
        val dtMs = if (prev != null) loc.time - prev.time else 0L
        val dist = prev?.distanceTo(loc) ?: 0f

        speedKmh = when {
            loc.hasSpeed() -> loc.speed * 3.6f
            prev != null && dtMs in 1..5000 -> dist / (dtMs / 1000f) * 3.6f
            else -> 0f
        }
        if (speedKmh < 2f) speedKmh = 0f   // GPS wanders a little when standing still

        if (loc.hasBearing() && speedKmh > 5f) bearing = loc.bearing

        // Only count distance from good fixes while actually moving.
        if (prev != null && accuracyM <= 30f && speedKmh >= 3f && dtMs in 1..10_000) {
            tripKm += dist / 1000f
            odoKm += dist / 1000f
            movingMs += dtMs
            if (speedKmh > maxKmh && accuracyM <= 15f) maxKmh = speedKmh
        }
        if (accuracyM <= 30f || prev == null) last = loc

        if (now - lastSave > 10_000) save()
    }

    fun resetTrip() {
        tripKm = 0f; maxKmh = 0f; movingMs = 0L
        save()
    }

    fun save() {
        lastSave = System.currentTimeMillis()
        prefs.edit()
            .putFloat("trip", tripKm).putFloat("odo", odoKm)
            .putFloat("max", maxKmh).putLong("moving", movingMs)
            .apply()
    }
}
