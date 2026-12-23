/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.Manifest
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * طبقة الحماية (أندرويد): تغييرات تخفيف معلّقة 24 ساعة، سجل تلاعب،
 * وضع «لا تراجع»، فحص سلامة الصلاحيات، وساعة رتيبة لمؤقتات الجلسة.
 * المنطق النقي في [ProtectionLogic].
 */
object Protection {

    // أنواع التخفيف المعلّق
    const val KIND_LOCK_OFF = "LOCK_OFF"
    const val KIND_BLOCK_REMOVE = "BLOCK_REMOVE"
    const val KIND_GRACE_SET = "GRACE_SET"
    const val KIND_PRE_SET = "PRE_SET"
    const val KIND_WAKE_OFF = "WAKE_OFF"
    const val KIND_ASR_SET = "ASR_SET"
    const val KIND_LOCATION_SET = "LOCATION_SET"
    const val KIND_NIGHT_OFF = "NIGHT_OFF"
    const val KIND_OFFSET_SET = "OFFSET_SET"
    const val KIND_DEVICE_ADMIN_OFF = "DEVICE_ADMIN_OFF"
    const val KIND_METHOD_SET = "METHOD_SET"
    const val KIND_FOCUS_OFF = "FOCUS_OFF"
    const val KIND_FOCUS_SET = "FOCUS_SET"
    const val KIND_COMBINE_SET = "COMBINE_SET"

    data class PendingChange(
        val id: String,
        val kind: String,
        val target: String,
        val value: Int,
        val label: String,
        val detail: String = "",
        val applyAtWall: Long,
        val applyAtElapsed: Long,
        val bootAtSchedule: Int
    ) {
        fun due(nowWall: Long, nowElapsed: Long, boot: Int): Boolean =
            ProtectionLogic.isDue(
                applyAtWall, applyAtElapsed, bootAtSchedule, nowWall, nowElapsed, boot
            )

        fun remainingMs(nowWall: Long, nowElapsed: Long, boot: Int): Long =
            ProtectionLogic.remainingMs(
                applyAtWall, applyAtElapsed, bootAtSchedule, nowWall, nowElapsed, boot
            )
    }

    // ---------- الساعة الرتيبة ----------
    fun bootCount(ctx: Context): Int = try {
        Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (e: Exception) {
        -1
    }

    fun elapsedNow(): Long = SystemClock.elapsedRealtime()

    /** مرساة رتيبة لموعد بعد [delayMs] من الآن. */
    fun elapsedAfter(delayMs: Long): Long = elapsedNow() + delayMs

    /**
     * المتبقي لموعد جلسة: داخل نفس الإقلاع تحكم الساعة الرتيبة فلا يقصّره
     * تقديم ساعة الحائط؛ بعد إعادة تشغيل تُعتمد ساعة الحائط ثم يُعاد الختم.
     */
    fun sessionRemainingMs(
        ctx: Context, session: Session, wallEnd: Long, elapsedEnd: Long
    ): Long {
        if (wallEnd <= 0) return 0
        return ProtectionLogic.remainingMs(
            wallEnd, elapsedEnd, session.bootCount,
            System.currentTimeMillis(), elapsedNow(), bootCount(ctx)
        )
    }

    fun sessionDue(ctx: Context, session: Session, wallEnd: Long, elapsedEnd: Long): Boolean =
        wallEnd > 0 && sessionRemainingMs(ctx, session, wallEnd, elapsedEnd) <= 0

    fun emergencyActive(ctx: Context, session: Session): Boolean =
        session.emergencyUntil > 0 &&
            sessionRemainingMs(ctx, session, session.emergencyUntil, session.emergencyUntilElapsed) > 0

    /**
     * ختم/إعادة ختم المراسي الرتيبة لجلسة قائمة (ترقية قديمة أو بعد إعادة
     * تشغيل): المتبقي بحسب ساعة الحائط يتحول لموعد رتيب من الآن.
     */
    fun restampSession(ctx: Context, s: Session): Session {
        val boot = bootCount(ctx)
        val nowWall = System.currentTimeMillis()
        val nowElapsed = elapsedNow()
        fun stamp(wallEnd: Long, elapsedEnd: Long): Long = when {
            wallEnd <= 0 -> 0
            elapsedEnd > 0 && s.bootCount == boot -> elapsedEnd
            else -> nowElapsed + (wallEnd - nowWall).coerceAtLeast(0)
        }
        val stamped = s.copy(
            graceEndElapsed = stamp(s.graceEndAt, s.graceEndElapsed),
            prayEndElapsed = stamp(s.prayEndAt, s.prayEndElapsed),
            emergencyUntilElapsed = stamp(s.emergencyUntil, s.emergencyUntilElapsed),
            emergencyWaitEndElapsed = stamp(s.emergencyWaitEndAt, s.emergencyWaitEndElapsed),
            testEndElapsed = stamp(s.testEndAt, s.testEndElapsed),
            bootCount = boot
        )
        if (stamped != s) Store.saveSession(ctx, stamped)
        return stamped
    }

    /** جلسة جديدة بمراسي رتيبة لكل مواعيدها. */
    fun stampNewSession(ctx: Context, s: Session): Session {
        val boot = bootCount(ctx)
        val nowWall = System.currentTimeMillis()
        val nowElapsed = elapsedNow()
        fun stamp(wallEnd: Long): Long =
            if (wallEnd <= 0) 0 else nowElapsed + (wallEnd - nowWall).coerceAtLeast(0)
        return s.copy(
            graceEndElapsed = stamp(s.graceEndAt),
            prayEndElapsed = stamp(s.prayEndAt),
            emergencyUntilElapsed = stamp(s.emergencyUntil),
            emergencyWaitEndElapsed = stamp(s.emergencyWaitEndAt),
            testEndElapsed = stamp(s.testEndAt),
            bootCount = boot
        )
    }

    // ---------- سجل الحماية والتلاعب ----------
    private const val LOG_KEY = "protection_log"
    private const val THROTTLE_KEY = "protection_throttle"
    private const val LOG_MAX = 200

    data class LogEntry(val at: Long, val type: String, val detail: String)

    fun protectionLog(ctx: Context): List<LogEntry> {
        val raw = Store.prefs(ctx).getString(LOG_KEY, "") ?: ""
        return raw.split("\n").filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|", limit = 3)
            if (parts.size < 3) null
            else LogEntry(parts[0].toLongOrNull() ?: 0, parts[1], parts[2])
        }
    }

    /**
     * تسجيل حدث حماية. [throttleKey] يخنق التكرار (محاولات فتح محظور مثلًا)
     * حتى لا يفيض السجل. يعيد true إن سُجّل فعلًا.
     */
    fun log(
        ctx: Context, type: String, detail: String,
        throttleKey: String? = null, throttleWindowMs: Long = 5 * 60_000L
    ): Boolean {
        val now = System.currentTimeMillis()
        val p = Store.prefs(ctx)
        if (throttleKey != null) {
            val map = try {
                val obj = JSONObject(p.getString(THROTTLE_KEY, "{}") ?: "{}")
                val m = mutableMapOf<String, Long>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    m[k] = obj.optLong(k)
                }
                m
            } catch (e: Exception) {
                mutableMapOf()
            }
            map.entries.removeAll { now - it.value > 7L * 24 * 3600 * 1000 }
            if (!ProtectionLogic.shouldLog(map, throttleKey, now, throttleWindowMs)) {
                return false
            }
            map[throttleKey] = now
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            p.edit().putString(THROTTLE_KEY, obj.toString()).apply()
        }
        val cleanDetail = detail.replace("|", " ").replace("\n", " ").trim()
        val cleanType = type.replace("|", " ").replace("\n", " ").trim()
        val lines = ProtectionLogic.capLog(
            listOf("$now|$cleanType|$cleanDetail") +
                (p.getString(LOG_KEY, "") ?: "").split("\n").filter { it.isNotBlank() },
            LOG_MAX
        )
        p.edit().putString(LOG_KEY, lines.joinToString("\n")).apply()
        return true
    }

    // ---------- التغييرات المعلّقة (تخفيف بعد 24 ساعة) ----------
    private const val PENDING_KEY = "pending_changes"

    fun pendingChanges(ctx: Context): List<PendingChange> {
        val raw = Store.prefs(ctx).getString(PENDING_KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<PendingChange>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    PendingChange(
                        id = o.optString("id"),
                        kind = o.optString("kind"),
                        target = o.optString("target"),
                        value = o.optInt("value"),
                        label = o.optString("label"),
                        detail = o.optString("detail"),
                        applyAtWall = o.optLong("applyAtWall"),
                        applyAtElapsed = o.optLong("applyAtElapsed"),
                        bootAtSchedule = o.optInt("boot", -1)
                    )
                )
            }
            out.sortedBy { it.applyAtWall }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun savePending(ctx: Context, list: List<PendingChange>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject()
                    .put("id", c.id).put("kind", c.kind).put("target", c.target)
                    .put("value", c.value).put("label", c.label)
                    .put("detail", c.detail)
                    .put("applyAtWall", c.applyAtWall)
                    .put("applyAtElapsed", c.applyAtElapsed)
                    .put("boot", c.bootAtSchedule)
            )
        }
        Store.prefs(ctx).edit().putString(PENDING_KEY, arr.toString()).commit()
    }

    fun pendingFor(ctx: Context, kind: String, target: String): PendingChange? =
        pendingChanges(ctx).firstOrNull { it.kind == kind && it.target == target }

    /**
     * طلب تخفيف: يُحفظ معلّقًا 24 ساعة ولا يسري الآن أبدًا، حتى أثناء جلسة
     * قفل نشطة. طلب جديد لنفس البند بقيمة مختلفة يستبدل القديم بمهلة جديدة؛
     * نفس القيمة تبقي الموعد الأقدم.
     */
    fun requestWeakening(
        ctx: Context, kind: String, target: String, value: Int, label: String,
        detail: String = ""
    ): PendingChange {
        val existing = pendingFor(ctx, kind, target)
        if (existing != null && existing.value == value && existing.detail == detail) {
            return existing
        }
        val nowWall = System.currentTimeMillis()
        val change = PendingChange(
            id = "$kind:$target:${nowWall}",
            kind = kind, target = target, value = value, label = label, detail = detail,
            applyAtWall = nowWall + ProtectionLogic.WEAKENING_DELAY_MS,
            applyAtElapsed = elapsedAfter(ProtectionLogic.WEAKENING_DELAY_MS),
            bootAtSchedule = bootCount(ctx)
        )
        val list = pendingChanges(ctx)
            .filterNot { it.kind == kind && it.target == target } + change
        savePending(ctx, list)
        log(ctx, "تخفيف معلّق", "$label — يسري بعد 24 ساعة إن لم يُلغَ")
        Scheduler.scheduleAll(ctx)
        return change
    }

    fun cancelPending(ctx: Context, kind: String, target: String): Boolean {
        val existing = pendingFor(ctx, kind, target) ?: return false
        savePending(ctx, pendingChanges(ctx).filterNot { it.id == existing.id })
        log(ctx, "إلغاء تخفيف معلّق", existing.label)
        Scheduler.scheduleAll(ctx)
        return true
    }

    fun nextPendingApplyAt(ctx: Context): Long? =
        pendingChanges(ctx).minOfOrNull { it.applyAtWall }

    private fun applyChange(ctx: Context, c: PendingChange) {
        when (c.kind) {
            KIND_LOCK_OFF -> try {
                Store.setLockEnabled(ctx, Prayer.valueOf(c.target), false)
            } catch (e: Exception) { }
            KIND_BLOCK_REMOVE ->
                Store.setBlockedApps(ctx, Store.blockedApps(ctx) - c.target)
            KIND_GRACE_SET -> Store.setGraceMinutes(ctx, c.value)
            KIND_PRE_SET -> try {
                Store.setPreMinutes(ctx, Prayer.valueOf(c.target), c.value)
            } catch (e: Exception) { }
            KIND_WAKE_OFF -> Store.setWakeAlarm(ctx, false)
            KIND_ASR_SET -> Store.setAsrFactor(ctx, if (c.value == 2) 2 else 1)
            KIND_LOCATION_SET -> {
                val parts = c.detail.split(",")
                val lat = parts.getOrNull(0)?.toDoubleOrNull()
                val lng = parts.getOrNull(1)?.toDoubleOrNull()
                if (lat != null && lng != null) {
                    Store.setLocation(ctx, c.target, lat, lng)
                }
            }
            KIND_NIGHT_OFF -> Store.setCombinePair(ctx, null) // معلّق من إصدار قديم
            KIND_OFFSET_SET -> try {
                Store.setOffsetMinutes(ctx, Prayer.valueOf(c.target), c.value)
            } catch (e: Exception) { }
            KIND_DEVICE_ADMIN_OFF -> try {
                val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
                dpm?.removeActiveAdmin(deviceAdminComponent(ctx))
            } catch (e: Exception) { }
            KIND_METHOD_SET -> Store.setCalcMethod(ctx, CalcMethod.fromName(c.target))
            KIND_COMBINE_SET -> {
                val prayers = CombineLogic.prayersOf(c.detail)
                Store.setCombinePair(
                    ctx,
                    if (prayers.size == 2) prayers[0] to prayers[1] else null
                )
            }
            KIND_FOCUS_OFF -> Store.setFocusScheduleEnabled(ctx, false)
            KIND_FOCUS_SET -> Store.applyFocusScheduleEncoded(ctx, c.detail)
        }
    }

    /**
     * تطبيق المستحق من المعلّق + إنهاء «لا تراجع» المنقضي. يُستدعى من نبضة
     * الخدمة وفتح التطبيق ومنبه المعلّق وبعد الإقلاع. أثناء «لا تراجع»
     * لا يسري تعطيل قفل أي صلاة حتى ينتهي الوضع.
     */
    @Volatile
    private var applyingDue = false

    fun applyDue(ctx: Context) {
        if (applyingDue) return
        applyingDue = true
        try {
            applyDueInternal(ctx)
        } finally {
            applyingDue = false
        }
    }

    private fun applyDueInternal(ctx: Context) {
        checkNoRetreatExpiry(ctx)
        // لا تخفيف يسري في منتصف جلسة قفل حقيقية؛ يستحق بعد انتهائها
        val active = Store.session(ctx)
        if (active != null && !active.isTest) return
        val nowWall = System.currentTimeMillis()
        val nowElapsed = elapsedNow()
        val boot = bootCount(ctx)
        val nrActive = noRetreatActive(ctx)
        val pending = pendingChanges(ctx)
        val due = pending.filter { it.due(nowWall, nowElapsed, boot) }
            .filterNot {
                nrActive && (it.kind == KIND_LOCK_OFF ||
                    (it.kind == KIND_COMBINE_SET && it.detail != "NONE"))
            }
        if (due.isEmpty()) return
        for (c in due) {
            applyChange(ctx, c)
            log(ctx, "سريان تخفيف معلّق", c.label)
        }
        savePending(ctx, pending.filterNot { p -> due.any { it.id == p.id } })
        Scheduler.scheduleAll(ctx)
        Notif.refreshLive(ctx)
        PrayerWidgetProvider.refresh(ctx)
    }

    // ---------- الموقع وطريقة الحساب: تخفيف إن أخّرا المواقيت ----------
    /** أقصى تأخير لجلسات أسبوع قادم لو طُبّقت مواقيت مرشحة بدل الحالية. */
    private fun candidateDelayMinutes(
        ctx: Context,
        candidateTimes: (java.time.LocalDate) -> DayTimes
    ): Long {
        val today = java.time.LocalDate.now()
        val current = mutableListOf<java.time.LocalDateTime>()
        val candidate = mutableListOf<java.time.LocalDateTime>()
        for (d in 0..6) {
            val date = today.plusDays(d.toLong())
            current += Store.sessionsFor(ctx, date).map { it.second }
            val t = PrayerCalc.applyOffsets(
                candidateTimes(date),
                Prayer.values().associateWith { Store.offsetMinutes(ctx, it) }
            )
            candidate += CombineLogic.sessions(t, Store.combinePair(ctx))
                .map { it.second }
        }
        return LocationDelay.maxDelayMinutes(current, candidate)
    }

    fun locationDelayMinutes(ctx: Context, lat: Double, lng: Double): Long {
        val method = Store.calcMethod(ctx)
        return candidateDelayMinutes(ctx) { date ->
            val ishaMin = if (Hijri.isRamadan(date)) 120 else (method.ishaMinutes ?: 90)
            PrayerCalc.times(
                date, lat, lng, Store.tzOffsetHours(date),
                Store.asrFactor(ctx), ishaMin, method
            )
        }
    }

    fun methodDelayMinutes(ctx: Context, method: CalcMethod): Long =
        candidateDelayMinutes(ctx) { date ->
            val ishaMin = if (Hijri.isRamadan(date)) 120 else (method.ishaMinutes ?: 90)
            PrayerCalc.times(
                date, Store.getLat(ctx), Store.getLng(ctx), Store.tzOffsetHours(date),
                Store.asrFactor(ctx), ishaMin, method
            )
        }

    /**
     * تغيير طريقة الحساب: فوري إن لم يؤخر الجلسات أكثر من دقيقتين،
     * وإلا معلّق 24 ساعة مثل باقي التخفيفات. يعيد true إن سري فورًا.
     */
    fun requestMethodChange(ctx: Context, method: CalcMethod): Boolean {
        if (method == Store.calcMethod(ctx)) return true
        val delay = methodDelayMinutes(ctx, method)
        return if (delay <= 2) {
            cancelPending(ctx, KIND_METHOD_SET, method.name)
            Store.setCalcMethod(ctx, method)
            Scheduler.scheduleAll(ctx)
            Notif.refreshLive(ctx)
            PrayerWidgetProvider.refresh(ctx)
            true
        } else {
            requestWeakening(
                ctx, KIND_METHOD_SET, method.name, 0,
                "تغيير طريقة الحساب إلى ${method.arabic} " +
                    "(تؤخر بعض الصلوات حتى $delay دقيقة)"
            )
            false
        }
    }

    /** فوري إن لم يؤخر الجلسات أكثر من دقيقتين، وإلا معلّق 24 ساعة. */
    fun requestLocationChange(
        ctx: Context, name: String, lat: Double, lng: Double
    ): Boolean {
        val delay = locationDelayMinutes(ctx, lat, lng)
        return if (delay <= 2) {
            Store.setLocation(ctx, name, lat, lng)
            true
        } else {
            requestWeakening(
                ctx, KIND_LOCATION_SET, name, 0,
                "تغيير الموقع إلى $name (يؤخر بعض الصلوات حتى $delay دقيقة)",
                detail = "$lat,$lng"
            )
            false
        }
    }

    /** أقصى تأخير لجلسات أسبوع لو طُبّق جمع جديد بدل الحالي. */
    fun combineDelayMinutes(ctx: Context, pair: Pair<Prayer, Prayer>?): Long {
        val today = java.time.LocalDate.now()
        val current = mutableListOf<java.time.LocalDateTime>()
        val candidate = mutableListOf<java.time.LocalDateTime>()
        for (d in 0..6) {
            val date = today.plusDays(d.toLong())
            current += Store.sessionsFor(ctx, date).map { it.second }
            candidate += CombineLogic.sessions(Store.dayTimes(ctx, date), pair)
                .map { it.second }
        }
        return LocationDelay.maxDelayMinutes(current, candidate)
    }

    /**
     * تغيير جمع صلاة مع صلاة تانية: تفعيل الجمع يؤجل جلسة الأولى
     * فهو تخفيف معلّق 24 ساعة؛ إلغاؤه يعيد كل صلاة لتوقيتها ففوري.
     * يعيد true إن سري فورًا.
     */
    fun requestCombineChange(ctx: Context, pair: Pair<Prayer, Prayer>?): Boolean {
        if (pair == Store.combinePair(ctx)) return true
        val delay = combineDelayMinutes(ctx, pair)
        return if (delay <= 2) {
            Protection.pendingChanges(ctx)
                .filter { it.kind == KIND_COMBINE_SET }
                .forEach { cancelPending(ctx, it.kind, it.target) }
            Store.setCombinePair(ctx, pair)
            Scheduler.scheduleAll(ctx)
            Notif.refreshLive(ctx)
            PrayerWidgetProvider.refresh(ctx)
            true
        } else {
            val label = if (pair == null) {
                "إلغاء جمع الصلوات"
            } else {
                "جمع ${pair.first.arabic} مع ${pair.second.arabic} " +
                    "(تُؤجَّل ${pair.first.arabic} حتى ${pair.second.arabic})"
            }
            requestWeakening(
                ctx, KIND_COMBINE_SET, "combine", 0, label,
                detail = if (pair == null) "NONE"
                else CombineLogic.keyOf(pair.first, pair.second)
            )
            false
        }
    }

    // ---------- وضع «لا تراجع» ----------
    fun noRetreatState(ctx: Context): ProtectionLogic.NoRetreatState {
        val p = Store.prefs(ctx)
        return ProtectionLogic.NoRetreatState(
            startWall = p.getLong("nr_start", 0),
            startElapsed = p.getLong("nr_start_elapsed", 0),
            bootAtStart = p.getInt("nr_boot", -1),
            exitRequestedWall = p.getLong("nr_exit_req", 0),
            exitRequestedElapsed = p.getLong("nr_exit_req_elapsed", 0),
            bootAtExitRequest = p.getInt("nr_exit_boot", -1)
        )
    }

    fun noRetreatActive(ctx: Context): Boolean = ProtectionLogic.noRetreatActive(
        noRetreatState(ctx), System.currentTimeMillis(), elapsedNow(), bootCount(ctx)
    )

    fun noRetreatRemainingMs(ctx: Context): Long = ProtectionLogic.noRetreatRemainingMs(
        noRetreatState(ctx), System.currentTimeMillis(), elapsedNow(), bootCount(ctx)
    )

    fun startNoRetreat(ctx: Context) {
        Store.prefs(ctx).edit()
            .putLong("nr_start", System.currentTimeMillis())
            .putLong("nr_start_elapsed", elapsedNow())
            .putInt("nr_boot", bootCount(ctx))
            .remove("nr_exit_req").remove("nr_exit_req_elapsed").remove("nr_exit_boot")
            .commit()
        log(ctx, "بدء لا تراجع", "وضع «لا تراجع» 21 يومًا بدأ بتأكيد صريح")
        Notif.refreshLive(ctx)
    }

    fun requestNoRetreatExit(ctx: Context) {
        Store.prefs(ctx).edit()
            .putLong("nr_exit_req", System.currentTimeMillis())
            .putLong("nr_exit_req_elapsed", elapsedNow())
            .putInt("nr_exit_boot", bootCount(ctx))
            .apply()
        log(ctx, "طلب إنهاء لا تراجع", "بدأ انتظار 24 ساعة قبل الإنهاء المبكر")
    }

    fun cancelNoRetreatExitRequest(ctx: Context) {
        Store.prefs(ctx).edit()
            .remove("nr_exit_req").remove("nr_exit_req_elapsed").remove("nr_exit_boot")
            .commit()
        log(ctx, "إلغاء طلب إنهاء لا تراجع", "أُلغي طلب الإنهاء المبكر وبقي الوضع يعمل")
    }

    fun noRetreatExitReady(ctx: Context): Boolean = ProtectionLogic.noRetreatExitReady(
        noRetreatState(ctx), System.currentTimeMillis(), elapsedNow(), bootCount(ctx)
    )

    /** إنهاء فعلي: بعد انتظار الطلب، أو تلقائيًا بعد 21 يومًا. */
    fun finishNoRetreat(ctx: Context, automatic: Boolean): Boolean {
        val s = noRetreatState(ctx)
        if (!s.started) return false
        if (!automatic && !noRetreatExitReady(ctx)) return false
        Store.prefs(ctx).edit()
            .remove("nr_start").remove("nr_start_elapsed").remove("nr_boot")
            .remove("nr_exit_req").remove("nr_exit_req_elapsed").remove("nr_exit_boot")
            .commit()
        log(
            ctx, "انتهاء لا تراجع",
            if (automatic) "انتهى وضع «لا تراجع» تلقائيًا بعد 21 يومًا"
            else "أُنهي وضع «لا تراجع» مبكرًا بعد انتظار 24 ساعة"
        )
        Notif.refreshLive(ctx)
        return true
    }

    private fun checkNoRetreatExpiry(ctx: Context) {
        val s = noRetreatState(ctx)
        if (ProtectionLogic.noRetreatExpired(
                s, System.currentTimeMillis(), elapsedNow(), bootCount(ctx)
            )
        ) {
            finishNoRetreat(ctx, automatic = true)
        }
    }

    // ---------- مسؤول الجهاز (منع الحذف) ----------
    fun deviceAdminComponent(ctx: Context): ComponentName =
        ComponentName(ctx, GuardDeviceAdminReceiver::class.java)

    fun deviceAdminActive(ctx: Context): Boolean = try {
        val dpm = ctx.getSystemService(DevicePolicyManager::class.java)
        dpm?.isAdminActive(deviceAdminComponent(ctx)) == true
    } catch (e: Exception) {
        false
    }

    // ---------- مستمع الإشعارات ----------
    fun notificationListenerEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(
            ctx.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        val comp = ComponentName(ctx, GuardNotificationListener::class.java)
        return enabled.split(':').any {
            val cn = ComponentName.unflattenFromString(it)
            cn != null && cn.packageName == comp.packageName && cn.className == comp.className
        }
    }

    fun accessibilityEnabled(ctx: Context): Boolean {
        val enabled = Settings.Secure.getString(
            ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = "${ctx.packageName}/${GuardAccessibilityService::class.java.name}"
        val shortExpected = "${ctx.packageName}/.GuardAccessibilityService"
        return enabled.split(':').any { it == expected || it == shortExpected }
    }
}

/** فحص سلامة الحماية: حالة كل صلاحية/حماية، وكشف إلغاء ما كان مفعّلًا. */
object ProtectionHealth {

    data class Item(
        val key: String,
        val title: String,
        val desc: String,
        val granted: Boolean,
        val core: Boolean
    )

    fun items(ctx: Context): List<Item> {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val notifications = (nm?.areNotificationsEnabled() == true) &&
            (Build.VERSION.SDK_INT < 33 ||
                ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)
        val usage = usageAccessGranted(ctx)
        val exact = if (Build.VERSION.SDK_INT < 31) true
        else ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
        val fullScreen = if (Build.VERSION.SDK_INT < 34) true
        else nm?.canUseFullScreenIntent() == true
        val battery = ctx.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(ctx.packageName) == true

        return listOf(
            Item(
                "notifications", "الإشعارات",
                "تنبيه قبل الأذان وإشعار كامل الشاشة عند الأذان", notifications, true
            ),
            Item(
                "overlay", "الظهور فوق التطبيقات",
                "إظهار شاشة القفل فوق التطبيقات المحظورة",
                Settings.canDrawOverlays(ctx), true
            ),
            Item(
                "usage", "الوصول إلى بيانات الاستخدام",
                "معرفة التطبيق المفتوح الآن لحظره وقت الصلاة", usage, true
            ),
            Item(
                "exact", "المنبهات الدقيقة",
                "إطلاق الأذان والقفل في وقتهما تمامًا", exact, true
            ),
            Item(
                "fullscreen", "الإشعارات كاملة الشاشة",
                "إيقاظ الشاشة وعرض شاشة الصلاة عند الأذان", fullScreen, true
            ),
            Item(
                "battery", "استثناء البطارية",
                "منع النظام من قتل الحارس أثناء النوم الطويل", battery, true
            ),
            Item(
                "accessibility", "الحماية القصوى (إمكانية الوصول) — اختيارية",
                "ترصد اسم حزمة التطبيق الذي يفتح فقط، ولا تقرأ أي محتوى على الشاشة أبدًا. تمنع فتح المحظور والإعدادات أثناء القفل.",
                Protection.accessibilityEnabled(ctx), false
            ),
            Item(
                "device_admin", "منع حذف التطبيق (مسؤول الجهاز) — اختياري",
                "لا يُحذف حارس الصلاة ما دام مسؤول الجهاز مفعّلًا. يمكن إلغاؤه من إعدادات النظام خارج وقت القفل، ومن داخل التطبيق بعد 24 ساعة.",
                Protection.deviceAdminActive(ctx), false
            ),
            Item(
                "dnd", "وضع المسجد الصامت (عدم الإزعاج) — اختياري",
                "يجعل الجوال صامتًا من الأذان حتى إتمام الصلاة والأذكار ثم يعيد وضعه السابق. بدونه يعمل وضع الاهتزاز فقط.",
                MosqueMode.policyAccessGranted(ctx), false
            ),
            Item(
                "notif_listener", "كتم إشعارات المحظورة (مستمع الإشعارات) — اختياري",
                "يرصد اسم حزمة الإشعار فقط ولا يقرأ محتواه أبدًا، ويؤجل إشعارات التطبيقات المحظورة أثناء القفل. الهاتف والطوارئ وحارس الصلاة مستثناة دائمًا.",
                Protection.notificationListenerEnabled(ctx), false
            )
        )
    }

    fun usageAccessGranted(ctx: Context): Boolean {
        val appOps = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** صلاحيات جوهرية كانت مفعّلة يومًا ثم أُلغيت — تستحق إشعارًا ثابتًا. */
    fun missingCoreEverGranted(ctx: Context): List<Item> {
        val p = Store.prefs(ctx)
        return items(ctx).filter {
            it.core && !it.granted && p.getBoolean("perm_ever_${it.key}", false)
        }
    }

    /** كل ما كان مفعّلًا ثم فُقد، جوهرية واختيارية (كشف ما بعد التحديث). */
    fun missingEverGranted(ctx: Context): List<Item> {
        val p = Store.prefs(ctx)
        return items(ctx).filter {
            !it.granted && p.getBoolean("perm_ever_${it.key}", false)
        }
    }

    fun coreReady(ctx: Context): Boolean = items(ctx).all { !it.core || it.granted }

    /**
     * مقارنة بالحالة السابقة: تسجيل أي إلغاء في سجل الحماية، وإشعار ثابت
     * «الحماية ناقصة» حتى تعود الصلاحيات الجوهرية الملغاة. مخنوق داخليًا
     * حتى لا يزعج ولا يثقل نبضة الخدمة.
     */
    fun check(ctx: Context, force: Boolean = false) {
        val p = Store.prefs(ctx)
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong("perm_last_check", 0) < 30_000L) return
        p.edit().putLong("perm_last_check", now).apply()
        val e = p.edit()
        for (item in items(ctx)) {
            val lastKey = "perm_last_${item.key}"
            val was = if (p.contains(lastKey)) p.getBoolean(lastKey, false) else null
            if (item.granted) {
                e.putBoolean("perm_ever_${item.key}", true)
                if (was == false) {
                    Protection.log(ctx, "عودة صلاحية", "عادت صلاحية: ${item.title}")
                }
            } else if (was == true) {
                Protection.log(
                    ctx, "إلغاء صلاحية",
                    "أُلغيت صلاحية كانت مفعّلة: ${item.title}"
                )
            }
            e.putBoolean(lastKey, item.granted)
        }
        e.apply()
        val missing = missingEverGranted(ctx)
        if (missing.isNotEmpty()) {
            Notif.protectionMissing(ctx, missing.map { it.title })
        } else {
            Notif.cancelProtectionMissing(ctx)
        }
    }

    /** Intent إصلاح لعنصر ناقص (يُفتح من الواجهة). */
    fun fixIntent(ctx: Context, key: String): Intent? = when (key) {
        "notifications" -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        "overlay" -> Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${ctx.packageName}")
        )
        "usage" -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        "exact" -> if (Build.VERSION.SDK_INT >= 31) Intent(
            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.parse("package:${ctx.packageName}")
        ) else null
        "fullscreen" -> if (Build.VERSION.SDK_INT >= 34) Intent(
            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
            Uri.parse("package:${ctx.packageName}")
        ) else null
        "battery" -> Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${ctx.packageName}")
        )
        "dnd" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        "notif_listener" -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        "device_admin" -> Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(
                DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                Protection.deviceAdminComponent(ctx)
            )
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "منع حذف حارس الصلاة حتى لا يُزال في لحظة كسل. لا سياسات أخرى: لا قفل جهاز ولا مسح بيانات ولا كلمة مرور."
            )
        else -> null
    }
}

/** مقارنة نقية لأزمنة الجلسات قبل/بعد تغيير الموقع. */
object LocationDelay {
    fun maxDelayMinutes(
        current: List<java.time.LocalDateTime>,
        candidate: List<java.time.LocalDateTime>
    ): Long {
        if (current.isEmpty() || candidate.isEmpty()) return 0
        val cur = current.sorted()
        val cand = candidate.sorted()
        var max = Long.MIN_VALUE
        for (i in cur.indices) {
            val other = cand.getOrNull(i) ?: break
            val delay = java.time.Duration.between(cur[i], other).toMinutes()
            if (delay > max) max = delay
        }
        return if (max == Long.MIN_VALUE) 0 else max
    }
}
