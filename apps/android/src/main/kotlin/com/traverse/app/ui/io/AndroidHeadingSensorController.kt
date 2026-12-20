package com.traverse.app.ui.io

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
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
    fun areRotationVectorValuesFinite(values: FloatArray): Boolean {
        if (values.size < 3) return false
        if (!values[0].isFinite() || !values[1].isFinite() || !values[2].isFinite()) return false
        if (values.size >= 4 && !values[3].isFinite()) return false
        return true
    }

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

internal interface HeadingSensorBackend {
    fun isAvailable(): Boolean
    fun register(onRotationVector: (FloatArray) -> Unit, onAccuracyChanged: (Int) -> Unit): Boolean
    fun unregister()
}

private class SystemHeadingSensorBackend(
    context: Context,
) : HeadingSensorBackend {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private var activeListener: SensorEventListener? = null

    override fun isAvailable(): Boolean = resolveHeadingSensor() != null

    override fun register(
        onRotationVector: (FloatArray) -> Unit,
        onAccuracyChanged: (Int) -> Unit,
    ): Boolean {
        val manager = sensorManager ?: return false
        val sensor = resolveHeadingSensor() ?: return false
        unregister()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                onRotationVector(event.values)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                onAccuracyChanged(accuracy)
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

    override fun unregister() {
        val listener = activeListener ?: return
        activeListener = null
        runCatching { sensorManager?.unregisterListener(listener) }
    }

    private fun resolveHeadingSensor(): Sensor? {
        val manager = sensorManager ?: return null
        return manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
    }
}

private fun resolveDisplayRotationProvider(context: Context): () -> Int {
    val appContext = context.applicationContext
    return {
        @Suppress("DEPRECATION")
        runCatching {
            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
        }.getOrDefault(Surface.ROTATION_0)
    }
}

class AndroidHeadingSensorController internal constructor(
    private val backend: HeadingSensorBackend,
    private val displayRotationProvider: () -> Int,
    private val rotationVectorToAzimuthDeg: (FloatArray, Int) -> Double,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    constructor(context: Context) : this(
        backend = SystemHeadingSensorBackend(context),
        displayRotationProvider = resolveDisplayRotationProvider(context),
        rotationVectorToAzimuthDeg = { values, displayRotation ->
            val rotationMatrix = FloatArray(9)
            SensorManager.getRotationMatrixFromVector(rotationMatrix, values)
            AndroidHeadingMath.rotationMatrixToAzimuthDeg(
                rotationMatrix = rotationMatrix,
                displayRotation = displayRotation,
            )
        },
    )

    private val _heading = MutableStateFlow<CompassHeadingSample?>(null)
    val heading: StateFlow<CompassHeadingSample?> = _heading.asStateFlow()

    private var listening: Boolean = false
    private var currentAccuracyDeg: Double = 22.0

    val isListening: Boolean
        get() = listening

    fun isAvailable(): Boolean = backend.isAvailable()

    fun handleLifecycleEvent(
        event: Lifecycle.Event,
        enabled: Boolean,
        onHeading: ((CompassHeadingSample) -> Unit)? = null,
    ) {
        when (event) {
            Lifecycle.Event.ON_RESUME -> if (enabled) start(onHeading) else stop()
            Lifecycle.Event.ON_PAUSE,
            Lifecycle.Event.ON_STOP,
            Lifecycle.Event.ON_DESTROY,
            -> stop()
            else -> Unit
        }
    }

    fun createLifecycleObserver(
        enabled: Boolean,
        onHeading: ((CompassHeadingSample) -> Unit)? = null,
    ): LifecycleEventObserver = LifecycleEventObserver { _, event ->
        handleLifecycleEvent(event = event, enabled = enabled, onHeading = onHeading)
    }

    fun start(onHeading: ((CompassHeadingSample) -> Unit)? = null): Boolean {
        stop()
        val registered = backend.register(
            onRotationVector = { values ->
                if (!AndroidHeadingMath.areRotationVectorValuesFinite(values)) return@register
                val azimuthDeg = rotationVectorToAzimuthDeg(values, displayRotationProvider())
                if (!azimuthDeg.isFinite()) return@register
                val sample = CompassHeadingSample(
                    headingDeg = MapCameraTrackingEngine.normalizeDegrees(azimuthDeg),
                    accuracyDeg = currentAccuracyDeg,
                    timestampMs = nowMs(),
                )
                _heading.value = sample
                onHeading?.invoke(sample)
            },
            onAccuracyChanged = { accuracy ->
                currentAccuracyDeg = AndroidHeadingMath.accuracyStatusToDegrees(accuracy)
            },
        )
        listening = registered
        return registered
    }

    fun stop() {
        if (!listening) return
        listening = false
        backend.unregister()
    }
}
