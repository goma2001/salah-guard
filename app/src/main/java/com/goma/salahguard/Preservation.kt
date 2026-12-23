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
import android.content.pm.PackageManager
import android.os.Build

/**
 * حفظ الإعدادات عبر التحديثات — ردًا على بلاغ جوما أن إعداداته تُمسح
 * عند تثبيت نسخة جديدة فوق القديمة.
 *
 * الحقائق المثبتة بفحص APKs السابقة: اسم الحزمة والمفتاح واسم ملف
 * SharedPreferences («salah_guard») وأسماء مكوّنات إمكانية الوصول ثابتة
 * في كل النسخ، ولا يوجد أي مسح في الكود. لذلك الحماية هنا ثلاثية:
 * 1) كل إعدادات المستخدم تُحفظ بـcommit() المتزامن لا apply()، فلا تضيع
 *    تغييرات أخيرة إن قتل المثبّت العملية قبل كتابة القرص.
 * 2) لقطة احتياطية داخلية في ملف منفصل تُحدَّث دوريًا؛ إن وُجد ملف
 *    الإعدادات الرئيسي فارغًا (مسح/تلف) واللقطة موجودة، تُستعاد فورًا.
 * 3) دمج أي ملفات إعدادات قديمة محتملة، وكشف بعد التحديث لصلاحيات
 *    كانت مفعّلة ولم تعد (سلوك بعض الأنظمة مع التطبيقات المثبتة يدويًا)
 *    مع إشعار وبطاقة إعادة تفعيل بدل الصمت.
 */
object Preservation {

    private const val SNAPSHOT_PREFS = "salah_guard_snapshot"
    private const val SNAPSHOT_JSON = "settings_json"
    private const val SNAPSHOT_AT = "saved_at"

    /** أسماء ملفات إعدادات قديمة محتملة تُدمج إن وُجدت (لا تُكتب فوق الحالي). */
    val LEGACY_PREFS = listOf(
        "salahguard", "salah_guard_prefs", "guard_prefs",
        "com.goma.salahguard_preferences", "settings"
    )

    private var lastSnapshotAt = 0L

    /** دمج نقي: الحالي يفوز، والقديم يملأ الناقص فقط. */
    fun mergeMissing(
        current: Map<String, Any?>,
        legacy: Map<String, Any?>
    ): Map<String, Any?> {
        val out = LinkedHashMap(current)
        for ((k, v) in legacy) if (k !in out && v != null) out[k] = v
        return out
    }

    private fun writeAll(ctx: Context, values: Map<String, Any?>) {
        val e = Store.prefs(ctx).edit()
        for ((k, v) in values) {
            when (v) {
                is String -> e.putString(k, v)
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v)
                is Set<*> -> e.putStringSet(k, v.map { it.toString() }.toSet())
            }
        }
        e.commit()
    }

    /**
     * يُستدعى عند بدء التطبيق/الخدمة وبعد تحديث الحزمة:
     * دمج قديم، استعادة لقطة عند المسح، كشف تحديث وصلاحيات مفقودة.
     */
    fun ensurePreserved(ctx: Context) {
        try {
            val main = Store.prefs(ctx)

            // 1) دمج ملفات قديمة محتملة (مرة واحدة لكل ملف)
            for (name in LEGACY_PREFS) {
                val flag = "legacy_merged_$name"
                if (main.getBoolean(flag, false)) continue
                val legacy = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
                val legacyAll = legacy.all
                if (legacyAll.isNotEmpty()) {
                    val merged = mergeMissing(main.all, legacyAll)
                    val added = merged.keys - main.all.keys
                    if (added.isNotEmpty()) {
                        writeAll(ctx, merged.filterKeys { it in added })
                        Protection.log(
                            ctx, "استعادة إعدادات قديمة",
                            "دُمجت ${added.size} قيمة من ملف إعدادات قديم ($name)"
                        )
                    }
                }
                main.edit().putBoolean(flag, true).commit()
            }

            // 2) استعادة اللقطة إن كان الرئيسي فارغًا/بلا أول تشغيل
            val snap = ctx.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE)
            val snapJson = snap.getString(SNAPSHOT_JSON, null)
            val mainWiped = !main.contains("first_date") &&
                main.all.keys.none { it in setOf("blocked", "completed", "theme_mode", "night_mode") }
            if (mainWiped && !snapJson.isNullOrBlank()) {
                val count = Store.importJson(ctx, snapJson, restoringSnapshot = true)
                if (count >= 0) {
                    Protection.log(
                        ctx, "استعادة إعدادات بعد مسح",
                        "وُجدت الإعدادات فارغة فاستُعيدت من اللقطة الداخلية ($count إعدادًا)"
                    )
                    Notif.info(
                        ctx, "استُعيدت إعداداتك",
                        "وجد الحارس إعداداتك فارغة بعد التحديث فاستعادها من لقطته الداخلية."
                    )
                }
            }

            // 3) كشف تحديث: صلاحيات كانت مفعّلة ولم تعد
            val currentVersion = try {
                val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
                if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt()
                else @Suppress("DEPRECATION") pi.versionCode
            } catch (e: PackageManager.NameNotFoundException) {
                0
            }
            val storedVersion = main.getInt("last_version_code", 0)
            val hadDataBefore = main.contains("first_date")
            if (currentVersion > 0 && storedVersion != currentVersion) {
                if (hadDataBefore && storedVersion in 0 until currentVersion) {
                    Protection.log(
                        ctx, "تحديث التطبيق",
                        "حُدّث حارس الصلاة إلى الإصدار $currentVersion وبقيت الإعدادات محفوظة"
                    )
                    val missing = ProtectionHealth.missingEverGranted(ctx)
                    if (missing.isNotEmpty()) {
                        Protection.log(
                            ctx, "صلاحيات فُقدت بعد التحديث",
                            "كانت مفعّلة قبل التحديث ولم تعد: " +
                                missing.joinToString("، ") { it.title }
                        )
                        Notif.protectionMissing(ctx, missing.map { it.title })
                    }
                }
                main.edit().putInt("last_version_code", currentVersion).commit()
            }
        } catch (e: Exception) {
            // الحفظ تحسين؛ فشله لا يجب أن يكسر بدء التطبيق
        }
    }

    /** تحديث اللقطة الداخلية (مخنوق 5 ثوانٍ) من الإعدادات الحالية السليمة. */
    fun snapshot(ctx: Context, force: Boolean = false) {
        try {
            val now = System.currentTimeMillis()
            if (!force && now - lastSnapshotAt < 5_000L) return
            if (!Store.prefs(ctx).contains("first_date")) return
            lastSnapshotAt = now
            ctx.getSharedPreferences(SNAPSHOT_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(SNAPSHOT_JSON, Store.exportJson(ctx))
                .putLong(SNAPSHOT_AT, now)
                .commit()
        } catch (e: Exception) { }
    }
}
