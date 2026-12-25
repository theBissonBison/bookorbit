package app.perigee.audio

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

/** Notices a firm shake while the sleep timer runs. */
object Shake : SensorEventListener {
    private var manager: SensorManager? = null
    private var action: (() -> Unit)? = null
    private var hits = 0
    private var first = 0L
    private var last = 0L

    fun start(context: Context, onShake: () -> Unit) {
        stop()
        action = onShake
        manager = context.getSystemService(SensorManager::class.java)?.also { m -> m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } }
    }
    fun stop() { manager?.unregisterListener(this); manager = null; action = null }

    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()
        if (g < 2.1f || now - last < 2500) return
        if (now - first > 900) { first = now; hits = 0 }
        if (++hits >= 3) { hits = 0; last = now; action?.invoke() }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
