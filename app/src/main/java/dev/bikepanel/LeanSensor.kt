package dev.bikepanel

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Estimates the bike's lean angle from the phone's gyroscope and accelerometer.
 *
 * An accelerometer alone reads almost no lean in a steady corner (the corner pushes you
 * outward exactly as much as gravity pulls you in), so the gyroscope does the real work and
 * the accelerometer only slowly pulls the value back to stop gyro drift.
 *
 * "Upright" is whatever the phone reads when [calibrate] is called with the bike straight.
 */
class LeanSensor(
    context: Context,
    private val displayRotation: () -> Int,
    private val onLean: (Float) -> Unit
) : SensorEventListener {

    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val prefs = context.getSharedPreferences("lean", Context.MODE_PRIVATE)

    val hasGyro get() = gyro != null

    // Unit vectors in the phone's own axes: "up" for the bike when upright, its "right", and "forward".
    private var up = floatArrayOf(0f, 0f, 1f)
    private var right = floatArrayOf(1f, 0f, 0f)
    private var fwd = floatArrayOf(0f, 1f, 0f)
    private var calibrated = false

    private val acc = FloatArray(3)
    private var accReady = false
    private var lean = 0f
    private var lastGyroNs = 0L

    // Collect samples for a short while before calibrating.
    private var calSum = FloatArray(3)
    private var calCount = 0
    private var calibrating = false

    init {
        if (prefs.contains("ux")) {
            setUp(floatArrayOf(prefs.getFloat("ux", 0f), prefs.getFloat("uy", 0f), prefs.getFloat("uz", 1f)))
            calibrated = true
        }
    }

    fun start() {
        accel?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        if (!calibrated) calibrate()
    }

    fun stop() = sm.unregisterListener(this)

    /** Call with the bike upright (e.g. on the centre stand or held straight). */
    fun calibrate() {
        calSum = FloatArray(3); calCount = 0; calibrating = true
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> onAccel(e.values)
            Sensor.TYPE_GYROSCOPE -> onGyro(e.values, e.timestamp)
        }
    }

    private fun onAccel(v: FloatArray) {
        // Low-pass to smooth out engine vibration.
        if (!accReady) { v.copyInto(acc); accReady = true }
        for (i in 0..2) acc[i] += (v[i] - acc[i]) * 0.1f

        if (calibrating) {
            for (i in 0..2) calSum[i] += v[i]
            if (++calCount >= 60) {
                calibrating = false
                setUp(calSum.copyOf())
                prefs.edit().putFloat("ux", up[0]).putFloat("uy", up[1]).putFloat("uz", up[2]).apply()
                calibrated = true
                lean = 0f
            }
            return
        }
        if (gyro == null) {
            lean = accelLean()
            onLean(lean)
        }
    }

    private fun onGyro(w: FloatArray, ts: Long) {
        if (lastGyroNs == 0L || !accReady) { lastGyroNs = ts; return }
        val dt = (ts - lastGyroNs) / 1e9f
        lastGyroNs = ts
        if (dt <= 0f || dt > 0.5f || calibrating) return

        val rate = Math.toDegrees(dot(w, fwd).toDouble()).toFloat()
        val tau = 6f    // seconds; how slowly the accelerometer corrects drift
        val a = tau / (tau + dt)
        lean = a * (lean + rate * dt) + (1 - a) * accelLean()
        onLean(lean)
    }

    /** Lean as the accelerometer sees it: correct at rest, too small in a corner. */
    private fun accelLean(): Float {
        val n = norm(acc)
        if (n < 1f) return lean
        val au = dot(acc, up) / n
        val ar = dot(acc, right) / n
        return Math.toDegrees(atan2(-ar, au).toDouble()).toFloat()
    }

    private fun setUp(raw: FloatArray) {
        up = normalize(raw)
        // The screen's left-right direction, in the phone's own axes, for the current rotation.
        val screenRight = when (displayRotation()) {
            Surface.ROTATION_90 -> floatArrayOf(0f, -1f, 0f)
            Surface.ROTATION_270 -> floatArrayOf(0f, 1f, 0f)
            Surface.ROTATION_180 -> floatArrayOf(-1f, 0f, 0f)
            else -> floatArrayOf(1f, 0f, 0f)
        }
        val d = dot(screenRight, up)
        right = normalize(floatArrayOf(screenRight[0] - d * up[0], screenRight[1] - d * up[1], screenRight[2] - d * up[2]))
        fwd = cross(up, right)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun dot(a: FloatArray, b: FloatArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    private fun norm(a: FloatArray) = sqrt(dot(a, a))
    private fun normalize(a: FloatArray): FloatArray { val n = norm(a); return floatArrayOf(a[0] / n, a[1] / n, a[2] / n) }
    private fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )
}
