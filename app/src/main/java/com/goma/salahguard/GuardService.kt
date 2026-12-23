/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout

/**
 * خدمة أمامية دائمة تحمل الإشعار الحي (الصلاة القادمة وعدّادها وحالة اليوم)،
 * وأثناء جلسة القفل ترصد التطبيق الأمامي عبر Usage Access، فإذا كان محظورًا
 * تُظهر طبقة قفل فوقه وتفتح شاشة الصلاة فورًا، ويعرض الإشعار الحالة الحية.
 * تحديث الإشعار: كل دقيقة عادة، وكل ثانية في آخر 10 دقائق قبل الأذان وأثناء القفل.
 */
class GuardService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private var lastLaunchAt = 0L
    private var running = false
    private var lastSignature = ""
    private var wakePlayer: MediaPlayer? = null
    private var lastWakeVibrate = 0L
    private var prevForeground: String? = null
    private var lastProtectionCheck = 0L
    private var lastNotifPresenceCheck = 0L

    /** إعادة قفل فورية عند فتح الشاشة أثناء جلسة. */
    private val userPresentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val s = Store.session(context) ?: return
            if (s.isTest || Protection.emergencyActive(context, s)) return
            launchLock()
        }
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            val delay = tick()
            handler.postDelayed(this, delay)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notif.ensureChannels(this)
        Preservation.ensurePreserved(this)
        try {
            registerReceiver(
                userPresentReceiver, IntentFilter(Intent.ACTION_USER_PRESENT)
            )
        } catch (e: Exception) { }
        Store.session(this)?.let { Protection.restampSession(this, it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    Notif.ID_SERVICE, Notif.liveNotification(this),
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(Notif.ID_SERVICE, Notif.liveNotification(this))
            }
            lastSignature = Notif.liveSignature(this)
        } catch (e: Exception) {
            // رفض النظام الخدمة الأمامية: انشر الإشعار الحي مباشرة وأوقف
            // الخدمة حتى لا يقتلها النظام بلا إشعار؛ نبضة الدقيقة تحييها.
            Notif.refreshLive(this)
            Scheduler.scheduleLiveTick(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running) {
            running = true
            handler.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(userPresentReceiver) } catch (e: Exception) { }
        running = false
        handler.removeCallbacks(loop)
        stopWakePlayer()
        removeOverlay()
        super.onDestroy()
    }

    /**
     * منبّه الإيقاظ المتدرج: صوت منبه يتصاعد واهتزاز متكرر حتى يضغط
     * المستخدم «صحيت» (أو يبدأ الصلاة)، وبحد أقصى 10 دقائق.
     */
    private fun manageWakeAlarm(s: Session?, now: Long) {
        val active = s != null && !s.isTest && Store.wakePending(this) &&
            (s.phase == Phase.GRACE || s.phase == Phase.STRICT) &&
            !Protection.emergencyActive(this, s)
        if (!active) {
            stopWakePlayer()
            return
        }
        val wakeElapsed = Store.wakeElapsedMs(this)
        if (wakeElapsed > 10 * 60_000L) {
            Store.setWakePending(this, false)
            stopWakePlayer()
            Notif.refreshLive(this)
            return
        }
        if (AdhanPlayer.isPlaying()) {
            // الأذان بصوت المستخدم يعمل؛ منبّه الإيقاظ يهتز فقط حتى ينتهي
            stopWakePlayer()
            if (now - lastWakeVibrate > 2500) {
                lastWakeVibrate = now
                Notif.vibrate(this, longArrayOf(0, 500, 200, 500))
            }
            return
        }
        if (wakePlayer == null) {
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                wakePlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(this@GuardService, uri)
                    isLooping = true
                    prepare()
                    setVolume(0.15f, 0.15f)
                    start()
                }
            } catch (e: Exception) {
                wakePlayer = null
            }
        }
        // تصعيد الصوت تدريجيًا خلال دقيقتين (بساعة رتيبة)
        val elapsed = wakeElapsed
        val vol = (0.15f + 0.85f * (elapsed / 120_000f)).coerceIn(0.15f, 1f)
        try { wakePlayer?.setVolume(vol, vol) } catch (e: Exception) { }
        if (now - lastWakeVibrate > 2500) {
            lastWakeVibrate = now
            Notif.vibrate(this, longArrayOf(0, 500, 200, 500))
        }
    }

    private fun stopWakePlayer() {
        try {
            wakePlayer?.stop()
            wakePlayer?.release()
        } catch (e: Exception) { }
        wakePlayer = null
    }

    /** يعيد التأخير حتى النبضة التالية حسب الحالة (حفاظًا على البطارية). */
    private fun tick(): Long {
        val now = System.currentTimeMillis()
        // تطبيق المستحق وفحص إلغاء الصلاحيات (مخنوق حتى لا يثقل النبضة)
        if (now - lastProtectionCheck > 30_000L) {
            lastProtectionCheck = now
            Protection.applyDue(this)
            ProtectionHealth.check(this)
        }
        var s = Store.session(this)?.let { Protection.restampSession(this, it) }

        // انتقالات زمنية احتياطية إن تأخر منبه
        if (s != null) {
            when {
                s.phase == Phase.GRACE &&
                    Protection.sessionDue(this, s, s.graceEndAt, s.graceEndElapsed) -> {
                    Store.saveSession(this, s.copy(phase = Phase.STRICT))
                    Scheduler.scheduleSessionAlarms(this)
                    s = Store.session(this)
                }
                s.phase == Phase.PRAYING &&
                    Protection.sessionDue(this, s, s.prayEndAt, s.prayEndElapsed) -> {
                    Store.saveSession(
                        this, s.copy(phase = Phase.ADHKAR, adhkarIndex = 0, adhkarCount = 0)
                    )
                    launchLock()
                    s = Store.session(this)
                }
                s.isTest &&
                    Protection.sessionDue(this, s, s.testEndAt, s.testEndElapsed) -> {
                    Store.saveSession(this, null)
                    Notif.cancelAlerts(this)
                    Scheduler.scheduleAll(this)
                    Scheduler.maybeStartOverdueSession(this)
                    s = Store.session(this)
                }
            }
        }

        // تحديث الإشعار الحي عند تغيّر محتواه فقط
        val signature = Notif.liveSignature(this)
        if (signature != lastSignature) {
            lastSignature = signature
            Notif.refreshLive(this)
            PrayerWidgetProvider.refresh(this)
        }
        // ثبات الإشعار الحي: إن سحبه المستخدم (أندرويد 14+/HONOR) ولم يصل
        // بث الحذف لأي سبب، تكتشف النبضة غيابه خلال ثوانٍ وتعيد نشره.
        if (now - lastNotifPresenceCheck > 5_000L) {
            lastNotifPresenceCheck = now
            try {
                val nm = getSystemService(android.app.NotificationManager::class.java)
                val present = nm?.activeNotifications?.any {
                    it.id == Notif.ID_SERVICE
                } == true
                if (!present && nm?.areNotificationsEnabled() == true) {
                    Protection.log(
                        this, "غياب الإشعار الحي",
                        "اختفى الإشعار الحي الدائم وأعادته نبضة الخدمة",
                        throttleKey = "live_notif_missing"
                    )
                    lastSignature = Notif.liveSignature(this)
                    Notif.refreshLive(this)
                }
            } catch (e: Exception) { }
        }

        manageWakeAlarm(s, now)
        MosqueMode.restoreIfNoSession(this)
        Store.clearFocusManualIfExpired(this)

        if (s == null) {
            // وضع التركيز خارج أوقات الصلاة: حظر المشتتة والإعدادات فقط،
            // والصلاة أولى دائمًا فلا يعمل أثناء جلسة صلاة أصلًا
            if (Store.focusActive(this)) {
                val fgFocus = foregroundPackage()
                if (fgFocus != null) prevForeground = fgFocus
                if (GuardLogic.shouldBlockFocus(this, fgFocus)) {
                    Protection.log(
                        this, "محاولة فتح أثناء التركيز",
                        "محاولة فتح تطبيق محظور ($fgFocus) أثناء وضع التركيز",
                        throttleKey = "focus_attempt:$fgFocus"
                    )
                    showFocusOverlay()
                    if (now - lastLaunchAt > 3000) {
                        lastLaunchAt = now
                        try {
                            startActivity(
                                Intent(this, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                                }
                            )
                        } catch (e: Exception) { }
                    }
                } else {
                    removeOverlay()
                }
                return 700L
            }
            removeOverlay()
            // نبضة على رأس الدقيقة التالية، أو كل ثانية في آخر 10 دقائق قبل الأذان
            val next = Notif.nextSession(this)
            val remainMs = if (next != null) {
                next.second.atZone(java.time.ZoneId.systemDefault())
                    .toInstant().toEpochMilli() - now
            } else Long.MAX_VALUE
            return if (remainMs <= 10 * 60_000L) 1000L
            else (60_000L - (now % 60_000L) + 50L).coerceIn(1000L, 60_050L)
        }

        if (Protection.emergencyActive(this, s)) {
            removeOverlay()
            return 1000L
        }

        val fg = foregroundPackage()
        // انتهاء مكالمة/مغادرة واجهة الهاتف أثناء جلسة: إعادة قفل فورية
        val prev = prevForeground
        if (prev != null && fg != null && fg != prev &&
            GuardLogic.isPhonePackage(prev) &&
            !GuardLogic.isAlwaysAllowed(this, fg)
        ) {
            launchLock()
        }
        if (fg != null) prevForeground = fg
        if (GuardLogic.shouldBlock(this, fg, s)) {
            if (fg != null) {
                Protection.log(
                    this, "محاولة فتح أثناء القفل",
                    if (GuardLogic.isSystemEscapePackage(fg)) {
                        "محاولة فتح الإعدادات/مثبّت الحزم أثناء قفل صلاة ${s.title}"
                    } else {
                        "محاولة فتح تطبيق محظور ($fg) أثناء قفل صلاة ${s.title}"
                    },
                    throttleKey = "attempt:$fg"
                )
            }
            showOverlay(s)
            if (now - lastLaunchAt > 2000) {
                lastLaunchAt = now
                launchLock()
            }
        } else {
            removeOverlay()
        }
        // أثناء القفل: رصد سريع للتطبيق الأمامي وتحديث حي كل ثانية
        return 700L
    }

    private fun foregroundPackage(): String? {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val events = try {
            usm.queryEvents(now - 5_000, now)
        } catch (e: Exception) {
            return null
        }
        val event = UsageEvents.Event()
        var lastPkg: String? = null
        var lastTime = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            ) {
                if (event.timeStamp >= lastTime) {
                    lastTime = event.timeStamp
                    lastPkg = event.packageName
                }
            }
        }
        // لا حدث جديد في النافذة القصيرة: آخر حزمة معروفة تبقى الأمامية
        return lastPkg ?: prevForeground
    }

    private fun launchLock() {
        try {
            val i = Intent(this, LockActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(i)
        } catch (e: Exception) { }
    }

    private fun showOverlay(s: Session) {
        if (overlay != null) return
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        Ui.apply(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = Ui.gradient(
                intArrayOf(Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP), 0, this@GuardService,
                diagonal = true
            )
            setPadding(Ui.dp(this@GuardService, 28), Ui.dp(this@GuardService, 28),
                Ui.dp(this@GuardService, 28), Ui.dp(this@GuardService, 28))
        }
        val title = Ui.text(
            this,
            if (s.isTest) "تجربة القفل" else "وقت صلاة ${s.title}",
            30f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER
        )
        val body = Ui.text(
            this,
            "هذا التطبيق محظور الآن. صلِّ واقرأ أذكار ما بعد الصلاة وسيُفتح الجوال.",
            18f, android.graphics.Color.WHITE, gravity = Gravity.CENTER
        )
        val btn = Ui.goldButton(this, "الذهاب إلى شاشة الصلاة", 18f)
        btn.setOnClickListener { removeOverlay(); launchLock() }
        root.addView(title, Ui.matchWrap())
        root.addView(Ui.spacer(this, 14))
        root.addView(body, Ui.matchWrap())
        root.addView(Ui.spacer(this, 24))
        root.addView(btn, Ui.matchWrap())

        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        try {
            wm.addView(root, params)
            overlay = root
        } catch (e: Exception) {
            overlay = null
        }
    }

    private fun showFocusOverlay() {
        if (overlay != null) return
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java) ?: return
        Ui.apply(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL
            background = Ui.gradient(
                intArrayOf(Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP), 0, this@GuardService,
                diagonal = true
            )
            setPadding(
                Ui.dp(this@GuardService, 28), Ui.dp(this@GuardService, 28),
                Ui.dp(this@GuardService, 28), Ui.dp(this@GuardService, 28)
            )
        }
        val remain = Store.focusManualRemainingMs(this)
        root.addView(
            Ui.text(this, "وضع التركيز يعمل", 30f, Ui.GOLD_LIGHT, bold = true,
                gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 14))
        root.addView(
            Ui.text(
                this,
                if (remain > 0) {
                    "هذا التطبيق مقفول حتى تنتهي جلسة التركيز " +
                        "(متبقي ${Ui.fmtCountdown(remain)})."
                } else {
                    "هذا التطبيق مقفول في ساعات تركيزك المجدولة."
                },
                18f, android.graphics.Color.WHITE, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 24))
        val btn = Ui.goldButton(this, "فتح حارس الصلاة", 18f)
        btn.setOnClickListener {
            removeOverlay()
            try {
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            } catch (e: Exception) { }
        }
        root.addView(btn, Ui.matchWrap())
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE
        )
        try {
            wm.addView(root, params)
            overlay = root
        } catch (e: Exception) {
            overlay = null
        }
    }

    private fun removeOverlay() {
        val v = overlay ?: return
        overlay = null
        try {
            getSystemService(WindowManager::class.java)?.removeView(v)
        } catch (e: Exception) { }
    }

    companion object {
        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, GuardService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i)
                else ctx.startService(i)
            } catch (e: Exception) {
                // رفض النظام بدء خدمة أمامية من الخلفية (بعد تحديث/إقلاع):
                // الإشعار الحي يُنشر مباشرة حتى لا يختفي، ونبضة الدقيقة
                // تعيد محاولة إحياء الخدمة من منبّه دقيق معفى.
                Notif.refreshLive(ctx)
                Protection.log(
                    ctx, "تعذر بدء الخدمة الأمامية",
                    "رفض النظام بدء الخدمة من الخلفية؛ نُشر الإشعار الحي مباشرة " +
                        "وستُعاد المحاولة مع نبضة الدقيقة",
                    throttleKey = "fgs_start_denied"
                )
                Scheduler.scheduleLiveTick(ctx)
            }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, GuardService::class.java)) } catch (e: Exception) { }
        }
    }
}
