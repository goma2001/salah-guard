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
import android.app.AlertDialog
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate

/**
 * شاشة القفل: تصميم هادئ مؤثر، تدرّج لوني بحسب الصلاة/الوقت،
 * حلقة عدّاد، زر رئيسي واحد، تقدم أذكار واضح، وزر «صحيت» لمنبّه الإيقاظ.
 * منطق آلة الحالات كما في v1 دون تغيير.
 */
class LockActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var countdownView: TextView? = null
    private var ringView: RingView? = null
    private var renderedKey: String = ""
    private var finished = false

    private val ticker = object : Runnable {
        override fun run() {
            if (finished) return
            tick()
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        if (Store.session(this) == null) {
            finish()
            return
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        Ui.apply(this)
        Store.session(this)?.let { Protection.restampSession(this, it) }
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    /** منع الشاشة المنقسمة أثناء القفل بما تتيحه المنصة. */
    @Suppress("DEPRECATION")
    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean) {
        super.onMultiWindowModeChanged(isInMultiWindowMode)
        if (isInMultiWindowMode && Store.session(this) != null) {
            Protection.log(
                this, "شاشة منقسمة أثناء القفل",
                "حُوّلت شاشة القفل لوضع النوافذ المتعددة وأُعيدت كاملة",
                throttleKey = "multiwindow"
            )
            try {
                startActivity(
                    android.content.Intent(this, LockActivity::class.java).apply {
                        flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            } catch (e: Exception) { }
            Toast.makeText(
                this, "الشاشة المنقسمة غير متاحة أثناء القفل", Toast.LENGTH_SHORT
            ).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode)
        if (isInPictureInPictureMode && Store.session(this) != null) {
            Protection.log(
                this, "نافذة عائمة أثناء القفل",
                "حُوّلت شاشة القفل لنافذة عائمة وأُعيدت كاملة",
                throttleKey = "pip"
            )
            try {
                startActivity(
                    android.content.Intent(this, LockActivity::class.java).apply {
                        flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            } catch (e: Exception) { }
        }
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val s = Store.session(this)
        if (s != null && s.isTest) {
            endTest()
        } else if (s == null) {
            @Suppress("DEPRECATION") super.onBackPressed()
        } else {
            Toast.makeText(this, "الجوال مقفول حتى تتم الصلاة والأذكار", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tick() {
        val s = Store.session(this)
        if (s == null) {
            if (!finished) { finished = true; finish() }
            return
        }
        val now = System.currentTimeMillis()

        // انتهاء انتظار خروج الطوارئ → منح الخروج (بساعة رتيبة)
        if (s.emergencyWaitEndAt > 0 &&
            Protection.sessionDue(this, s, s.emergencyWaitEndAt, s.emergencyWaitEndElapsed) &&
            !Protection.emergencyActive(this, s)
        ) {
            val reason = Store.prefs(this).getString("pending_emergency_reason", "طوارئ") ?: "طوارئ"
            Store.markEmergencyUsed(this, reason)
            Protection.log(this, "خروج طوارئ", "مُنح خروج طوارئ 15 دقيقة — السبب: $reason")
            Store.setWakePending(this, false)
            Store.saveSession(
                this,
                Protection.stampNewSession(
                    this,
                    s.copy(
                        emergencyUntil = now + 15 * 60_000L, emergencyWaitEndAt = 0,
                        emergencyWaitEndElapsed = 0
                    )
                )
            )
            Scheduler.scheduleSessionAlarms(this)
            Notif.info(this, "خروج طوارئ", "الجوال مفتوح 15 دقيقة، ثم يعود القفل إن لم تُصلَّ.")
            finished = true
            finish()
            return
        }

        // انتقالات زمنية
        when (s.phase) {
            Phase.GRACE -> if (Protection.sessionDue(this, s, s.graceEndAt, s.graceEndElapsed)) {
                Store.saveSession(this, s.copy(phase = Phase.STRICT))
                Scheduler.scheduleSessionAlarms(this)
            }
            Phase.PRAYING -> if (Protection.sessionDue(this, s, s.prayEndAt, s.prayEndElapsed)) {
                Store.saveSession(this, s.copy(phase = Phase.ADHKAR, adhkarIndex = 0, adhkarCount = 0))
                Notif.vibrate(this, longArrayOf(0, 300, 200, 300))
            }
            Phase.TEST -> if (Protection.sessionDue(this, s, s.testEndAt, s.testEndElapsed)) {
                endTest()
                return
            }
            else -> { }
        }

        val current = Store.session(this) ?: return
        val key = renderKey(current)
        if (key != renderedKey) {
            render()
        } else {
            updateCountdown(current)
        }
    }

    private fun renderKey(s: Session): String =
        "${s.prayerKey}|${s.phase}|${s.adhkarIndex}|${s.adhkarCount}|" +
            "${s.emergencyWaitEndAt > 0}|${Store.emergencyUsedToday(this)}|" +
            "${Store.wakePending(this)}|${Store.themeMode(this)}|${Store.fontScale(this)}|" +
            "${Protection.noRetreatActive(this)}|${AdhanPlayer.isPlaying()}|" +
            "${(MosqueMode.iqamaAt(this, s) - System.currentTimeMillis()) / 1000}"

    private fun updateCountdown(s: Session) {
        val remain = when {
            s.emergencyWaitEndAt > 0 && !Protection.emergencyActive(this, s) ->
                Protection.sessionRemainingMs(
                    this, s, s.emergencyWaitEndAt, s.emergencyWaitEndElapsed
                )
            s.phase == Phase.GRACE ->
                Protection.sessionRemainingMs(this, s, s.graceEndAt, s.graceEndElapsed)
            s.phase == Phase.PRAYING ->
                Protection.sessionRemainingMs(this, s, s.prayEndAt, s.prayEndElapsed)
            s.phase == Phase.TEST ->
                Protection.sessionRemainingMs(this, s, s.testEndAt, s.testEndElapsed)
            else -> 0L
        }
        val hasTarget = s.emergencyWaitEndAt > 0 || s.phase == Phase.GRACE ||
            s.phase == Phase.PRAYING || s.phase == Phase.TEST
        if (hasTarget) countdownView?.text = Ui.fmtCountdown(remain)
        val target = if (hasTarget) System.currentTimeMillis() + remain else 0L
        val now = System.currentTimeMillis()
        val total = when (s.phase) {
            Phase.GRACE -> Store.graceMinutes(this) * 60_000L
            Phase.PRAYING -> s.minPrayMinutes * 60_000L
            Phase.TEST -> 60_000L
            else -> 0L
        }
        if (total > 0 && target > 0) {
            ringView?.fraction = ((target - now).toFloat() / total).coerceIn(0f, 1f)
        }
    }

    /** تدرّج الخلفية بحسب الصلاة: فجر/نهار/مغرب/ليل. */
    private fun bgGradient(s: Session?): android.graphics.drawable.GradientDrawable {
        val colors = when (s?.let { CombineLogic.secondPrayer(it.prayerKey)?.name }) {
            "FAJR" -> intArrayOf(
                Color.parseColor("#2B3A67"), Color.parseColor("#574B7A"),
                Color.parseColor("#8A5A6B")
            )
            "DHUHR", "ASR" -> intArrayOf(
                Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP
            )
            "MAGHRIB" -> intArrayOf(
                Color.parseColor("#7A3B2E"), Color.parseColor("#5A2E4A"),
                Color.parseColor("#2E1F3D")
            )
            "ISHA" -> intArrayOf(
                Color.parseColor("#101C3E"), Color.parseColor("#0A1226"),
                Color.parseColor("#050914")
            )
            else -> intArrayOf(Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP)
        }
        return Ui.gradient(colors, 0, this, diagonal = true)
    }

    private fun render() {
        val s = Store.session(this) ?: run { finish(); return }
        Ui.apply(this)
        renderedKey = renderKey(s)
        countdownView = null
        ringView = null
        val root = Ui.column(this, 24)
        root.background = bgGradient(s)
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.minimumHeight = resources.displayMetrics.heightPixels

        val scroll = ScrollView(this)
        scroll.background = bgGradient(s)
        scroll.addView(root)
        Ui.applyBarInsets(scroll, root, 24, root, 24)
        setContentView(scroll)

        when (s.phase) {
            Phase.TEST -> renderTest(root, s)
            Phase.GRACE, Phase.STRICT -> renderBeforePrayer(root, s)
            Phase.PRAYING -> renderPraying(root, s)
            Phase.ADHKAR -> renderAdhkar(root, s)
        }
        updateCountdown(s)
    }

    private fun header(root: LinearLayout, s: Session, subtitle: String) {
        root.addView(Ui.spacer(this, 14))
        val iconRow = Ui.row(this)
        iconRow.gravity = Gravity.CENTER
        iconRow.addView(Ui.icon(this, R.drawable.ic_moon, 22, Ui.GOLD_LIGHT))
        iconRow.addView(Ui.hSpacer(this, 8))
        iconRow.addView(Ui.text(this, "حارس الصلاة", 16f, Ui.GOLD_LIGHT, bold = true))
        root.addView(iconRow, Ui.matchWrap())
        root.addView(Ui.spacer(this, 10))
        root.addView(
            Ui.text(this, s.title, 46f, Color.WHITE, bold = true, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 8))
        root.addView(
            Ui.text(this, subtitle, 17f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
    }

    /** حلقة عدّاد كبيرة مع النص في المنتصف. */
    private fun countdownRing(root: LinearLayout, label: String, sizeDp: Int = 230) {
        root.addView(
            Ui.text(this, label, 15f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 10))
        val frame = FrameLayout(this)
        val size = Ui.dp(this, Ui.fitSizeDp(this, sizeDp, 56))
        frame.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val ring = RingView(this)
        ring.trackColor = Color.parseColor("#33FFFFFF")
        ring.progressColor = Ui.GOLD_LIGHT
        ring.strokeDp = 11f
        ring.fraction = 1f
        ringView = ring
        frame.addView(ring, FrameLayout.LayoutParams(size, size))
        val tv = Ui.text(this, "", 52f, Color.WHITE, bold = true, gravity = Gravity.CENTER)
        countdownView = tv
        frame.addView(
            tv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            ).apply { gravity = Gravity.CENTER }
        )
        tv.gravity = Gravity.CENTER
        root.addView(frame)
    }

    private fun renderBeforePrayer(root: LinearLayout, s: Session) {
        val strict = s.phase == Phase.STRICT
        header(
            root, s,
            if (strict) "انتهت مهلة الوضوء والقفل الصارم يعمل الآن."
            else "حان وقت الصلاة. توضأ على مهلك، فالمهلة جارية."
        )
        root.addView(Ui.spacer(this, 20))

        if (AdhanPlayer.isPlaying()) {
            val stopBtn = Ui.button(this, "إيقاف صوت الأذان", Color.WHITE, Ui.GREEN_DEEP, 18f)
            stopBtn.minHeight = Ui.dp(this, 60)
            stopBtn.setOnClickListener {
                AdhanPlayer.stop()
                Notif.refreshLive(this)
                render()
            }
            root.addView(stopBtn, Ui.matchWrap())
            root.addView(Ui.spacer(this, 16))
        }

        val iqamaAt = MosqueMode.iqamaAt(this, s)
        if (iqamaAt > 0) {
            val remain = iqamaAt - System.currentTimeMillis()
            root.addView(
                Ui.text(
                    this,
                    if (remain > 0) {
                        "الإقامة بعد ${Ui.fmtCountdown(remain)}"
                    } else {
                        "حان وقت الإقامة"
                    },
                    18f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            root.addView(Ui.spacer(this, 16))
        }

        if (Store.wakePending(this)) {
            val awakeBtn = Ui.button(this, "صحيت — أوقف المنبّه", Color.WHITE, Ui.GREEN_DEEP, 20f)
            awakeBtn.minHeight = Ui.dp(this, 68)
            awakeBtn.setOnClickListener {
                Store.setWakePending(this, false)
                GuardService.start(this)
                Notif.refreshLive(this)
                render()
            }
            root.addView(awakeBtn, Ui.matchWrap())
            root.addView(Ui.spacer(this, 16))
        }

        if (!strict) {
            countdownRing(root, "المتبقي من مهلة الوضوء")
            root.addView(Ui.spacer(this, 18))
        } else {
            root.addView(
                Ui.text(
                    this,
                    "لن تُفتح التطبيقات قبل الصلاة وأذكار ما بعدها.",
                    16f, Ui.GOLD_LIGHT, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            root.addView(Ui.spacer(this, 18))
        }

        val prayBtn = Ui.goldButton(this, "هصلي دلوقتي", 23f)
        prayBtn.minHeight = Ui.dp(this, 76)
        prayBtn.setOnClickListener { startPraying(s) }
        root.addView(prayBtn, Ui.matchWrap())
        root.addView(Ui.spacer(this, 12))
        root.addView(
            Ui.text(
                this,
                "عند الضغط يبدأ مؤقت ${s.minPrayMinutes} دقائق على الأقل والجوال مقفول خلاله، ثم تظهر أذكار ما بعد الصلاة.",
                14f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )

        root.addView(Ui.spacer(this, 34))
        addEmergencySection(root, s)
    }

    private fun renderPraying(root: LinearLayout, s: Session) {
        header(root, s, "أنت الآن في الصلاة. اترك الجوال وقوم صلِّ بخشوع.")
        root.addView(Ui.spacer(this, 24))
        countdownRing(root, "المتبقي من مؤقت الصلاة", 250)
        root.addView(Ui.spacer(this, 16))
        root.addView(
            Ui.text(
                this,
                "عند انتهاء المؤقت ستظهر أذكار ما بعد الصلاة تلقائيًا.",
                15f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 34))
        addEmergencySection(root, s)
    }

    private fun renderAdhkar(root: LinearLayout, s: Session) {
        val list = AdhkarData.AFTER_PRAYER
        val idx = s.adhkarIndex.coerceIn(0, list.lastIndex)
        val dhikr = list[idx]
        header(root, s, "تقبل الله. اقرأ أذكار ما بعد الصلاة كاملة ليُفتح الجوال.")
        root.addView(Ui.spacer(this, 16))

        // تقدم الأذكار الكلي
        val totalUnits = list.sumOf { it.target }
        val doneUnits = list.take(idx).sumOf { it.target } + s.adhkarCount
        root.addView(
            Ui.text(
                this, "الذكر ${idx + 1} من ${list.size} — ${dhikr.title}",
                16f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 8))
        root.addView(
            Ui.progressBar(this, doneUnits.toFloat() / totalUnits, Ui.GOLD_LIGHT, 10),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 14))

        val card = Ui.column(this, 20)
        card.background = Ui.rounded(Color.parseColor("#26FFFFFF"), 22, this, Color.parseColor("#40FFFFFF"))
        card.addView(
            Ui.text(this, dhikr.text, 23f, Color.WHITE, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        val cardLp = Ui.matchWrap(); cardLp.bottomMargin = Ui.dp(this, 6)
        root.addView(card, cardLp)
        root.addView(Ui.spacer(this, 10))

        root.addView(
            Ui.text(
                this, "${s.adhkarCount} / ${dhikr.target}",
                38f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 12))

        val tapBtn = Ui.goldButton(
            this,
            if (dhikr.target == 1) "قرأته — التالي" else "عدّ",
            23f
        )
        tapBtn.minHeight = Ui.dp(this, 80)
        tapBtn.setOnClickListener { advanceAdhkar(s) }
        root.addView(tapBtn, Ui.matchWrap())
        root.addView(Ui.spacer(this, 10))
        root.addView(
            Ui.text(
                this, "لا يمكن تخطي الأذكار. كل ذكر بعدّاده الكامل.",
                14f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
    }

    private fun renderTest(root: LinearLayout, s: Session) {
        header(root, s, "هذه تجربة آمنة لمدة دقيقة: التطبيقات المحظورة لن تفتح الآن.")
        root.addView(Ui.spacer(this, 22))
        countdownRing(root, "المتبقي من التجربة", 230)
        root.addView(Ui.spacer(this, 20))
        val endBtn = Ui.goldButton(this, "إنهاء التجربة الآن", 19f)
        endBtn.setOnClickListener { endTest() }
        root.addView(endBtn, Ui.matchWrap())
        root.addView(Ui.spacer(this, 12))
        root.addView(
            Ui.text(
                this, "اضغط زر الشاشة الرئيسية ثم جرّب فتح فيسبوك أو يوتيوب لترى القفل يعمل.",
                15f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
    }

    private fun addEmergencySection(root: LinearLayout, s: Session) {
        if (Protection.noRetreatActive(this) && !s.isTest) {
            val days = (Protection.noRetreatRemainingMs(this) / 86_400_000L).toInt() + 1
            root.addView(
                Ui.text(
                    this,
                    "وضع «لا تراجع» يعمل (متبقي $days يوم): لا خروج طوارئ من التطبيق. " +
                        "مكالمات الهاتف والطوارئ متاحة دائمًا من تطبيق الهاتف.",
                    15f, Ui.GOLD_LIGHT, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            return
        }
        if (s.emergencyWaitEndAt > 0 && !Protection.emergencyActive(this, s)) {
            root.addView(
                Ui.text(
                    this, "جارٍ انتظار خروج الطوارئ…",
                    16f, Ui.GOLD_LIGHT, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            countdownView = Ui.text(this, "", 40f, Color.WHITE, bold = true, gravity = Gravity.CENTER)
            root.addView(countdownView, Ui.matchWrap())
            root.addView(
                Ui.text(
                    this, "سيُفتح الجوال 15 دقيقة عند انتهاء الانتظار، ثم يعود القفل.",
                    14f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            return
        }
        if (Store.emergencyUsedToday(this)) {
            root.addView(
                Ui.text(
                    this, "استخدمت خروج الطوارئ اليوم. الصلاة أولًا.",
                    14f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            return
        }
        val btn = Ui.button(
            this, "خروج طوارئ (ضغطة طويلة)",
            Color.parseColor("#26FFFFFF"), Ui.ON_DARK_MUTED, 15f
        )
        btn.setOnLongClickListener {
            showEmergencyDialog(s)
            true
        }
        btn.setOnClickListener {
            Toast.makeText(
                this, "اضغط مطولًا إن كانت طوارئ حقيقية. مرة واحدة يوميًا وبانتظار دقيقة.",
                Toast.LENGTH_LONG
            ).show()
        }
        root.addView(btn, Ui.matchWrap())
    }

    private fun showEmergencyDialog(s: Session) {
        val input = EditText(this)
        input.hint = "اكتب سبب الطوارئ"
        input.layoutDirection = View.LAYOUT_DIRECTION_RTL
        AlertDialog.Builder(this)
            .setTitle("خروج طوارئ — مرة واحدة يوميًا")
            .setMessage("سيبدأ انتظار 60 ثانية والجوال مقفول، ثم يُفتح 15 دقيقة ويعود القفل إن لم تُصلَّ. سيُسجَّل السبب في سجل الانتظام.")
            .setView(input)
            .setPositiveButton("ابدأ الانتظار") { _, _ ->
                val reason = input.text.toString().trim()
                if (reason.isEmpty()) {
                    Toast.makeText(this, "اكتب السبب أولًا", Toast.LENGTH_SHORT).show()
                } else {
                    Store.prefs(this).edit()
                        .putString("pending_emergency_reason", reason).apply()
                    Protection.log(
                        this, "طلب خروج طوارئ",
                        "بدأ انتظار 60 ثانية لخروج الطوارئ — السبب: $reason"
                    )
                    Store.saveSession(
                        this,
                        Protection.stampNewSession(
                            this,
                            s.copy(
                                emergencyWaitEndAt =
                                    System.currentTimeMillis() + 60_000L
                            )
                        )
                    )
                    render()
                }
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun startPraying(rendered: Session) {
        val s = Store.session(this) ?: return
        if (s.phase != Phase.GRACE && s.phase != Phase.STRICT) { render(); return }
        AdhanPlayer.stop()
        Store.setWakePending(this, false)
        Notif.cancelAlerts(this)
        val prayEnd = System.currentTimeMillis() + s.minPrayMinutes * 60_000L
        Store.saveSession(
            this,
            Protection.stampNewSession(
                this, s.copy(phase = Phase.PRAYING, prayEndAt = prayEnd)
            )
        )
        Scheduler.scheduleSessionAlarms(this)
        GuardService.start(this)
        render()
    }

    private fun advanceAdhkar(rendered: Session) {
        val s = Store.session(this) ?: return
        if (s.phase != Phase.ADHKAR) { render(); return }
        val list = AdhkarData.AFTER_PRAYER
        val idx = s.adhkarIndex.coerceIn(0, list.lastIndex)
        val dhikr = list[idx]
        val newCount = s.adhkarCount + 1
        Notif.vibrateShort(this)
        if (newCount < dhikr.target) {
            Store.saveSession(this, s.copy(adhkarCount = newCount))
            render()
            return
        }
        if (idx < list.lastIndex) {
            Store.saveSession(this, s.copy(adhkarIndex = idx + 1, adhkarCount = 0))
            Notif.vibrate(this, longArrayOf(0, 120))
            render()
            return
        }
        completeSession(s)
    }

    private fun completeSession(s: Session) {
        val date = try { LocalDate.parse(s.dateKey) } catch (e: Exception) { LocalDate.now() }
        Store.markDone(this, date, s.prayers)
        Store.saveSession(this, null)
        AdhanPlayer.stop()
        MosqueMode.restore(this)
        Store.setWakePending(this, false)
        Notif.cancelAlerts(this)
        GuardService.start(this)
        Notif.refreshLive(this)
        PrayerWidgetProvider.refresh(this)
        Scheduler.scheduleAll(this)
        Preservation.snapshot(this, force = true)
        Notif.vibrate(this, longArrayOf(0, 200, 150, 400))
        showSuccess(s)
        // صلاة منتظرة دخلت أثناء هذه الجلسة تبدأ الآن
        Scheduler.startNextQueued(this)
    }

    private fun showSuccess(s: Session) {
        renderedKey = "success"
        val root = Ui.column(this, 24)
        root.background = bgGradient(s)
        root.gravity = Gravity.CENTER_HORIZONTAL
        root.minimumHeight = resources.displayMetrics.heightPixels
        val scroll = ScrollView(this)
        scroll.background = bgGradient(s)
        scroll.addView(root)
        Ui.applyBarInsets(scroll, root, 24, root, 24)
        setContentView(scroll)

        root.addView(Ui.spacer(this, 70))
        val iconRow = Ui.row(this)
        iconRow.gravity = Gravity.CENTER
        val circle = FrameLayout(this)
        val size = Ui.dp(this, 92)
        circle.layoutParams = LinearLayout.LayoutParams(size, size)
        circle.background = Ui.gradient(intArrayOf(Ui.GOLD_LIGHT, Ui.GOLD), 46, this)
        val check = Ui.icon(this, R.drawable.ic_check, 48, Ui.GREEN_DEEP)
        circle.addView(
            check,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        iconRow.addView(circle)
        root.addView(iconRow, Ui.matchWrap())
        root.addView(Ui.spacer(this, 22))
        root.addView(
            Ui.text(this, "تقبل الله منك", 38f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 12))
        root.addView(
            Ui.text(
                this,
                "تمت صلاة ${s.title} وأذكارها وسُجِّلت في سجل الانتظام.\nسلسلة أيامك الكاملة: ${Store.streak(this)}",
                18f, Color.WHITE, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        root.addView(Ui.spacer(this, 32))
        val closeBtn = Ui.goldButton(this, "فتح الجوال", 20f)
        closeBtn.minHeight = Ui.dp(this, 68)
        closeBtn.setOnClickListener { finished = true; finish() }
        root.addView(closeBtn, Ui.matchWrap())
    }

    private fun endTest() {
        Store.saveSession(this, null)
        GuardService.start(this)
        Notif.refreshLive(this)
        PrayerWidgetProvider.refresh(this)
        Notif.cancelAlerts(this)
        Scheduler.scheduleAll(this)
        finished = true
        finish()
    }
}
