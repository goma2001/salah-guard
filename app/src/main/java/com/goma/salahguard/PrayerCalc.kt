/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

enum class Prayer(val arabic: String, val minPrayMinutes: Int) {
    FAJR("الفجر", 4),
    DHUHR("الظهر", 7),
    ASR("العصر", 7),
    MAGHRIB("المغرب", 5),
    ISHA("العشاء", 7)
}

data class DayTimes(
    val date: LocalDate,
    val fajr: LocalDateTime,
    val sunrise: LocalDateTime,
    val dhuhr: LocalDateTime,
    val asr: LocalDateTime,
    val maghrib: LocalDateTime,
    val isha: LocalDateTime
) {
    fun of(p: Prayer): LocalDateTime = when (p) {
        Prayer.FAJR -> fajr
        Prayer.DHUHR -> dhuhr
        Prayer.ASR -> asr
        Prayer.MAGHRIB -> maghrib
        Prayer.ISHA -> isha
    }
}

/**
 * حساب فلكي لمواقيت الصلاة بطرق الحساب المعروفة (انظر [CalcMethod]):
 * الافتراضية أم القرى — الفجر عند 18.5 درجة تحت الأفق، والعشاء بعد
 * المغرب بـ90 دقيقة (120 في رمضان). بقية الطرق بزواياها المنشورة.
 * العصر: الشافعي (المِثل، عامل 1) أو الحنفي (المِثلان، عامل 2).
 */
object PrayerCalc {

    private fun fixAngle(a: Double): Double = a - 360.0 * floor(a / 360.0)
    private fun fixHour(a: Double): Double = a - 24.0 * floor(a / 24.0)
    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)

    private fun julianDay(date: LocalDate): Double {
        var y = date.year
        var m = date.monthValue
        val d = date.dayOfMonth
        if (m <= 2) { y -= 1; m += 12 }
        val a = y / 100
        val b = 2 - a + a / 4
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + d + b - 1524.5
    }

    /**
     * @param tzOffsetHours فرق التوقيت عن غرينتش بالساعات (السعودية +3)
     * @param ishaMinutes دقائق العشاء بعد المغرب للطرق ذات الفاصل الثابت
     * (أم القرى وقطر): 90 عادة و120 في رمضان. تُتجاهل في طرق الزوايا.
     */
    fun times(
        date: LocalDate,
        lat: Double,
        lng: Double,
        tzOffsetHours: Double,
        asrFactor: Int = 1,
        ishaMinutes: Int = 90,
        method: CalcMethod = CalcMethod.UMM_AL_QURA
    ): DayTimes {
        val d = julianDay(date) - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * sin(rad(g)) + 0.020 * sin(rad(2 * g)))
        val e = 23.439 - 0.00000036 * d
        val ra = fixHour(deg(atan2(cos(rad(e)) * sin(rad(l)), cos(rad(l)))) / 15.0)
        val decl = deg(asin(sin(rad(e)) * sin(rad(l))))
        var eqT = q / 15.0 - ra
        if (eqT > 12) eqT -= 24
        if (eqT < -12) eqT += 24

        val dhuhr = 12.0 + tzOffsetHours - lng / 15.0 - eqT

        fun cosArg(angleBelowHorizon: Double): Double =
            (-sin(rad(angleBelowHorizon)) - sin(rad(decl)) * sin(rad(lat))) /
                (cos(rad(decl)) * cos(rad(lat)))

        fun hourAngle(angleBelowHorizon: Double): Double =
            deg(acos(cosArg(angleBelowHorizon).coerceIn(-1.0, 1.0))) / 15.0

        val sunrise = dhuhr - hourAngle(0.833)
        val maghrib = dhuhr + hourAngle(0.833)
        val nightHours = ((sunrise + 24.0) - maghrib).coerceAtLeast(1.0)
        // خطوط عرض عالية: زاوية الفجر قد لا تتحقق صيفًا؛
        // بديل سُبع الليل بدل وقت غير واقعي من قصّ acos
        val fajr = if (cosArg(method.fajrAngle) in -1.0..1.0) {
            dhuhr - hourAngle(method.fajrAngle)
        } else {
            sunrise - nightHours / 7.0
        }

        val asrAlt = deg(atan(1.0 / (asrFactor + tan(rad(kotlin.math.abs(lat - decl))))))
        val cAsr = (sin(rad(asrAlt)) - sin(rad(decl)) * sin(rad(lat))) /
            (cos(rad(decl)) * cos(rad(lat)))
        val asr = if (cAsr in -1.0..1.0) {
            dhuhr + deg(acos(cAsr)) / 15.0
        } else {
            dhuhr + (maghrib - dhuhr) / 2.0
        }

        // العشاء: فاصل ثابت بعد المغرب (أم القرى وقطر) أو زاوية تحت الأفق،
        // وبنفس بديل سُبع الليل عند خطوط العرض العالية
        val isha = if (method.ishaMinutes != null) {
            maghrib + ishaMinutes / 60.0
        } else if (cosArg(method.ishaAngle ?: 17.0) in -1.0..1.0) {
            dhuhr + hourAngle(method.ishaAngle ?: 17.0)
        } else {
            maghrib + nightHours / 7.0
        }

        fun at(hours: Double): LocalDateTime {
            val totalMinutes = (hours * 60).roundToInt()
            val dayOffset = Math.floorDiv(totalMinutes, 24 * 60)
            val minuteOfDay = Math.floorMod(totalMinutes, 24 * 60)
            return LocalDateTime.of(
                date.plusDays(dayOffset.toLong()),
                LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)
            )
        }

        // تعديلات احتياط صغيرة تعتمدها بعض الجهات (دبي وتركيا مثلًا).
        // أم القرى بلا تعديلات، فمواقيت جازان لا تتغير إطلاقًا.
        // عشاء الفاصل الثابت يتبع مغربها المعدّل (قطر +3 للمغرب والعشاء).
        val ishaAdj = if (method.ishaMinutes != null) method.maghribAdj else 0
        return DayTimes(
            date,
            at(fajr),
            at(sunrise).plusMinutes(method.sunriseAdj.toLong()),
            at(dhuhr).plusMinutes(method.dhuhrAdj.toLong()),
            at(asr).plusMinutes(method.asrAdj.toLong()),
            at(maghrib).plusMinutes(method.maghribAdj.toLong()),
            at(isha).plusMinutes(ishaAdj.toLong())
        )
    }

    /**
     * تصحيح يوم انتقال التوقيت الصيفي: المواقيت حُسبت بإزاحة الظهر،
     * فتُزاح كل صلاة بفرق إزاحة منطقتها عند وقتها المحلي عن إزاحة الظهر.
     */
    fun adjustForZoneOffsets(
        t: DayTimes,
        noonOffsetHours: Double,
        offsetAt: (LocalDateTime) -> Double
    ): DayTimes {
        fun adj(dt: LocalDateTime): LocalDateTime {
            val diffMin = kotlin.math.round((offsetAt(dt) - noonOffsetHours) * 60).toLong()
            return if (diffMin == 0L) dt else dt.plusMinutes(diffMin)
        }
        return DayTimes(
            t.date, adj(t.fajr), adj(t.sunrise), adj(t.dhuhr),
            adj(t.asr), adj(t.maghrib), adj(t.isha)
        )
    }

    /** تعديلات يدوية ±دقائق لكل صلاة يضبطها المستخدم من الإعدادات. */
    fun applyOffsets(t: DayTimes, offsets: Map<Prayer, Int>): DayTimes {
        fun adj(p: Prayer, time: LocalDateTime) =
            time.plusMinutes((offsets[p] ?: 0).toLong())
        return t.copy(
            fajr = adj(Prayer.FAJR, t.fajr),
            dhuhr = adj(Prayer.DHUHR, t.dhuhr),
            asr = adj(Prayer.ASR, t.asr),
            maghrib = adj(Prayer.MAGHRIB, t.maghrib),
            isha = adj(Prayer.ISHA, t.isha)
        )
    }

    /**
     * اتجاه القبلة بالدرجات من الشمال الحقيقي (اتجاه الدائرة العظمى نحو الكعبة).
     * من جازان تقريبًا 326 درجة (شمال شمال غرب).
     */
    fun qiblaBearing(lat: Double, lng: Double): Double {
        val kaabaLat = rad(21.4225)
        val kaabaLng = rad(39.8262)
        val phi = rad(lat)
        val dLng = kaabaLng - rad(lng)
        val y = sin(dLng)
        val x = cos(phi) * tan(kaabaLat) - sin(phi) * cos(dLng)
        return (deg(atan2(y, x)) + 360.0) % 360.0
    }
}
