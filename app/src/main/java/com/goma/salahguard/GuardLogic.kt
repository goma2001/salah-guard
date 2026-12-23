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
import android.content.Intent

/**
 * قرار الحظر: مكالمات الطوارئ والهاتف لا تُحظر أبدًا.
 * - مهلة الوضوء: تُحظر التطبيقات المختارة والإعدادات ومثبّت الحزم
 *   (حتى لا تُعطَّل الحماية أو يُحذف التطبيق أثناء القفل).
 * - القفل الصارم/أثناء الصلاة/الأذكار: يُحظر كل شيء عدا الهاتف والطوارئ وحارس الصلاة
 *   (الشاشة الرئيسية مسموحة في الصارم، وتُعاد شاشة القفل أثناء الصلاة والأذكار).
 */
object GuardLogic {

    private val ALWAYS_ALLOWED_EXACT = setOf(
        "com.android.systemui",
        "android",
        "com.android.emergency",
        "com.android.server.telecom",
        "com.android.phone",
        "com.android.dialer",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.hihonor.contacts",
        "com.huawei.contacts"
    )

    private val ALWAYS_ALLOWED_CONTAINS = listOf(
        "incallui", "telecom", ".dialer", "emergency"
    )

    fun isAlwaysAllowed(ctx: Context, pkg: String): Boolean {
        if (pkg == ctx.packageName) return true
        if (pkg in ALWAYS_ALLOWED_EXACT) return true
        val lower = pkg.lowercase()
        return ALWAYS_ALLOWED_CONTAINS.any { lower.contains(it) }
    }

    /** واجهة هاتف/مكالمة تحديدًا (لإعادة القفل عند انتهاء مكالمة). */
    fun isPhonePackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return pkg in setOf(
            "com.android.phone", "com.android.dialer", "com.google.android.dialer",
            "com.samsung.android.dialer", "com.hihonor.contacts",
            "com.huawei.contacts", "com.android.server.telecom"
        ) || lower.contains("incallui") || lower.contains(".dialer")
    }

    fun launcherPackage(ctx: Context): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolve = ctx.packageManager.resolveActivity(intent, 0)
        return resolve?.activityInfo?.packageName
    }

    /** إعدادات النظام ومثبّت/حاذف الحزم ومتحكم الصلاحيات — محظورة أثناء أي قفل. */
    private val SYSTEM_ESCAPE_PACKAGES = setOf(
        "com.android.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller"
    )

    fun isSystemEscapePackage(pkg: String): Boolean = pkg in SYSTEM_ESCAPE_PACKAGES

    /**
     * حظر وضع التركيز: التطبيقات المشتتة المختارة والإعدادات فقط.
     * الهاتف والطوارئ وحارس الصلاة والشاشة الرئيسية لا تُحظر أبدًا.
     */
    fun shouldBlockFocus(ctx: Context, pkg: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (isAlwaysAllowed(ctx, pkg)) return false
        if (pkg == launcherPackage(ctx)) return false
        return pkg in Store.blockedApps(ctx) || isSystemEscapePackage(pkg)
    }

    fun shouldBlock(ctx: Context, pkg: String?, session: Session?): Boolean {
        if (pkg.isNullOrBlank() || session == null) return false
        if (Protection.emergencyActive(ctx, session)) return false
        if (isAlwaysAllowed(ctx, pkg)) return false
        return when (session.phase) {
            Phase.GRACE, Phase.TEST ->
                pkg in Store.blockedApps(ctx) || isSystemEscapePackage(pkg)
            Phase.STRICT -> pkg != launcherPackage(ctx)
            Phase.PRAYING, Phase.ADHKAR -> true
        }
    }
}
