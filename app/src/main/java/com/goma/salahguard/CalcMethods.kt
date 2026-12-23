/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

/**
 * طرق حساب مواقيت الصلاة المعروفة بزوايا الفجر والعشاء المنشورة لكل جهة،
 * مع التعديلات الدقيقة الصغيرة التي تعتمدها بعض الجهات (احتياط).
 *
 * العشاء إما بزاوية تحت الأفق، أو بعدد دقائق ثابت بعد المغرب
 * (أم القرى وقطر: 90 دقيقة، و120 في رمضان).
 */
enum class CalcMethod(
    val arabic: String,
    val fajrAngle: Double,
    val ishaAngle: Double?,
    val ishaMinutes: Int?,
    val sunriseAdj: Int = 0,
    val dhuhrAdj: Int = 0,
    val asrAdj: Int = 0,
    val maghribAdj: Int = 0
) {
    UMM_AL_QURA("أم القرى (السعودية)", 18.5, null, 90),
    EGYPTIAN("الهيئة المصرية العامة للمساحة", 19.5, 17.5, null, dhuhrAdj = 1),
    MWL("رابطة العالم الإسلامي", 18.0, 17.0, null, dhuhrAdj = 1),
    ISNA("أمريكا الشمالية ISNA", 15.0, 15.0, null, dhuhrAdj = 1),
    KARACHI("جامعة العلوم الإسلامية كراتشي", 18.0, 18.0, null, dhuhrAdj = 1),
    DUBAI(
        "الإمارات (دبي)", 18.2, 18.2, null,
        sunriseAdj = -3, dhuhrAdj = 3, asrAdj = 3, maghribAdj = 3
    ),
    KUWAIT("الكويت", 18.0, 17.5, null),
    QATAR("قطر", 18.0, null, 90, maghribAdj = 3),
    TURKEY(
        "تركيا (ديانت)", 18.0, 17.0, null,
        sunriseAdj = -7, dhuhrAdj = 5, asrAdj = 4, maghribAdj = 7
    ),
    SINGAPORE("سنغافورة MUIS", 20.0, 18.0, null, dhuhrAdj = 1);

    /** وصف قصير يظهر تحت اسم الطريقة في الإعدادات. */
    val describe: String
        get() = if (ishaMinutes != null) {
            "الفجر $fajrAngle°، العشاء بعد المغرب بـ$ishaMinutes دقيقة" +
                " (120 في رمضان)"
        } else {
            "الفجر $fajrAngle°، العشاء $ishaAngle°"
        }

    companion object {
        fun fromName(name: String?): CalcMethod =
            values().firstOrNull { it.name == name } ?: UMM_AL_QURA

        /**
         * الطريقة المقترحة تلقائيًا حسب الموقع (صناديق جغرافية تقريبية
         * للبلدان صاحبة الطرق). اقتراح فقط؛ المستخدم يغيّره يدويًا،
         * والتغيير المؤخِّر للصلوات يخضع لقاعدة التعليق 24 ساعة.
         */
        fun suggested(lat: Double, lng: Double): CalcMethod = when {
            // مصر وليبيا والسودان
            lat in 22.0..32.0 && lng in 24.5..36.0 -> EGYPTIAN
            // السعودية واليمن
            lat in 12.0..32.5 && lng in 34.5..56.0 &&
                !(lat in 22.0..27.0 && lng in 51.0..56.5) &&
                !(lat in 24.0..26.5 && lng in 50.5..51.8) &&
                !(lat in 28.5..30.2 && lng in 46.5..48.6) -> UMM_AL_QURA
            // قطر والبحرين (قبل الإمارات لأن النطاقين يتجاوران)
            lat in 24.0..26.5 && lng in 50.5..51.8 -> QATAR
            // الكويت
            lat in 28.5..30.2 && lng in 46.5..48.6 -> KUWAIT
            // الإمارات وعُمان
            lat in 22.0..27.0 && lng in 51.8..56.5 -> DUBAI
            // تركيا
            lat in 35.8..42.3 && lng in 25.5..45.0 -> TURKEY
            // سنغافورة وماليزيا وإندونيسيا
            lat in -11.0..7.5 && lng in 95.0..141.0 -> SINGAPORE
            // باكستان والهند وبنغلاديش وأفغانستان
            lat in 6.0..37.5 && lng in 60.5..97.5 -> KARACHI
            // أمريكا الشمالية
            lat in 14.0..72.0 && lng in -170.0..-50.0 -> ISNA
            else -> MWL
        }
    }
}
