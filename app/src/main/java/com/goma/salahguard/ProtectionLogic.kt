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
 * منطق الحماية النقي (بلا أندرويد) — قابل لاختبارات الوحدة:
 * تصنيف التخفيف، استحقاق التغييرات المعلّقة، وضع «لا تراجع»،
 * وخنق سجل التلاعب. القاعدة: التشديد فوري، والتخفيف بعد 24 ساعة.
 */
object ProtectionLogic {

    const val WEAKENING_DELAY_MS = 24L * 60 * 60 * 1000
    const val NO_RETREAT_MS = 21L * 24 * 60 * 60 * 1000
    const val NO_RETREAT_EXIT_WAIT_MS = 24L * 60 * 60 * 1000

    // ---------- تصنيف التخفيف ----------
    /** تعطيل قفل صلاة كان مفعّلًا تخفيف؛ تفعيله تشديد فوري. */
    fun lockChangeWeakens(old: Boolean, new: Boolean): Boolean = old && !new

    /** إزالة تطبيق من المحظورة تخفيف؛ إضافته تشديد فوري. */
    fun blockedChangeWeakens(wasBlocked: Boolean, nowBlocked: Boolean): Boolean =
        wasBlocked && !nowBlocked

    /** زيادة مهلة الوضوء تخفيف؛ تقليلها تشديد فوري. */
    fun graceChangeWeakens(oldMin: Int, newMin: Int): Boolean = newMin > oldMin

    /** تقليل التنبيه المسبق تخفيف؛ زيادته تشديد فوري. */
    fun preChangeWeakens(oldMin: Int, newMin: Int): Boolean = newMin < oldMin

    /** إيقاف منبه الإيقاظ تخفيف؛ تشغيله تشديد فوري. */
    fun wakeChangeWeakens(old: Boolean, new: Boolean): Boolean = old && !new

    /**
     * إيقاف وضع الدوام الليلي (إلغاء تأجيل الظهر) يضعف الالتزام عند جوما
     * لأنه يوقظه من نوم النهار، فيُعامل تخفيفًا مؤجلًا. تشغيله فوري.
     */
    fun nightModeChangeWeakens(old: Boolean, new: Boolean): Boolean = old && !new

    /** تأخير وقت الصلاة يدويًا (زيادة التعديل) يخفف القفل؛ تقديمه تشديد. */
    fun offsetChangeWeakens(oldMin: Int, newMin: Int): Boolean = newMin > oldMin

    /** إلغاء مسؤول الجهاز (منع الحذف) من داخل التطبيق تخفيف مؤجل. */
    fun deviceAdminChangeWeakens(old: Boolean, new: Boolean): Boolean = old && !new

    // ---------- استحقاق مؤجل مقاوم لتغيير ساعة الحائط ----------
    /**
     * يستحق التغيير المعلّق إذا بلغت ساعة الحائط موعده، ولم يكن ذلك
     * بتقديم الساعة يدويًا داخل نفس الإقلاع: عندها تحكم الساعة الرتيبة.
     * بعد إعادة تشغيل (boot مختلف) لا مرساة رتيبة صالحة فتُعتمد ساعة الحائط.
     */
    fun isDue(
        wallDueAt: Long, elapsedDueAt: Long, bootAtSchedule: Int,
        nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Boolean {
        if (nowWall < wallDueAt) return false
        if (elapsedDueAt <= 0L) return true
        if (bootAtSchedule != currentBoot) return true
        return nowElapsed >= elapsedDueAt
    }

    /** المتبقي حتى الاستحقاق (للعدّاد والعرض) بنفس قاعدة [isDue]. */
    fun remainingMs(
        wallDueAt: Long, elapsedDueAt: Long, bootAtSchedule: Int,
        nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Long {
        val wallRemain = wallDueAt - nowWall
        if (elapsedDueAt <= 0L || bootAtSchedule != currentBoot) {
            return wallRemain.coerceAtLeast(0)
        }
        val elapsedRemain = elapsedDueAt - nowElapsed
        return maxOf(wallRemain, elapsedRemain).coerceAtLeast(0)
    }

    // ---------- وضع «لا تراجع» 21 يومًا ----------
    data class NoRetreatState(
        val startWall: Long = 0,
        val startElapsed: Long = 0,
        val bootAtStart: Int = -1,
        val exitRequestedWall: Long = 0,
        val exitRequestedElapsed: Long = 0,
        val bootAtExitRequest: Int = -1
    ) {
        val started: Boolean get() = startWall > 0
        fun endWall(): Long = if (started) startWall + NO_RETREAT_MS else 0
        fun exitReadyWall(): Long =
            if (exitRequestedWall > 0) exitRequestedWall + NO_RETREAT_EXIT_WAIT_MS else 0
    }

    /** نشط ما لم تنقضِ 21 يومًا (بقاعدة مقاومة تقديم الساعة). */
    fun noRetreatActive(
        s: NoRetreatState, nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Boolean {
        if (!s.started) return false
        val elapsedDue = if (s.startElapsed > 0) s.startElapsed + NO_RETREAT_MS else 0
        return !isDue(s.endWall(), elapsedDue, s.bootAtStart, nowWall, nowElapsed, currentBoot)
    }

    /** انتهى تلقائيًا بعد 21 يومًا. */
    fun noRetreatExpired(
        s: NoRetreatState, nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Boolean = s.started && !noRetreatActive(s, nowWall, nowElapsed, currentBoot)

    /** طلب الإنهاء المبكر يبدأ انتظار 24 ساعة؛ بعده فقط يمكن الإنهاء. */
    fun noRetreatExitReady(
        s: NoRetreatState, nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Boolean {
        if (s.exitRequestedWall <= 0) return false
        val elapsedDue =
            if (s.exitRequestedElapsed > 0) s.exitRequestedElapsed + NO_RETREAT_EXIT_WAIT_MS else 0
        return isDue(
            s.exitReadyWall(), elapsedDue, s.bootAtExitRequest,
            nowWall, nowElapsed, currentBoot
        )
    }

    fun noRetreatRemainingMs(
        s: NoRetreatState, nowWall: Long, nowElapsed: Long, currentBoot: Int
    ): Long {
        if (!s.started) return 0
        val elapsedDue = if (s.startElapsed > 0) s.startElapsed + NO_RETREAT_MS else 0
        return remainingMs(s.endWall(), elapsedDue, s.bootAtStart, nowWall, nowElapsed, currentBoot)
    }

    // ---------- خنق سجل التلاعب ----------
    /**
     * هل يُسجَّل حدث مفتاحه [key] الآن؟ لا، إن سُجّل مثله قبل أقل من
     * [windowMs] — حتى لا يفيض السجل بمحاولات متكررة كل ثانية.
     */
    fun shouldLog(
        lastLoggedAtByKey: Map<String, Long>, key: String, now: Long, windowMs: Long
    ): Boolean {
        val last = lastLoggedAtByKey[key] ?: return true
        return now - last >= windowMs
    }

    /** قصّ السجل لأحدث [max] سطرًا (الأحدث أولًا في التخزين). */
    fun capLog(lines: List<String>, max: Int): List<String> =
        if (lines.size <= max) lines else lines.take(max)
}
