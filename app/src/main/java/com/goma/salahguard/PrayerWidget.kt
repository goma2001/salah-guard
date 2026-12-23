/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId

/** ودجت الشاشة الرئيسية: الصلاة القادمة ووقتها والعدّاد وسلسلة الأيام. */
class PrayerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, buildViews(ctx))
    }

    companion object {
        fun buildViews(ctx: Context): RemoteViews {
            val views = RemoteViews(ctx.packageName, R.layout.widget_prayer)
            val today = LocalDate.now()
            val done = Store.dayDoneCount(ctx, today)
            val counted = Store.countedCount(ctx, today)
            val todayText = if (counted == 0) "يبدأ العد من الصلاة القادمة"
            else "اليوم $done من $counted"
            val streak = Store.streak(ctx)
            val session = Store.session(ctx)
            if (session != null && !session.isTest) {
                views.setTextViewText(R.id.widget_title, "حارس الصلاة — القفل يعمل")
                views.setTextViewText(R.id.widget_next, "صلاة ${session.title}")
                views.setTextViewText(
                    R.id.widget_countdown,
                    "الجوال مقفول حتى الصلاة والأذكار"
                )
            } else {
                val next = Notif.nextSession(ctx)
                if (next != null) {
                    val (key, time) = next
                    val adhanAt = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    val remain = adhanAt - System.currentTimeMillis()
                    views.setTextViewText(
                        R.id.widget_title,
                        "حارس الصلاة — ${Hijri.format(today)}"
                    )
                    views.setTextViewText(
                        R.id.widget_next,
                        "${Store.sessionTitle(key)} ${Ui.fmtTime12(time.hour, time.minute)}"
                    )
                    views.setTextViewText(
                        R.id.widget_countdown, "باقي ${Ui.fmtCountdown(remain)} على الأذان"
                    )
                } else {
                    views.setTextViewText(R.id.widget_next, "حارس الصلاة يعمل")
                    views.setTextViewText(R.id.widget_countdown, "")
                }
            }
            views.setTextViewText(
                R.id.widget_status,
                "$todayText • سلسلة $streak يوم • الورد ${Store.tasbihTotalToday(ctx)}/${Store.wirdGoal(ctx)}"
            )
            val intent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pi = PendingIntent.getActivity(
                ctx, 4001, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pi)
            return views
        }

        /** تحديث كل الودجت (يُستدعى كل دقيقة ومع تغيّر الحالة). */
        fun refresh(ctx: Context) {
            try {
                val manager = AppWidgetManager.getInstance(ctx)
                val ids = manager.getAppWidgetIds(
                    ComponentName(ctx, PrayerWidgetProvider::class.java)
                )
                if (ids.isEmpty()) return
                val views = buildViews(ctx)
                for (id in ids) manager.updateAppWidget(id, views)
            } catch (e: Exception) { }
        }
    }
}
