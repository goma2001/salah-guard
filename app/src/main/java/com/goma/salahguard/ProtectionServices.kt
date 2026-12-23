/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * مسؤول الجهاز بأقل سياسات ممكنة (لا سياسات في device_admin.xml):
 * غرضه الوحيد منع حذف التطبيق ما دام مفعّلًا. لا قفل جهاز، لا مسح
 * بيانات، لا كلمة مرور. إلغاؤه من إعدادات النظام خارج وقت القفل ممكن،
 * ومن داخل التطبيق تخفيف مؤجل 24 ساعة.
 */
class GuardDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        Protection.log(context, "منع الحذف", "فُعّل مسؤول الجهاز — لا يُحذف التطبيق الآن")
        Notif.refreshLive(context)
        GuardService.start(context)
        ProtectionHealth.check(context, force = true)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        Protection.log(
            context, "إلغاء منع الحذف",
            "أُلغي مسؤول الجهاز، صار حذف التطبيق ممكنًا"
        )
        ProtectionHealth.check(context, force = true)
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        Protection.log(
            context, "طلب إلغاء منع الحذف",
            "طُلب إلغاء مسؤول الجهاز من إعدادات النظام"
        )
        return "بإلغاء مسؤول الجهاز يصبح حذف حارس الصلاة ممكنًا. " +
            "إن كان هذا وقت كسل، أجّل القرار: الصلاة أولًا."
    }

    companion object {
        fun component(ctx: Context): ComponentName =
            ComponentName(ctx, GuardDeviceAdminReceiver::class.java)
    }
}

/**
 * كتم إشعارات التطبيقات المحظورة أثناء جلسة القفل: يرصد اسم حزمة
 * الإشعار فقط — لا يقرأ عنوانه ولا نصه ولا يخزن أي محتوى أبدًا —
 * ويؤجل الإشعار (snooze) 10 دقائق ويعيد تأجيله إن عاد أثناء القفل، فيعود بعدها أو بعد انتهاء القفل.
 * الهاتف ومكالمات الطوارئ وحارس الصلاة نفسه مستثناة دائمًا.
 */
class GuardNotificationListener : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == packageName) return
        val s = Store.session(this) ?: return
        if (s.isTest) return
        if (Protection.emergencyActive(this, s)) return
        if (GuardLogic.isAlwaysAllowed(this, pkg)) return
        if (pkg !in Store.blockedApps(this)) return
        try {
            snoozeNotification(sbn.key, SNOOZE_MS)
        } catch (e: Exception) {
            // التأجيل تحسين؛ فشله لا يكسر القفل
        }
    }

    override fun onListenerConnected() {
        // خدمة مربوطة بالنظام: إحياء الإشعار الحي بعد تحديث/قتل
        Preservation.ensurePreserved(this)
        Notif.refreshLive(this)
        GuardService.start(this)
        Scheduler.scheduleAll(this)
        ProtectionHealth.check(this, force = true)
    }

    override fun onListenerDisconnected() {
        Protection.log(
            this, "إيقاف كتم الإشعارات",
            "انقطع مستمع الإشعارات أو أُلغيت صلاحيته"
        )
        try {
            requestRebind(ComponentName(this, GuardNotificationListener::class.java))
        } catch (e: Exception) { }
        ProtectionHealth.check(this, force = true)
    }

    companion object {
        private const val SNOOZE_MS = 10L * 60 * 1000
    }
}
