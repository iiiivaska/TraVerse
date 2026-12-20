package com.traverse.app.ui.io

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import com.traverse.domain.navigation.MapCameraTrackingEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CompassHeadingSample(
    val headingDeg: Double,
    val accuracyDeg: Double,
    val timestampMs: Long,
) {
    // INVARIANT: ADR-006 §5.2 — redact orientation telemetry in logs/exceptions.
    override fun toString(): String = "CompassHeadingSample(<redacted>)"
}

object AndroidHeadingMath {
    fun accuracyStatusToDegrees(sensorAccuracy: Int): Double = when (sensorAccuracy) {
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> 10.0
        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> 22.0
        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> 45.0
        else -> 90.0
    }

    fun rotationMatrixToAzimuthDeg(
        rotationMatrix: FloatArray,
        displayRotation: Int = Surface.ROTATION_0,
    ): Double {
        if (rotationMatrix.size < 9) return 0.0
        val remapped = FloatArray(9)
        val ok = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                rotationMatrix,
                SensorManager.AXIS_Y,
                SensorManager.AXIS_MINUS_X,
                remapped,
            )
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(
                rotationMatrix,
                SensorManager.AXIS_MINUS_X,
                SensorManager.AXIS_MINUS_Y,
                remapped,
            )
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                rotationMatrix,
                SensorManager.AXIS_MINUS_Y,
                SensorManager.AXIS_X,
                remapped,
            )
            else -> {
                rotationMatrix.copyInto(remapped, destinationOffset = 0, startIndex = 0, endIndex = 9)
                true
            }
        }
        val orientation = FloatArray(3)
        SensorManager.getOrientation(if (ok) remapped else rotationMatrix, orientation)
        val azimuthDeg = Math.toDegrees(orientation[0].toDouble())
        return MapCameraTrackingEngine.normalizeDegrees(azimuthDeg)
    }

    fun azimuthFromOrientationRadians(azimuthRadians: Float): Double {
        if (!azimuthRadians.isFinite()) return 0.0
        return MapCameraTrackingEngine.normalizeDegrees(Math.toDegrees(azimuthRadians.toDouble()))
    }
}

class AndroidHeadingSensorController(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val _heading = MutableStateFlow<CompassHeadingSample?>(null)
    val heading: StateFlow<CompassHeadingSample?> = _heading.asStateFlow()

    private var activeListener: SensorEventListener? = null
    private var currentAccuracyDeg: Double = 22.0

    fun isAvailable(): Boolean = resolveHeadingSensor() != null

    fun start(onHeading: ((CompassHeadingSample) -> Unit)? = null): Boolean {
        val manager = sensorManager ?: return false
        val sensor = resolveHeadingSensor() ?: return false
        stop()

        val rotationMatrix = FloatArray(9)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.size < 3) return
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                val azimuthDeg = AndroidHeadingMath.rotationMatrixToAzimuthDeg(
                    rotationMatrix = rotationMatrix,
                    displayRotation = resolveDisplayRotation(),
                )
                val sample = CompassHeadingSample(
                    headingDeg = azimuthDeg,
                    accuracyDeg = currentAccuracyDeg,
                    timestampMs = System.currentTimeMillis(),
                )
                _heading.value = sample
                onHeading?.invoke(sample)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                currentAccuracyDeg = AndroidHeadingMath.accuracyStatusToDegrees(accuracy)
            }
        }
        val registered = runCatching {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }.getOrDefault(false)
        if (registered) {
            activeListener = listener
        }
        return registered
    }

    fun stop() {
        val listener = activeListener ?: return
        activeListener = null
        runCatching { sensorManager?.unregisterListener(listener) }
    }

    private fun resolveHeadingSensor(): Sensor? {
        val manager = sensorManager ?: return null
        return manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    }

    @Suppress("DEPRECATION")
    private fun resolveDisplayRotation(): Int = runCatching {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
    }.getOrDefault(Surface.ROTATION_0)
}
