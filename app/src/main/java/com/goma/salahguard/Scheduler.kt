/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * جدولة كل المنبهات: قبل الأذان بـ10 دقائق، عند الأذان، تكرار كل 5 دقائق،
 * نهاية مهلة الوضوء، نهاية مؤقت الصلاة، نهاية خروج الطوارئ، نهاية التجربة.
 * تُستدعى عند فتح التطبيق وبعد الإقلاع وبعد كل حدث.
 */
object Scheduler {

    const val KIND_PRE = "PRE"
    const val KIND_ADHAN = "ADHAN"
    const val KIND_REPEAT = "REPEAT"
    const val KIND_GRACE_END = "GRACE_END"
    const val KIND_PRAY_END = "PRAY_END"
    const val KIND_EMERGENCY_END = "EMERGENCY_END"
    const val KIND_TEST_END = "TEST_END"
    const val KIND_LIVE = "LIVE"
    const val KIND_REMINDER = "REMINDER"
    const val KIND_PENDING = "PENDING"

    private fun pendingIntent(ctx: Context, kind: String, prayerKey: String, dateKey: String): PendingIntent {
        val intent = Intent(ctx, AlarmReceiver::class.java).apply {
            action = "com.goma.salahguard.ALARM.$kind.$prayerKey.$dateKey"
            putExtra("kind", kind)
            putExtra("prayer", prayerKey)
            putExtra("date", dateKey)
        }
        val requestCode = (kind + prayerKey + dateKey).hashCode() and 0x3FFFFFFF
        return PendingIntent.getBroadcast(
            ctx, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun setExact(ctx: Context, triggerAt: Long, kind: String, prayerKey: String, dateKey: String) {
        if (triggerAt <= System.currentTimeMillis()) return
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pendingIntent(ctx, kind, prayerKey, dateKey)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: SecurityException) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } catch (ignored: Exception) { }
        }
    }

    fun scheduleAll(ctx: Context) {
        Store.firstDate(ctx)
        cancelStaleAlarms(ctx)
        // تطبيق أي تخفيف معلّق مستحق وإنهاء «لا تراجع» المنقضي
        Protection.applyDue(ctx)
        Protection.nextPendingApplyAt(ctx)?.let { at ->
            setExact(ctx, at, KIND_PENDING, "PENDING", LocalDate.now().toString())
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        for (offset in 0..1) {
            val date = LocalDate.now().plusDays(offset.toLong())
            for ((key, time) in Store.sessionsFor(ctx, date)) {
                val adhanAt = time.atZone(zone).toInstant().toEpochMilli()
                val preMin = Store.sessionPreMinutes(ctx, key)
                if (preMin > 0 && adhanAt - preMin * 60_000L > now) {
                    setExact(ctx, adhanAt - preMin * 60_000L, KIND_PRE, key, date.toString())
                }
                if (adhanAt > now) {
                    setExact(ctx, adhanAt, KIND_ADHAN, key, date.toString())
                }
            }
        }
        scheduleReminders(ctx)
        scheduleSessionAlarms(ctx)
        scheduleLiveTick(ctx)
    }

    /**
     * تذكيرات اختيارية للأيام الثمانية القادمة:
     * الكهف الجمعة 10ص، صيام الاثنين/الخميس قبلها بليلة 8م،
     * قيام الليل قبل الفجر بساعة، تراويح رمضان بعد العشاء بـ45 دقيقة.
     */
    fun scheduleReminders(ctx: Context) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        for (offset in 0..7) {
            val date = LocalDate.now().plusDays(offset.toLong())
            fun at(dt: java.time.LocalDateTime, type: String) {
                val ms = dt.atZone(zone).toInstant().toEpochMilli()
                if (ms > now) setExact(ctx, ms, KIND_REMINDER, type, date.toString())
            }
            val times = Store.dayTimes(ctx, date)
            if (Store.kahfReminder(ctx) &&
                date.dayOfWeek == java.time.DayOfWeek.FRIDAY
            ) {
                at(date.atTime(10, 0), "KAHF")
            }
            if (Store.fastingReminder(ctx)) {
                // ليلة الأحد لصيام الاثنين، وليلة الأربعاء لصيام الخميس
                if (date.dayOfWeek == java.time.DayOfWeek.SUNDAY) at(date.atTime(20, 0), "FAST_MON")
                if (date.dayOfWeek == java.time.DayOfWeek.WEDNESDAY) at(date.atTime(20, 0), "FAST_THU")
            }
            if (Store.qiyamReminder(ctx)) {
                at(times.fajr.minusMinutes(60), "QIYAM")
            }
            if (Store.taraweehReminder(ctx) && Hijri.isRamadan(date)) {
                at(times.isha.plusMinutes(45), "TARAWEH")
            }
            if (Hijri.isRamadan(date)) {
                // سحور قبل الفجر بساعة، وإفطار قبل المغرب بعشر دقائق
                if (Store.suhoorReminder(ctx)) at(times.fajr.minusMinutes(60), "SUHOOR")
                if (Store.iftarReminder(ctx)) at(times.maghrib.minusMinutes(10), "IFTAR")
                // تهجد قبل الفجر بساعة ونصف في رمضان
                if (Store.tahajjudReminder(ctx)) {
                    at(times.fajr.minusMinutes(90), "TAHAJJUD")
                }
                // ليالي العشر الأواخر الوترية: تذكير عند المغرب
                if (Store.lastTenReminder(ctx) && RamadanLogic.isOddLastTenNight(date)) {
                    at(times.maghrib, "LAST_TEN")
                }
            }
        }
    }

    /** نبضة كل دقيقة على رأس الدقيقة: تُحدّث الإشعار الحي وتُحيي الخدمة إن قُتلت. */
    fun scheduleLiveTick(ctx: Context) {
        val now = System.currentTimeMillis()
        val nextMinute = (now / 60_000L + 1) * 60_000L + 500L
        setExact(ctx, nextMinute, KIND_LIVE, "LIVE", LocalDate.now().toString())
        // نبضة احتياطية غير دقيقة بعد دقيقتين إن كُسرت سلسلة الدقيقة
        // (إلغاء منبهات دقيقة/قتل HONOR): تحيي الإشعار الحي والخدمة
        try {
            val am = ctx.getSystemService(AlarmManager::class.java)
            am?.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, now + 2 * 60_000L,
                pendingIntent(ctx, KIND_LIVE, "LIVE_BACKUP", LocalDate.now().toString())
            )
        } catch (e: Exception) { }
    }

    /** إلغاء منبهات قديمة قبل إعادة الجدولة حتى لا يطلق وقت سابق. */
    private fun cancelStaleAlarms(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val today = LocalDate.now()
        for (d in -1..2) {
            val date = today.plusDays(d.toLong())
            for (key in listOf("FAJR", "DHUHR", "DHUHR_ASR", "ASR", "MAGHRIB", "ISHA") +
                Prayer.values().flatMap { a ->
                    Prayer.values().filter { it.ordinal > a.ordinal }
                        .map { b -> CombineLogic.keyOf(a, b) }
                }) {
                for (kind in listOf(KIND_PRE, KIND_ADHAN)) {
                    am.cancel(pendingIntent(ctx, kind, key, date.toString()))
                }
            }
            for (type in listOf(
                "KAHF", "FAST_MON", "FAST_THU", "QIYAM", "TARAWEH",
                "SUHOOR", "IFTAR", "TAHAJJUD", "LAST_TEN"
            )) {
                am.cancel(pendingIntent(ctx, KIND_REMINDER, type, date.toString()))
            }
        }
        am.cancel(pendingIntent(ctx, KIND_PENDING, "PENDING", today.toString()))
        am.cancel(pendingIntent(ctx, KIND_LIVE, "LIVE", today.toString()))
        am.cancel(pendingIntent(ctx, KIND_LIVE, "LIVE", today.minusDays(1).toString()))
    }

    /**
     * بدء أقدم جلسة منتظرة (صلاة دخلت أثناء جلسة سابقة) إن لم توجد جلسة
     * حالية ولم تُنجز ولم تنتهِ نافذتها (6 ساعات). يعيد true إن بدأت.
     */
    fun startNextQueued(ctx: Context): Boolean {
        if (Store.session(ctx) != null) return false
        val now = System.currentTimeMillis()
        for (q in Store.queuedSessions(ctx)) {
            val date = try {
                LocalDate.parse(q.dateKey)
            } catch (e: Exception) {
                Store.removeQueued(ctx, q); continue
            }
            val prayers = CombineLogic.prayersOf(q.prayerKey)
            val done = prayers.isNotEmpty() && prayers.all { Store.isDone(ctx, date, it) }
            val expired = now - q.adhanAt > 6 * 3600_000L
            Store.removeQueued(ctx, q)
            if (done || expired || prayers.isEmpty()) continue
            if (!Store.sessionLockEnabled(ctx, q.prayerKey)) continue
            startSessionNow(ctx, q.prayerKey, date, q.adhanAt)
            return true
        }
        return false
    }

    /**
     * تعويض أذان فات (جهاز مطفأ/منبّه لم يصل): إن كانت جلسة داخل نافذتها
     * الآن ولم تُنجز وقفلها مفعّل، تبدأ فورًا. يُستدعى عند الإقلاع وفتح
     * التطبيق ونبضة الدقيقة.
     */
    fun maybeStartOverdueSession(ctx: Context): Boolean {
        if (Store.session(ctx) != null) return false
        if (startNextQueued(ctx)) return true
        val now = LocalDateTime.now()
        val firstRun = Store.firstRunAt(ctx)
        var best: Triple<String, LocalDate, LocalDateTime>? = null
        for (d in -1..0) {
            val date = LocalDate.now().plusDays(d.toLong())
            val sessions = Store.sessionsFor(ctx, date)
            for ((index, pair) in sessions.withIndex()) {
                val (key, adhan) = pair
                if (adhan.isAfter(now)) continue
                val next = sessions.getOrNull(index + 1)?.second
                val cap = adhan.plusHours(3)
                val end = if (next != null && next.isBefore(cap)) next else cap
                if (!now.isBefore(end)) continue
                if (adhan.isBefore(firstRun)) continue
                val prayers = CombineLogic.prayersOf(key)
                if (prayers.isEmpty()) continue
                if (prayers.all { Store.isDone(ctx, date, it) }) continue
                if (!Store.sessionLockEnabled(ctx, key)) continue
                if (best == null || adhan.isAfter(best.third)) {
                    best = Triple(key, date, adhan)
                }
            }
        }
        val chosen = best ?: return false
        val adhanMillis = chosen.third.atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        startSessionNow(ctx, chosen.first, chosen.second, adhanMillis)
        return true
    }

    /** بدء جلسة الآن بمهلة وضوء من الآن وإشعار وخدمة ومنبّه إيقاظ عند الحاجة. */
    fun startSessionNow(ctx: Context, prayerKey: String, date: LocalDate, adhanAt: Long) {
        Store.startSession(ctx, date.toString(), prayerKey, adhanAt)
        MosqueMode.onSessionStart(ctx)
        AdhanPlayer.play(ctx, prayerKey)
        if (Store.wakeAlarm(ctx) && (prayerKey == "FAJR" || CombineLogic.isCombinedKey(prayerKey))) {
            Store.setWakePending(ctx, true)
        }
        GuardService.start(ctx)
        Notif.fullScreenAlert(
            ctx,
            "حان وقت صلاة ${Store.sessionTitle(prayerKey)}",
            "قوم توضأ وصلِّ. الجوال مقفول حتى تتم الصلاة وأذكار ما بعدها."
        )
        try {
            ctx.startActivity(
                Intent(ctx, LockActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
            )
        } catch (e: Exception) { }
        Notif.refreshLive(ctx)
        PrayerWidgetProvider.refresh(ctx)
        scheduleAll(ctx)
    }

    fun scheduleSessionAlarms(ctx: Context) {
        val raw = Store.session(ctx) ?: return
        // إعادة ختم المراسي الرتيبة (ترقية/إعادة تشغيل) ثم جدولة بالمتبقي
        // الرتيب: تقديم ساعة الحائط لا يقرّب نهاية أي مؤقت جلسة.
        val s = Protection.restampSession(ctx, raw)
        val now = System.currentTimeMillis()
        fun at(wallEnd: Long, elapsedEnd: Long): Long =
            now + Protection.sessionRemainingMs(ctx, s, wallEnd, elapsedEnd)
        when (s.phase) {
            Phase.GRACE -> {
                setExact(ctx, at(s.graceEndAt, s.graceEndElapsed), KIND_GRACE_END, s.prayerKey, s.dateKey)
                scheduleRepeat(ctx, s)
            }
            Phase.STRICT -> scheduleRepeat(ctx, s)
            Phase.PRAYING -> setExact(
                ctx, at(s.prayEndAt, s.prayEndElapsed), KIND_PRAY_END, s.prayerKey, s.dateKey
            )
            Phase.TEST -> setExact(
                ctx, at(s.testEndAt, s.testEndElapsed), KIND_TEST_END, s.prayerKey, s.dateKey
            )
            Phase.ADHKAR -> { }
        }
        if (Protection.emergencyActive(ctx, s)) {
            setExact(
                ctx, at(s.emergencyUntil, s.emergencyUntilElapsed),
                KIND_EMERGENCY_END, s.prayerKey, s.dateKey
            )
        }
    }

    /** نبضة تكرار كل 5 دقائق دون تصفيرها عند كل إعادة جدولة. */
    private fun scheduleRepeat(ctx: Context, s: Session) {
        val key = "repeat_at_${s.prayerKey}_${s.dateKey}"
        val now = System.currentTimeMillis()
        val existing = Store.prefs(ctx).getLong(key, 0)
        if (existing > now) {
            setExact(ctx, existing, KIND_REPEAT, s.prayerKey, s.dateKey)
        } else {
            val at = now + 5 * 60_000L
            Store.prefs(ctx).edit().putLong(key, at).apply()
            setExact(ctx, at, KIND_REPEAT, s.prayerKey, s.dateKey)
        }
    }
}
