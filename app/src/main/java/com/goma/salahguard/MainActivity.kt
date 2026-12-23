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
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * الواجهة الرئيسية v1.1: ترويسة متدرجة بالتاريخ الهجري، بطاقة بطلة بحلقة
 * عدّاد، شريط صلوات اليوم، ورد ودعاء يوم واختصارات، تنقل سفلي بأيقونات.
 */
class MainActivity : Activity() {

    private var tab = 0
    private lateinit var content: LinearLayout
    private val handler = Handler(Looper.getMainLooper())
    private var homeCountdown: TextView? = null
    private var homeRing: RingView? = null
    private var homeNextAt: Long = 0
    private var homePrevAt: Long = 0

    private var adhkarCategory = 0
    private val adhkarCounts = mutableMapOf<String, Int>()

    private var tasbihDhikr = 0
    private var tasbihTarget = 33
    private var tasbihCount = 0

    private var logMonth: YearMonth = YearMonth.now()

    // حالة المحدِّث داخل الواجهة
    private var updateBusy = false
    private var updateStatus = ""

    // صلاة يُختار لها ملف صوت أذان الآن (ALL = صوت واحد للكل)
    private var pendingAdhanKey = "ALL"

    private val ticker = object : Runnable {
        override fun run() {
            updateHomeCountdown()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        Notif.ensureChannels(this)
        Preservation.ensurePreserved(this)
        Store.firstDate(this)
        adhkarCounts.putAll(Store.adhkarCounts(this))
        val (d, t, c) = Store.tasbihState(this)
        tasbihDhikr = d; tasbihTarget = t; tasbihCount = c
        Protection.applyDue(this)
        ProtectionHealth.check(this, force = true)
        Scheduler.scheduleAll(this)
        Scheduler.maybeStartOverdueSession(this)
        GuardService.start(this)
        PrayerWidgetProvider.refresh(this)
        requestNotificationPermissionIfNeeded()
        renderScreen()
        Updater.check(this, force = false) { info, _ ->
            if (info != null) handler.post { rebuild() }
        }
    }

    private fun renderScreen() {
        Ui.apply(this)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Ui.BG)

        // الترويسة المتدرجة
        val header = Ui.column(this, 20)
        header.background = Ui.gradient(
            intArrayOf(Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP), 0, this, diagonal = true
        )
        val titleRow = Ui.row(this)
        titleRow.addView(Ui.icon(this, R.drawable.ic_moon, 30, Ui.GOLD_LIGHT))
        titleRow.addView(Ui.hSpacer(this, 10))
        titleRow.addView(
            Ui.text(this, "حارس الصلاة", 27f, Color.WHITE, bold = true),
            Ui.weight()
        )
        val streakChip = Ui.text(
            this, "سلسلة ${Store.streak(this)} يوم", 13f, Ui.GREEN_DEEP, bold = true,
            gravity = Gravity.CENTER
        )
        streakChip.background = Ui.gradient(intArrayOf(Ui.GOLD_LIGHT, Ui.GOLD), 20, this)
        streakChip.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6))
        titleRow.addView(streakChip)
        header.addView(titleRow, Ui.matchWrap())
        // التاريخ بعرض الترويسة كاملًا ويلفّ لسطر ثانٍ عند الحاجة دون قصّ
        val today = LocalDate.now()
        val greg = today.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale("ar")))
        header.addView(Ui.spacer(this, 4))
        header.addView(
            Ui.text(this, "${Hijri.format(today)}  •  $greg", 13.5f, Ui.ON_DARK_MUTED),
            Ui.matchWrap()
        )
        root.addView(header, Ui.matchWrap())

        val scroll = ScrollView(this)
        content = Ui.column(this, 16)
        scroll.addView(content)
        root.addView(
            scroll, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        )

        // شريط التنقل السفلي بأيقونات
        val bar = Ui.row(this)
        bar.background = Ui.rounded(Ui.CARD, 0, this, Ui.BORDER)
        bar.setPadding(Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8))
        bar.elevation = Ui.dp(this, 8).toFloat()
        val items = listOf(
            "الرئيسية" to R.drawable.ic_home,
            "الأذكار" to R.drawable.ic_book,
            "السبحة" to R.drawable.ic_tasbih,
            "السجل" to R.drawable.ic_chart,
            "الإعدادات" to R.drawable.ic_settings
        )
        items.forEachIndexed { i, (label, iconRes) ->
            val item = Ui.column(this, 6)
            item.gravity = Gravity.CENTER_HORIZONTAL
            item.isClickable = true
            item.isFocusable = true
            if (i == tab) {
                item.background = Ui.gradient(intArrayOf(Ui.GREEN, Ui.GREEN_DARK), 18, this)
            }
            item.addView(Ui.icon(this, iconRes, 24, if (i == tab) Ui.GOLD_LIGHT else Ui.MUTED))
            item.addView(
                Ui.text(
                    this, label, 12.5f,
                    if (i == tab) Color.WHITE else Ui.MUTED, bold = i == tab,
                    gravity = Gravity.CENTER
                )
            )
            item.setOnClickListener { if (tab != i) { tab = i; renderScreen() } }
            val lp = Ui.weight()
            // ارتفاع موحّد لكل عناصر التنقل حتى لو لفّ اسم أحدهما لسطرين
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginStart = Ui.dp(this, 2); lp.marginEnd = Ui.dp(this, 2)
            bar.addView(item, lp)
        }
        root.addView(bar, Ui.matchWrap())
        // حشوة آمنة: الترويسة تحت شريط الحالة وشريط التنقل فوق أزرار النظام
        Ui.applyBarInsets(root, header, 16, bar, 8)
        setContentView(root)
        rebuild()
    }

    override fun onResume() {
        super.onResume()
        Notif.refreshLive(this)
        GuardService.start(this)
        Protection.applyDue(this)
        ProtectionHealth.check(this)
        Scheduler.scheduleAll(this)
        rebuild()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        Preservation.snapshot(this, force = true)
        super.onPause()
    }

    private fun rebuild() {
        if (!::content.isInitialized) return
        Preservation.snapshot(this)
        Store.saveTasbihState(this, tasbihDhikr, tasbihTarget, tasbihCount)
        content.removeAllViews()
        homeCountdown = null
        homeRing = null
        when (tab) {
            0 -> buildHome()
            1 -> buildAdhkar()
            2 -> buildTasbih()
            3 -> buildLog()
            else -> buildSettings()
        }
    }

    // ---------------- الرئيسية ----------------
    private fun buildHome() {
        val today = LocalDate.now()
        val times = Store.dayTimes(this, today)
        val active = Store.session(this)

        // تحديث جديد متاح من GitHub
        Updater.knownUpdate(this)?.let { info ->
            val upCard = Ui.card(this)
            upCard.addView(Ui.sectionTitle(this, "في تحديث جديد — ${info.version}"))
            if (info.notes.isNotBlank()) {
                upCard.addView(Ui.text(this, info.notes, 15f, Ui.INK), Ui.matchWrap())
                upCard.addView(Ui.spacer(this, 10))
            }
            if (updateStatus.isNotBlank()) {
                upCard.addView(Ui.text(this, updateStatus, 14f, Ui.MUTED), Ui.matchWrap())
                upCard.addView(Ui.spacer(this, 8))
            }
            val dlBtn = Ui.goldButton(
                this,
                if (updateBusy) "جارٍ التنزيل…" else "تنزيل وتثبيت التحديث",
                16f
            )
            dlBtn.isEnabled = !updateBusy
            dlBtn.setOnClickListener { startUpdateDownload(info) }
            upCard.addView(dlBtn, Ui.matchWrap())
            content.addView(upCard, Ui.matchWrap())
        }

        // صلاحيات كانت مفعّلة وفُقدت (غالبًا بعد تحديث): إعادة تفعيل واضحة
        val missingPerms = ProtectionHealth.missingEverGranted(this)
        if (missingPerms.isNotEmpty()) {
            val warn = Ui.card(this)
            warn.addView(Ui.sectionTitle(this, "حماية كانت مفعّلة وتوقفت"))
            warn.addView(
                Ui.text(
                    this,
                    "بعد التحديث ألغى النظام: " +
                        missingPerms.joinToString("، ") { it.title } +
                        ". إعداداتك الداخلية محفوظة؛ أعد تفعيلها من هنا. " +
                        "إن كان الزر رماديًا: الإعدادات ← التطبيقات ← حارس الصلاة ← " +
                        "⋮ ← السماح بالإعدادات المقيدة، ثم فعّلها.",
                    15f, Ui.RED
                )
            )
            for (item in missingPerms) {
                warn.addView(Ui.spacer(this, 8))
                val b = Ui.goldButton(this, "إعادة تفعيل: ${item.title}", 15f)
                b.setOnClickListener {
                    try {
                        startActivity(ProtectionHealth.fixIntent(this, item.key))
                    } catch (e: Exception) {
                        Toast.makeText(
                            this, "افتح الإعدادات ← التطبيقات ← حارس الصلاة",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                warn.addView(b, Ui.matchWrap())
            }
            content.addView(warn, Ui.matchWrap())
            content.addView(Ui.spacer(this, 14))
        }

        if (active != null && !active.isTest) {
            val card = Ui.column(this, 20)
            card.background = Ui.heroGradient(this)
            card.elevation = Ui.dp(this, 4).toFloat()
            val lp = Ui.matchWrap(); lp.bottomMargin = Ui.dp(this, 14)
            card.addView(
                Ui.text(this, "القفل يعمل الآن — صلاة ${active.title}", 20f, Color.WHITE, bold = true)
            )
            card.addView(Ui.spacer(this, 6))
            card.addView(
                Ui.text(
                    this, "الجوال مقفول حتى تتم الصلاة وأذكار ما بعدها.",
                    15f, Ui.ON_DARK_MUTED
                )
            )
            card.addView(Ui.spacer(this, 14))
            val b = Ui.goldButton(this, "الذهاب إلى شاشة الصلاة", 17f)
            b.setOnClickListener { startActivity(Intent(this, LockActivity::class.java)) }
            card.addView(b, Ui.matchWrap())
            content.addView(card, lp)
        }

        // وضع «لا تراجع» إن كان يعمل
        if (Protection.noRetreatActive(this)) {
            val nrCard = Ui.column(this, 20)
            nrCard.background = Ui.gradient(
                intArrayOf(Ui.GOLD_LIGHT, Ui.GOLD), 22, this, diagonal = true
            )
            nrCard.elevation = Ui.dp(this, 4).toFloat()
            val nrLp = Ui.matchWrap(); nrLp.bottomMargin = Ui.dp(this, 14)
            val daysLeft = (Protection.noRetreatRemainingMs(this) / 86_400_000L).toInt() + 1
            nrCard.addView(
                Ui.text(
                    this, "وضع «لا تراجع» يعمل — متبقي $daysLeft يوم",
                    19f, Ui.GREEN_DEEP, bold = true
                )
            )
            nrCard.addView(Ui.spacer(this, 6))
            nrCard.addView(
                Ui.text(
                    this,
                    "لا خروج طوارئ من التطبيق ولا تعطيل لقفل الصلوات حتى ينتهي الوضع. مكالمات الهاتف والطوارئ متاحة دائمًا.",
                    15f, Ui.GREEN_DEEP
                )
            )
            content.addView(nrCard, nrLp)
        }

        // البطاقة البطلة: الصلاة القادمة بحلقة عدّاد
        val next = nextSession()
        val hero = Ui.column(this, 20)
        hero.background = Ui.heroGradient(this)
        hero.elevation = Ui.dp(this, 4).toFloat()
        val heroLp = Ui.matchWrap(); heroLp.bottomMargin = Ui.dp(this, 14)
        if (next != null) {
            val (key, time, date) = next
            homeNextAt = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            homePrevAt = previousSessionAt(time)
            hero.addView(
                Ui.text(
                    this,
                    if (date == today) "الصلاة القادمة" else "الصلاة القادمة — غدًا",
                    14f, Ui.GOLD_LIGHT, bold = true, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            hero.addView(Ui.spacer(this, 4))
            hero.addView(
                Ui.text(
                    this, Store.sessionTitle(key), 38f, Color.WHITE, bold = true,
                    gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            hero.addView(
                Ui.text(
                    this,
                    "الأذان ${Ui.fmtTime12(time.hour, time.minute)} — ${Store.getCityName(this)}",
                    15f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            hero.addView(Ui.spacer(this, 14))

            val frame = FrameLayout(this)
            val size = Ui.dp(this, 190)
            frame.layoutParams = LinearLayout.LayoutParams(size, size).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val ring = RingView(this)
            ring.trackColor = Color.parseColor("#33FFFFFF")
            ring.progressColor = Ui.GOLD_LIGHT
            ring.strokeDp = 10f
            homeRing = ring
            frame.addView(ring, FrameLayout.LayoutParams(size, size))
            val cd = Ui.text(this, "", 34f, Color.WHITE, bold = true, gravity = Gravity.CENTER)
            homeCountdown = cd
            frame.addView(
                cd,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER
                )
            )
            hero.addView(frame)
            hero.addView(Ui.spacer(this, 8))
            hero.addView(
                Ui.text(this, "المتبقي على الأذان", 13f, Ui.ON_DARK_MUTED, gravity = Gravity.CENTER),
                Ui.matchWrap()
            )
            if (CombineLogic.isCombinedKey(key)) {
                val pair = CombineLogic.prayersOf(key)
                hero.addView(Ui.spacer(this, 8))
                hero.addView(
                    Ui.text(
                        this,
                        "جمع اخترته: ${pair[0].arabic} يُصلّى مع ${pair[1].arabic}، " +
                            "والإيقاظ والقفل عند ${pair[1].arabic} فقط.",
                        14f, Ui.GOLD_LIGHT, gravity = Gravity.CENTER
                    ),
                    Ui.matchWrap()
                )
            }
            if (Hijri.isRamadan(today)) {
                hero.addView(Ui.spacer(this, 6))
                hero.addView(
                    Ui.text(
                        this, "رمضان مبارك — ${Notif.ramadanCountdownText(this)}",
                        14f, Ui.GOLD_LIGHT, gravity = Gravity.CENTER
                    ),
                    Ui.matchWrap()
                )
            }
        }
        content.addView(hero, heroLp)

        // شريط صلوات اليوم الخمس
        val stripCard = Ui.card(this)
        stripCard.addView(Ui.sectionTitle(this, "صلوات اليوم"))
        val strip = Ui.row(this)
        var anyBeforeActivation = false
        for (p in Prayer.values()) {
            val t = times.of(p)
            val done = Store.isDone(this, today, p)
            val isNext = next != null &&
                CombineLogic.secondPrayer(next.first) == p
            val cell = Ui.column(this, 6)
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.minimumHeight = Ui.dp(this, 92)
            cell.background = when {
                done -> Ui.gradient(intArrayOf(Ui.GREEN, Ui.GREEN_DARK), 16, this)
                isNext -> Ui.rounded(Ui.CARD_ALT, 16, this, Ui.GOLD)
                else -> Ui.rounded(Ui.BG, 16, this, Ui.BORDER)
            }
            cell.addView(
                Ui.text(
                    this, p.arabic, 14f,
                    if (done) Color.WHITE else Ui.INK, bold = true,
                    gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            cell.addView(
                Ui.text(
                    this, Ui.fmtTime12(t.hour, t.minute), 12f,
                    if (done) Ui.ON_DARK_MUTED else Ui.MUTED,
                    gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            val status = DayLogic.status(
                today, p, times, Store.combinePair(this), Store.firstRunAt(this),
                done,
                active != null && active.dateKey == today.toString() && p in active.prayers,
                Store.lockEnabled(this, p),
                LocalDateTime.now()
            )
            if (status == DayLogic.Status.BEFORE_ACTIVATION) anyBeforeActivation = true
            val statusText = when (status) {
                DayLogic.Status.DONE -> "تمت"
                DayLogic.Status.BEFORE_ACTIVATION -> "—"
                DayLogic.Status.ACTIVE -> "جارية"
                DayLogic.Status.COMBINED -> "مع ${Store.combinePair(this)?.second?.arabic ?: "التانية"}"
                DayLogic.Status.NO_LOCK -> "بلا قفل"
                DayLogic.Status.MISSED -> "فاتت"
                DayLogic.Status.DUE -> "حان وقتها"
                DayLogic.Status.UPCOMING -> "قادمة"
            }
            cell.addView(
                Ui.text(
                    this, statusText, 11.5f,
                    when (status) {
                        DayLogic.Status.DONE -> Ui.GOLD_LIGHT
                        DayLogic.Status.MISSED -> Ui.RED
                        DayLogic.Status.BEFORE_ACTIVATION -> Ui.MUTED
                        else -> Ui.GOLD_TEXT
                    },
                    bold = true, gravity = Gravity.CENTER
                ),
                Ui.matchWrap()
            )
            val lp = Ui.weight()
            // خلايا الشريط بارتفاع موحّد حتى لو لفّت حالة إحداها
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginStart = Ui.dp(this, 3); lp.marginEnd = Ui.dp(this, 3)
            strip.addView(cell, lp)
        }
        stripCard.addView(strip, Ui.matchWrap())
        if (anyBeforeActivation) {
            stripCard.addView(Ui.spacer(this, 8))
            stripCard.addView(
                Ui.text(
                    this,
                    "الصلوات المعلّمة بشرطة مرّت قبل تفعيل الحارس، فلا تُحسب فائتة ولا تدخل القضاء.",
                    12.5f, Ui.MUTED
                )
            )
        }
        stripCard.addView(Ui.spacer(this, 10))
        stripCard.addView(
            Ui.text(
                this,
                "الشروق ${Ui.fmtTime12(times.sunrise.hour, times.sunrise.minute)}",
                13.5f, Ui.INK, bold = true
            )
        )
        stripCard.addView(Ui.spacer(this, 2))
        stripCard.addView(
            Ui.text(
                this,
                "${Store.calcMethod(this).arabic} — ${Store.calcMethod(this).describe}، العصر ${if (Store.asrFactor(this) == 2) "الحنفي" else "الشافعي"}.",
                12.5f, Ui.MUTED
            )
        )
        content.addView(stripCard, Ui.matchWrap())

        buildRamadanCard(today)
        buildSunnahCard(today)
        buildFocusHomeCard()

        // السلسلة والتحدي والورد
        val stats = Ui.card(this)
        stats.addView(Ui.sectionTitle(this, "انتظامك ووردك"))
        val fullDays = challengeFullDays()
        val dayNum = (ChronoUnit.DAYS.between(Store.challengeStart(this), today) + 1)
            .coerceIn(1, 21)
        val row1 = Ui.row(this)
        row1.addView(
            statBox("سلسلة الأيام", "${Store.streak(this)}", "يوم كامل متتالٍ"),
            Ui.weight()
        )
        row1.addView(Ui.hSpacer(this, 10))
        val countedToday = Store.countedCount(this, today)
        row1.addView(
            statBox(
                "اليوم",
                if (countedToday == 0) "—"
                else "${Store.dayDoneCount(this, today)} من $countedToday",
                if (countedToday == 0) "يبدأ العد من الصلاة القادمة" else "صلوات تمت"
            ),
            Ui.weight()
        )
        stats.addView(row1, Ui.matchWrap())
        stats.addView(Ui.spacer(this, 14))
        stats.addView(
            Ui.text(
                this, "تحدي 21 يومًا: اليوم $dayNum — أيام كاملة $fullDays من 21",
                15f, Ui.INK, bold = true
            )
        )
        stats.addView(Ui.spacer(this, 6))
        stats.addView(Ui.progressBar(this, fullDays.coerceAtMost(21) / 21f, Ui.GREEN), Ui.matchWrap())
        stats.addView(Ui.spacer(this, 12))
        val wirdDone = Store.tasbihTotalToday(this)
        val wirdGoal = Store.wirdGoal(this)
        stats.addView(
            Ui.text(
                this, "ورد التسبيح اليوم: $wirdDone من $wirdGoal",
                15f, Ui.INK, bold = true
            )
        )
        stats.addView(Ui.spacer(this, 6))
        stats.addView(
            Ui.progressBar(this, wirdDone.toFloat() / wirdGoal, Ui.GOLD),
            Ui.matchWrap()
        )
        content.addView(stats, Ui.matchWrap())

        // دعاء اليوم
        val (duaTitle, duaText) = Hijri.dailyDua(today)
        val duaCard = Ui.column(this, 20)
        duaCard.background = Ui.gradient(
            intArrayOf(Ui.CARD_ALT, Ui.CARD), 22, this, diagonal = true
        )
        duaCard.elevation = Ui.dp(this, 3).toFloat()
        val duaLp = Ui.matchWrap(); duaLp.bottomMargin = Ui.dp(this, 14)
        duaCard.addView(Ui.sectionTitle(this, duaTitle))
        duaCard.addView(
            Ui.text(this, duaText, 20f, Ui.INK, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        content.addView(duaCard, duaLp)

        // اختصارات سريعة
        val shortcuts = Ui.row(this)
        shortcuts.addView(shortcutBox(R.drawable.ic_book, "الأذكار") {
            tab = 1; renderScreen()
        }, Ui.weight())
        shortcuts.addView(Ui.hSpacer(this, 10))
        shortcuts.addView(shortcutBox(R.drawable.ic_tasbih, "السبحة") {
            tab = 2; renderScreen()
        }, Ui.weight())
        shortcuts.addView(Ui.hSpacer(this, 10))
        shortcuts.addView(shortcutBox(R.drawable.ic_compass, "القبلة") {
            startActivity(Intent(this, QiblaActivity::class.java))
        }, Ui.weight())
        val scLp = Ui.matchWrap(); scLp.bottomMargin = Ui.dp(this, 14)
        content.addView(shortcuts, scLp)

        if (!ProtectionHealth.coreReady(this)) {
            val warn = Ui.card(this, if (Ui.isDarkTheme) Ui.CARD_ALT else Color.parseColor("#FFF4E0"))
            warn.addView(Ui.text(this, "الصلاحيات غير مكتملة", 18f, Ui.RED, bold = true))
            warn.addView(
                Ui.text(
                    this,
                    "القفل يعتمد على الصلاحيات التي تمنحها. أكمل «سلامة الحماية» في الإعدادات حتى يعمل الحارس بكامل قوته.",
                    15f, Ui.INK
                )
            )
            warn.addView(Ui.spacer(this, 10))
            val b = Ui.button(this, "فتح سلامة الحماية", Ui.GREEN, Color.WHITE, 16f)
            b.setOnClickListener { tab = 4; renderScreen() }
            warn.addView(b, Ui.matchWrap())
            content.addView(warn, Ui.matchWrap())
        }
        updateHomeCountdown()
    }

    /** بطاقة رمضان: عدّاد إفطار/سحور وإمساكية الشهر. */
    private fun buildRamadanCard(today: LocalDate) {
        if (!Hijri.isRamadan(today)) return
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "رمضان ${RamadanLogic.hijriDay(today)}"))
        val countdown = Notif.ramadanCountdownText(this)
        if (countdown.isNotBlank()) {
            card.addView(
                Ui.text(this, countdown, 18f, Ui.GREEN_DARK, bold = true),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 8))
        }
        val times = Store.dayTimes(this, today)
        card.addView(
            Ui.text(
                this,
                "الإمساك والفجر ${Ui.fmtTime12(times.fajr.hour, times.fajr.minute)} — " +
                    "الإفطار والمغرب ${Ui.fmtTime12(times.maghrib.hour, times.maghrib.minute)}",
                15f, Ui.INK
            ),
            Ui.matchWrap()
        )
        if (RamadanLogic.isLastTen(today)) {
            card.addView(Ui.spacer(this, 6))
            card.addView(
                Ui.text(
                    this,
                    if (RamadanLogic.isOddLastTenNight(today)) {
                        "الليلة وترية من العشر الأواخر — تحرَّ ليلة القدر."
                    } else {
                        "أنت في العشر الأواخر — اجتهد ما استطعت."
                    },
                    15f, Ui.GOLD_TEXT, bold = true
                ),
                Ui.matchWrap()
            )
        }
        card.addView(Ui.spacer(this, 10))
        val btn = Ui.button(this, "إمساكية رمضان كاملة", Ui.GREEN, Color.WHITE, 15f)
        btn.minHeight = Ui.dp(this, 52)
        btn.setOnClickListener { showImsakiyaDialog() }
        card.addView(btn, Ui.matchWrap())
        content.addView(card, Ui.matchWrap())
    }

    private fun showImsakiyaDialog() {
        val days = RamadanLogic.ramadanDays(LocalDate.now())
        val sb = StringBuilder()
        for (day in days) {
            val t = Store.dayTimes(this, day)
            sb.append(
                "${RamadanLogic.hijriDay(day)} رمضان — $day\n" +
                    "الفجر ${Ui.fmtTime12(t.fajr.hour, t.fajr.minute)} • " +
                    "المغرب ${Ui.fmtTime12(t.maghrib.hour, t.maghrib.minute)} • " +
                    "العشاء ${Ui.fmtTime12(t.isha.hour, t.isha.minute)}\n\n"
            )
        }
        val scroll = ScrollView(this)
        val text = Ui.text(this, sb.toString().trim(), 16f, Ui.INK)
        text.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), Ui.dp(this, 12))
        scroll.addView(text)
        AlertDialog.Builder(this)
            .setTitle("إمساكية رمضان")
            .setView(scroll)
            .setPositiveButton("تمام", null)
            .show()
    }

    /** بطاقة السنن: تعليم خفيف بضغطة، بلا قفل ولا إزعاج. */
    private fun buildSunnahCard(today: LocalDate) {
        if (!Store.sunnahEnabled(this)) return
        val card = Ui.card(this)
        val done = Store.sunnahDoneCount(this, today)
        card.addView(
            Ui.sectionTitle(this, "السنن اليوم — $done من ${SunnahItem.values().size}")
        )
        card.addView(
            Ui.text(
                this,
                "الرواتب والضحى والوتر. علّم على ما صليته، ولا قفل ولا تنبيه عليها.",
                13.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 10))
        for (item in SunnahItem.values()) {
            val isDone = Store.isSunnahDone(this, today, item)
            val chip = Ui.chip(
                this,
                "${if (isDone) "✓ " else ""}${item.arabic} — ${item.rakaat}",
                isDone
            )
            chip.setOnClickListener {
                Store.setSunnahDone(this, today, item, !isDone)
                if (!isDone) Notif.vibrateShort(this)
                rebuild()
            }
            card.addView(chip, Ui.matchWrap())
            card.addView(Ui.spacer(this, 8))
        }
        content.addView(card, Ui.matchWrap())
    }

    /** بطاقة وضع التركيز في الرئيسية إن كان يعمل. */
    private fun buildFocusHomeCard() {
        if (!Store.focusActive(this)) return
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "وضع التركيز يعمل"))
        val remain = Store.focusManualRemainingMs(this)
        card.addView(
            Ui.text(
                this,
                if (remain > 0) {
                    "جلسة تركيز يدوية: متبقي ${Ui.fmtCountdown(remain)}. " +
                        "التطبيقات المشتتة مقفولة حتى تنتهي، ولا تُنهى مبكرًا من التطبيق."
                } else {
                    "أنت في ساعات تركيزك المجدولة: التطبيقات المشتتة مقفولة الآن."
                },
                15f, Ui.INK
            ),
            Ui.matchWrap()
        )
        content.addView(card, Ui.matchWrap())
    }

    private fun statBox(label: String, value: String, sub: String): LinearLayout {
        val box = Ui.column(this, 14)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.background = Ui.rounded(Ui.CARD_ALT, 18, this, Ui.BORDER)
        box.addView(Ui.text(this, label, 13f, Ui.MUTED, gravity = Gravity.CENTER))
        box.addView(
            Ui.text(this, value, 26f, Ui.GREEN_DARK, bold = true, gravity = Gravity.CENTER)
        )
        box.addView(Ui.text(this, sub, 12f, Ui.MUTED, gravity = Gravity.CENTER))
        return box
    }

    private fun shortcutBox(iconRes: Int, label: String, onClick: () -> Unit): LinearLayout {
        val box = Ui.column(this, 14)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.background = Ui.rounded(Ui.CARD, 20, this, Ui.BORDER)
        box.elevation = Ui.dp(this, 3).toFloat()
        box.isClickable = true
        box.isFocusable = true
        val circle = FrameLayout(this)
        val size = Ui.dp(this, 52)
        circle.layoutParams = LinearLayout.LayoutParams(size, size)
        circle.background = Ui.gradient(intArrayOf(Ui.GREEN, Ui.GREEN_DARK), 26, this)
        circle.addView(
            Ui.icon(this, iconRes, 27, Ui.GOLD_LIGHT),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        box.addView(circle)
        box.addView(Ui.spacer(this, 8))
        box.addView(Ui.text(this, label, 15f, Ui.INK, bold = true, gravity = Gravity.CENTER))
        box.setOnClickListener { onClick() }
        return box
    }

    private fun nextSession(): Triple<String, LocalDateTime, LocalDate>? {
        val now = LocalDateTime.now()
        for (offset in 0..1) {
            val date = LocalDate.now().plusDays(offset.toLong())
            for ((key, time) in Store.sessionsFor(this, date)) {
                if (time.isAfter(now)) return Triple(key, time, date)
            }
        }
        return null
    }

    /** وقت الجلسة السابقة لحساب نسبة حلقة العدّاد. */
    private fun previousSessionAt(nextTime: LocalDateTime): Long {
        var prev: LocalDateTime? = null
        for (offset in -1..1) {
            val date = LocalDate.now().plusDays(offset.toLong())
            for ((_, time) in Store.sessionsFor(this, date)) {
                if (time.isBefore(nextTime) && (prev == null || time.isAfter(prev))) prev = time
            }
        }
        val p = prev ?: nextTime.minusHours(6)
        return p.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun updateHomeCountdown() {
        val view = homeCountdown ?: return
        if (homeNextAt <= 0) return
        val now = System.currentTimeMillis()
        view.text = Ui.fmtCountdown(homeNextAt - now)
        val total = (homeNextAt - homePrevAt).coerceAtLeast(1)
        homeRing?.fraction = ((homeNextAt - now).toFloat() / total).coerceIn(0f, 1f)
    }

    private fun challengeFullDays(): Int {
        val start = Store.challengeStart(this)
        val today = LocalDate.now()
        var day = start
        var count = 0
        var guard = 0
        val end = minOf(today, start.plusDays(20))
        while (!day.isAfter(end) && guard < 400) {
            if (Store.dayComplete(this, day)) count++
            day = day.plusDays(1)
            guard++
        }
        return count
    }

    // ---------------- الأذكار ----------------
    private fun buildAdhkar() {
        val cats = listOf("بعد الصلاة", "الصباح", "المساء", "النوم")
        val scrollRow = HorizontalScrollView(this)
        scrollRow.isHorizontalScrollBarEnabled = false
        val row = Ui.row(this)
        cats.forEachIndexed { i, label ->
            val b = Ui.chip(this, label, i == adhkarCategory)
            b.setOnClickListener { adhkarCategory = i; rebuild() }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            lp.marginEnd = Ui.dp(this, 8)
            row.addView(b, lp)
        }
        scrollRow.addView(row)
        content.addView(scrollRow, Ui.matchWrap())
        content.addView(Ui.spacer(this, 14))

        val list = when (adhkarCategory) {
            0 -> AdhkarData.AFTER_PRAYER
            1 -> AdhkarData.MORNING
            2 -> AdhkarData.EVENING
            else -> AdhkarData.SLEEP
        }
        val doneCount = list.indices.count { (adhkarCounts["$adhkarCategory:$it"] ?: 0) >= list[it].target }
        content.addView(
            Ui.text(
                this, "أتممت $doneCount من ${list.size} في هذا القسم",
                15f, Ui.MUTED, bold = true
            )
        )
        content.addView(Ui.spacer(this, 6))
        content.addView(
            Ui.progressBar(this, doneCount.toFloat() / list.size, Ui.GREEN),
            Ui.matchWrap()
        )
        content.addView(Ui.spacer(this, 14))

        list.forEachIndexed { idx, dhikr ->
            val key = "$adhkarCategory:$idx"
            val count = adhkarCounts[key] ?: 0
            val done = count >= dhikr.target
            val card = Ui.card(this, if (done) Ui.CARD_ALT else Ui.CARD)
            val head = Ui.row(this)
            head.addView(
                Ui.text(this, dhikr.title, 15f, Ui.GOLD_TEXT, bold = true), Ui.weight()
            )
            if (done) head.addView(Ui.icon(this, R.drawable.ic_check, 20, Ui.GREEN))
            card.addView(head, Ui.matchWrap())
            card.addView(Ui.spacer(this, 6))
            card.addView(Ui.text(this, dhikr.text, 19f, Ui.INK))
            card.addView(Ui.spacer(this, 10))
            card.addView(
                Ui.progressBar(this, count.toFloat() / dhikr.target, Ui.GOLD, 8),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 10))
            val r = Ui.row(this)
            r.addView(
                Ui.text(this, "$count / ${dhikr.target}", 18f, Ui.GREEN_DARK, bold = true),
                Ui.weight()
            )
            val countBtn = if (done) {
                Ui.button(this, "تم", Ui.GREEN, Color.WHITE, 16f)
            } else {
                Ui.goldButton(this, "عدّ", 16f)
            }
            countBtn.setOnClickListener {
                if (count < dhikr.target) {
                    adhkarCounts[key] = count + 1
                    Store.saveAdhkarCounts(this, adhkarCounts)
                    Notif.vibrateShort(this)
                    rebuild()
                }
            }
            r.addView(countBtn)
            card.addView(r, Ui.matchWrap())
            content.addView(card, Ui.matchWrap())
        }

        val reset = Ui.button(this, "تصفير عدّادات هذا القسم", Ui.CARD, Ui.INK, 15f)
        reset.setOnClickListener {
            adhkarCounts.keys.removeAll { it.startsWith("$adhkarCategory:") }
            Store.saveAdhkarCounts(this, adhkarCounts)
            rebuild()
        }
        content.addView(reset, Ui.matchWrap())
    }

    // ---------------- السبحة ----------------
    private fun buildTasbih() {
        val options = Store.tasbihOptions(this)
        if (tasbihDhikr >= options.size) tasbihDhikr = 0
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "السبحة"))
        val wirdDone = Store.tasbihTotalToday(this)
        val wirdGoal = Store.wirdGoal(this)
        card.addView(
            Ui.text(this, "ورد اليوم: $wirdDone من $wirdGoal", 15f, Ui.MUTED, bold = true)
        )
        card.addView(Ui.spacer(this, 6))
        card.addView(Ui.progressBar(this, wirdDone.toFloat() / wirdGoal, Ui.GOLD), Ui.matchWrap())
        card.addView(Ui.spacer(this, 16))

        card.addView(
            Ui.text(
                this, options[tasbihDhikr],
                23f, Ui.GREEN_DARK, bold = true, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 12))
        val dhikrRow = Ui.row(this)
        val prev = Ui.button(this, "الذكر السابق", Ui.CARD, Ui.INK, 14f)
        prev.setOnClickListener {
            tasbihDhikr = (tasbihDhikr - 1 + options.size) % options.size
            tasbihCount = 0; rebuild()
        }
        val next = Ui.button(this, "الذكر التالي", Ui.CARD, Ui.INK, 14f)
        next.setOnClickListener {
            tasbihDhikr = (tasbihDhikr + 1) % options.size
            tasbihCount = 0; rebuild()
        }
        val prevLp = Ui.weight(); prevLp.marginEnd = Ui.dp(this, 6)
        dhikrRow.addView(prev, prevLp)
        dhikrRow.addView(next, Ui.weight())
        card.addView(dhikrRow, Ui.matchWrap())
        card.addView(Ui.spacer(this, 18))

        // عدّاد دائري كبير بحلقة تقدم نحو الهدف
        val frame = FrameLayout(this)
        val size = Ui.dp(this, Ui.fitSizeDp(this, 250, 76))
        frame.layoutParams = LinearLayout.LayoutParams(size, size).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val ring = RingView(this)
        ring.trackColor = Ui.BORDER
        ring.progressColor = Ui.GOLD
        ring.strokeDp = 12f
        ring.fraction = tasbihCount.toFloat() / tasbihTarget
        frame.addView(ring, FrameLayout.LayoutParams(size, size))
        val big = Ui.button(this, tasbihCount.toString(), Ui.GREEN, Color.WHITE, 56f)
        big.background = Ui.gradient(intArrayOf(Ui.GREEN, Ui.GREEN_DARK, Ui.GREEN_DEEP), 110, this)
        val inner = (size * 0.82f).toInt()
        big.layoutParams = FrameLayout.LayoutParams(inner, inner, Gravity.CENTER)
        big.setOnClickListener {
            tasbihCount++
            Store.addTasbih(this)
            if (tasbihCount >= tasbihTarget) {
                Notif.vibrate(this, longArrayOf(0, 250, 150, 250))
                Toast.makeText(this, "أتممت $tasbihTarget — تقبل الله", Toast.LENGTH_SHORT).show()
                tasbihCount = 0
            } else {
                Notif.vibrateShort(this)
            }
            PrayerWidgetProvider.refresh(this)
            rebuild()
        }
        frame.addView(big)
        card.addView(frame)
        card.addView(Ui.spacer(this, 8))
        card.addView(
            Ui.text(this, "اضغط الدائرة للعدّ", 13f, Ui.MUTED, gravity = Gravity.CENTER),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 14))

        val targetRow = Ui.row(this)
        for (t in listOf(33, 100, 500)) {
            val b = Ui.chip(this, "هدف $t", tasbihTarget == t)
            b.setOnClickListener { tasbihTarget = t; tasbihCount = 0; rebuild() }
            val lp = Ui.weight()
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginStart = Ui.dp(this, 4); lp.marginEnd = Ui.dp(this, 4)
            targetRow.addView(b, lp)
        }
        card.addView(targetRow, Ui.matchWrap())
        card.addView(Ui.spacer(this, 12))
        val customBtn = Ui.button(
            this,
            if (Store.customDhikr(this).isBlank()) "إضافة ذكر مخصص" else "تعديل الذكر المخصص",
            Ui.CARD, Ui.INK, 15f
        )
        customBtn.setOnClickListener { showCustomDhikrDialog() }
        card.addView(customBtn, Ui.matchWrap())
        card.addView(Ui.spacer(this, 8))
        val reset = Ui.button(this, "تصفير العدّاد", Ui.CARD, Ui.INK, 15f)
        reset.setOnClickListener { tasbihCount = 0; rebuild() }
        card.addView(reset, Ui.matchWrap())
        content.addView(card, Ui.matchWrap())
    }

    private fun showCustomDhikrDialog() {
        val input = EditText(this)
        input.hint = "اكتب الذكر الذي تريد إضافته للسبحة"
        input.setText(Store.customDhikr(this))
        input.layoutDirection = View.LAYOUT_DIRECTION_RTL
        AlertDialog.Builder(this)
            .setTitle("ذكر مخصص")
            .setView(input)
            .setPositiveButton("حفظ") { _, _ ->
                Store.setCustomDhikr(this, input.text.toString())
                Toast.makeText(this, "تم حفظ الذكر المخصص", Toast.LENGTH_SHORT).show()
                rebuild()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------------- السجل ----------------
    private fun buildLog() {
        val today = LocalDate.now()
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "سجل الانتظام"))

        val start = Store.challengeStart(this)
        val dayNum = (ChronoUnit.DAYS.between(start, today) + 1).coerceIn(1, 21)
        val fullDays = challengeFullDays()
        var weekDone = 0
        var weekCounted = 0
        for (i in 0..6) {
            val d = today.minusDays(i.toLong())
            weekDone += Store.dayDoneCount(this, d)
            weekCounted += if (d == today) Store.dueCountedCount(this, d)
            else Store.countedCount(this, d)
        }

        val statsRow = Ui.row(this)
        statsRow.addView(statBox("السلسلة", "${Store.streak(this)}", "يوم كامل"), Ui.weight())
        statsRow.addView(Ui.hSpacer(this, 10))
        statsRow.addView(
            statBox("آخر 7 أيام", "$weekDone/${weekCounted.coerceAtLeast(weekDone)}", "صلاة"),
            Ui.weight()
        )
        card.addView(statsRow, Ui.matchWrap())
        card.addView(Ui.spacer(this, 14))
        card.addView(
            Ui.text(
                this, "تحدي 21 يومًا: اليوم $dayNum — أيام كاملة $fullDays من 21",
                16f, Ui.INK, bold = true
            )
        )
        card.addView(Ui.spacer(this, 6))
        card.addView(
            Ui.progressBar(this, fullDays.coerceAtMost(21) / 21f, Ui.GREEN),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 12))
        val shareBtn = Ui.goldButton(this, "ابعت تقريرك لرفيق التزامك", 15f)
        shareBtn.setOnClickListener { shareWeeklyReport(weekDone, weekCounted, fullDays) }
        card.addView(shareBtn, Ui.matchWrap())
        card.addView(Ui.spacer(this, 8))
        val resetChallenge = Ui.button(this, "بدء تحدي 21 يومًا من جديد", Ui.CARD, Ui.INK, 15f)
        resetChallenge.setOnClickListener {
            Store.resetChallenge(this)
            Toast.makeText(this, "بدأ تحدي جديد من اليوم. بالتوفيق", Toast.LENGTH_SHORT).show()
            rebuild()
        }
        card.addView(resetChallenge, Ui.matchWrap())
        content.addView(card, Ui.matchWrap())

        // تقويم الانتظام الشهري
        val calCard = Ui.card(this)
        val calHead = Ui.row(this)
        val prevBtn = Ui.button(this, "السابق", Ui.CARD, Ui.INK, 13f)
        prevBtn.minHeight = Ui.dp(this, 48)
        prevBtn.setOnClickListener { logMonth = logMonth.minusMonths(1); rebuild() }
        val nextBtn = Ui.button(this, "التالي", Ui.CARD, Ui.INK, 13f)
        nextBtn.minHeight = Ui.dp(this, 48)
        nextBtn.setOnClickListener {
            if (logMonth.isBefore(YearMonth.now())) { logMonth = logMonth.plusMonths(1); rebuild() }
        }
        calHead.addView(prevBtn)
        calHead.addView(
            Ui.text(
                this,
                logMonth.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale("ar"))),
                17f, Ui.GREEN_DARK, bold = true, gravity = Gravity.CENTER
            ),
            Ui.weight()
        )
        calHead.addView(nextBtn)
        calCard.addView(calHead, Ui.matchWrap())
        calCard.addView(Ui.spacer(this, 6))
        calCard.addView(
            Ui.text(
                this, "كل يوم ملوّن بنسبة صلواته المحسوبة: الأغمق أكمل، وما قبل التفعيل محايد",
                12.5f, Ui.MUTED, gravity = Gravity.CENTER
            ),
            Ui.matchWrap()
        )
        calCard.addView(Ui.spacer(this, 10))
        // أسماء الأيام تبدأ من السبت
        val dayNames = listOf("سبت", "أحد", "اثنين", "ثلاثاء", "أربعاء", "خميس", "جمعة")
        val namesRow = Ui.row(this)
        for (n in dayNames) {
            namesRow.addView(
                Ui.text(this, n, 11.5f, Ui.MUTED, bold = true, gravity = Gravity.CENTER),
                Ui.weight()
            )
        }
        calCard.addView(namesRow, Ui.matchWrap())
        calCard.addView(Ui.spacer(this, 6))
        val first = logMonth.atDay(1)
        // السبت=6 في DayOfWeek (الاثنين=1..الأحد=7) → إزاحة البداية
        val startOffset = (first.dayOfWeek.value + 1) % 7
        var dayCursor = first.minusDays(startOffset.toLong())
        val weeks = (startOffset + logMonth.lengthOfMonth() + 6) / 7
        for (w in 0 until weeks) {
            val row = Ui.row(this)
            for (d in 0 until 7) {
                val date = dayCursor
                val inMonth = YearMonth.from(date) == logMonth
                val counted = if (inMonth && !date.isAfter(today))
                    Store.countedCount(this, date) else 0
                val count = if (inMonth && !date.isAfter(today))
                    Store.dayDoneCount(this, date) else -1
                // نسبة الإتمام من المحسوب فقط: يوم التثبيت الجزئي لا يُعاقَب
                val ratio = if (counted > 0) count.toFloat() / counted else -1f
                val cell = Ui.text(
                    this, date.dayOfMonth.toString(), 14f,
                    when {
                        !inMonth -> Ui.BORDER
                        ratio >= 0.8f -> Color.WHITE
                        count >= 1 -> Ui.INK
                        else -> Ui.MUTED
                    },
                    bold = date == today, gravity = Gravity.CENTER
                )
                cell.background = when {
                    !inMonth -> null
                    date.isAfter(today) -> Ui.rounded(Ui.BG, 10, this, Ui.BORDER)
                    counted == 0 -> Ui.rounded(Ui.BG, 10, this, Ui.BORDER)
                    ratio >= 1f -> Ui.gradient(intArrayOf(Ui.GREEN, Ui.GREEN_DARK), 10, this)
                    ratio >= 0.8f -> Ui.rounded(blend(Ui.GREEN, Ui.CARD, 0.35f), 10, this)
                    ratio >= 0.6f -> Ui.rounded(blend(Ui.GREEN, Ui.CARD, 0.55f), 10, this)
                    count >= 1 -> Ui.rounded(blend(Ui.GOLD, Ui.CARD, 0.6f), 10, this)
                    else -> Ui.rounded(Ui.BG, 10, this, Ui.BORDER)
                }
                cell.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9))
                val lp = Ui.weight()
                lp.marginStart = Ui.dp(this, 2); lp.marginEnd = Ui.dp(this, 2)
                lp.bottomMargin = Ui.dp(this, 4)
                row.addView(cell, lp)
                dayCursor = dayCursor.plusDays(1)
            }
            calCard.addView(row, Ui.matchWrap())
        }
        content.addView(calCard, Ui.matchWrap())

        buildYearStats(today)

        // آخر 7 أيام بالتفصيل
        val week = Ui.card(this)
        week.addView(Ui.sectionTitle(this, "آخر 7 أيام"))
        for (i in 0..6) {
            val day = today.minusDays(i.toLong())
            week.addView(
                Ui.text(
                    this, if (i == 0) "اليوم" else day.toString(),
                    15f, Ui.INK, bold = i == 0
                )
            )
            val marks = Prayer.values().joinToString("   ") { p ->
                val mark = when {
                    Store.isDone(this, day, p) -> "✓"
                    Store.isBeforeActivation(this, day, p) -> "·"
                    else -> "—"
                }
                "${p.arabic} $mark"
            }
            week.addView(
                Ui.text(this, marks, 13.5f, Ui.MUTED),
                Ui.matchWrap()
            )
            week.addView(Ui.spacer(this, 8))
        }
        week.addView(
            Ui.text(this, "✓ تمت   — لم تتم   · قبل تفعيل الحارس", 12f, Ui.MUTED)
        )
        content.addView(week, Ui.matchWrap())

        // القضاء
        val qada = Store.qadaList(this)
        val qadaCard = Ui.card(this)
        qadaCard.addView(Ui.sectionTitle(this, "قائمة القضاء"))
        if (qada.isEmpty()) {
            qadaCard.addView(Ui.text(this, "لا صلوات فائتة مسجلة. أحسنت، واصل.", 16f, Ui.GREEN))
        } else {
            qadaCard.addView(
                Ui.text(this, "عليك ${qada.size} صلاة فائتة منذ بدء استخدام الحارس. اقضِها وعلّم عليها.", 15f, Ui.MUTED)
            )
            qadaCard.addView(Ui.spacer(this, 10))
            for ((date, p) in qada.take(60)) {
                val row = Ui.row(this)
                row.addView(Ui.text(this, "${p.arabic} — $date", 16f, Ui.INK), Ui.weight())
                val b = Ui.button(this, "قضيتها", Ui.GREEN, Color.WHITE, 14f)
                b.setOnClickListener {
                    Store.markDone(this, date, listOf(p))
                    Toast.makeText(this, "تقبل الله قضاء ${p.arabic}", Toast.LENGTH_SHORT).show()
                    rebuild()
                }
                row.addView(b)
                qadaCard.addView(row, Ui.matchWrap())
                qadaCard.addView(Ui.spacer(this, 6))
            }
            if (qada.size > 60) {
                qadaCard.addView(Ui.text(this, "و${qada.size - 60} أخرى…", 14f, Ui.MUTED))
            }
        }
        content.addView(qadaCard, Ui.matchWrap())

        val log = Store.emergencyLog(this)
        if (log.isNotEmpty()) {
            val emCard = Ui.card(this)
            emCard.addView(Ui.sectionTitle(this, "سجل خروج الطوارئ"))
            emCard.addView(Ui.text(this, log.joinToString("\n"), 15f, Ui.INK))
            content.addView(emCard, Ui.matchWrap())
        }

        // سجل الحماية والتلاعب
        val protCard = Ui.card(this)
        protCard.addView(Ui.sectionTitle(this, "سجل الحماية"))
        val protLog = Protection.protectionLog(this)
        if (protLog.isEmpty()) {
            protCard.addView(
                Ui.text(
                    this,
                    "لا أحداث حماية مسجلة بعد. هنا تظهر محاولات الفتح أثناء القفل، وتغيير الساعة، وإلغاء الصلاحيات، والتخفيفات المعلّقة وسريانها.",
                    15f, Ui.MUTED
                )
            )
        } else {
            val fmt = DateTimeFormatter.ofPattern("d MMMM HH:mm", Locale("ar"))
            for (entry in protLog.take(30)) {
                val whenText = java.time.LocalDateTime.ofInstant(
                    java.time.Instant.ofEpochMilli(entry.at), ZoneId.systemDefault()
                ).format(fmt)
                protCard.addView(
                    Ui.text(this, entry.type, 15f, Ui.INK, bold = true),
                    Ui.matchWrap()
                )
                protCard.addView(
                    Ui.text(this, "$whenText — ${entry.detail}", 13.5f, Ui.MUTED),
                    Ui.matchWrap()
                )
                protCard.addView(Ui.spacer(this, 10))
            }
            if (protLog.size > 30) {
                protCard.addView(
                    Ui.text(this, "و${protLog.size - 30} حدثًا أقدم محفوظًا في السجل.", 13f, Ui.MUTED)
                )
            }
        }
        content.addView(protCard, Ui.matchWrap())
    }

    /** إحصائيات سنة: خريطة التزام 365 يومًا وسلاسل ونسب شهرية وكل صلاة. */
    private fun buildYearStats(today: LocalDate) {
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "إحصائيات سنة كاملة"))
        val from = today.minusDays(364)
        val completeDays = mutableSetOf<LocalDate>()
        var day = from
        while (!day.isAfter(today)) {
            if (Store.dayComplete(this, day)) completeDays.add(day)
            day = day.plusDays(1)
        }
        val longest = StatsLogic.longestStreak(completeDays)
        val statsRow = Ui.row(this)
        statsRow.addView(
            statBox("أطول سلسلة", "$longest", "يوم كامل متتالٍ"), Ui.weight()
        )
        statsRow.addView(Ui.hSpacer(this, 10))
        statsRow.addView(
            statBox("أيام كاملة", "${completeDays.size}", "في آخر 365 يومًا"),
            Ui.weight()
        )
        card.addView(statsRow, Ui.matchWrap())
        card.addView(Ui.spacer(this, 14))
        card.addView(
            Ui.text(
                this,
                "خريطة الالتزام: كل مربع يوم، والأغمق أكمل. مرّر أفقيًا لترى السنة كلها.",
                13f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 8))
        // أعمدة أسابيع: 53 عمودًا × 7 أيام، يبدأ من أقدم يوم
        val heatScroll = HorizontalScrollView(this)
        heatScroll.isHorizontalScrollBarEnabled = false
        val heatRow = Ui.row(this)
        var cursor = from
        while (!cursor.isAfter(today)) {
            val col = Ui.column(this, 0)
            for (i in 0 until 7) {
                val date = cursor.plusDays(i.toLong())
                val cell = View(this)
                val size = Ui.dp(this, 13)
                val lp = LinearLayout.LayoutParams(size, size)
                lp.bottomMargin = Ui.dp(this, 3)
                lp.marginEnd = Ui.dp(this, 3)
                cell.layoutParams = lp
                cell.background = if (date.isAfter(today)) {
                    Ui.rounded(Ui.BG, 3, this, Ui.BORDER)
                } else {
                    val counted = Store.countedCount(this, date)
                    val done = Store.dayDoneCount(this, date)
                    val ratio = if (counted > 0) done.toFloat() / counted else -1f
                    when {
                        counted == 0 -> Ui.rounded(Ui.BG, 3, this, Ui.BORDER)
                        ratio >= 1f -> Ui.gradient(
                            intArrayOf(Ui.GREEN, Ui.GREEN_DARK), 3, this
                        )
                        ratio >= 0.8f -> Ui.rounded(blend(Ui.GREEN, Ui.CARD, 0.35f), 3, this)
                        ratio >= 0.6f -> Ui.rounded(blend(Ui.GREEN, Ui.CARD, 0.55f), 3, this)
                        done >= 1 -> Ui.rounded(blend(Ui.GOLD, Ui.CARD, 0.6f), 3, this)
                        else -> Ui.rounded(Ui.BG, 3, this, Ui.BORDER)
                    }
                }
                col.addView(cell)
            }
            heatRow.addView(col)
            cursor = cursor.plusDays(7)
        }
        heatScroll.addView(heatRow)
        card.addView(heatScroll, Ui.matchWrap())
        card.addView(Ui.spacer(this, 14))

        // نسبة كل شهر من آخر 12 شهرًا
        card.addView(
            Ui.text(this, "نسبة كل شهر", 16f, Ui.INK, bold = true), Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 8))
        val monthFmt = DateTimeFormatter.ofPattern("MMMM yyyy", Locale("ar"))
        for ((ym, done, counted) in StatsLogic.monthlyRatios(
            today, 12,
            { d -> Store.dayDoneCount(this, d) },
            { d -> if (d == today) Store.dueCountedCount(this, d)
                else Store.countedCount(this, d) }
        )) {
            val pct = if (counted > 0) done * 100 / counted else -1
            card.addView(
                Ui.text(
                    this,
                    if (pct >= 0) {
                        "${ym.format(monthFmt)}: $pct% ($done من $counted)"
                    } else {
                        "${ym.format(monthFmt)}: لا بيانات"
                    },
                    14.5f, Ui.INK
                ),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 4))
            if (pct >= 0) {
                card.addView(
                    Ui.progressBar(this, pct / 100f, Ui.GREEN, 8), Ui.matchWrap()
                )
                card.addView(Ui.spacer(this, 8))
            }
        }

        // أفضل وأضعف صلاة في السنة
        val rates = StatsLogic.prayerRates(
            from, today,
            { d, p -> Store.isDone(this, d, p) },
            { d, p ->
                !Store.isBeforeActivation(this, d, p) &&
                    (d.isBefore(today) || Store.isDone(this, d, p) ||
                        !DayLogic.sessionTime(
                            p, Store.dayTimes(this, d), Store.combinePair(this)
                        ).isAfter(LocalDateTime.now()))
            }
        ).filter { it.third > 0 }
        if (rates.isNotEmpty()) {
            card.addView(Ui.spacer(this, 6))
            card.addView(
                Ui.text(this, "نسبة كل صلاة في السنة", 16f, Ui.INK, bold = true),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 8))
            for ((p, done, due) in rates) {
                val pct = done * 100 / due
                card.addView(
                    Ui.text(
                        this, "${p.arabic}: $pct% ($done من $due)",
                        14.5f, Ui.INK
                    ),
                    Ui.matchWrap()
                )
                card.addView(Ui.spacer(this, 4))
                card.addView(
                    Ui.progressBar(this, pct / 100f, Ui.GOLD, 8), Ui.matchWrap()
                )
                card.addView(Ui.spacer(this, 8))
            }
            val best = rates.maxByOrNull { it.second.toFloat() / it.third }
            val weakest = rates.minByOrNull { it.second.toFloat() / it.third }
            if (best != null && weakest != null && best.first != weakest.first) {
                card.addView(
                    Ui.text(
                        this,
                        "أقوى صلواتك ${best.first.arabic}، وأضعفها ${weakest.first.arabic} — " +
                            "ركّز عليها الفترة الجاية.",
                        14.5f, Ui.GOLD_TEXT, bold = true
                    ),
                    Ui.matchWrap()
                )
            }
        }
        if (Store.sunnahEnabled(this)) {
            var sunnahWeek = 0
            for (i in 0..6) {
                sunnahWeek += Store.sunnahDoneCount(this, today.minusDays(i.toLong()))
            }
            card.addView(Ui.spacer(this, 8))
            card.addView(
                Ui.text(
                    this,
                    "السنن في آخر 7 أيام: $sunnahWeek من ${7 * SunnahItem.values().size}",
                    14.5f, Ui.INK
                ),
                Ui.matchWrap()
            )
        }
        content.addView(card, Ui.matchWrap())
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val r = (Color.red(a) * (1 - ratio) + Color.red(b) * ratio).toInt()
        val g = (Color.green(a) * (1 - ratio) + Color.green(b) * ratio).toInt()
        val bl = (Color.blue(a) * (1 - ratio) + Color.blue(b) * ratio).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun shareWeeklyReport(weekDone: Int, weekCounted: Int, fullDays: Int) {
        val today = LocalDate.now()
        val sb = StringBuilder()
        sb.append("تقرير انتظام الصلاة — حارس الصلاة\n")
        sb.append("${Hijri.format(today)}\n")
        sb.append("آخر 7 أيام: $weekDone من ${weekCounted.coerceAtLeast(weekDone)} صلاة محسوبة\n")
        sb.append("سلسلة الأيام الكاملة: ${Store.streak(this)} يوم\n")
        sb.append("تحدي 21 يومًا: $fullDays يوم كامل\n")
        if (Store.sunnahEnabled(this)) {
            var sunnahWeek = 0
            for (i in 0..6) {
                sunnahWeek += Store.sunnahDoneCount(this, today.minusDays(i.toLong()))
            }
            sb.append("السنن: $sunnahWeek من ${7 * SunnahItem.values().size}\n")
        }
        for (i in 6 downTo 0) {
            val day = today.minusDays(i.toLong())
            val marks = Prayer.values().joinToString(" ") { p ->
                val mark = when {
                    Store.isDone(this, day, p) -> "✓"
                    Store.isBeforeActivation(this, day, p) -> "·"
                    else -> "✗"
                }
                "${p.arabic}:$mark"
            }
            sb.append("$day  $marks\n")
        }
        sb.append("شجعني أكمل، وابعتلي تقريرك أنت كمان.\n")
        sb.append("حارس الصلاة: https://github.com/goma2001/salah-guard")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, sb.toString())
        }
        startActivity(Intent.createChooser(intent, "مشاركة تقرير الأسبوع"))
    }

    // ---------------- الإعدادات ----------------
    /**
     * صف تبديل: العنوان والوصف بعرض كامل، وشريحة الحالة («مفعّل/متوقف»)
     * تحتهما بعرض كامل — لا مزاحمة في عمود ضيق تقصّ النص أو تضغطه.
     */
    private fun toggleRow(
        parent: LinearLayout, title: String, desc: String, on: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        parent.addView(Ui.text(this, title, 16f, Ui.INK, bold = true), Ui.matchWrap())
        if (desc.isNotEmpty()) {
            parent.addView(Ui.text(this, desc, 13f, Ui.MUTED), Ui.matchWrap())
        }
        parent.addView(Ui.spacer(this, 8))
        val b = Ui.chip(this, if (on) "الحالة: مفعّل" else "الحالة: متوقف", on)
        b.setOnClickListener { onToggle(!on) }
        parent.addView(b, Ui.matchWrap())
        parent.addView(Ui.spacer(this, 16))
    }

    /**
     * عنصر تحكم بسطرين: العنوان كاملًا في سطر، وتحته زر − والقيمة وزر +
     * بأوزان متساوية — لا نص مضغوط في عمود ضيق أبدًا.
     */
    private fun stepperRow(
        parent: LinearLayout, label: String, valueText: String,
        onMinus: () -> Unit, onPlus: () -> Unit
    ) {
        parent.addView(Ui.text(this, label, 15f, Ui.INK, bold = true), Ui.matchWrap())
        parent.addView(Ui.spacer(this, 6))
        val row = Ui.row(this)
        val minus = Ui.button(this, "−", Ui.CARD, Ui.INK, 18f)
        minus.minHeight = Ui.dp(this, 48)
        minus.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6))
        minus.setOnClickListener { onMinus() }
        val minusLp = Ui.weight(1f); minusLp.marginEnd = Ui.dp(this, 8)
        row.addView(minus, minusLp)
        val value = Ui.text(
            this, valueText, 16f, Ui.GREEN_DARK, bold = true,
            gravity = Gravity.CENTER
        )
        value.background = Ui.rounded(Ui.CARD_ALT, 14, this, Ui.BORDER)
        value.setPadding(Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12))
        val valueLp = Ui.weight(2f); valueLp.marginEnd = Ui.dp(this, 8)
        row.addView(value, valueLp)
        val plus = Ui.button(this, "+", Ui.CARD, Ui.INK, 18f)
        plus.minHeight = Ui.dp(this, 48)
        plus.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6))
        plus.setOnClickListener { onPlus() }
        row.addView(plus, Ui.weight(1f))
        parent.addView(row, Ui.matchWrap())
        parent.addView(Ui.spacer(this, 12))
    }

    private fun toastWeakeningPending(what: String) {
        Toast.makeText(
            this,
            "$what تخفيف: سيسري بعد 24 ساعة إن لم تُلغِه من بطاقة الحماية.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun fmtApplyAt(millis: Long): String {
        val dt = java.time.LocalDateTime.ofInstant(
            java.time.Instant.ofEpochMilli(millis), ZoneId.systemDefault()
        )
        return dt.format(DateTimeFormatter.ofPattern("EEEE d MMMM — HH:mm", Locale("ar")))
    }

    /** بطاقة الحماية: المعلّق، لا تراجع، منع الحذف، كتم الإشعارات. */
    private fun buildProtectionCard() {
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "الحماية"))
        card.addView(
            Ui.text(
                this,
                "التشديد يسري فورًا، وأي تخفيف (تعطيل قفل صلاة، إزالة تطبيق محظور، زيادة مهلة الوضوء، تقليل التنبيه، إيقاف منبه الإيقاظ أو منع الحذف) يسري بعد 24 ساعة ويمكن إلغاؤه قبلها.",
                14.5f, Ui.MUTED
            )
        )
        card.addView(Ui.spacer(this, 12))

        val pending = Protection.pendingChanges(this)
        card.addView(Ui.text(this, "تخفيفات معلّقة", 16f, Ui.INK, bold = true), Ui.matchWrap())
        card.addView(Ui.spacer(this, 6))
        if (pending.isEmpty()) {
            card.addView(
                Ui.text(this, "لا تخفيفات معلّقة. الحماية بكامل قوتها.", 14.5f, Ui.MUTED),
                Ui.matchWrap()
            )
        } else {
            for (change in pending) {
                card.addView(
                    Ui.text(this, change.label, 15f, Ui.INK, bold = true),
                    Ui.matchWrap()
                )
                card.addView(
                    Ui.text(
                        this, "يسري: ${fmtApplyAt(change.applyAtWall)}",
                        13.5f, Ui.RED
                    ),
                    Ui.matchWrap()
                )
                card.addView(Ui.spacer(this, 6))
                val cancelBtn = Ui.button(this, "إلغاء هذا التخفيف", Ui.GREEN, Color.WHITE, 15f)
                cancelBtn.minHeight = Ui.dp(this, 48)
                cancelBtn.setOnClickListener {
                    Protection.cancelPending(this, change.kind, change.target)
                    Toast.makeText(this, "أُلغي التخفيف المعلّق", Toast.LENGTH_SHORT).show()
                    rebuild()
                }
                card.addView(cancelBtn, Ui.matchWrap())
                card.addView(Ui.spacer(this, 12))
            }
        }

        card.addView(Ui.spacer(this, 8))
        card.addView(Ui.text(this, "وضع «لا تراجع» — 21 يومًا", 16f, Ui.INK, bold = true), Ui.matchWrap())
        card.addView(Ui.spacer(this, 6))
        if (Protection.noRetreatActive(this)) {
            val daysLeft = (Protection.noRetreatRemainingMs(this) / 86_400_000L).toInt() + 1
            card.addView(
                Ui.text(
                    this,
                    "الوضع يعمل الآن. متبقي $daysLeft يوم حتى ينتهي تلقائيًا. لا خروج طوارئ من التطبيق ولا تعطيل لقفل الصلوات أثناءه.",
                    14.5f, Ui.INK
                ),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 8))
            val state = Protection.noRetreatState(this)
            when {
                Protection.noRetreatExitReady(this) -> {
                    val endBtn = Ui.button(this, "إنهاء «لا تراجع» الآن", Ui.CARD, Ui.RED, 15f)
                    endBtn.minHeight = Ui.dp(this, 48)
                    endBtn.setOnClickListener {
                        if (Protection.finishNoRetreat(this, automatic = false)) {
                            Toast.makeText(this, "انتهى وضع لا تراجع", Toast.LENGTH_LONG).show()
                        }
                        rebuild()
                    }
                    card.addView(endBtn, Ui.matchWrap())
                }
                state.exitRequestedWall > 0 -> {
                    card.addView(
                        Ui.text(
                            this,
                            "طلبت الإنهاء المبكر. يمكنك الإنهاء بعد: ${fmtApplyAt(state.exitReadyWall())}",
                            14.5f, Ui.RED
                        ),
                        Ui.matchWrap()
                    )
                    card.addView(Ui.spacer(this, 8))
                    val cancelExit = Ui.button(this, "إلغاء طلب الإنهاء والاستمرار", Ui.GREEN, Color.WHITE, 15f)
                    cancelExit.minHeight = Ui.dp(this, 48)
                    cancelExit.setOnClickListener {
                        Protection.cancelNoRetreatExitRequest(this)
                        rebuild()
                    }
                    card.addView(cancelExit, Ui.matchWrap())
                }
                else -> {
                    val reqBtn = Ui.button(this, "طلب إنهاء مبكر (انتظار 24 ساعة)", Ui.CARD, Ui.INK, 15f)
                    reqBtn.minHeight = Ui.dp(this, 48)
                    reqBtn.setOnClickListener {
                        Protection.requestNoRetreatExit(this)
                        Toast.makeText(
                            this,
                            "بدأ انتظار 24 ساعة. بعدها فقط يمكنك الإنهاء.",
                            Toast.LENGTH_LONG
                        ).show()
                        rebuild()
                    }
                    card.addView(reqBtn, Ui.matchWrap())
                }
            }
        } else {
            card.addView(
                Ui.text(
                    this,
                    "عهد 21 يومًا: لا خروج طوارئ من التطبيق، لا تعطيل لقفل الصلوات، وأي تخفيف آخر يبقى مؤجلًا 24 ساعة. الإنهاء المبكر يحتاج انتظار 24 ساعة بعد طلبه. مكالمات الهاتف والطوارئ متاحة دائمًا.",
                    14.5f, Ui.MUTED
                ),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 8))
            val startBtn = Ui.goldButton(this, "تفعيل «لا تراجع» 21 يومًا", 16f)
            startBtn.minHeight = Ui.dp(this, 52)
            startBtn.setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle("تفعيل وضع «لا تراجع»؟")
                    .setMessage(
                        "لمدة 21 يومًا من الآن:\n" +
                            "• لا خروج طوارئ من التطبيق أثناء القفل.\n" +
                            "• لا تعطيل لقفل أي صلاة.\n" +
                            "• أي تخفيف آخر يسري بعد 24 ساعة فقط.\n" +
                            "• الإنهاء المبكر: تطلب اليوم وتنهي بعد 24 ساعة.\n" +
                            "• مكالمات الهاتف والطوارئ تعمل دائمًا.\n\n" +
                            "هذا عهد بينك وبين نفسك. متأكد؟"
                    )
                    .setPositiveButton("نعم، أفعّله") { _, _ ->
                        Protection.startNoRetreat(this)
                        Toast.makeText(
                            this, "بدأ وضع لا تراجع — 21 يومًا. ربنا يثبتك.",
                            Toast.LENGTH_LONG
                        ).show()
                        rebuild()
                    }
                    .setNegativeButton("ليس الآن", null)
                    .show()
            }
            card.addView(startBtn, Ui.matchWrap())
        }

        card.addView(Ui.spacer(this, 14))
        card.addView(Ui.text(this, "منع حذف التطبيق وكتم الإشعارات", 16f, Ui.INK, bold = true), Ui.matchWrap())
        card.addView(Ui.spacer(this, 6))
        card.addView(
            Ui.text(
                this,
                "فعّلهما من بطاقة «سلامة الحماية» بالأسفل. منع الحذف بمسؤول جهاز بلا أي سياسات أخرى، وكتم الإشعارات يرصد اسم حزمة الإشعار فقط ولا يقرأ محتواه أبدًا.",
                14.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        content.addView(card, Ui.matchWrap())
    }

    /** بطاقة صوت الأذان: ملف من الجهاز لكل صلاة أو للكل، ودرجة صوت ومعاينة. */
    private fun buildAdhanCard() {
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "صوت الأذان"))
        card.addView(
            Ui.text(
                this,
                "اختر ملف صوت أذان من جوالك — تسجيلك أو أي ملف عندك — لكل صلاة " +
                    "أو صوتًا واحدًا للكل، وسيُنسخ داخل التطبيق ويعمل كاملًا عند " +
                    "الأذان. الإيقاف بالضغط من شاشة القفل أو الإشعار الحي. " +
                    "بلا ملف مختار يبقى صوت منبّه جهازك " +
                    "(${AdhanPlayer.defaultAlarmTitle(this)}) كما هو.",
                14.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 12))
        // صوت واحد للكل
        val allHas = Store.adhanFile(this, "ALL") != null
        card.addView(
            Ui.text(
                this,
                if (allHas) "الصوت العام: ملف مختار من جهازك"
                else "الصوت العام: صوت منبّه الجهاز",
                16f, Ui.INK, bold = true
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 8))
        val pickAll = Ui.button(
            this,
            if (allHas) "تغيير الصوت العام" else "اختيار صوت أذان للكل",
            Ui.GREEN, Color.WHITE, 15f
        )
        pickAll.minHeight = Ui.dp(this, 52)
        pickAll.setOnClickListener { pickAdhanFile("ALL") }
        card.addView(pickAll, Ui.matchWrap())
        if (allHas) {
            card.addView(Ui.spacer(this, 8))
            val removeAll = Ui.button(this, "حذف الصوت العام", Ui.CARD, Ui.RED, 15f)
            removeAll.minHeight = Ui.dp(this, 48)
            removeAll.setOnClickListener {
                AdhanPlayer.stop()
                AdhanPlayer.removeSound(this, "ALL")
                rebuild()
            }
            card.addView(removeAll, Ui.matchWrap())
        }
        card.addView(Ui.spacer(this, 16))
        for (p in Prayer.values()) {
            val hasOwn = Store.adhanFile(this, p.name) != null
            val box = Ui.column(this, 14)
            box.background = Ui.rounded(Ui.BG, 18, this, Ui.BORDER)
            box.addView(
                Ui.text(this, "أذان ${p.arabic}", 17f, Ui.GREEN_DARK, bold = true),
                Ui.matchWrap()
            )
            box.addView(Ui.spacer(this, 4))
            box.addView(
                Ui.text(
                    this,
                    when {
                        hasOwn -> "صوت خاص بهذه الصلاة من جهازك"
                        allHas -> "يستخدم الصوت العام"
                        else -> "صوت منبّه الجهاز"
                    },
                    13.5f, Ui.MUTED
                ),
                Ui.matchWrap()
            )
            box.addView(Ui.spacer(this, 8))
            val pick = Ui.button(
                this,
                if (hasOwn) "تغيير صوت ${p.arabic}" else "اختيار صوت خاص بـ${p.arabic}",
                Ui.CARD, Ui.INK, 15f
            )
            pick.minHeight = Ui.dp(this, 52)
            pick.setOnClickListener { pickAdhanFile(p.name) }
            box.addView(pick, Ui.matchWrap())
            if (hasOwn || allHas) {
                box.addView(Ui.spacer(this, 8))
                val preview = Ui.button(
                    this,
                    if (AdhanPlayer.isPlaying()) "إيقاف المعاينة" else "معاينة الصوت",
                    Ui.CARD, Ui.INK, 15f
                )
                preview.minHeight = Ui.dp(this, 48)
                preview.setOnClickListener {
                    if (AdhanPlayer.isPlaying()) AdhanPlayer.stop()
                    else if (!AdhanPlayer.preview(this, p.name)) {
                        Toast.makeText(
                            this, "تعذر تشغيل الملف، جرّب ملف صوت آخر",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    rebuild()
                }
                box.addView(preview, Ui.matchWrap())
            }
            if (hasOwn) {
                box.addView(Ui.spacer(this, 8))
                val remove = Ui.button(
                    this, "حذف الصوت الخاص بـ${p.arabic}", Ui.CARD, Ui.RED, 15f
                )
                remove.minHeight = Ui.dp(this, 48)
                remove.setOnClickListener {
                    AdhanPlayer.stop()
                    AdhanPlayer.removeSound(this, p.name)
                    rebuild()
                }
                box.addView(remove, Ui.matchWrap())
            }
            box.addView(Ui.spacer(this, 8))
            stepperRow(
                box, "درجة صوت أذان ${p.arabic}",
                "${Store.adhanVolume(this, p)}%",
                {
                    Store.setAdhanVolume(this, p, Store.adhanVolume(this, p) - 10)
                    rebuild()
                },
                {
                    Store.setAdhanVolume(this, p, Store.adhanVolume(this, p) + 10)
                    rebuild()
                }
            )
            val boxLp = Ui.matchWrap(); boxLp.bottomMargin = Ui.dp(this, 12)
            card.addView(box, boxLp)
        }
        content.addView(card, Ui.matchWrap())
    }

    private fun pickAdhanFile(key: String) {
        pendingAdhanKey = key
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        @Suppress("DEPRECATION") startActivityForResult(intent, 61)
    }

    /** بطاقة وضع المسجد والإقامة. */
    private fun buildMosqueCard() {
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "وضع المسجد والإقامة"))
        toggleRow(
            card, "وضع المسجد",
            "من الأذان حتى إتمام الصلاة والأذكار يصبح الجوال صامتًا أو اهتزازًا " +
                "فقط، ثم يعود وضعه السابق كما كان. الصامت الكامل يحتاج إذن " +
                "«عدم الإزعاج» من بطاقة سلامة الحماية؛ بدونه يعمل الاهتزاز.",
            Store.mosqueMode(this)
        ) { v ->
            Store.setMosqueMode(this, v)
            if (!v) MosqueMode.restore(this)
            rebuild()
        }
        if (Store.mosqueMode(this)) {
            val styleRow = Ui.row(this)
            val vib = Ui.chip(this, "اهتزاز فقط", Store.mosqueVibrate(this))
            vib.setOnClickListener { Store.setMosqueVibrate(this, true); rebuild() }
            val vibLp = Ui.weight()
            vibLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            vibLp.marginEnd = Ui.dp(this, 8)
            styleRow.addView(vib, vibLp)
            val silent = Ui.chip(this, "صامت تمامًا", !Store.mosqueVibrate(this))
            silent.setOnClickListener {
                Store.setMosqueVibrate(this, false)
                if (!MosqueMode.policyAccessGranted(this)) {
                    Toast.makeText(
                        this,
                        "فعّل إذن عدم الإزعاج من بطاقة سلامة الحماية ليصمت الجوال تمامًا",
                        Toast.LENGTH_LONG
                    ).show()
                }
                rebuild()
            }
            val silentLp = Ui.weight()
            silentLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            styleRow.addView(silent, silentLp)
            card.addView(styleRow, Ui.matchWrap())
            card.addView(Ui.spacer(this, 16))
        }
        card.addView(
            Ui.text(this, "عدّاد الإقامة", 16f, Ui.INK, bold = true), Ui.matchWrap()
        )
        card.addView(
            Ui.text(
                this,
                "دقائق بين الأذان والإقامة في مسجدك لكل صلاة، تظهر عدّادًا في " +
                    "الإشعار الحي وشاشة القفل. صفر يعني بلا عدّاد.",
                13.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 10))
        for (p in Prayer.values()) {
            val minutes = Store.iqamaMinutes(this, p)
            stepperRow(
                card, "إقامة ${p.arabic}",
                if (minutes == 0) "بدون عدّاد" else "بعد $minutes دقيقة",
                {
                    Store.setIqamaMinutes(this, p, minutes - 5)
                    Notif.refreshLive(this)
                    rebuild()
                },
                {
                    Store.setIqamaMinutes(this, p, minutes + 5)
                    Notif.refreshLive(this)
                    rebuild()
                }
            )
        }
        content.addView(card, Ui.matchWrap())
    }

    /** بطاقة وضع التركيز: جدول وجلسات يدوية بحماية عدم التخفيف الفوري. */
    private fun buildFocusCard() {
        val card = Ui.card(this)
        card.addView(Ui.sectionTitle(this, "وضع التركيز"))
        card.addView(
            Ui.text(
                this,
                "نفس التطبيقات المشتتة المحظورة تُقفل بجدول من اختيارك خارج " +
                    "أوقات الصلاة، أو بجلسة يدوية بمؤقّت. الصلاة أولى دائمًا: " +
                    "لا يعمل التركيز أثناء جلسة صلاة. تقصير الجدول أو إيقافه " +
                    "تخفيف يسري بعد 24 ساعة، وتوسيعه فوري. الجلسة اليدوية " +
                    "لا تُنهى مبكرًا من التطبيق.",
                14.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 12))
        val focusOffPending = Protection.pendingFor(
            this, Protection.KIND_FOCUS_OFF, "focus"
        )
        toggleRow(
            card, "جدول التركيز اليومي",
            if (focusOffPending != null) {
                "إيقاف معلّق يسري ${fmtApplyAt(focusOffPending.applyAtWall)} — اضغط للإلغاء"
            } else {
                "قفل المشتتة في الأيام والساعات المختارة تحت"
            },
            Store.focusScheduleEnabled(this)
        ) { v ->
            when {
                focusOffPending != null -> {
                    Protection.cancelPending(this, Protection.KIND_FOCUS_OFF, "focus")
                    Toast.makeText(this, "أُلغي إيقاف جدول التركيز المعلّق", Toast.LENGTH_LONG).show()
                }
                v -> {
                    Store.setFocusScheduleEnabled(this, true)
                    GuardService.start(this)
                }
                else -> {
                    Protection.requestWeakening(
                        this, Protection.KIND_FOCUS_OFF, "focus", 0,
                        "إيقاف جدول وضع التركيز"
                    )
                    toastWeakeningPending("إيقاف جدول التركيز")
                }
            }
            rebuild()
        }
        // أيام الجدول
        val dayNames = listOf(
            6 to "السبت", 7 to "الأحد", 1 to "الاثنين", 2 to "الثلاثاء",
            3 to "الأربعاء", 4 to "الخميس", 5 to "الجمعة"
        )
        card.addView(
            Ui.text(this, "أيام الجدول", 15f, Ui.INK, bold = true), Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 8))
        var dayRow = Ui.row(this)
        dayNames.forEachIndexed { index, (dayNum, label) ->
            val selected = dayNum in Store.focusDays(this)
            val chip = Ui.chip(this, label, selected)
            chip.setOnClickListener { toggleFocusDay(dayNum) }
            val lp = Ui.weight()
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginStart = Ui.dp(this, 3); lp.marginEnd = Ui.dp(this, 3)
            lp.bottomMargin = Ui.dp(this, 8)
            dayRow.addView(chip, lp)
            if (index == 3) {
                card.addView(dayRow, Ui.matchWrap())
                dayRow = Ui.row(this)
            }
        }
        card.addView(dayRow, Ui.matchWrap())
        card.addView(Ui.spacer(this, 6))
        val startMin = Store.focusStartMinute(this)
        val endMin = Store.focusEndMinute(this)
        stepperRow(
            card, "بداية التركيز",
            Ui.fmtTime12(startMin / 60, startMin % 60),
            { changeFocusWindow(startMin - 30, endMin) },
            { changeFocusWindow(startMin + 30, endMin) }
        )
        stepperRow(
            card, "نهاية التركيز",
            Ui.fmtTime12(endMin / 60, endMin % 60),
            { changeFocusWindow(startMin, endMin - 30) },
            { changeFocusWindow(startMin, endMin + 30) }
        )
        val focusSetPending = Protection.pendingFor(
            this, Protection.KIND_FOCUS_SET, "focus"
        )
        if (focusSetPending != null) {
            card.addView(
                Ui.text(
                    this,
                    "تقصير معلّق لجدول التركيز يسري " +
                        "${fmtApplyAt(focusSetPending.applyAtWall)} إن لم تُلغِه.",
                    13.5f, Ui.RED
                ),
                Ui.matchWrap()
            )
            card.addView(Ui.spacer(this, 8))
            val cancelFocus = Ui.button(
                this, "إلغاء تقصير جدول التركيز", Ui.GREEN, Color.WHITE, 15f
            )
            cancelFocus.minHeight = Ui.dp(this, 48)
            cancelFocus.setOnClickListener {
                Protection.cancelPending(this, Protection.KIND_FOCUS_SET, "focus")
                rebuild()
            }
            card.addView(cancelFocus, Ui.matchWrap())
            card.addView(Ui.spacer(this, 12))
        }
        // جلسة يدوية
        card.addView(
            Ui.text(this, "جلسة تركيز الآن", 16f, Ui.INK, bold = true), Ui.matchWrap()
        )
        card.addView(Ui.spacer(this, 8))
        val manualRemain = Store.focusManualRemainingMs(this)
        if (manualRemain > 0) {
            card.addView(
                Ui.text(
                    this,
                    "جلسة تعمل الآن: متبقي ${Ui.fmtCountdown(manualRemain)}. " +
                        "لا تُنهى مبكرًا — هذا قصدها.",
                    15f, Ui.GREEN_DARK, bold = true
                ),
                Ui.matchWrap()
            )
        } else {
            val manualRow = Ui.row(this)
            for (minutes in listOf(25, 50, 90)) {
                val b = Ui.chip(this, "$minutes دقيقة", false)
                b.setOnClickListener {
                    Store.startFocusManual(this, minutes)
                    GuardService.start(this)
                    Notif.refreshLive(this)
                    Toast.makeText(
                        this,
                        "بدأت جلسة تركيز $minutes دقيقة. المشتتة مقفولة حتى تنتهي.",
                        Toast.LENGTH_LONG
                    ).show()
                    rebuild()
                }
                val lp = Ui.weight()
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                lp.marginStart = Ui.dp(this, 4); lp.marginEnd = Ui.dp(this, 4)
                manualRow.addView(b, lp)
            }
            card.addView(manualRow, Ui.matchWrap())
        }
        content.addView(card, Ui.matchWrap())
    }

    private fun toggleFocusDay(dayNum: Int) {
        val oldDays = Store.focusDays(this)
        val newDays = if (dayNum in oldDays) oldDays - dayNum else oldDays + dayNum
        if (newDays.isEmpty()) {
            Toast.makeText(this, "اختر يومًا واحدًا على الأقل", Toast.LENGTH_SHORT).show()
            return
        }
        applyFocusChange(newDays, Store.focusStartMinute(this), Store.focusEndMinute(this))
    }

    private fun changeFocusWindow(newStart: Int, newEnd: Int) {
        applyFocusChange(
            Store.focusDays(this),
            Math.floorMod(newStart, 1440), Math.floorMod(newEnd, 1440)
        )
    }

    /** توسيع جدول التركيز فوري، وتقصيره معلّق 24 ساعة. */
    private fun applyFocusChange(days: Set<Int>, startMin: Int, endMin: Int) {
        val weakens = FocusLogic.scheduleWeakens(
            Store.focusDays(this), Store.focusStartMinute(this),
            Store.focusEndMinute(this), days, startMin, endMin
        )
        if (weakens) {
            Protection.requestWeakening(
                this, Protection.KIND_FOCUS_SET, "focus", 0,
                "تقصير جدول وضع التركيز",
                detail = FocusLogic.encode(days, startMin, endMin)
            )
            toastWeakeningPending("تقصير جدول التركيز")
        } else {
            Protection.cancelPending(this, Protection.KIND_FOCUS_SET, "focus")
            Store.applyFocusSchedule(this, days, startMin, endMin)
            GuardService.start(this)
            Notif.refreshLive(this)
        }
        rebuild()
    }

    /**
     * جمع صلاة مع صلاة تانية — استثناء اختياري.
     * الافتراضي: كل صلاة بتوقيتها لوحدها. من اختار الجمع تُؤجَّل الأولى
     * وتُصلّى مع الثانية بجلسة واحدة وإيقاظ عند الثانية فقط.
     * تفعيل الجمع يؤجل صلاة فهو تخفيف معلّق 24 ساعة، وإلغاؤه فوري.
     */
    private fun buildCombineSection(parent: LinearLayout) {
        val pair = Store.combinePair(this)
        parent.addView(
            Ui.text(this, "جمع صلاة مع صلاة تانية", 16f, Ui.INK, bold = true),
            Ui.matchWrap()
        )
        parent.addView(
            Ui.text(
                this,
                if (pair == null) {
                    "كل صلاة بتوقيتها لوحدها، وده الافتراضي. لو ظروفك تستدعي، " +
                        "تقدر تختار صلاة تُؤجَّل وتُصلّى مع صلاة بعدها: الإيقاظ " +
                        "والقفل عند التانية فقط، وجلسة واحدة بمؤقّت أطول وأذكار مرة واحدة."
                } else {
                    "عندك جمع شغال: ${pair.first.arabic} يُصلّى مع ${pair.second.arabic}. " +
                        "${pair.first.arabic} لا يوقظك ولا يقفل الجوال، وعند " +
                        "${pair.second.arabic} جلسة واحدة للصلاتين بمنبّه يوقظك " +
                        "ومؤقّت ${CombineLogic.minPrayMinutes(CombineLogic.keyOf(pair.first, pair.second))} دقيقة وأذكار مرة واحدة."
                },
                14.5f, Ui.MUTED
            ),
            Ui.matchWrap()
        )
        parent.addView(Ui.spacer(this, 10))
        val pending = Protection.pendingFor(this, Protection.KIND_COMBINE_SET, "combine")
        if (pending != null) {
            parent.addView(
                Ui.text(
                    this,
                    "${pending.label} — يسري ${fmtApplyAt(pending.applyAtWall)} إن لم تُلغِه.",
                    13.5f, Ui.RED
                ),
                Ui.matchWrap()
            )
            parent.addView(Ui.spacer(this, 8))
            val cancelBtn = Ui.button(
                this, "إلغاء تغيير الجمع المعلّق", Ui.GREEN, Color.WHITE, 15f
            )
            cancelBtn.minHeight = Ui.dp(this, 48)
            cancelBtn.setOnClickListener {
                Protection.cancelPending(this, Protection.KIND_COMBINE_SET, "combine")
                rebuild()
            }
            parent.addView(cancelBtn, Ui.matchWrap())
            parent.addView(Ui.spacer(this, 10))
        }
        val chooseBtn = Ui.button(
            this,
            if (pair == null) "اختيار صلاة تُجمع مع صلاة تانية"
            else "تغيير صلاتي الجمع",
            Ui.CARD, Ui.INK, 15f
        )
        chooseBtn.minHeight = Ui.dp(this, 52)
        chooseBtn.setOnClickListener { showCombineDialog() }
        parent.addView(chooseBtn, Ui.matchWrap())
        if (pair != null) {
            parent.addView(Ui.spacer(this, 8))
            val offBtn = Ui.button(
                this, "إلغاء الجمع — كل صلاة بتوقيتها", Ui.CARD, Ui.INK, 15f
            )
            offBtn.minHeight = Ui.dp(this, 52)
            offBtn.setOnClickListener {
                Protection.requestCombineChange(this, null)
                Toast.makeText(
                    this, "اتلغى الجمع. كل صلاة بتوقيتها لوحدها من دلوقتي.",
                    Toast.LENGTH_LONG
                ).show()
                rebuild()
            }
            parent.addView(offBtn, Ui.matchWrap())
        }
        parent.addView(Ui.spacer(this, 16))
    }

    private fun showCombineDialog() {
        val firstOptions = Prayer.values().dropLast(1)
        AlertDialog.Builder(this)
            .setTitle("أي صلاة تُؤجَّل؟")
            .setItems(firstOptions.map { it.arabic }.toTypedArray()) { _, which ->
                val from = firstOptions[which]
                val secondOptions = Prayer.values().filter { it.ordinal > from.ordinal }
                AlertDialog.Builder(this)
                    .setTitle("${from.arabic} يُصلّى مع أي صلاة؟")
                    .setItems(secondOptions.map { it.arabic }.toTypedArray()) { _, w2 ->
                        val with = secondOptions[w2]
                        if (Protection.noRetreatActive(this)) {
                            Toast.makeText(
                                this,
                                "وضع «لا تراجع» يعمل: لا تأجيل لصلاة حتى ينتهي.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@setItems
                        }
                        val immediate = Protection.requestCombineChange(this, from to with)
                        Toast.makeText(
                            this,
                            if (immediate) {
                                "بقى ${from.arabic} يُصلّى مع ${with.arabic}"
                            } else {
                                "جمع ${from.arabic} مع ${with.arabic} يؤجل " +
                                    "${from.arabic}، فسيُطبق بعد 24 ساعة حمايةً لك"
                            },
                            Toast.LENGTH_LONG
                        ).show()
                        rebuild()
                    }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun buildSettings() {
        buildProtectionCard()
        // المظهر
        val appearance = Ui.card(this)
        appearance.addView(Ui.sectionTitle(this, "المظهر"))
        appearance.addView(Ui.text(this, "سمة الألوان", 15f, Ui.INK, bold = true))
        appearance.addView(Ui.spacer(this, 8))
        val themeRow = Ui.row(this)
        val themes = listOf(
            "EMERALD" to "زمردي", "NAVY" to "ليلي",
            "SAND" to "رملي", "AUTO" to "تلقائي"
        )
        for ((mode, label) in themes) {
            val b = Ui.chip(this, label, Store.themeMode(this) == mode)
            b.setOnClickListener {
                Store.setThemeMode(this, mode)
                renderScreen()
            }
            val lp = Ui.weight()
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginStart = Ui.dp(this, 3); lp.marginEnd = Ui.dp(this, 3)
            themeRow.addView(b, lp)
        }
        appearance.addView(themeRow, Ui.matchWrap())
        appearance.addView(Ui.spacer(this, 6))
        appearance.addView(
            Ui.text(
                this, "التلقائي يتبع وضع النظام الليلي. تُطبق السمة فورًا على كل الشاشات وشاشة القفل.",
                13f, Ui.MUTED
            )
        )
        appearance.addView(Ui.spacer(this, 14))
        appearance.addView(Ui.text(this, "حجم الخط", 15f, Ui.INK, bold = true))
        appearance.addView(Ui.spacer(this, 8))
        val fontRow = Ui.row(this)
        val normal = Ui.chip(this, "عادي", Store.fontScale(this) < 1.1f)
        normal.setOnClickListener { Store.setFontScale(this, 1.0f); renderScreen() }
        val large = Ui.chip(this, "كبير", Store.fontScale(this) >= 1.1f)
        large.setOnClickListener { Store.setFontScale(this, 1.18f); renderScreen() }
        val lp1 = Ui.weight()
        lp1.height = ViewGroup.LayoutParams.MATCH_PARENT
        lp1.marginEnd = Ui.dp(this, 4)
        fontRow.addView(normal, lp1)
        val lp2 = Ui.weight()
        lp2.height = ViewGroup.LayoutParams.MATCH_PARENT
        fontRow.addView(large, lp2)
        appearance.addView(fontRow, Ui.matchWrap())
        content.addView(appearance, Ui.matchWrap())

        // إعدادات كل صلاة
        val perPrayer = Ui.card(this)
        perPrayer.addView(Ui.sectionTitle(this, "إعدادات كل صلاة"))
        perPrayer.addView(
            Ui.text(
                this,
                "لكل صلاة: تفعيل القفل أو تعطيله (يبقى التنبيه)، دقائق التنبيه المسبق، وتعديل يدوي للوقت بالدقائق.",
                13.5f, Ui.MUTED
            )
        )
        perPrayer.addView(Ui.spacer(this, 12))
        for (p in Prayer.values()) {
            val box = Ui.column(this, 14)
            box.background = Ui.rounded(Ui.BG, 18, this, Ui.BORDER)
            box.addView(
                Ui.text(this, p.arabic, 18f, Ui.GREEN_DARK, bold = true),
                Ui.matchWrap()
            )
            box.addView(Ui.spacer(this, 8))
            val lockPending = Protection.pendingFor(
                this, Protection.KIND_LOCK_OFF, p.name
            )
            val lockChip = Ui.chip(
                this,
                when {
                    lockPending != null -> "تعطيل معلّق — إلغاء؟"
                    Store.lockEnabled(this, p) -> "القفل مفعّل"
                    else -> "القفل متوقف"
                },
                Store.lockEnabled(this, p)
            )
            lockChip.setOnClickListener {
                when {
                    lockPending != null -> {
                        Protection.cancelPending(this, Protection.KIND_LOCK_OFF, p.name)
                        Toast.makeText(
                            this, "أُلغي تعطيل قفل ${p.arabic} المعلّق",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    Store.lockEnabled(this, p) -> {
                        if (Protection.noRetreatActive(this)) {
                            Toast.makeText(
                                this,
                                "وضع «لا تراجع» يعمل: لا تعطيل لقفل الصلوات حتى ينتهي.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            Protection.requestWeakening(
                                this, Protection.KIND_LOCK_OFF, p.name, 0,
                                "تعطيل قفل صلاة ${p.arabic}"
                            )
                            toastWeakeningPending("تعطيل قفل ${p.arabic}")
                        }
                    }
                    else -> {
                        Store.setLockEnabled(this, p, true)
                        Scheduler.scheduleAll(this)
                    }
                }
                rebuild()
            }
            // شريحة حالة القفل بعرض كامل تحت الاسم: لا قصّ لنصها الطويل
            box.addView(lockChip, Ui.matchWrap())
            if (lockPending != null) {
                box.addView(Ui.spacer(this, 6))
                box.addView(
                    Ui.text(
                        this,
                        "التعطيل معلّق ويسري ${fmtApplyAt(lockPending.applyAtWall)} إن لم تُلغِه.",
                        13f, Ui.RED
                    ),
                    Ui.matchWrap()
                )
            }
            box.addView(Ui.spacer(this, 8))
            val prePending = Protection.pendingFor(
                this, Protection.KIND_PRE_SET, p.name
            )
            stepperRow(
                box, "التنبيه المسبق",
                if (Store.preMinutes(this, p) == 0) "بدون" else "${Store.preMinutes(this, p)} دقيقة",
                {
                    val current = Store.preMinutes(this, p)
                    val base = prePending?.value ?: current
                    val target = (base - 5).coerceAtLeast(0)
                    if (ProtectionLogic.preChangeWeakens(current, target) &&
                        target != current
                    ) {
                        Protection.requestWeakening(
                            this, Protection.KIND_PRE_SET, p.name, target,
                            "تقليل تنبيه ${p.arabic} المسبق إلى $target دقيقة"
                        )
                        toastWeakeningPending("تقليل تنبيه ${p.arabic}")
                    }
                    rebuild()
                },
                {
                    val current = Store.preMinutes(this, p)
                    if (prePending != null) {
                        Protection.cancelPending(this, Protection.KIND_PRE_SET, p.name)
                        Toast.makeText(
                            this, "أُلغي تقليل تنبيه ${p.arabic} المعلّق",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Store.setPreMinutes(this, p, current + 5)
                        Scheduler.scheduleAll(this)
                    }
                    rebuild()
                }
            )
            if (prePending != null) {
                box.addView(
                    Ui.text(
                        this,
                        "تقليل معلّق إلى ${prePending.value} دقيقة يسري ${fmtApplyAt(prePending.applyAtWall)} — زر + يلغيه.",
                        13f, Ui.RED
                    ),
                    Ui.matchWrap()
                )
                box.addView(Ui.spacer(this, 12))
            }
            val off = Store.offsetMinutes(this, p)
            val offPending = Protection.pendingFor(
                this, Protection.KIND_OFFSET_SET, p.name
            )
            stepperRow(
                box, "تعديل الوقت",
                when {
                    off == 0 -> "بدون تعديل"
                    off > 0 -> "+$off دقيقة"
                    else -> "$off دقيقة"
                },
                {
                    if (offPending != null) {
                        Protection.cancelPending(
                            this, Protection.KIND_OFFSET_SET, p.name
                        )
                        Toast.makeText(
                            this, "أُلغي تأخير ${p.arabic} المعلّق",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        Store.setOffsetMinutes(this, p, off - 1)
                        Scheduler.scheduleAll(this); PrayerWidgetProvider.refresh(this)
                    }
                    rebuild()
                },
                {
                    val base = offPending?.value ?: off
                    val target = (base + 1).coerceAtMost(30)
                    if (ProtectionLogic.offsetChangeWeakens(off, target) &&
                        target != off
                    ) {
                        Protection.requestWeakening(
                            this, Protection.KIND_OFFSET_SET, p.name, target,
                            "تأخير وقت ${p.arabic} إلى +$target دقيقة"
                        )
                        toastWeakeningPending("تأخير وقت ${p.arabic}")
                    }
                    rebuild()
                }
            )
            if (offPending != null) {
                box.addView(
                    Ui.text(
                        this,
                        "تأخير معلّق إلى +${offPending.value} دقيقة يسري ${fmtApplyAt(offPending.applyAtWall)} — زر − يلغيه.",
                        13f, Ui.RED
                    ),
                    Ui.matchWrap()
                )
                box.addView(Ui.spacer(this, 12))
            }
            val boxLp = Ui.matchWrap(); boxLp.bottomMargin = Ui.dp(this, 12)
            perPrayer.addView(box, boxLp)
        }
        content.addView(perPrayer, Ui.matchWrap())

        // المنبهات والتذكيرات والورد
        val reminders = Ui.card(this)
        reminders.addView(Ui.sectionTitle(this, "المنبهات والتذكيرات"))
        val wakePending = Protection.pendingFor(
            this, Protection.KIND_WAKE_OFF, "wake"
        )
        toggleRow(
            reminders, "منبّه الإيقاظ المتدرج",
            if (wakePending != null) {
                "إيقاف معلّق يسري ${fmtApplyAt(wakePending.applyAtWall)} — اضغط للإلغاء"
            } else {
                "للفجر ولجلسة الظهر+العصر: صوت يتصاعد واهتزاز حتى تضغط «صحيت». إيقافه تخفيف بعد 24 ساعة."
            },
            Store.wakeAlarm(this)
        ) { v ->
            when {
                wakePending != null -> {
                    Protection.cancelPending(this, Protection.KIND_WAKE_OFF, "wake")
                    Toast.makeText(this, "أُلغي إيقاف منبه الإيقاظ المعلّق", Toast.LENGTH_LONG).show()
                }
                v -> Store.setWakeAlarm(this, true)
                else -> {
                    Protection.requestWeakening(
                        this, Protection.KIND_WAKE_OFF, "wake", 0,
                        "إيقاف منبّه الإيقاظ المتدرج"
                    )
                    toastWeakeningPending("إيقاف منبه الإيقاظ")
                }
            }
            rebuild()
        }
        toggleRow(
            reminders, "سورة الكهف يوم الجمعة", "تذكير الجمعة 10 صباحًا",
            Store.kahfReminder(this)
        ) { v -> Store.setKahfReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "صيام الاثنين والخميس", "تذكير قبلها بليلة 8 مساءً",
            Store.fastingReminder(this)
        ) { v -> Store.setFastingReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "قيام الليل", "تذكير قبل الفجر بساعة (متوقف افتراضيًا)",
            Store.qiyamReminder(this)
        ) { v -> Store.setQiyamReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "تراويح رمضان", "تذكير بعد عشاء رمضان بـ45 دقيقة",
            Store.taraweehReminder(this)
        ) { v -> Store.setTaraweehReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "السحور في رمضان", "تذكير قبل فجر رمضان بساعة",
            Store.suhoorReminder(this)
        ) { v -> Store.setSuhoorReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "الإفطار في رمضان", "تذكير قبل مغرب رمضان بعشر دقائق",
            Store.iftarReminder(this)
        ) { v -> Store.setIftarReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "التهجد في رمضان", "تذكير قبل فجر رمضان بساعة ونصف (متوقف افتراضيًا)",
            Store.tahajjudReminder(this)
        ) { v -> Store.setTahajjudReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "ليالي العشر الأواخر",
            "تذكير عند مغرب الليالي الوترية من رمضان",
            Store.lastTenReminder(this)
        ) { v -> Store.setLastTenReminder(this, v); Scheduler.scheduleAll(this); rebuild() }
        toggleRow(
            reminders, "متابعة السنن",
            "الرواتب والضحى والوتر في الرئيسية والسجل، بلا قفل ولا تنبيه",
            Store.sunnahEnabled(this)
        ) { v -> Store.setSunnahEnabled(this, v); rebuild() }
        stepperRow(
            reminders, "هدف ورد التسبيح اليومي", "${Store.wirdGoal(this)}",
            { Store.setWirdGoal(this, Store.wirdGoal(this) - 50); rebuild() },
            { Store.setWirdGoal(this, Store.wirdGoal(this) + 50); rebuild() }
        )
        content.addView(reminders, Ui.matchWrap())

        buildAdhanCard()
        buildMosqueCard()
        buildFocusCard()

        // سلامة الحماية: حالة كل صلاحية وحماية مع زر إصلاح لكل ناقص
        val permCard = Ui.card(this)
        permCard.addView(Ui.sectionTitle(this, "سلامة الحماية"))
        permCard.addView(
            Ui.text(
                this,
                "بصراحة: أندرويد لا يسمح لأي تطبيق بقفل الجوال قفلًا مطلقًا. قوة هذا الحارس تأتي من الصلاحيات التي تمنحها له أنت. أكمل القائمة التالية وسيصبح الهروب من القفل صعبًا جدًا عمليًا. مكالمات الطوارئ والهاتف تعمل دائمًا. إن أُلغيت صلاحية جوهرية كانت مفعّلة ظهر إشعار ثابت «الحماية ناقصة» وسُجّل ذلك في سجل الحماية.",
                15f, Ui.MUTED
            )
        )
        permCard.addView(Ui.spacer(this, 12))
        for (item in ProtectionHealth.items(this)) {
            addPermissionRow(permCard, item.title, item.desc, item.granted) {
                if (item.key == "notifications") {
                    requestNotificationPermissionIfNeeded(force = true)
                } else {
                    val intent = ProtectionHealth.fixIntent(this, item.key)
                    try {
                        if (intent != null) startActivity(intent)
                    } catch (e: Exception) {
                        try {
                            startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        } catch (e2: Exception) {
                            Toast.makeText(
                                this, "افتح الإعدادات ← التطبيقات ← حارس الصلاة",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }
            }
            if (item.key == "device_admin" && item.granted) {
                val adminPending = Protection.pendingFor(
                    this, Protection.KIND_DEVICE_ADMIN_OFF, "admin"
                )
                if (adminPending != null) {
                    permCard.addView(
                        Ui.text(
                            this,
                            "إلغاء منع الحذف معلّق ويسري ${fmtApplyAt(adminPending.applyAtWall)} إن لم تُلغِه.",
                            13f, Ui.RED
                        ),
                        Ui.matchWrap()
                    )
                    permCard.addView(Ui.spacer(this, 6))
                    val cancelAdmin = Ui.button(
                        this, "إلغاء طلب إيقاف منع الحذف", Ui.GREEN, Color.WHITE, 15f
                    )
                    cancelAdmin.minHeight = Ui.dp(this, 48)
                    cancelAdmin.setOnClickListener {
                        Protection.cancelPending(
                            this, Protection.KIND_DEVICE_ADMIN_OFF, "admin"
                        )
                        rebuild()
                    }
                    permCard.addView(cancelAdmin, Ui.matchWrap())
                } else {
                    val reqAdminOff = Ui.button(
                        this, "طلب إيقاف منع الحذف (بعد 24 ساعة)", Ui.CARD, Ui.INK, 15f
                    )
                    reqAdminOff.minHeight = Ui.dp(this, 48)
                    reqAdminOff.setOnClickListener {
                        Protection.requestWeakening(
                            this, Protection.KIND_DEVICE_ADMIN_OFF, "admin", 0,
                            "إيقاف منع حذف التطبيق (مسؤول الجهاز)"
                        )
                        toastWeakeningPending("إيقاف منع الحذف")
                        rebuild()
                    }
                    permCard.addView(reqAdminOff, Ui.matchWrap())
                }
                permCard.addView(Ui.spacer(this, 12))
            }
        }
        content.addView(permCard, Ui.matchWrap())

        // الإشعار الحي وإرشاد HONOR
        val liveCard = Ui.card(this)
        liveCard.addView(Ui.sectionTitle(this, "الإشعارات الحية والودجت"))
        liveCard.addView(
            Ui.text(
                this,
                "إشعار حي دائم يعرض الصلاة القادمة وعدّادها والتاريخ الهجري وحالة يومك، وأثناء القفل يعرض المهلة ومؤقت الصلاة وتقدم الأذكار مع أزرار «هقوم أتوضى» و«هصلي دلوقتي»، ويظهر على شاشة القفل ولا يُمسح بالسحب. يمكنك أيضًا إضافة ودجت «حارس الصلاة» لشاشتك الرئيسية من قائمة الودجت.\n\n" +
                    "حتى يصلك الأذان فورًا والتطبيق مغلق على هاتف HONOR، فعّل يدويًا:\n" +
                    "1) الإعدادات ← التطبيقات ← حارس الصلاة ← البطارية ← تشغيل التطبيق: أوقف «الإدارة التلقائية» وفعّل «التشغيل التلقائي» و«التشغيل الثانوي» و«العمل في الخلفية».\n" +
                    "2) في الإشعارات: اسمح بالإشعارات وفعّل «اللافتات» والظهور على شاشة القفل لحارس الصلاة.\n" +
                    "3) افتح الشاشات الأخيرة واضغط مطولًا على حارس الصلاة واختر «قفل» حتى لا يُغلق من الذاكرة.\n" +
                    "قد تختلف أسماء القوائم قليلًا حسب إصدار النظام.",
                15f, Ui.INK
            )
        )
        liveCard.addView(Ui.spacer(this, 10))
        val appDetailsBtn = Ui.button(this, "فتح إعدادات حارس الصلاة في النظام", Ui.GREEN, Color.WHITE, 15f)
        appDetailsBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                Toast.makeText(this, "افتح الإعدادات ← التطبيقات ← حارس الصلاة", Toast.LENGTH_LONG).show()
            }
        }
        liveCard.addView(appDetailsBtn, Ui.matchWrap())
        content.addView(liveCard, Ui.matchWrap())

        // التطبيقات المحظورة
        val appsCard = Ui.card(this)
        appsCard.addView(Ui.sectionTitle(this, "التطبيقات المحظورة"))
        appsCard.addView(
            Ui.text(
                this,
                "المحظور الآن: ${Store.blockedApps(this).count { pkg ->
                    try {
                        packageManager.getPackageInfo(pkg, 0); true
                    } catch (e: Exception) { false }
                }} تطبيقًا مثبّتًا. اختر ما يضيّع وقتك فعلًا.",
                15f, Ui.MUTED
            )
        )
        appsCard.addView(Ui.spacer(this, 10))
        val pickBtn = Ui.button(this, "اختيار التطبيقات المحظورة", Ui.GREEN, Color.WHITE, 16f)
        pickBtn.setOnClickListener { startActivity(Intent(this, AppPickerActivity::class.java)) }
        appsCard.addView(pickBtn, Ui.matchWrap())
        content.addView(appsCard, Ui.matchWrap())

        // خيارات الصلاة: الجمع الاختياري والعصر والمهلة
        val optCard = Ui.card(this)
        optCard.addView(Ui.sectionTitle(this, "خيارات الصلاة"))
        buildCombineSection(optCard)

        val asrBtn = Ui.button(
            this,
            "العصر: ${if (Store.asrFactor(this) == 2) "الحنفي (المِثلان)" else "الشافعي (المِثل)"}",
            Ui.CARD, Ui.INK, 15f
        )
        asrBtn.setOnClickListener {
            if (Store.asrFactor(this) == 2) {
                Store.setAsrFactor(this, 1)
                Scheduler.scheduleAll(this)
            } else {
                // الحنفي يؤخر العصر: تخفيف معلّق 24 ساعة
                Protection.requestWeakening(
                    this, Protection.KIND_ASR_SET, "asr", 2,
                    "تأخير العصر للحساب الحنفي (المِثلان)"
                )
                toastWeakeningPending("العصر الحنفي")
            }
            rebuild()
        }
        optCard.addView(asrBtn, Ui.matchWrap())
        optCard.addView(Ui.spacer(this, 14))
        val gracePending = Protection.pendingFor(
            this, Protection.KIND_GRACE_SET, "grace"
        )
        stepperRow(
            optCard, "مهلة الوضوء", "${Store.graceMinutes(this)} دقائق",
            {
                if (gracePending != null) {
                    Protection.cancelPending(this, Protection.KIND_GRACE_SET, "grace")
                    Toast.makeText(this, "أُلغيت زيادة مهلة الوضوء المعلّقة", Toast.LENGTH_LONG).show()
                } else {
                    Store.setGraceMinutes(this, Store.graceMinutes(this) - 1)
                }
                rebuild()
            },
            {
                val current = Store.graceMinutes(this)
                val base = gracePending?.value ?: current
                val target = (base + 1).coerceAtMost(30)
                if (ProtectionLogic.graceChangeWeakens(current, target) &&
                    target != current
                ) {
                    Protection.requestWeakening(
                        this, Protection.KIND_GRACE_SET, "grace", target,
                        "زيادة مهلة الوضوء إلى $target دقيقة"
                    )
                    toastWeakeningPending("زيادة مهلة الوضوء")
                }
                rebuild()
            }
        )
        if (gracePending != null) {
            optCard.addView(
                Ui.text(
                    this,
                    "زيادة معلّقة إلى ${gracePending.value} دقيقة تسري ${fmtApplyAt(gracePending.applyAtWall)} — زر − يلغيها.",
                    13f, Ui.RED
                ),
                Ui.matchWrap()
            )
            optCard.addView(Ui.spacer(this, 12))
        }
        content.addView(optCard, Ui.matchWrap())

        // الموقع
        val locCard = Ui.card(this)
        locCard.addView(Ui.sectionTitle(this, "الموقع وحساب المواقيت"))
        val suggested = CalcMethod.suggested(Store.getLat(this), Store.getLng(this))
        locCard.addView(
            Ui.text(
                this,
                "الحالي: ${Store.getCityName(this)} (${"%.4f".format(Store.getLat(this))}، ${"%.4f".format(Store.getLng(this))})\n" +
                    "طريقة الحساب: ${Store.calcMethod(this).arabic} — " +
                    "${Store.calcMethod(this).describe}.\n" +
                    "الحساب أوفلاين دون إنترنت، وعشاء الفاصل الثابت 120 دقيقة " +
                    "في رمضان تلقائيًا." +
                    if (suggested != Store.calcMethod(this)) {
                        "\nالمقترحة لموقعك: ${suggested.arabic}."
                    } else "",
                15f, Ui.MUTED
            )
        )
        locCard.addView(Ui.spacer(this, 10))
        val methodPending = Protection.pendingChanges(this)
            .firstOrNull { it.kind == Protection.KIND_METHOD_SET }
        if (methodPending != null) {
            locCard.addView(
                Ui.text(
                    this,
                    "${methodPending.label} — يسري ${fmtApplyAt(methodPending.applyAtWall)} إن لم تُلغِه.",
                    13.5f, Ui.RED
                ),
                Ui.matchWrap()
            )
            locCard.addView(Ui.spacer(this, 8))
            val cancelMethod = Ui.button(
                this, "إلغاء تغيير طريقة الحساب المعلّق", Ui.GREEN, Color.WHITE, 15f
            )
            cancelMethod.minHeight = Ui.dp(this, 48)
            cancelMethod.setOnClickListener {
                Protection.cancelPending(
                    this, Protection.KIND_METHOD_SET, methodPending.target
                )
                rebuild()
            }
            locCard.addView(cancelMethod, Ui.matchWrap())
            locCard.addView(Ui.spacer(this, 8))
        }
        val methodBtn = Ui.button(
            this, "طريقة حساب المواقيت: ${Store.calcMethod(this).arabic}",
            Ui.GREEN, Color.WHITE, 15f
        )
        methodBtn.minHeight = Ui.dp(this, 52)
        methodBtn.setOnClickListener { showMethodDialog() }
        locCard.addView(methodBtn, Ui.matchWrap())
        locCard.addView(Ui.spacer(this, 8))
        val cityBtn = Ui.button(this, "اختيار مدينة يدويًا", Ui.CARD, Ui.INK, 15f)
        cityBtn.setOnClickListener { showCityDialog() }
        locCard.addView(cityBtn, Ui.matchWrap())
        locCard.addView(Ui.spacer(this, 8))
        val gpsBtn = Ui.button(this, "تحديث الموقع بـGPS", Ui.GREEN, Color.WHITE, 15f)
        gpsBtn.setOnClickListener { updateLocationFromGps() }
        locCard.addView(gpsBtn, Ui.matchWrap())
        locCard.addView(Ui.spacer(this, 8))
        val qiblaBtn = Ui.button(this, "بوصلة القبلة", Ui.CARD, Ui.INK, 15f)
        qiblaBtn.setOnClickListener { startActivity(Intent(this, QiblaActivity::class.java)) }
        locCard.addView(qiblaBtn, Ui.matchWrap())
        content.addView(locCard, Ui.matchWrap())

        // النسخ الاحتياطي
        val backupCard = Ui.card(this)
        backupCard.addView(Ui.sectionTitle(this, "النسخ الاحتياطي"))
        backupCard.addView(
            Ui.text(
                this,
                "صدّر إعداداتك وسجل انتظامك ملفًا واحدًا، واستورده عند تغيير الجوال أو إعادة التثبيت. تنبيه: الملف يحتوي موقعك وسجلاتك، فاحفظه في مكان آمن ولا ترسله لأحد.",
                15f, Ui.MUTED
            )
        )
        backupCard.addView(Ui.spacer(this, 10))
        val exportBtn = Ui.button(this, "تصدير نسخة احتياطية", Ui.GREEN, Color.WHITE, 15f)
        exportBtn.setOnClickListener {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, "salah-guard-backup.json")
            }
            @Suppress("DEPRECATION") startActivityForResult(intent, 51)
        }
        backupCard.addView(exportBtn, Ui.matchWrap())
        backupCard.addView(Ui.spacer(this, 8))
        val importBtn = Ui.button(this, "استيراد نسخة احتياطية", Ui.CARD, Ui.INK, 15f)
        importBtn.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            @Suppress("DEPRECATION") startActivityForResult(intent, 52)
        }
        backupCard.addView(importBtn, Ui.matchWrap())
        content.addView(backupCard, Ui.matchWrap())

        // التجربة
        val testCard = Ui.card(this)
        testCard.addView(Ui.sectionTitle(this, "تجربة آمنة"))
        testCard.addView(
            Ui.text(
                this,
                "جرّب القفل دقيقة واحدة الآن: اخرج للشاشة الرئيسية وحاول فتح تطبيق محظور، وسترى الحارس يعيدك. يمكنك إنهاء التجربة في أي لحظة.",
                15f, Ui.MUTED
            )
        )
        testCard.addView(Ui.spacer(this, 10))
        val testBtn = Ui.goldButton(this, "جرّب القفل دقيقة", 17f)
        testBtn.setOnClickListener { startTest() }
        testCard.addView(testBtn, Ui.matchWrap())
        content.addView(testCard, Ui.matchWrap())

        // حول التطبيق والترخيص والتحديثات
        val aboutCard = Ui.card(this)
        aboutCard.addView(Ui.sectionTitle(this, "حول التطبيق"))
        aboutCard.addView(
            Ui.text(
                this,
                "حارس الصلاة — الإصدار ${Updater.currentVersion(this)}\n" +
                    "حقوق النشر © 2026 Goma Mohamed\n" +
                    "برنامج حر مفتوح المصدر برخصة جنو العمومية الإصدار 3 " +
                    "(GPLv3): تقدر تستخدمه وتعدّله وتوزّعه، وأي نسخة معدّلة " +
                    "تفضل مفتوحة بنفس الرخصة. ييجي من غير أي ضمان.\n" +
                    "بياناتك كلها على جوالك: الإعدادات والسجل والموقع لا تغادر " +
                    "الجهاز. الاتصال الوحيد بالإنترنت هو فحص التحديثات من " +
                    "GitHub مرة يوميًا كحد أقصى، ومن غير إرسال أي بيانات عنك.",
                15f, Ui.INK
            ),
            Ui.matchWrap()
        )
        aboutCard.addView(Ui.spacer(this, 12))
        val known = Updater.knownUpdate(this)
        if (known != null) {
            aboutCard.addView(
                Ui.text(
                    this, "في تحديث جديد: ${known.version}",
                    16f, Ui.GREEN_DARK, bold = true
                ),
                Ui.matchWrap()
            )
            if (known.notes.isNotBlank()) {
                aboutCard.addView(Ui.spacer(this, 6))
                aboutCard.addView(
                    Ui.text(this, known.notes, 14.5f, Ui.MUTED), Ui.matchWrap()
                )
            }
            aboutCard.addView(Ui.spacer(this, 10))
            val dlBtn = Ui.goldButton(
                this,
                if (updateBusy) "جارٍ التنزيل…" else "تنزيل وتثبيت ${known.version}",
                16f
            )
            dlBtn.isEnabled = !updateBusy
            dlBtn.setOnClickListener { startUpdateDownload(known) }
            aboutCard.addView(dlBtn, Ui.matchWrap())
            aboutCard.addView(Ui.spacer(this, 8))
        }
        if (updateStatus.isNotBlank()) {
            aboutCard.addView(
                Ui.text(this, updateStatus, 14f, Ui.MUTED), Ui.matchWrap()
            )
            aboutCard.addView(Ui.spacer(this, 8))
        }
        val checkBtn = Ui.button(this, "التحقق من التحديثات", Ui.CARD, Ui.INK, 15f)
        checkBtn.isEnabled = !updateBusy
        checkBtn.setOnClickListener {
            updateBusy = true
            updateStatus = "جارٍ التحقق من GitHub…"
            rebuild()
            Updater.check(this, force = true) { info, ok ->
                handler.post {
                    updateBusy = false
                    updateStatus = when {
                        !ok -> "تعذر التحقق. شوف الإنترنت وجرّب تاني."
                        info != null -> "في تحديث جديد: ${info.version}"
                        else -> "أنت على أحدث إصدار (${Updater.currentVersion(this)})."
                    }
                    rebuild()
                }
            }
        }
        aboutCard.addView(checkBtn, Ui.matchWrap())
        aboutCard.addView(Ui.spacer(this, 8))
        val licenseBtn = Ui.button(this, "نص رخصة GPLv3", Ui.CARD, Ui.INK, 15f)
        licenseBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://www.gnu.org/licenses/gpl-3.0.html")
                    )
                )
            } catch (e: Exception) {
                Toast.makeText(
                    this, "النص الكامل في ملف LICENSE مع الكود المصدري",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        aboutCard.addView(licenseBtn, Ui.matchWrap())
        aboutCard.addView(Ui.spacer(this, 8))
        val sourceBtn = Ui.button(this, "الكود المصدري على GitHub", Ui.CARD, Ui.INK, 15f)
        sourceBtn.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/goma2001/salah-guard")
                    )
                )
            } catch (e: Exception) {
                Toast.makeText(this, "github.com/goma2001/salah-guard", Toast.LENGTH_LONG).show()
            }
        }
        aboutCard.addView(sourceBtn, Ui.matchWrap())
        content.addView(aboutCard, Ui.matchWrap())

        content.addView(
            Ui.text(
                this, "حارس الصلاة — الإصدار ${Updater.currentVersion(this)}",
                13f, Ui.MUTED, gravity = Gravity.CENTER
            )
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        try {
            when (requestCode) {
                61 -> {
                    val saved = AdhanPlayer.importSound(this, uri, pendingAdhanKey)
                    Toast.makeText(
                        this,
                        if (saved != null) {
                            "تم حفظ صوت الأذان داخل التطبيق"
                        } else {
                            "تعذر حفظ الملف. جرّب ملف صوت أصغر من 30 ميجا"
                        },
                        Toast.LENGTH_LONG
                    ).show()
                    rebuild()
                }
                51 -> {
                    val out = contentResolver.openOutputStream(uri)
                    if (out == null) {
                        Toast.makeText(
                            this, "تعذر فتح ملف التصدير، جرّب مكانًا آخر",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        out.use {
                            it.write(Store.exportJson(this).toByteArray(Charsets.UTF_8))
                        }
                        Toast.makeText(this, "تم تصدير النسخة الاحتياطية", Toast.LENGTH_SHORT).show()
                    }
                }
                52 -> {
                    if (Protection.noRetreatActive(this) || Store.session(this) != null) {
                        Toast.makeText(
                            this,
                            "لا استيراد أثناء جلسة قفل أو وضع «لا تراجع» حتى لا تُضعف الحماية.",
                            Toast.LENGTH_LONG
                        ).show()
                        return
                    }
                    val json = contentResolver.openInputStream(uri)?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 2_000_000) break
                            out.write(buf, 0, n)
                        }
                        if (total > 2_000_000) "" else out.toString("UTF-8")
                    } ?: ""
                    val count = Store.importJson(this, json)
                    if (count >= 0) {
                        Protection.log(
                            this, "استيراد نسخة احتياطية",
                            "استُوردت نسخة احتياطية ($count إعدادًا)"
                        )
                        Protection.applyDue(this)
                        ProtectionHealth.check(this, force = true)
                        Scheduler.scheduleAll(this)
                        GuardService.start(this)
                        Notif.refreshLive(this)
                        PrayerWidgetProvider.refresh(this)
                        Toast.makeText(
                            this, "تم استيراد النسخة الاحتياطية ($count إعدادًا)",
                            Toast.LENGTH_LONG
                        ).show()
                        renderScreen()
                    } else {
                        Toast.makeText(
                            this, "هذا الملف ليس نسخة احتياطية لحارس الصلاة",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "تعذرت العملية، جرّب مرة أخرى", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * صف صلاحية في «سلامة الحماية»: العنوان والوصف والحالة بعرض كامل،
     * وزر التفعيل تحتهما بعرض كامل عند الحاجة — لا نص مضغوط بجانب زر.
     */
    private fun addPermissionRow(
        parent: LinearLayout, title: String, desc: String, granted: Boolean,
        onClick: () -> Unit
    ) {
        val titleRow = Ui.row(this)
        titleRow.addView(
            Ui.icon(
                this, R.drawable.ic_check, 18,
                if (granted) Ui.GREEN else Ui.RED
            )
        )
        titleRow.addView(Ui.hSpacer(this, 6))
        titleRow.addView(
            Ui.text(this, title, 16f, if (granted) Ui.GREEN else Ui.RED, bold = true),
            Ui.weight()
        )
        parent.addView(titleRow, Ui.matchWrap())
        parent.addView(Ui.text(this, desc, 13f, Ui.MUTED), Ui.matchWrap())
        parent.addView(Ui.spacer(this, 4))
        parent.addView(
            Ui.text(
                this,
                if (granted) "الحالة: الميزة مفعّلة" else "الحالة: الميزة غير مفعّلة",
                14f, if (granted) Ui.GREEN else Ui.RED, bold = true
            ),
            Ui.matchWrap()
        )
        if (!granted) {
            parent.addView(Ui.spacer(this, 8))
            val b = Ui.goldButton(this, "تفعيل: $title", 15f)
            b.minHeight = Ui.dp(this, 52)
            b.setOnClickListener { onClick() }
            parent.addView(b, Ui.matchWrap())
        }
        parent.addView(Ui.spacer(this, 16))
    }

    // ---------------- الصلاحيات ----------------
    private fun notificationsGranted(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null && !nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 33) {
            return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    private fun requestNotificationPermissionIfNeeded(force: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 41)
        } else if (force) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            })
        }
    }

    // ---------------- الموقع والتجربة ----------------
    private fun showMethodDialog() {
        val suggested = CalcMethod.suggested(Store.getLat(this), Store.getLng(this))
        val current = Store.calcMethod(this)
        val names = CalcMethod.values().map { m ->
            buildString {
                append(m.arabic)
                append("\n")
                append(m.describe)
                if (m == current) append(" — الحالية")
                if (m == suggested && m != current) append(" — مقترحة لموقعك")
            }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("طريقة حساب المواقيت")
            .setItems(names) { _, which ->
                val method = CalcMethod.values()[which]
                val immediate = Protection.requestMethodChange(this, method)
                Scheduler.scheduleAll(this)
                PrayerWidgetProvider.refresh(this)
                Notif.refreshLive(this)
                Toast.makeText(
                    this,
                    if (immediate) "طريقة الحساب الآن: ${method.arabic}"
                    else "الطريقة الجديدة تؤخر بعض الصلوات، فستُطبق بعد 24 ساعة حمايةً لك",
                    Toast.LENGTH_LONG
                ).show()
                rebuild()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun showCityDialog() {
        val names = Store.CITIES.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("اختيار المدينة")
            .setItems(names) { _, which ->
                val city = Store.CITIES[which]
                val immediate = Protection.requestLocationChange(
                    this, city.name, city.lat, city.lng
                )
                Scheduler.scheduleAll(this)
                PrayerWidgetProvider.refresh(this)
                Toast.makeText(
                    this,
                    if (immediate) "تم ضبط الموقع: ${city.name}"
                    else "تغيير الموقع يؤخر الصلوات، فسيُطبق بعد 24 ساعة حمايةً لك",
                    Toast.LENGTH_LONG
                ).show()
                rebuild()
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    private fun updateLocationFromGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ), 42
            )
            Toast.makeText(this, "امنح صلاحية الموقع ثم اضغط الزر مرة أخرى", Toast.LENGTH_LONG).show()
            return
        }
        val lm = getSystemService(LocationManager::class.java)
        if (lm == null) {
            Toast.makeText(this, "خدمة الموقع غير متاحة", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "جارٍ تحديد موقعك…", Toast.LENGTH_SHORT).show()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(
                    LocationManager.GPS_PROVIDER, null, mainExecutor
                ) { loc ->
                    if (loc != null) applyGps(loc.latitude, loc.longitude)
                    else fallbackLastKnown(lm)
                }
            } else {
                fallbackLastKnown(lm)
            }
        } catch (e: SecurityException) {
            Toast.makeText(this, "صلاحية الموقع مرفوضة", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            fallbackLastKnown(lm)
        }
    }

    private fun fallbackLastKnown(lm: LocationManager) {
        try {
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            val fresh = loc != null &&
                System.currentTimeMillis() - loc.time < 30 * 60_000L &&
                (!loc.hasAccuracy() || loc.accuracy <= 5000f)
            if (loc != null && fresh) applyGps(loc.latitude, loc.longitude)
            else if (loc != null) Toast.makeText(
                this,
                "آخر موقع معروف قديم أو غير دقيق، جرّب في مكان مفتوح أو اختر مدينة يدويًا",
                Toast.LENGTH_LONG
            ).show()
            else Toast.makeText(
                this, "تعذر تحديد الموقع الآن، جرّب في مكان مفتوح أو اختر مدينة يدويًا",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: SecurityException) {
            Toast.makeText(this, "صلاحية الموقع مرفوضة", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyGps(lat: Double, lng: Double) {
        val immediate = Protection.requestLocationChange(
            this, "موقعي الحالي (GPS)", lat, lng
        )
        Scheduler.scheduleAll(this)
        PrayerWidgetProvider.refresh(this)
        Toast.makeText(
            this,
            if (immediate) "تم تحديث الموقع وحساب المواقيت عليه"
            else "الموقع الجديد يؤخر الصلوات، فسيُطبق بعد 24 ساعة حمايةً لك",
            Toast.LENGTH_LONG
        ).show()
        rebuild()
    }

    /** تنزيل التحديث بضغطة المستخدم، ثم مثبّت النظام للتأكيد النهائي. */
    private fun startUpdateDownload(info: Updater.UpdateInfo) {
        if (updateBusy) return
        if (!Updater.canInstall(this)) {
            AlertDialog.Builder(this)
                .setTitle("إذن تثبيت التحديث")
                .setMessage(
                    "عشان التحديث يتثبت من داخل حارس الصلاة، النظام محتاج " +
                        "تسمح له مرة واحدة بتثبيت التطبيقات. هنفتح لك شاشة " +
                        "الإذن، فعّله وارجع واضغط التنزيل تاني. " +
                        "مش هيتثبت أي حاجة من غير ما تأكد بنفسك في شاشة النظام."
                )
                .setPositiveButton("افتح شاشة الإذن") { _, _ ->
                    Updater.requestInstallPermission(this)
                }
                .setNegativeButton("مش دلوقتي", null)
                .show()
            return
        }
        updateBusy = true
        updateStatus = "جارٍ تنزيل ${info.version}…"
        rebuild()
        Updater.download(this, info,
            onProgress = { pct ->
                // تحديث الواجهة كل 10% فقط حتى لا تقفز الشاشة
                if (pct % 10 == 0) handler.post {
                    updateStatus = "جارٍ تنزيل ${info.version}… $pct%"
                    rebuild()
                }
            },
            onDone = { file, error ->
                handler.post {
                    updateBusy = false
                    if (file != null) {
                        updateStatus = "تم التنزيل والتحقق. أكّد التثبيت في شاشة النظام."
                        rebuild()
                        if (!Updater.install(this, file)) {
                            updateStatus = "تعذر فتح مثبّت النظام. جرّب تاني."
                            rebuild()
                        }
                    } else {
                        updateStatus = error ?: "تعذر التنزيل."
                        rebuild()
                    }
                }
            }
        )
    }

    private fun startTest() {
        if (Store.session(this) != null) {
            Toast.makeText(this, "هناك جلسة قفل تعمل الآن", Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        val s = Protection.stampNewSession(
            this,
            Session(
                dateKey = LocalDate.now().toString(), prayerKey = "TEST", phase = Phase.TEST,
                adhanAt = now, graceEndAt = now, prayEndAt = 0,
                adhkarIndex = 0, adhkarCount = 0, emergencyUntil = 0,
                emergencyWaitEndAt = 0, testEndAt = now + 60_000L
            )
        )
        Store.saveSession(this, s)
        GuardService.start(this)
        Scheduler.scheduleSessionAlarms(this)
        PrayerWidgetProvider.refresh(this)
        startActivity(Intent(this, LockActivity::class.java))
    }
}
