/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.WindowInsets
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * نظام تصميم موحّد: سمات (زمردي/ليلي كحلي/رملي فاتح/تلقائي)،
 * تدرجات، بطاقات بحواف ناعمة وظلال، شرائح وأزرار وأيقونات مرسومة.
 * الألوان متغيرات تُضبط بـ apply() قبل بناء أي شاشة.
 */
object Ui {
    // لوحة السمة الحالية
    var BG = Color.parseColor("#F4EFE3")
    var CARD = Color.WHITE
    var CARD_ALT = Color.parseColor("#EAF2EC")
    var INK = Color.parseColor("#1C2B24")
    var MUTED = Color.parseColor("#5C6B62")
    var BORDER = Color.parseColor("#E0D8C2")
    var GREEN_DARK = Color.parseColor("#0B3D2E")
    var GREEN = Color.parseColor("#0E6B4A")
    var GREEN_DEEP = Color.parseColor("#06231A")
    var GOLD = Color.parseColor("#C9A227")
    var GOLD_LIGHT = Color.parseColor("#E8C766")
    /** ذهبي داكن بما يكفي للنصوص الصغيرة على البطاقات (تباين مقروء). */
    var GOLD_TEXT = Color.parseColor("#8A6D14")
    var ON_DARK = Color.WHITE
    var ON_DARK_MUTED = Color.parseColor("#CDE3D8")
    var RED = Color.parseColor("#B3261E")
    var isDarkTheme = false

    // توافق مع أسماء v1
    val CREAM: Int get() = BG

    private data class Palette(
        val bg: String, val card: String, val cardAlt: String, val ink: String,
        val muted: String, val border: String, val primaryDark: String,
        val primary: String, val deep: String, val accent: String,
        val accentLight: String, val onDarkMuted: String, val dark: Boolean,
        val goldText: String, val red: String
    )

    private val EMERALD = Palette(
        "#F4EFE3", "#FFFFFF", "#EAF2EC", "#1C2B24", "#5C6B62", "#E0D8C2",
        "#0B3D2E", "#0E6B4A", "#06231A", "#C9A227", "#E8C766", "#CDE3D8", false,
        "#8A6D14", "#B3261E"
    )
    private val NAVY = Palette(
        "#0A1226", "#141E3A", "#1B294D", "#EEF1FA", "#9AA7C7", "#2A3A66",
        "#101C3E", "#2E5AAC", "#070E22", "#D8B34A", "#F0D488", "#B9C6E4", true,
        "#F0D488", "#FF9E94"
    )
    private val SAND = Palette(
        "#FAF3E7", "#FFFDF8", "#F3E8D2", "#3A2E1E", "#6E5A3E", "#E7D9BE",
        "#6E451B", "#8A5A24", "#4A2E12", "#B8860B", "#E3B93E", "#F0DFC2", false,
        "#7A5A00", "#B3261E"
    )

    /** يضبط لوحة الألوان من إعداد السمة (تلقائي يتبع وضع النظام الليلي). */
    fun apply(ctx: Context) {
        val mode = Store.themeMode(ctx)
        val night = (ctx.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val p = when (mode) {
            "NAVY" -> NAVY
            "SAND" -> SAND
            "AUTO" -> if (night) NAVY else EMERALD
            else -> EMERALD
        }
        BG = Color.parseColor(p.bg); CARD = Color.parseColor(p.card)
        CARD_ALT = Color.parseColor(p.cardAlt); INK = Color.parseColor(p.ink)
        MUTED = Color.parseColor(p.muted); BORDER = Color.parseColor(p.border)
        GREEN_DARK = Color.parseColor(p.primaryDark); GREEN = Color.parseColor(p.primary)
        GREEN_DEEP = Color.parseColor(p.deep); GOLD = Color.parseColor(p.accent)
        GOLD_LIGHT = Color.parseColor(p.accentLight)
        ON_DARK_MUTED = Color.parseColor(p.onDarkMuted); isDarkTheme = p.dark
        GOLD_TEXT = Color.parseColor(p.goldText); RED = Color.parseColor(p.red)
    }

    fun dp(ctx: Context, v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), ctx.resources.displayMetrics).toInt()

    fun rounded(color: Int, radiusDp: Int, ctx: Context, strokeColor: Int? = null): GradientDrawable {
        val d = GradientDrawable()
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(ctx, radiusDp).toFloat()
        d.setColor(color)
        if (strokeColor != null) d.setStroke(dp(ctx, 1), strokeColor)
        return d
    }

    /** تدرج عمودي أو قطري بين لونين أو ثلاثة. */
    fun gradient(colors: IntArray, radiusDp: Int, ctx: Context, diagonal: Boolean = false): GradientDrawable {
        val d = GradientDrawable(
            if (diagonal) GradientDrawable.Orientation.TL_BR else GradientDrawable.Orientation.TOP_BOTTOM,
            colors
        )
        d.shape = GradientDrawable.RECTANGLE
        d.cornerRadius = dp(ctx, radiusDp).toFloat()
        return d
    }

    /** تدرج البطاقة البطلة بحسب السمة. */
    fun heroGradient(ctx: Context, radiusDp: Int = 24): GradientDrawable =
        gradient(intArrayOf(GREEN, GREEN_DARK, GREEN_DEEP), radiusDp, ctx, diagonal = true)

    fun column(ctx: Context, paddingDp: Int = 16): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.VERTICAL
        l.layoutDirection = View.LAYOUT_DIRECTION_RTL
        l.setPadding(dp(ctx, paddingDp), dp(ctx, paddingDp), dp(ctx, paddingDp), dp(ctx, paddingDp))
        return l
    }

    fun row(ctx: Context): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.HORIZONTAL
        l.layoutDirection = View.LAYOUT_DIRECTION_RTL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }

    fun text(
        ctx: Context, s: String, sizeSp: Float = 16f, color: Int = INK,
        bold: Boolean = false, gravity: Int = Gravity.START
    ): TextView {
        val t = TextView(ctx)
        t.text = s
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * Store.fontScale(ctx))
        t.setTextColor(color)
        t.gravity = gravity
        t.layoutDirection = View.LAYOUT_DIRECTION_RTL
        t.textDirection = View.TEXT_DIRECTION_RTL
        if (bold) t.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        t.setLineSpacing(0f, 1.3f)
        // لا قصّ عموديًا أبدًا: حشوة الخط كاملة (تشكيل العربية فوق/تحت السطر)
        // والنص يلفّ لأسطر إضافية بارتفاع مرن بدل أن يُضغط أو يُقطع.
        t.includeFontPadding = true
        t.isSingleLine = false
        t.ellipsize = null
        return t
    }

    fun button(
        ctx: Context, s: String, bg: Int = GREEN, fg: Int = Color.WHITE,
        sizeSp: Float = 16f
    ): Button {
        val b = Button(ctx)
        b.text = s
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp * Store.fontScale(ctx))
        b.setTextColor(fg)
        b.background = rounded(bg, 16, ctx, if (bg == CARD) BORDER else null)
        b.isAllCaps = false
        b.layoutDirection = View.LAYOUT_DIRECTION_RTL
        b.gravity = Gravity.CENTER
        // نص الزر يلفّ حتى 3 أسطر بارتفاع مرن — لا سطر واحد مقصوص أبدًا،
        // وارتفاع أدنى فقط (لا ارتفاع ثابت يقص التشكيل عند الخط الكبير).
        b.isSingleLine = false
        b.maxLines = 3
        b.ellipsize = null
        b.includeFontPadding = true
        b.setLineSpacing(0f, 1.25f)
        b.minHeight = dp(ctx, 52)
        b.minWidth = 0
        b.minimumWidth = 0
        b.elevation = dp(ctx, 2).toFloat()
        b.setPadding(dp(ctx, 16), dp(ctx, 12), dp(ctx, 16), dp(ctx, 12))
        return b
    }

    /** زر رئيسي ذهبي متدرج. */
    fun goldButton(ctx: Context, s: String, sizeSp: Float = 18f): Button {
        val b = button(ctx, s, GOLD, GREEN_DEEP, sizeSp)
        b.background = gradient(intArrayOf(GOLD_LIGHT, GOLD), 18, ctx)
        b.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        return b
    }

    fun card(ctx: Context, bg: Int = CARD): LinearLayout {
        val l = column(ctx, 18)
        l.background = rounded(bg, 22, ctx, BORDER)
        l.elevation = dp(ctx, 3).toFloat()
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = dp(ctx, 14)
        l.layoutParams = lp
        return l
    }

    /** عنوان قسم مع خط ذهبي صغير بجانبه. */
    fun sectionTitle(ctx: Context, s: String, color: Int = GREEN_DARK): LinearLayout {
        val r = row(ctx)
        val bar = View(ctx)
        bar.background = rounded(GOLD, 3, ctx)
        val barLp = LinearLayout.LayoutParams(dp(ctx, 5), dp(ctx, 24))
        barLp.marginEnd = dp(ctx, 10)
        r.addView(bar, barLp)
        r.addView(text(ctx, s, 19f, color, bold = true), weight())
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.bottomMargin = dp(ctx, 10)
        r.layoutParams = lp
        return r
    }

    /** شريط تقدم أفقي ملوّن. */
    fun progressBar(ctx: Context, fraction: Float, fill: Int = GREEN, heightDp: Int = 12): LinearLayout {
        val bg = LinearLayout(ctx)
        bg.orientation = LinearLayout.HORIZONTAL
        bg.layoutDirection = View.LAYOUT_DIRECTION_RTL
        bg.background = rounded(BORDER, heightDp / 2, ctx)
        val f = fraction.coerceIn(0f, 1f)
        val filled = View(ctx)
        filled.background = rounded(fill, heightDp / 2, ctx)
        bg.addView(filled, LinearLayout.LayoutParams(0, dp(ctx, heightDp), f.coerceAtLeast(0.001f)))
        bg.addView(View(ctx), LinearLayout.LayoutParams(0, dp(ctx, heightDp), (1f - f).coerceAtLeast(0.001f)))
        bg.layoutParams = matchWrap()
        return bg
    }

    /** أيقونة مرسومة (vector drawable) ملوّنة. */
    fun icon(ctx: Context, resId: Int, sizeDp: Int = 24, tint: Int = GREEN_DARK): ImageView {
        val iv = ImageView(ctx)
        iv.setImageResource(resId)
        iv.setColorFilter(tint)
        iv.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return iv
    }

    /**
     * شريحة اختيار صغيرة (سمات/أهداف/تصنيفات/حالات مثل «مفعّل»):
     * النص يلفّ حتى سطرين بارتفاع مرن — كان سطرًا واحدًا مقصوصًا بـellipsize
     * وخط متقلص، فظهرت نصوص مثل «الميزة مفعّلة» مقطوعة. لا قصّ بعد الآن.
     * في الصفوف متساوية الأوزان اجعل ارتفاع الشريحة MATCH_PARENT لتتساوى.
     */
    fun chip(ctx: Context, s: String, selected: Boolean): Button {
        val b = button(
            ctx, s,
            if (selected) GREEN else CARD,
            if (selected) Color.WHITE else INK, 14f
        )
        b.minHeight = dp(ctx, 48)
        b.maxLines = 2
        b.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        if (selected) b.background = gradient(intArrayOf(GREEN, GREEN_DARK), 24, ctx)
        else b.background = rounded(CARD, 24, ctx, BORDER)
        return b
    }

    /** خط يتقلص تلقائيًا ليبقى النص سطرًا واحدًا دون قصّ (عناوين/تواريخ/شرائح). */
    fun autoSize(t: TextView, minSp: Int, maxSp: Int) {
        if (Build.VERSION.SDK_INT >= 26) {
            t.setAutoSizeTextTypeUniformWithConfiguration(
                minSp, maxSp, 1, TypedValue.COMPLEX_UNIT_SP
            )
        }
    }

    /**
     * نص سطر واحد مقصوص عمدًا — للمعرّفات فقط (اسم حزمة تطبيق مثلًا).
     * لا تستخدمه لعناوين أو حالات أو بطاقات: تلك تلفّ بارتفاع مرن.
     */
    fun singleLine(t: TextView, minSp: Int = 11, maxSp: Int = 16): TextView {
        t.setSingleLine(true)
        t.ellipsize = TextUtils.TruncateAt.END
        autoSize(t, minSp, maxSp)
        return t
    }

    /**
     * حشوة آمنة تحت شريط الحالة وفوق شريط التنقل (edge-to-edge في أندرويد 15):
     * تُضاف الحواف إلى حشوة العنصرين العلوي والسفلي فوق قيمتيهما الأساسيتين.
     */
    fun applyBarInsets(root: View, topView: View, topBaseDp: Int, bottomView: View, bottomBaseDp: Int) {
        val ctx = root.context
        root.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                top = bars.top; bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            topView.setPadding(
                topView.paddingLeft, dp(ctx, topBaseDp) + top,
                topView.paddingRight, topView.paddingBottom
            )
            bottomView.setPadding(
                bottomView.paddingLeft, bottomView.paddingTop,
                bottomView.paddingRight, dp(ctx, bottomBaseDp) + bottom
            )
            insets
        }
        root.requestApplyInsets()
    }

    /** حجم عنصر دائري لا يتجاوز عرض الشاشة المتاح مهما صغُرت. */
    fun fitSizeDp(ctx: Context, wantedDp: Int, horizontalMarginsDp: Int): Int {
        val widthDp = ctx.resources.displayMetrics.widthPixels /
            ctx.resources.displayMetrics.density
        return minOf(wantedDp, (widthDp - horizontalMarginsDp).toInt().coerceAtLeast(160))
    }

    fun spacer(ctx: Context, hDp: Int): View {
        val v = View(ctx)
        v.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, hDp))
        return v
    }

    fun hSpacer(ctx: Context, wDp: Int): View {
        val v = View(ctx)
        v.layoutParams = LinearLayout.LayoutParams(dp(ctx, wDp), 1)
        return v
    }

    fun matchWrap(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    fun weight(w: Float = 1f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        0, ViewGroup.LayoutParams.WRAP_CONTENT, w
    )

    fun fmtCountdown(millis: Long): String {
        val totalSec = (millis.coerceAtLeast(0) + 999) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun fmtTime12(hour: Int, minute: Int): String {
        val suffix = if (hour < 12) "ص" else "م"
        var h = hour % 12
        if (h == 0) h = 12
        return "%d:%02d %s".format(h, minute, suffix)
    }
}
