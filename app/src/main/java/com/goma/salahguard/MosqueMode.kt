/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager

/**
 * وضع المسجد: عند بدء جلسة الصلاة يصبح الجوال صامتًا أو اهتزازًا فقط،
 * وبعد إتمام الجلسة يعود الوضع السابق كما كان تمامًا.
 *
 * الصامت الكامل يحتاج إذن «عدم الإزعاج» من النظام؛ بدونه يكتفي التطبيق
 * بوضع الاهتزاز إن سمح النظام. مكالمات الطوارئ والهاتف لا تُحظر أبدًا،
 * وتنبيه الأذان نفسه على قناة تتجاوز عدم الإزعاج.
 */
object MosqueMode {

    private const val KEY_ACTIVE = "mosque_active"
    private const val KEY_PREV_RINGER = "mosque_prev_ringer"
    private const val KEY_PREV_FILTER = "mosque_prev_filter"

    fun policyAccessGranted(ctx: Context): Boolean = try {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm?.isNotificationPolicyAccessGranted == true
    } catch (e: Exception) {
        false
    }

    fun isActive(ctx: Context): Boolean =
        Store.prefs(ctx).getBoolean(KEY_ACTIVE, false)

    /** تفعيل الصامت/الاهتزاز عند بدء جلسة حقيقية إن كان الوضع مفعّلًا. */
    fun onSessionStart(ctx: Context) {
        if (!Store.mosqueMode(ctx) || isActive(ctx)) return
        try {
            val audio = ctx.getSystemService(AudioManager::class.java) ?: return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val prevRinger = audio.ringerMode
            val prevFilter = nm?.currentInterruptionFilter
                ?: NotificationManager.INTERRUPTION_FILTER_ALL
            Store.prefs(ctx).edit()
                .putBoolean(KEY_ACTIVE, true)
                .putInt(KEY_PREV_RINGER, prevRinger)
                .putInt(KEY_PREV_FILTER, prevFilter)
                .commit()
            if (Store.mosqueVibrate(ctx)) {
                audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
            } else if (policyAccessGranted(ctx)) {
                nm?.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
                audio.ringerMode = AudioManager.RINGER_MODE_SILENT
            } else {
                // بلا إذن عدم إزعاج لا صامت كامل؛ الاهتزاز هو المتاح
                audio.ringerMode = AudioManager.RINGER_MODE_VIBRATE
            }
            Protection.log(
                ctx, "وضع المسجد",
                if (Store.mosqueVibrate(ctx)) "صار الجوال اهتزازًا فقط وقت الصلاة"
                else "صار الجوال صامتًا وقت الصلاة"
            )
        } catch (e: Exception) {
            // بعض الواجهات تمنع تغيير وضع الرنين؛ لا نعطّل الجلسة لأجله
        }
    }

    /** استعادة الوضع السابق بعد إتمام الجلسة أو انتهائها. */
    fun restore(ctx: Context) {
        if (!isActive(ctx)) return
        try {
            val audio = ctx.getSystemService(AudioManager::class.java)
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val p = Store.prefs(ctx)
            val prevRinger = p.getInt(KEY_PREV_RINGER, AudioManager.RINGER_MODE_NORMAL)
            val prevFilter = p.getInt(
                KEY_PREV_FILTER, NotificationManager.INTERRUPTION_FILTER_ALL
            )
            if (policyAccessGranted(ctx)) {
                try { nm?.setInterruptionFilter(prevFilter) } catch (e: Exception) { }
            }
            try { audio?.ringerMode = prevRinger } catch (e: Exception) { }
        } catch (e: Exception) {
        } finally {
            Store.prefs(ctx).edit()
                .remove(KEY_ACTIVE).remove(KEY_PREV_RINGER).remove(KEY_PREV_FILTER)
                .commit()
        }
    }

    /** شبكة أمان: إن لم توجد جلسة وبقي الوضع معلّقًا (قتل/إعادة تشغيل) يُستعاد. */
    fun restoreIfNoSession(ctx: Context) {
        if (isActive(ctx) && Store.session(ctx) == null) restore(ctx)
    }

    /** موعد الإقامة لجلسة إن ضُبطت دقائقها، بالميللي ثانية. */
    fun iqamaAt(ctx: Context, session: Session): Long {
        val minutes = Store.sessionIqamaMinutes(ctx, session.prayerKey)
        if (minutes <= 0 || session.isTest) return 0
        return session.adhanAt + minutes * 60_000L
    }
}
