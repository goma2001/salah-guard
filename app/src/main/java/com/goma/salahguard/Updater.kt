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
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** مقارنة أرقام إصدارات نقية قابلة للاختبار (مثل v1.2.2). */
object VersionLogic {
    fun parse(v: String): List<Int> =
        v.trim().removePrefix("v").removePrefix("V")
            .split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }

    /** موجب إن كان [candidate] أحدث من [current]. */
    fun compare(candidate: String, current: String): Int {
        val a = parse(candidate)
        val b = parse(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    fun isNewer(candidate: String, current: String): Boolean =
        candidate.isNotBlank() && compare(candidate, current) > 0
}

/**
 * محدِّث داخلي من إصدارات GitHub العامة (goma2001/salah-guard).
 *
 * - الفحص: عند فتح التطبيق وبحد أقصى مرة يوميًا في الخلفية، ويدويًا من
 *   الإعدادات. الاتصال الوحيد الصادر من التطبيق هو هذا الطلب إلى GitHub؛
 *   لا تُرسل أي بيانات شخصية.
 * - لا تحديث صامت ولا تثبيت دون ضغطة المستخدم: نعرض بطاقة/إشعارًا،
 *   والمستخدم يضغط «تنزيل وتثبيت»، ثم يتولى مثبّت النظام التأكيد.
 * - قبل فتح المثبّت نتحقق: حجم الملف، بصمة SHA-256 إن نشرها GitHub،
 *   واسم الحزمة ورقم الإصدار وبصمة شهادة التوقيع مطابقة للتطبيق الحالي.
 * - فشل الشبكة صامت في الفحص التلقائي ولا يعطّل أي شيء.
 */
object Updater {
    private const val REPO = "goma2001/salah-guard"
    private const val API_URL =
        "https://api.github.com/repos/$REPO/releases/latest"
    private const val DAY_MS = 24 * 60 * 60_000L

    data class UpdateInfo(
        val version: String,
        val notes: String,
        val apkUrl: String,
        val apkSize: Long,
        val sha256: String
    )

    fun currentVersion(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
    } catch (e: Exception) {
        "0"
    }

    /** آخر تحديث معروف محفوظ محليًا (للعرض دون إعادة فحص). */
    fun knownUpdate(ctx: Context): UpdateInfo? {
        val p = Store.prefs(ctx)
        val version = p.getString("update_version", "") ?: ""
        if (!VersionLogic.isNewer(version, currentVersion(ctx))) return null
        val url = p.getString("update_url", "") ?: ""
        if (url.isBlank()) return null
        return UpdateInfo(
            version,
            p.getString("update_notes", "") ?: "",
            url,
            p.getLong("update_size", 0L),
            p.getString("update_sha256", "") ?: ""
        )
    }

    private fun saveKnown(ctx: Context, info: UpdateInfo?) {
        val e = Store.prefs(ctx).edit()
        if (info == null) {
            e.remove("update_version").remove("update_notes")
                .remove("update_url").remove("update_size").remove("update_sha256")
        } else {
            e.putString("update_version", info.version)
                .putString("update_notes", info.notes)
                .putString("update_url", info.apkUrl)
                .putLong("update_size", info.apkSize)
                .putString("update_sha256", info.sha256)
        }
        e.apply()
    }

    /**
     * فحص أحدث إصدار. [force] للفحص اليدوي (يتجاوز حد مرة يوميًا).
     * النتيجة عبر [onResult] على خيط الخلفية: (تحديث أو null، نجح الاتصال؟).
     */
    fun check(
        ctx: Context, force: Boolean,
        onResult: (UpdateInfo?, Boolean) -> Unit
    ) {
        val app = ctx.applicationContext
        val p = Store.prefs(app)
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong("update_last_check", 0L) < DAY_MS) {
            onResult(knownUpdate(app), true)
            return
        }
        Thread {
            var ok = false
            var info: UpdateInfo? = null
            try {
                val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "SalahGuard/${currentVersion(app)}")
                }
                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    info = parseRelease(body, currentVersion(app))
                    ok = true
                }
                conn.disconnect()
            } catch (e: Exception) {
                ok = false // فشل شبكة: صامت، لا تعطيل ولا إزعاج
            }
            if (ok) {
                p.edit().putLong("update_last_check", now).apply()
                saveKnown(app, info)
            }
            onResult(info ?: knownUpdate(app), ok)
        }.start()
    }

    /** تحليل رد GitHub: إصدار أحدث فقط، وأصل APK واحد. */
    fun parseRelease(json: String, current: String): UpdateInfo? {
        val root = JSONObject(json)
        if (root.optBoolean("draft") || root.optBoolean("prerelease")) return null
        val tag = root.optString("tag_name").trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (!VersionLogic.isNewer(version, current)) return null
        val assets = root.optJSONArray("assets") ?: return null
        var best: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            if (best == null || name.startsWith("SalahGuard", ignoreCase = true)) {
                best = a
            }
        }
        val asset = best ?: return null
        val url = asset.optString("browser_download_url")
        if (!url.startsWith("https://")) return null
        val digest = asset.optString("digest")
            .removePrefix("sha256:").trim().lowercase()
        return UpdateInfo(
            version,
            root.optString("body").trim(),
            url,
            asset.optLong("size", 0L),
            if (digest.matches(Regex("[0-9a-f]{64}"))) digest else ""
        )
    }

    /**
     * تنزيل APK والتحقق منه، ثم [onDone] بملف جاهز أو رسالة خطأ.
     * التقدم 0..100 عبر [onProgress] إن عُرف الحجم.
     */
    fun download(
        ctx: Context, info: UpdateInfo,
        onProgress: (Int) -> Unit,
        onDone: (File?, String?) -> Unit
    ) {
        val app = ctx.applicationContext
        Thread {
            try {
                val dir = File(app.cacheDir, "updates").apply { mkdirs() }
                val target = File(dir, "SalahGuard-v${info.version}.apk")
                val part = File(dir, target.name + ".part")
                val conn = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "SalahGuard/${currentVersion(app)}")
                }
                if (conn.responseCode !in 200..299) {
                    onDone(null, "تعذر التنزيل (رمز ${conn.responseCode}). جرّب لاحقًا.")
                    return@Thread
                }
                val total = if (info.apkSize > 0) info.apkSize
                else conn.contentLengthLong
                var done = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct.coerceIn(0, 100))
                                }
                            }
                        }
                    }
                }
                conn.disconnect()
                val error = verify(app, part, info)
                if (error != null) {
                    part.delete()
                    onDone(null, error)
                    return@Thread
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                onDone(target, null)
            } catch (e: Exception) {
                onDone(null, "تعذر التنزيل. تحقق من الإنترنت وجرّب مرة أخرى.")
            }
        }.start()
    }

    /** تحقق السلامة قبل التثبيت: حجم، بصمة، حزمة، إصدار، شهادة توقيع. */
    private fun verify(ctx: Context, file: File, info: UpdateInfo): String? {
        if (info.apkSize > 0 && file.length() != info.apkSize) {
            return "الملف المنزّل ناقص أو تالف (الحجم غير مطابق). لم يُثبَّت شيء."
        }
        if (info.sha256.isNotBlank() && sha256(file) != info.sha256) {
            return "بصمة الملف لا تطابق المنشورة في الإصدار. لم يُثبَّت شيء."
        }
        val pm = ctx.packageManager
        val archive = try {
            val certFlags = if (Build.VERSION.SDK_INT >= 28) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
            }
            if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageArchiveInfo(
                    file.absolutePath,
                    PackageManager.PackageInfoFlags.of(certFlags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(file.absolutePath, certFlags)
            }
        } catch (e: Exception) {
            null
        } ?: return "الملف المنزّل ليس تطبيقًا سليمًا. لم يُثبَّت شيء."
        if (archive.packageName != ctx.packageName) {
            return "الملف المنزّل ليس حارس الصلاة. لم يُثبَّت شيء."
        }
        val archiveVersion = archive.versionName ?: ""
        if (!VersionLogic.isNewer(archiveVersion, currentVersion(ctx))) {
            return "الملف المنزّل ليس أحدث من نسختك. لم يُثبَّت شيء."
        }
        val currentCert = signingCertSha256(ctx, ctx.packageName, null)
        val archiveCert = signingCertSha256(ctx, null, archive)
        if (currentCert == null || archiveCert == null || currentCert != archiveCert) {
            return "شهادة توقيع الملف لا تطابق حارس الصلاة المثبت. لم يُثبَّت شيء."
        }
        return null
    }

    private fun signingCertSha256(
        ctx: Context, pkg: String?,
        archive: android.content.pm.PackageInfo?
    ): String? = try {
        val flags = if (Build.VERSION.SDK_INT >= 28) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        }
        val info = archive ?: if (Build.VERSION.SDK_INT >= 33) {
            ctx.packageManager.getPackageInfo(
                pkg!!, PackageManager.PackageInfoFlags.of(flags.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(pkg!!, flags)
        }
        val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        certBytes?.let {
            MessageDigest.getInstance("SHA-256").digest(it)
                .joinToString("") { b -> "%02x".format(b) }
        }
    } catch (e: Exception) {
        null
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** هل يسمح النظام لهذا التطبيق بطلب تثبيت تطبيقات؟ */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** فتح شاشة إذن «تثبيت التطبيقات غير المعروفة» لهذا التطبيق. */
    fun requestInstallPermission(ctx: Context) {
        try {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e2: Exception) { }
        }
    }

    /** فتح مثبّت النظام على الملف المتحقق منه (تأكيد المستخدم هناك). */
    fun install(ctx: Context, file: File): Boolean = try {
        val uri = Uri.Builder()
            .scheme("content")
            .authority(ApkProvider.AUTHORITY)
            .appendPath(file.name)
            .build()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        ctx.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }
}
