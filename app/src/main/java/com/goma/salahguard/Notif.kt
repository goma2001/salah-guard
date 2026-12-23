/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

object Notif {
    private var streakCacheKey: String? = null
    private var streakCacheValue: Int = 0

    /** سلسلة مخزنة مؤقتًا: لا إعادة حساب مواقيت أيام كثيرة كل نبضة. */
    fun cachedStreak(ctx: Context): Int {
        val key = "${java.time.LocalDate.now()}|" +
            "${Store.completedSet(ctx).size}|${Store.firstDate(ctx)}|" +
            "${Store.combinePair(ctx)}"
        if (key != streakCacheKey) {
            streakCacheKey = key
            streakCacheValue = Store.streak(ctx)
        }
        return streakCacheValue
    }

    const val CH_ALERTS = "prayer_alerts"
    const val CH_REMINDERS = "prayer_reminders"
    const val CH_SERVICE = "guard_service"

    const val ID_PRE = 1001
    const val ID_ADHAN = 1002
    const val ID_REPEAT = 1003
    const val ID_SERVICE = 1004
    const val ID_INFO = 1005
    const val ID_PROTECTION = 1006
    const val ID_UPDATE = 1007

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH_ALERTS) == null) {
            val alarmUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val ch = NotificationChannel(
                CH_ALERTS, "تنبيهات الصلاة والقفل", NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "أذان وتنبيه كامل الشاشة عند دخول وقت الصلاة"
                setSound(
                    alarmUri,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 900)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CH_REMINDERS) == null) {
            val ch = NotificationChannel(
                CH_REMINDERS, "تذكيرات قبل الصلاة", NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "تذكير قبل الأذان بعشر دقائق"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
        if (nm.getNotificationChannel(CH_SERVICE) == null) {
            val ch = NotificationChannel(
                CH_SERVICE, "خدمة الحارس", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "إشعار ثابت أثناء عمل قفل الصلاة" }
            nm.createNotificationChannel(ch)
        }
    }

    private fun lockPendingIntent(ctx: Context, requestCode: Int): PendingIntent {
        val intent = Intent(ctx, LockActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(
            ctx, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun preReminder(ctx: Context, prayerTitle: String, minutes: Int = 10) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("باقي $minutes دقيقة على صلاة $prayerTitle")
            .setContentText("جهّز نفسك وتوضأ، وسيُقفل الجوال عند الأذان حتى تصلي وتقرأ الأذكار.")
            .setStyle(Notification.BigTextStyle().bigText(
                "جهّز نفسك وتوضأ، وسيُقفل الجوال عند الأذان حتى تصلي وتقرأ الأذكار."))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, 2001, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        nm.notify(ID_PRE, n)
    }

    /** إشعار كامل الشاشة عند الأذان/التكرار مع صوت تنبيه واهتزاز. */
    fun fullScreenAlert(ctx: Context, title: String, text: String, repeat: Boolean = false) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val pi = lockPendingIntent(ctx, if (repeat) 2003 else 2002)
        val n = Notification.Builder(ctx, CH_ALERTS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setDeleteIntent(deleteIntent(ctx, if (repeat) ID_REPEAT else ID_ADHAN))
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .build()
        nm.notify(if (repeat) ID_REPEAT else ID_ADHAN, n)
        vibrate(ctx, longArrayOf(0, 700, 300, 700, 300, 1000))
    }

    fun info(ctx: Context, title: String, text: String) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        nm.notify(ID_INFO, n)
    }

    /** تذكير اختياري (كهف/صيام/قيام/تراويح). */
    fun reminder(ctx: Context, title: String, text: String) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, 2006, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        nm.notify(ID_INFO + 7, n)
        vibrate(ctx, longArrayOf(0, 250, 150, 250))
    }

    /**
     * إشعار ثابت «الحماية ناقصة» عند إلغاء صلاحية جوهرية كانت مفعّلة،
     * يبقى حتى تعود — دون تنبيه متكرر (onlyAlertOnce).
     */
    fun protectionMissing(ctx: Context, missingTitles: List<String>) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val text = "أُلغيت صلاحيات جوهرية: ${missingTitles.joinToString("، ")}. " +
            "افتح حارس الصلاة ← الإعدادات ← سلامة الحماية وأعد تفعيلها."
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("الحماية ناقصة — حارس الصلاة")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setDeleteIntent(deleteIntent(ctx, ID_PROTECTION))
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, 2007, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        nm.notify(ID_PROTECTION, n)
    }

    /** إشعار «في تحديث جديد» مرة واحدة لكل إصدار، يفتح التطبيق عند الضغط. */
    fun updateAvailable(ctx: Context, version: String) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val text = "إصدار جديد من حارس الصلاة ($version) متاح. " +
            "افتح التطبيق لقراءة ملاحظات الإصدار والتنزيل إن أردت — " +
            "لا يُثبَّت شيء دون ضغطتك."
        val n = Notification.Builder(ctx, CH_REMINDERS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("في تحديث جديد — حارس الصلاة $version")
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    ctx, 2008, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            .build()
        nm.notify(ID_UPDATE, n)
    }

    fun cancelProtectionMissing(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(ID_PROTECTION)
    }

    fun cancelAlerts(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(ID_ADHAN)
        nm.cancel(ID_REPEAT)
    }

    fun serviceNotification(ctx: Context, text: String): Notification {
        ensureChannels(ctx)
        return Notification.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("حارس الصلاة")
            .setContentText(text)
            .setOngoing(true)
            .setAutoCancel(false)
            .setDeleteIntent(deleteIntent(ctx, ID_SERVICE))
            .setContentIntent(lockPendingIntent(ctx, 2004))
            .build()
    }

    const val ACTION_NOTIF_DISMISSED = "com.goma.salahguard.NOTIF_DISMISSED"
    const val ACTION_OPEN_LOCK = "com.goma.salahguard.OPEN_LOCK"
    const val ACTION_PRAY_NOW = "com.goma.salahguard.PRAY_NOW"
    const val ACTION_OPEN_APP = "com.goma.salahguard.OPEN_APP"
    const val ACTION_AWAKE = "com.goma.salahguard.AWAKE"
    const val ACTION_STOP_ADHAN = "com.goma.salahguard.STOP_ADHAN"

    /**
     * نية الحذف: أندرويد 14+ وبعض واجهات HONOR يسمحان بسحب حتى إشعارات
     * الخدمة الأمامية الدائمة. عند السحب يصلنا هذا البث فنعيد نشر الإشعار
     * فورًا ونسجّل المحاولة — فلا يختفي الإشعار الحي إلا بحذف التطبيق
     * أو إلغاء إذن الإشعارات من النظام (حد منصة لا يملكه أي تطبيق).
     */
    fun deleteIntent(ctx: Context, notifId: Int): PendingIntent {
        val intent = Intent(ctx, NotificationActionReceiver::class.java)
            .setAction(ACTION_NOTIF_DISMISSED)
            .putExtra("notif_id", notifId)
        return PendingIntent.getBroadcast(
            ctx, 4000 + notifId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionIntent(ctx: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(ctx, NotificationActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            ctx, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * الإشعار الحي الدائم: لا يُمسح بالسحب، يعرض الصلاة القادمة ووقتها
     * وعدّادًا تنازليًا حيًا (chronometer) وحالة اليوم والسلسلة،
     * وأثناء القفل يعرض الحالة الحية مع أزرار إجراءات وشريط تقدم.
     * يظهر على شاشة القفل (VISIBILITY_PUBLIC).
     */
    fun liveNotification(ctx: Context): Notification {
        ensureChannels(ctx)
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val doneToday = Store.dayDoneCount(ctx, today)
        // المقام هو المحسوب بعد التفعيل فقط، فلا يظهر «0 من 5» يوم التثبيت
        val countedToday = Store.countedCount(ctx, today)
        val todayText = if (countedToday == 0) "يبدأ العد من الصلاة القادمة"
        else "اليوم $doneToday من $countedToday"
        val streak = cachedStreak(ctx)
        val s = Store.session(ctx)

        val builder = Notification.Builder(ctx, CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setAutoCancel(false)
            .setDeleteIntent(deleteIntent(ctx, ID_SERVICE))
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(true)

        if (s == null) {
            // الحالة العادية: الصلاة القادمة + عدّاد حي + حالة اليوم والسلسلة
            val next = nextSession(ctx)
            if (next != null) {
                val (key, time) = next
                val adhanAt = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                val remain = adhanAt - now
                builder
                    .setContentTitle(
                        "الصلاة القادمة: ${Store.sessionTitle(key)} " +
                            Ui.fmtTime12(time.hour, time.minute)
                    )
                    .setContentText(
                        "باقي ${Ui.fmtCountdown(remain)} على الأذان • " +
                            "$todayText • سلسلة $streak يوم"
                    )
                    .setSubText(
                        if (Protection.noRetreatActive(ctx)) {
                            val d = (Protection.noRetreatRemainingMs(ctx) / 86_400_000L)
                                .toInt() + 1
                            "لا تراجع: متبقي $d يوم • ${Hijri.format(today)}"
                        } else {
                            "حارس الصلاة يعمل • ${Hijri.format(today)}"
                        }
                    )
                    .setWhen(adhanAt)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setProgress(countedToday.coerceAtLeast(1), doneToday, false)
                    .setStyle(
                        Notification.BigTextStyle().bigText(
                            "باقي ${Ui.fmtCountdown(remain)} على الأذان • " +
                                "$todayText • سلسلة $streak يوم • ${Hijri.format(today)}" +
                                ramadanCountdownText(ctx).let {
                                    if (it.isBlank()) "" else " • $it"
                                } +
                                if (Store.focusActive(ctx)) {
                                    " • وضع التركيز يعمل: التطبيقات المشتتة مقفولة"
                                } else ""
                        )
                    )
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setContentIntent(
                        PendingIntent.getActivity(
                            ctx, 2005, Intent(ctx, MainActivity::class.java),
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                    )
                    .addAction(
                        Notification.Action.Builder(
                            null, "فتح الحارس", actionIntent(ctx, ACTION_OPEN_APP, 3001)
                        ).build()
                    )
            } else {
                builder
                    .setContentTitle("حارس الصلاة يعمل")
                    .setContentText("$todayText • سلسلة $streak يوم")
                    .setOngoing(true)
            }
            return builder.build()
        }

        // أثناء القفل: الحالة الحية
        builder.setCategory(Notification.CATEGORY_ALARM)
        builder.setContentIntent(lockPendingIntent(ctx, 2004))
        when (s.phase) {
            Phase.GRACE -> {
                val total = Store.graceMinutes(ctx) * 60_000L
                val remain = Protection.sessionRemainingMs(ctx, s, s.graceEndAt, s.graceEndElapsed)
                builder
                    .setContentTitle("صلاة ${s.title} — مهلة الوضوء")
                    .setContentText(
                        "متبقي ${Ui.fmtCountdown(remain)} من المهلة • $todayText"
                    )
                    .setSubText("الجوال مقفول حتى الصلاة والأذكار")
                    .setWhen(now + remain)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setProgress(100, ((total - remain) * 100 / total.coerceAtLeast(1)).toInt(), false)
                if (Store.wakePending(ctx)) {
                    builder.addAction(
                        Notification.Action.Builder(
                            null, "صحيت", actionIntent(ctx, ACTION_AWAKE, 3004)
                        ).build()
                    )
                }
                builder
                    .addAction(
                        Notification.Action.Builder(
                            null, "هقوم أتوضى", actionIntent(ctx, ACTION_OPEN_LOCK, 3002)
                        ).build()
                    )
                    .addAction(
                        Notification.Action.Builder(
                            null, "هصلي دلوقتي", actionIntent(ctx, ACTION_PRAY_NOW, 3003)
                        ).build()
                    )
            }
            Phase.STRICT -> {
                builder
                    .setContentTitle("صلاة ${s.title} — القفل الصارم يعمل")
                    .setContentText("قوم صلِّ دلوقتي • $todayText • سلسلة $streak يوم")
                    .setSubText("لن يُفتح الجوال قبل الصلاة والأذكار")
                    .setProgress(100, 100, false)
                    .addAction(
                        Notification.Action.Builder(
                            null, "هصلي دلوقتي", actionIntent(ctx, ACTION_PRAY_NOW, 3003)
                        ).build()
                    )
                    .addAction(
                        Notification.Action.Builder(
                            null, "شاشة الصلاة", actionIntent(ctx, ACTION_OPEN_LOCK, 3002)
                        ).build()
                    )
            }
            Phase.PRAYING -> {
                val total = s.minPrayMinutes * 60_000L
                val remain = Protection.sessionRemainingMs(ctx, s, s.prayEndAt, s.prayEndElapsed)
                builder
                    .setContentTitle("صلاة ${s.title} — أنت في الصلاة")
                    .setContentText("متبقي ${Ui.fmtCountdown(remain)} ثم أذكار ما بعد الصلاة")
                    .setSubText("اترك الجوال وصلِّ بخشوع")
                    .setWhen(now + remain)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setProgress(100, ((total - remain) * 100 / total.coerceAtLeast(1)).toInt(), false)
                    .addAction(
                        Notification.Action.Builder(
                            null, "شاشة الصلاة", actionIntent(ctx, ACTION_OPEN_LOCK, 3002)
                        ).build()
                    )
            }
            Phase.ADHKAR -> {
                val list = AdhkarData.AFTER_PRAYER
                val totalUnits = list.sumOf { it.target }
                val doneUnits = list.take(s.adhkarIndex).sumOf { it.target } + s.adhkarCount
                val current = list.getOrNull(s.adhkarIndex)
                builder
                    .setContentTitle("أذكار ما بعد صلاة ${s.title}")
                    .setContentText(
                        "الذكر ${s.adhkarIndex + 1} من ${list.size}" +
                            (if (current != null) " — ${current.title} ${s.adhkarCount}/${current.target}" else "") +
                            " • يُفتح الجوال بإتمامها"
                    )
                    .setSubText("تقدم الأذكار")
                    .setProgress(totalUnits, doneUnits, false)
                    .addAction(
                        Notification.Action.Builder(
                            null, "إكمال الأذكار", actionIntent(ctx, ACTION_OPEN_LOCK, 3002)
                        ).build()
                    )
            }
            Phase.TEST -> {
                val remain = Protection.sessionRemainingMs(ctx, s, s.testEndAt, s.testEndElapsed)
                builder
                    .setContentTitle("تجربة القفل تعمل")
                    .setContentText("متبقي ${Ui.fmtCountdown(remain)} — جرّب فتح تطبيق محظور")
                    .setWhen(now + remain)
                    .setUsesChronometer(true)
                    .setChronometerCountDown(true)
                    .setProgress(60, (60 - remain / 1000).toInt().coerceIn(0, 60), false)
                    .addAction(
                        Notification.Action.Builder(
                            null, "شاشة التجربة", actionIntent(ctx, ACTION_OPEN_LOCK, 3002)
                        ).build()
                    )
            }
        }
        val iqamaAt = MosqueMode.iqamaAt(ctx, s)
        if (iqamaAt > 0 && (s.phase == Phase.GRACE || s.phase == Phase.STRICT)) {
            val iqamaRemain = iqamaAt - now
            builder.setSubText(
                if (iqamaRemain > 0) {
                    "الإقامة بعد ${Ui.fmtCountdown(iqamaRemain)}"
                } else {
                    "حان وقت الإقامة"
                }
            )
        }
        if (AdhanPlayer.isPlaying()) {
            builder.addAction(
                Notification.Action.Builder(
                    null, "إيقاف الأذان", actionIntent(ctx, ACTION_STOP_ADHAN, 3005)
                ).build()
            )
        }
        if (Protection.emergencyActive(ctx, s)) {
            val emRemain = Protection.sessionRemainingMs(
                ctx, s, s.emergencyUntil, s.emergencyUntilElapsed
            )
            builder.setSubText("خروج طوارئ: يُعاد القفل بعد ${Ui.fmtCountdown(emRemain)}")
        }
        return builder.build()
    }

    /** توقيع نصي لمعرفة هل تغيّر محتوى الإشعار الحي فيستحق التحديث. */
    fun liveSignature(ctx: Context): String {
        val now = System.currentTimeMillis()
        val s = Store.session(ctx)
        val today = LocalDate.now()
        val nrDays = if (Protection.noRetreatActive(ctx)) {
            (Protection.noRetreatRemainingMs(ctx) / 86_400_000L).toInt()
        } else -1
        val base = "${Store.dayDoneCount(ctx, today)}/${Store.countedCount(ctx, today)}|" +
            "${cachedStreak(ctx)}|${Store.wakePending(ctx)}|${Hijri.format(today)}|nr$nrDays|" +
            "focus${Store.focusActive(ctx)}|adhan${AdhanPlayer.isPlaying()}|" +
            "ram${ramadanCountdownText(ctx).hashCode() / 60}"
        if (s == null) {
            val next = nextSession(ctx) ?: return "none|$base"
            val adhanAt = next.second.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val remainSec = (adhanAt - now) / 1000
            // كل ثانية في آخر 10 دقائق، وكل دقيقة قبل ذلك
            val bucket = if (remainSec <= 600) remainSec else remainSec / 60
            return "next|${next.first}|$bucket|$base"
        }
        return when (s.phase) {
            Phase.GRACE -> "grace|${
                Protection.sessionRemainingMs(ctx, s, s.graceEndAt, s.graceEndElapsed) / 1000
            }|$base"
            Phase.STRICT -> "strict|${s.prayerKey}|$base"
            Phase.PRAYING -> "praying|${
                Protection.sessionRemainingMs(ctx, s, s.prayEndAt, s.prayEndElapsed) / 1000
            }|$base"
            Phase.ADHKAR -> "adhkar|${s.adhkarIndex}|${s.adhkarCount}|$base"
            Phase.TEST -> "test|${
                Protection.sessionRemainingMs(ctx, s, s.testEndAt, s.testEndElapsed) / 1000
            }|$base"
        }
    }

    /**
     * نص عدّاد رمضان للإشعار الحي والرئيسية: قبل المغرب عدّاد الإفطار،
     * وبعده عدّاد السحور حتى فجر الغد. فارغ خارج رمضان.
     */
    fun ramadanCountdownText(ctx: Context): String {
        val now = LocalDateTime.now()
        val today = LocalDate.now()
        if (!Hijri.isRamadan(today) && !Hijri.isRamadan(today.plusDays(1))) return ""
        val times = Store.dayTimes(ctx, today)
        return when {
            Hijri.isRamadan(today) && now.isBefore(times.maghrib) -> {
                val ms = java.time.Duration.between(now, times.maghrib).toMillis()
                "رمضان ${RamadanLogic.hijriDay(today)} — باقي ${Ui.fmtCountdown(ms)} على الإفطار"
            }
            Hijri.isRamadan(today.plusDays(1)) -> {
                val fajrTomorrow = Store.dayTimes(ctx, today.plusDays(1)).fajr
                if (now.isBefore(fajrTomorrow)) {
                    val ms = java.time.Duration.between(now, fajrTomorrow).toMillis()
                    "باقي ${Ui.fmtCountdown(ms)} على السحور وفجر " +
                        "${RamadanLogic.hijriDay(today.plusDays(1))} رمضان"
                } else ""
            }
            else -> ""
        }
    }

    fun nextSession(ctx: Context): Pair<String, LocalDateTime>? {
        val now = LocalDateTime.now()
        for (offset in 0..1) {
            val date = LocalDate.now().plusDays(offset.toLong())
            for ((key, time) in Store.sessionsFor(ctx, date)) {
                if (time.isAfter(now)) return key to time
            }
        }
        return null
    }

    /** تحديث الإشعار الحي فورًا (من المنبهات وأزرار الإجراءات). */
    fun refreshLive(ctx: Context) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(ID_SERVICE, liveNotification(ctx))
        } catch (e: Exception) { }
    }

    fun vibrate(ctx: Context, pattern: LongArray) {
        try {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
                val vm = ctx.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } catch (e: Exception) { /* الاهتزاز تحسين لا أكثر */ }
    }

    fun vibrateShort(ctx: Context) = vibrate(ctx, longArrayOf(0, 40))
}
