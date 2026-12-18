package com.flxholle.forensiceye.data.sources

import android.Manifest
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import com.flxholle.forensiceye.data.KeyValueDataSource
import com.flxholle.forensiceye.data.PermissionWrapper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Enumerates the device's sensors and tries to read a sample from a few of them.
 *
 * Motion and environment sensors (accelerometer, gyroscope, magnetometer, ...)
 * need no permission on stock Android: any app may read them. GrapheneOS adds a
 * per-app "Sensors" permission that gates exactly these. Sampling a sensor here
 * therefore shows whether the OS actually delivers sensor data to the app — on
 * stock Android a sample always arrives, on GrapheneOS it depends on the Sensors
 * toggle, so a blocked sensor shows up as "no data" while still being listed.
 *
 * BODY_SENSORS (declared) additionally gates heart-rate / body sensors on both
 * operating systems. ACTIVITY_RECOGNITION (API 29+) gates the step counter and
 * detected-activity sensors; without it TYPE_STEP_COUNTER delivers no sample on
 * either OS, so it is requested here. On GrapheneOS the step counter is covered
 * by the per-app Sensors toggle as well.
 */
class SensorsDataSource(context: Context) : KeyValueDataSource(context) {

    override fun getFilename(): String = "sensors.json"

    override fun getContentMap(): Map<String, Any> {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            ?: return mapOf("error" to "no SensorManager")

        val all = sm.getSensorList(Sensor.TYPE_ALL)
        val list = all.map { s ->
            mapOf(
                "name" to s.name,
                "type" to s.type,
                "stringType" to s.stringType,
                "vendor" to s.vendor,
                "version" to s.version,
                "maxRange" to s.maximumRange,
                "resolution" to s.resolution,
                "power" to s.power,
                "minDelay" to s.minDelay,
                "wakeUp" to s.isWakeUpSensor,
            )
        }

        return mapOf(
            "sensor_count" to all.size,
            "sensor_list" to list,
            "readings" to sampleSensors(sm),
        )
    }

    /**
     * Registers short-lived listeners on a handful of common sensors and records
     * the first sample from each (or "no data" if none arrives in the window).
     */
    private fun sampleSensors(sm: SensorManager): Map<String, Any> {
        val targetTypes = listOf(
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_PRESSURE,
            Sensor.TYPE_LIGHT,
            Sensor.TYPE_STEP_COUNTER,
        )
        val available = targetTypes.mapNotNull { sm.getDefaultSensor(it) }
        val out = linkedMapOf<String, Any>()
        if (available.isEmpty()) return out

        val latch = CountDownLatch(available.size)
        val seen = HashSet<Int>()
        val thread = HandlerThread("fe-sensors").apply { start() }
        val handler = Handler(thread.looper)

        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                synchronized(seen) {
                    if (seen.add(e.sensor.type)) {
                        out[e.sensor.stringType] = e.values.map { it.toDouble() }
                        latch.countDown()
                    }
                }
            }

            override fun onAccuracyChanged(s: Sensor, accuracy: Int) {}
        }

        available.forEach {
            sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL, handler)
        }
        try {
            latch.await(2, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            sm.unregisterListener(listener)
            thread.quitSafely()
        }

        synchronized(seen) {
            available.forEach {
                if (it.stringType !in out) {
                    out[it.stringType] = "no data (blocked or no event in window)"
                }
            }
        }
        return out
    }

    override fun getPermissions(): List<PermissionWrapper> {
        val perms = mutableListOf(PermissionWrapper(Manifest.permission.BODY_SENSORS))
        // Step counter / detected activity are gated by ACTIVITY_RECOGNITION from API 29.
        // Kept optional so a denied grant leaves the source running and surfaces the
        // step counter as "no data" (a per-sensor difference), rather than skipping the
        // whole snapshot — mirroring how a blocked GrapheneOS Sensors toggle behaves.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            perms += PermissionWrapper(Manifest.permission.ACTIVITY_RECOGNITION, isOptional = true)
        }
        return perms
    }
}
