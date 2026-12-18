package com.example.airlight

import android.content.Context
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import kotlin.math.abs
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var vibrator: Vibrator
    private lateinit var cameraManager: CameraManager
    private var cameraId: String? = null

    private var proximity: Sensor? = null
    private var accelerometer: Sensor? = null

    private lateinit var tvState: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvAccel: TextView
    private lateinit var torchCircle: CardView

    private var isTorchOn = false

    private var isNear = false
    private var nearTimestamp = 0L
    private val waveThresholdMs = 500L

    private var lastShakeTime = 0L
    private val shakeCooldownMs = 1000L
    private val shakeThreshold = 15f

    private var lastMoveTime = System.currentTimeMillis()
    private val autoOffMs = 30_000L

    private val handler = Handler(Looper.getMainLooper())
    private val countdownRunnable = object : Runnable {
        override fun run() {
            if (!isTorchOn) return
            val remaining = ((autoOffMs - (System.currentTimeMillis() - lastMoveTime)) / 1000).coerceAtLeast(0)
            tvHint.text = getString(R.string.hint_cuenta_regresiva, remaining)
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvState = findViewById(R.id.tvState)
        tvHint = findViewById(R.id.tvHint)
        tvAccel = findViewById(R.id.tvAccel)
        torchCircle = findViewById(R.id.torchCircle)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager

        proximity = sensorManager.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        cameraId = try {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            Log.e("AirLight", "Error buscando flash", e)
            null
        }

        if (cameraId == null) {
            tvState.text = getString(R.string.sin_linterna)
            tvHint.text = getString(R.string.sin_flash)
        }
        if (proximity == null && accelerometer == null) {
            tvHint.text = getString(R.string.sin_sensores)
        }

        torchCircle.setOnClickListener { if (cameraId != null) toggleTorch(!isTorchOn) }
    }

    override fun onResume() {
        super.onResume()
        proximity?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        handler.removeCallbacks(countdownRunnable)
        if (isTorchOn) toggleTorch(false)
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_PROXIMITY -> handleProximity(event)
            Sensor.TYPE_ACCELEROMETER -> handleAccelerometer(event)
        }
    }

    private fun handleProximity(event: SensorEvent) {
        val near = event.values[0] < event.sensor.maximumRange
        if (near && !isNear) {
            isNear = true
            nearTimestamp = System.currentTimeMillis()
        } else if (!near && isNear) {
            isNear = false
            val duration = System.currentTimeMillis() - nearTimestamp
            if (duration < waveThresholdMs && cameraId != null) {
                runOnUiThread { toggleTorch(!isTorchOn) }
            }
        }
    }

    private fun handleAccelerometer(event: SensorEvent) {
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val magnitude = sqrt(x * x + y * y + z * z)

        runOnUiThread { tvAccel.text = getString(R.string.movimiento_format, magnitude) }

        val now = System.currentTimeMillis()

        if (magnitude > shakeThreshold && now - lastShakeTime > shakeCooldownMs && cameraId != null) {
            lastShakeTime = now
            runOnUiThread { toggleTorch(!isTorchOn) }
        }

        if (abs(magnitude - 9.81f) > 1.5f) {
            lastMoveTime = now
        }
    }

    private fun toggleTorch(on: Boolean) {
        val id = cameraId ?: return
        try {
            cameraManager.setTorchMode(id, on)
            isTorchOn = on
            if (on) lastMoveTime = System.currentTimeMillis()
            updateUI()
            vibrate()
        } catch (e: Exception) {
            Log.e("AirLight", "Error torch", e)
        }
    }

    private fun updateUI() {
        if (isTorchOn) {
            tvState.text = getString(R.string.estado_encendida)
            tvState.setTextColor("#FFC107".toColorInt())
            torchCircle.setCardBackgroundColor("#FFF59D".toColorInt())
            handler.removeCallbacks(countdownRunnable)
            handler.post(countdownRunnable)
        } else {
            tvState.text = getString(R.string.estado_apagada)
            tvState.setTextColor("#9E9E9E".toColorInt())
            torchCircle.setCardBackgroundColor("#E0E0E0".toColorInt())
            tvHint.text = getString(R.string.hint_inicial)
            handler.removeCallbacks(countdownRunnable)
        }
    }

    private fun vibrate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(80)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}