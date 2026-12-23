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
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import java.io.File

/**
 * مشغّل الأذان: صوت يختاره المستخدم من جهازه لكل صلاة أو صوت واحد للكل،
 * يُنسخ داخل مجلد التطبيق فيبقى بعد إعادة التشغيل والتحديث.
 * لا تسجيلات مضمّنة في التطبيق؛ بلا ملف مختار يُستخدم صوت منبّه الجهاز.
 * الإيقاف بالضغط من شاشة القفل أو الإشعار الحي أو عند بدء الصلاة.
 */
object AdhanPlayer {

    private var player: MediaPlayer? = null
    @Volatile
    var playingKey: String? = null
        private set

    fun isPlaying(): Boolean = try {
        player?.isPlaying == true
    } catch (e: Exception) {
        false
    }

    private fun adhanDir(ctx: Context): File =
        File(ctx.filesDir, "adhan").apply { mkdirs() }

    /** ملف صوت الصلاة: الخاص بها أولًا ثم العام للكل، إن وُجد فعلًا. */
    fun fileFor(ctx: Context, prayerKey: String): File? {
        val name = Store.adhanFile(ctx, prayerKey) ?: Store.adhanFile(ctx, "ALL")
            ?: return null
        val f = File(adhanDir(ctx), name)
        return if (f.exists() && f.length() > 0) f else null
    }

    fun hasCustomSound(ctx: Context, prayerKey: String): Boolean =
        fileFor(ctx, prayerKey) != null

    /**
     * نسخ ملف صوت اختاره المستخدم إلى مجلد التطبيق.
     * يعيد اسم الملف المحفوظ أو null عند الفشل/تجاوز 30 ميجا.
     */
    fun importSound(ctx: Context, uri: Uri, key: String): String? {
        return try {
            val tmp = File(adhanDir(ctx), "adhan_$key.tmp")
            var total = 0L
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > 30L * 1024 * 1024) break
                        out.write(buf, 0, n)
                    }
                }
            } ?: return null
            if (total == 0L || total > 30L * 1024 * 1024) {
                tmp.delete()
                return null
            }
            val dest = File(adhanDir(ctx), "adhan_$key.audio")
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            Store.setAdhanFile(ctx, key, dest.name)
            dest.name
        } catch (e: Exception) {
            null
        }
    }

    fun removeSound(ctx: Context, key: String) {
        val name = Store.adhanFile(ctx, key)
        if (name != null) {
            try { File(adhanDir(ctx), name).delete() } catch (e: Exception) { }
        }
        Store.setAdhanFile(ctx, key, null)
    }

    /**
     * تشغيل أذان صلاة كاملًا بدرجة صوتها. بلا ملف مختار لا يُشغَّل شيء هنا
     * (صوت قناة التنبيه ومنبّه الإيقاظ كما كانا). يعيد true إن بدأ الصوت.
     */
    fun play(ctx: Context, prayerKey: String): Boolean {
        // الجلسة المجمعة تستخدم صوت الصلاة الثانية ودرجته
        val key = CombineLogic.secondPrayer(prayerKey)?.name ?: prayerKey
        val file = fileFor(ctx, key) ?: return false
        val prayer = try {
            Prayer.valueOf(key)
        } catch (e: Exception) {
            Prayer.FAJR
        }
        val volume = Store.adhanVolume(ctx, prayer) / 100f
        return playFile(ctx, file, volume, key)
    }

    /** معاينة من الإعدادات بنفس درجة الصوت. */
    fun preview(ctx: Context, prayerKey: String): Boolean = play(ctx, prayerKey)

    private fun playFile(ctx: Context, file: File, volume: Float, key: String): Boolean {
        stop()
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(file.absolutePath)
            mp.isLooping = false
            mp.setVolume(volume, volume)
            mp.setOnCompletionListener { stop() }
            mp.setOnErrorListener { _, _, _ -> stop(); true }
            mp.prepare()
            mp.start()
            player = mp
            playingKey = key
            Notif.refreshLive(ctx)
            true
        } catch (e: Exception) {
            player = null
            playingKey = null
            false
        }
    }

    fun stop() {
        try {
            player?.stop()
        } catch (e: Exception) { }
        try {
            player?.release()
        } catch (e: Exception) { }
        player = null
        playingKey = null
    }

    /** صوت منبّه الجهاز الافتراضي (للعرض في الإعدادات فقط). */
    fun defaultAlarmTitle(ctx: Context): String = try {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        RingtoneManager.getRingtone(ctx, uri)?.getTitle(ctx) ?: "صوت منبّه الجهاز"
    } catch (e: Exception) {
        "صوت منبّه الجهاز"
    }
}
