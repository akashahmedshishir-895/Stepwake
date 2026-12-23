package com.stepwake.alarm

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlin.math.sqrt

/**
 * Counts walking steps. Preference order:
 *  1. hardware step detector (one event per step, lowest latency)
 *  2. hardware step counter (cumulative; we turn it into deltas)
 *  3. accelerometer peak detection (works without the ACTIVITY_RECOGNITION permission
 *     and on phones that have no step sensor)
 */
class StepCounter(
    private val context: Context,
    private val onSteps: (Int) -> Unit
) : SensorEventListener {

    enum class Mode { DETECTOR, COUNTER, MOTION, NONE }

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private var lastCounterValue = -1f

    // accelerometer fallback state
    private var gravity = SensorManager.GRAVITY_EARTH
    private var armed = true
    private var lastStepNs = 0L

    fun start(): Mode {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED

        if (allowed) {
            sensorManager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let {
                if (sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)) {
                    return Mode.DETECTOR
                }
            }
            sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
                if (sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)) {
                    return Mode.COUNTER
                }
            }
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            if (sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)) {
                return Mode.MOTION
            }
        }
        return Mode.NONE
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_STEP_DETECTOR -> onSteps(1)
            Sensor.TYPE_STEP_COUNTER -> {
                val v = event.values[0]
                if (lastCounterValue >= 0f && v > lastCounterValue) {
                    onSteps((v - lastCounterValue).toInt())
                }
                lastCounterValue = v
            }
            Sensor.TYPE_ACCELEROMETER -> motion(event)
        }
    }

    private fun motion(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z)
        gravity = 0.92f * gravity + 0.08f * magnitude
        val dynamic = magnitude - gravity

        if (armed && dynamic > STEP_THRESHOLD && event.timestamp - lastStepNs > MIN_STEP_GAP_NS) {
            armed = false
            lastStepNs = event.timestamp
            onSteps(1)
        } else if (!armed && dynamic < STEP_THRESHOLD * 0.3f) {
            armed = true
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private companion object {
        const val STEP_THRESHOLD = 1.7f          // m/s^2 above the gravity baseline
        const val MIN_STEP_GAP_NS = 330_000_000L // max ~3 steps per second
    }
}
