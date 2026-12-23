/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.Activity
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/** بوصلة قبلة حقيقية بحساسات الجهاز من موقع المستخدم المخزن. */
class QiblaActivity : Activity(), SensorEventListener {

    private lateinit var compass: QiblaView
    private lateinit var status: TextView
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var magnetSensor: Sensor? = null
    private val accelValues = FloatArray(3)
    private val magnetValues = FloatArray(3)
    private var hasAccel = false
    private var hasMagnet = false
    private var bearing = 0.0
    private var lastAlignedVibrate = 0L
    private var smoothedAzimuth: Float? = null
    private var declination = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        bearing = PrayerCalc.qiblaBearing(Store.getLat(this), Store.getLng(this))
        // الانحراف المغناطيسي: تحويل الشمال المغناطيسي للحقيقي
        declination = try {
            android.hardware.GeomagneticField(
                Store.getLat(this).toFloat(), Store.getLng(this).toFloat(),
                0f, System.currentTimeMillis()
            ).declination
        } catch (e: Exception) { 0f }

        val root = Ui.column(this, 20)
        root.setBackgroundColor(Ui.BG)
        root.gravity = Gravity.CENTER_HORIZONTAL
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.addView(root)
        Ui.applyBarInsets(scroll, root, 20, root, 20)
        setContentView(scroll)

        root.addView(
            Ui.text(this, "اتجاه القبلة", 28f, Ui.GREEN_DARK, bold = true, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 4))
        root.addView(
            Ui.text(
                this,
                "من ${Store.getCityName(this)}: القبلة عند ${bearing.toInt()}° من الشمال",
                16f, Ui.MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 18))

        compass = QiblaView(this)
        compass.qiblaBearing = bearing.toFloat()
        val size = Ui.dp(this, Ui.fitSizeDp(this, 300, 48))
        root.addView(compass, LinearLayout.LayoutParams(size, size))

        root.addView(Ui.spacer(this, 16))
        status = Ui.text(
            this, "حرّك الجوال ببطء حتى يستقر السهم الذهبي لأعلى",
            17f, Ui.INK, bold = true, gravity = Gravity.CENTER
        )
        root.addView(status, Ui.matchWrap())
        root.addView(Ui.spacer(this, 10))
        root.addView(
            Ui.text(
                this,
                "أمسك الجوال أفقيًا بعيدًا عن المعادن والمغناطيس. عند المحاذاة يهتز الجوال ويتحول السهم للأخضر. إن بدا الاتجاه غير مستقر، حرّك الجوال على شكل رقم 8 لمعايرة البوصلة.",
                14f, Ui.MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 18))
        val back = Ui.button(this, "رجوع", Ui.CARD, Ui.INK, 16f)
        back.setOnClickListener { finish() }
        root.addView(back, Ui.matchWrap())

        sensorManager = getSystemService(SensorManager::class.java)
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        accelSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        magnetSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        if (rotationSensor == null && (accelSensor == null || magnetSensor == null)) {
            status.text = "هذا الجهاز لا يملك حساس بوصلة؛ القبلة عند ${bearing.toInt()}° من الشمال"
        }
    }

    override fun onResume() {
        super.onResume()
        val sm = sensorManager ?: return
        if (rotationSensor != null) {
            sm.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            accelSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
            magnetSensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent) {
        val azimuthDeg: Float = when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                val r = FloatArray(9)
                SensorManager.getRotationMatrixFromVector(r, event.values)
                val orient = FloatArray(3)
                SensorManager.getOrientation(remapForDisplay(r), orient)
                Math.toDegrees(orient[0].toDouble()).toFloat()
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, accelValues, 0, 3)
                hasAccel = true
                if (!hasMagnet) return
                azimuthFromAccelMagnet() ?: return
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, magnetValues, 0, 3)
                hasMagnet = true
                if (!hasAccel) return
                azimuthFromAccelMagnet() ?: return
            }
            else -> return
        }
        val normalized = (azimuthDeg + declination + 360f) % 360f
        // تنعيم دائري بسيط حتى لا يقفز السهم
        val prev = smoothedAzimuth
        val smoothed = if (prev == null) normalized else {
            var diff = normalized - prev
            if (diff > 180f) diff -= 360f
            if (diff < -180f) diff += 360f
            (prev + diff * 0.25f + 360f) % 360f
        }
        smoothedAzimuth = smoothed
        compass.deviceAzimuth = smoothed

        var delta = abs(bearing.toFloat() - smoothed) % 360f
        if (delta > 180f) delta = 360f - delta
        val aligned = delta <= 3f
        compass.aligned = aligned
        status.text = when {
            aligned -> "أنت الآن باتجاه القبلة — تقبل الله"
            delta <= 15f -> "قريب جدًا… باقي ${delta.toInt()}°"
            else -> "أدر الجوال حتى يصعد السهم الذهبي — باقي ${delta.toInt()}°"
        }
        status.setTextColor(if (aligned) Ui.GREEN else Ui.INK)
        if (aligned && System.currentTimeMillis() - lastAlignedVibrate > 4000) {
            lastAlignedVibrate = System.currentTimeMillis()
            Notif.vibrate(this, longArrayOf(0, 120, 80, 200))
        }
    }

    /** إعادة إسقاط مصفوفة الدوران بحسب دوران الشاشة الحالي. */
    private fun remapForDisplay(r: FloatArray): FloatArray {
        val rotation = try {
            @Suppress("DEPRECATION") windowManager.defaultDisplay.rotation
        } catch (e: Exception) {
            android.view.Surface.ROTATION_0
        }
        val (xAxis, yAxis) = when (rotation) {
            android.view.Surface.ROTATION_90 ->
                SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            android.view.Surface.ROTATION_180 ->
                SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            android.view.Surface.ROTATION_270 ->
                SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> return r
        }
        val out = FloatArray(9)
        return if (SensorManager.remapCoordinateSystem(r, xAxis, yAxis, out)) out else r
    }

    private fun azimuthFromAccelMagnet(): Float? {
        val r = FloatArray(9)
        val ok = SensorManager.getRotationMatrix(r, null, accelValues, magnetValues)
        if (!ok) return null
        val orient = FloatArray(3)
        SensorManager.getOrientation(remapForDisplay(r), orient)
        return Math.toDegrees(orient[0].toDouble()).toFloat()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { }
}
