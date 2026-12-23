/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * «الحماية القصوى» الاختيارية: ترصد اسم حزمة التطبيق الذي يفتح فقط.
 * canRetrieveWindowContent=false في الإعدادات — لا قراءة لأي محتوى على الشاشة.
 * أثناء القفل تعيد المستخدم إلى شاشة الصلاة إذا فتح تطبيقًا محظورًا أو الإعدادات.
 */
class GuardAccessibilityService : AccessibilityService() {

    private var lastLaunchAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val s = Store.session(this)
        if (s == null) {
            // وضع التركيز: إعادة المستخدم من التطبيقات المشتتة فقط
            if (!Store.focusActive(this) || !GuardLogic.shouldBlockFocus(this, pkg)) return
            Protection.log(
                this, "محاولة فتح أثناء التركيز",
                "محاولة فتح تطبيق محظور ($pkg) أثناء وضع التركيز",
                throttleKey = "focus_attempt:$pkg"
            )
            val nowFocus = System.currentTimeMillis()
            if (nowFocus - lastLaunchAt < 1500) return
            lastLaunchAt = nowFocus
            try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (e: Exception) { }
            try {
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            } catch (e: Exception) { }
            return
        }
        if (Protection.emergencyActive(this, s)) return
        if (!GuardLogic.shouldBlock(this, pkg, s)) return
        Protection.log(
            this, "محاولة فتح أثناء القفل",
            if (GuardLogic.isSystemEscapePackage(pkg)) {
                "محاولة فتح الإعدادات/مثبّت الحزم أثناء قفل صلاة ${s.title}"
            } else {
                "محاولة فتح تطبيق محظور ($pkg) أثناء قفل صلاة ${s.title}"
            },
            throttleKey = "attempt:$pkg"
        )
        val now = System.currentTimeMillis()
        if (now - lastLaunchAt < 1500) return
        lastLaunchAt = now
        // الخروج من الشاشة المنقسمة/النافذة العائمة قبل إظهار شاشة القفل
        try { performGlobalAction(GLOBAL_ACTION_HOME) } catch (e: Exception) { }
        try {
            val i = Intent(this, LockActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            startActivity(i)
        } catch (e: Exception) { }
    }

    override fun onInterrupt() { }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // خدمة مربوطة بالنظام تعود بعد التحديث/الإقلاع: إحياء الإشعار
        // الحي والخدمة الأمامية دائمًا لا وقت الجلسة فقط
        Preservation.ensurePreserved(this)
        Notif.refreshLive(this)
        GuardService.start(this)
        Scheduler.scheduleAll(this)
        Scheduler.maybeStartOverdueSession(this)
        ProtectionHealth.check(this, force = true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Protection.log(
            this, "إيقاف الحماية القصوى",
            "أُوقفت خدمة إمكانية الوصول أو أُلغيت صلاحيتها"
        )
        ProtectionHealth.check(this, force = true)
        return super.onUnbind(intent)
    }
}
