/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Notif.ensureChannels(context)
        // حفظ الإعدادات عبر التحديث: دمج قديم/استعادة لقطة/كشف صلاحيات مفقودة
        Preservation.ensurePreserved(context)
        val rawSession = Store.session(context)
        // كشف التلاعب: تغيير الساعة/المنطقة أو إعادة تشغيل أثناء جلسة
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED -> Protection.log(
                context, "تغيير ساعة الجهاز",
                if (rawSession != null) "غُيّرت ساعة الجهاز أثناء جلسة قفل — مؤقتات الجلسة رتيبة ولا تقصُر"
                else "غُيّرت ساعة الجهاز"
            )
            Intent.ACTION_TIMEZONE_CHANGED -> Protection.log(
                context, "تغيير المنطقة الزمنية", "غُيّرت المنطقة الزمنية للجهاز"
            )
            Intent.ACTION_BOOT_COMPLETED -> if (rawSession != null && !rawSession.isTest) {
                Protection.log(
                    context, "إعادة تشغيل أثناء القفل",
                    "أُعيد تشغيل الجهاز أثناء جلسة صلاة ${rawSession.title} واستُعيد القفل"
                )
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> Protection.log(
                context, "تحديث التطبيق", "حُدّث حارس الصلاة وأُعيدت جدولة الحماية"
            )
        }
        // إعادة ختم المراسي الرتيبة بعد الإقلاع وتطبيق المستحق وفحص الصلاحيات
        if (rawSession != null) Protection.restampSession(context, rawSession)
        Protection.applyDue(context)
        ProtectionHealth.check(context, force = true)
        Scheduler.scheduleAll(context)
        // تعويض أذان فات أثناء إطفاء الجهاز أو جلسة منتظرة
        Scheduler.maybeStartOverdueSession(context)
        // الخدمة الدائمة بالإشعار الحي تعود فورًا بعد الإقلاع/التحديث/تغيّر الوقت
        Notif.refreshLive(context)
        GuardService.start(context)
        Scheduler.scheduleLiveTick(context)
        val s = Store.session(context)
        if (s != null && !Protection.emergencyActive(context, s) && s.phase != Phase.TEST) {
            Notif.fullScreenAlert(
                context,
                "صلاة ${s.title} لم تُصلَّ بعد",
                "الجوال مقفول حتى تصلي وتقرأ أذكار ما بعد الصلاة."
            )
            // إعادة قفل فورية بعد الإقلاع/تغيّر الوقت
            try {
                context.startActivity(
                    Intent(context, LockActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            } catch (e: Exception) {
                // الإشعار كامل الشاشة هو البديل عند منع التشغيل من الخلفية
            }
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val kind = intent.getStringExtra("kind") ?: return
        val prayerKey = intent.getStringExtra("prayer") ?: return
        val dateKey = intent.getStringExtra("date") ?: LocalDate.now().toString()
        val now = System.currentTimeMillis()

        when (kind) {
            Scheduler.KIND_PENDING -> {
                // استحقاق تخفيف معلّق أو انتهاء «لا تراجع»
                Protection.applyDue(context)
                GuardService.start(context)
                Notif.refreshLive(context)
                Scheduler.scheduleAll(context)
            }

            Scheduler.KIND_LIVE -> {
                // فحص تحديث يومي صامت في الخلفية (مرة يوميًا كحد أقصى،
                // وإشعار واحد لكل إصدار جديد، وفشل الشبكة بلا أي إزعاج)
                Updater.check(context, force = false) { info, _ ->
                    if (info != null) {
                        val p = Store.prefs(context)
                        if (p.getString("update_notified", "") != info.version) {
                            p.edit().putString("update_notified", info.version).apply()
                            Notif.updateAvailable(context, info.version)
                        }
                    }
                }
                // نبضة الإشعار الحي: تحديث المحتوى وإحياء الخدمة الأمامية إن قُتلت
                Protection.applyDue(context)
                Scheduler.maybeStartOverdueSession(context)
                ProtectionHealth.check(context)
                Notif.refreshLive(context)
                GuardService.start(context)
                Notif.refreshLive(context)
                PrayerWidgetProvider.refresh(context)
                Scheduler.scheduleLiveTick(context)
            }

            Scheduler.KIND_REMINDER -> {
                when (prayerKey) {
                    "KAHF" -> if (Store.kahfReminder(context)) Notif.reminder(
                        context, "سورة الكهف — يوم الجمعة",
                        "اقرأ سورة الكهف اليوم، نورٌ لك ما بين الجمعتين."
                    )
                    "FAST_MON" -> if (Store.fastingReminder(context)) Notif.reminder(
                        context, "صيام غدًا الاثنين",
                        "انوِ صيام غدًا الاثنين إن استطعت، وتسحّر قبل الفجر."
                    )
                    "FAST_THU" -> if (Store.fastingReminder(context)) Notif.reminder(
                        context, "صيام غدًا الخميس",
                        "انوِ صيام غدًا الخميس إن استطعت، وتسحّر قبل الفجر."
                    )
                    "QIYAM" -> if (Store.qiyamReminder(context)) Notif.reminder(
                        context, "قيام الليل",
                        "باقي ساعة على الفجر. ركعتان في جوف الليل خير من الدنيا وما فيها."
                    )
                    "TARAWEH" -> if (Store.taraweehReminder(context)) Notif.reminder(
                        context, "صلاة التراويح",
                        "وقت التراويح في رمضان. صلِّ ما تيسّر ولو ركعتين."
                    )
                    "SUHOOR" -> if (Store.suhoorReminder(context)) Notif.reminder(
                        context, "وقت السحور",
                        "باقي ساعة على الفجر. تسحّروا فإن في السحور بركة."
                    )
                    "IFTAR" -> if (Store.iftarReminder(context)) Notif.reminder(
                        context, "قرب الإفطار",
                        "باقي عشر دقائق على أذان المغرب. ادعُ لنفسك ولأهلك، فللصائم دعوة لا تُرد."
                    )
                    "TAHAJJUD" -> if (Store.tahajjudReminder(context)) Notif.reminder(
                        context, "صلاة التهجد",
                        "باقي ساعة ونصف على الفجر. ركعات في جوف الليل ولو قليلة."
                    )
                    "LAST_TEN" -> if (Store.lastTenReminder(context)) Notif.reminder(
                        context, "ليلة وترية من العشر الأواخر",
                        "الليلة من الليالي الوترية. تحرَّ ليلة القدر بالصلاة والدعاء: اللهم إنك عفو تحب العفو فاعف عني."
                    )
                }
                Scheduler.scheduleAll(context)
            }

            Scheduler.KIND_PRE -> {
                val date = try {
                    LocalDate.parse(dateKey)
                } catch (e: Exception) {
                    return
                }
                val done = sessionPrayers(prayerKey).all { Store.isDone(context, date, it) }
                if (!done && Store.session(context) == null) {
                    Notif.preReminder(context, Store.sessionTitle(prayerKey), Store.sessionPreMinutes(context, prayerKey))
                }
                GuardService.start(context)
                Scheduler.scheduleAll(context)
            }

            Scheduler.KIND_ADHAN -> {
                val date = try {
                    LocalDate.parse(dateKey)
                } catch (e: Exception) {
                    return
                }
                val prayers = sessionPrayers(prayerKey)
                if (prayers.isEmpty()) return
                val done = prayers.all { Store.isDone(context, date, it) }
                val existing = Store.session(context)
                if (!done && existing != null) {
                    // صلاة دخلت أثناء جلسة سابقة: تُنتظر ولا تضيع
                    if (existing.prayerKey != prayerKey || existing.dateKey != dateKey) {
                        Store.queueSession(context, prayerKey, dateKey, now)
                    }
                }
                if (!done && existing == null) {
                    if (!Store.sessionLockEnabled(context, prayerKey)) {
                        // القفل معطّل لهذه الصلاة من الإعدادات: تنبيه وأذان دون قفل
                        AdhanPlayer.play(context, prayerKey)
                        Notif.reminder(
                            context,
                            "حان وقت صلاة ${Store.sessionTitle(prayerKey)}",
                            "القفل معطّل لهذه الصلاة في إعداداتك، لكن الصلاة لا تنتظر. قوم صلِّ."
                        )
                    } else {
                        Store.startSession(context, dateKey, prayerKey, now)
                        MosqueMode.onSessionStart(context)
                        AdhanPlayer.play(context, prayerKey)
                        // منبّه إيقاظ متدرج للفجر ولجلسة الظهر+العصر
                        if (Store.wakeAlarm(context) &&
                            (prayerKey == "FAJR" || CombineLogic.isCombinedKey(prayerKey))
                        ) {
                            Store.setWakePending(context, true)
                        }
                        GuardService.start(context)
                        Notif.fullScreenAlert(
                            context,
                            "حان وقت صلاة ${Store.sessionTitle(prayerKey)}",
                            "قوم توضأ وصلِّ. الجوال مقفول حتى تتم الصلاة وأذكار ما بعدها."
                        )
                        launchLock(context)
                    }
                }
                PrayerWidgetProvider.refresh(context)
                Scheduler.scheduleAll(context)
            }

            Scheduler.KIND_REPEAT -> {
                val s = Store.session(context)
                if (s != null && !Protection.emergencyActive(context, s) &&
                    (s.phase == Phase.GRACE || s.phase == Phase.STRICT)
                ) {
                    Notif.fullScreenAlert(
                        context,
                        "صلاة ${s.title} تنتظرك",
                        "قوم صلِّ دلوقتي. لن يُفتح الجوال قبل الصلاة والأذكار.",
                        repeat = true
                    )
                    launchLock(context)
                    Scheduler.setExact(
                        context, now + 5 * 60_000L,
                        Scheduler.KIND_REPEAT, s.prayerKey, s.dateKey
                    )
                }
            }

            Scheduler.KIND_GRACE_END -> {
                val s = Store.session(context)
                if (s != null && s.phase == Phase.GRACE &&
                    !Protection.sessionDue(context, s, s.graceEndAt, s.graceEndElapsed)
                ) {
                    // قُدّمت ساعة الحائط: المؤقت الرتيب لم ينتهِ بعد
                    Scheduler.scheduleSessionAlarms(context)
                } else if (s != null && s.phase == Phase.GRACE) {
                    Store.saveSession(context, s.copy(phase = Phase.STRICT))
                    if (!Protection.emergencyActive(context, s)) {
                        Notif.fullScreenAlert(
                            context,
                            "انتهت مهلة الوضوء — صلاة ${s.title}",
                            "القفل الصارم بدأ. دوس «هصلي دلوقتي» وقوم صلِّ.",
                            repeat = true
                        )
                        launchLock(context)
                    }
                    Scheduler.scheduleSessionAlarms(context)
                }
            }

            Scheduler.KIND_PRAY_END -> {
                val s = Store.session(context)
                if (s != null && s.phase == Phase.PRAYING &&
                    !Protection.sessionDue(context, s, s.prayEndAt, s.prayEndElapsed)
                ) {
                    Scheduler.scheduleSessionAlarms(context)
                } else if (s != null && s.phase == Phase.PRAYING) {
                    Store.saveSession(
                        context,
                        s.copy(phase = Phase.ADHKAR, adhkarIndex = 0, adhkarCount = 0)
                    )
                    Notif.info(context, "تقبل الله", "اقرأ أذكار ما بعد الصلاة ليُفتح الجوال.")
                    Notif.vibrate(context, longArrayOf(0, 300, 200, 300))
                    launchLock(context)
                }
            }

            Scheduler.KIND_EMERGENCY_END -> {
                val s = Store.session(context)
                if (s != null && !s.isTest && Protection.emergencyActive(context, s)) {
                    // خروج الطوارئ لم ينتهِ رتيبًا بعد (قُدّمت الساعة)
                    Scheduler.scheduleSessionAlarms(context)
                } else if (s != null && !s.isTest && s.emergencyUntil > 0) {
                    Store.saveSession(
                        context, s.copy(emergencyUntil = 0, emergencyUntilElapsed = 0)
                    )
                    Protection.log(
                        context, "انتهاء خروج الطوارئ",
                        "انتهى خروج الطوارئ وعاد قفل صلاة ${s.title}"
                    )
                    GuardService.start(context)
                    Notif.fullScreenAlert(
                        context,
                        "انتهى خروج الطوارئ — صلاة ${s.title}",
                        "رجع القفل. صلِّ واقرأ الأذكار ليُفتح الجوال.",
                        repeat = true
                    )
                    launchLock(context)
                    Scheduler.scheduleSessionAlarms(context)
                }
            }

            Scheduler.KIND_TEST_END -> {
                val s = Store.session(context)
                if (s != null && s.isTest &&
                    !Protection.sessionDue(context, s, s.testEndAt, s.testEndElapsed)
                ) {
                    Scheduler.scheduleSessionAlarms(context)
                } else if (s != null && s.isTest) {
                    Store.saveSession(context, null)
                    Notif.cancelAlerts(context)
                    GuardService.start(context)
                    Notif.refreshLive(context)
                    PrayerWidgetProvider.refresh(context)
                    Notif.info(context, "انتهت تجربة القفل", "هكذا سيعمل القفل وقت الصلاة الحقيقية.")
                    Scheduler.scheduleAll(context)
                    Scheduler.maybeStartOverdueSession(context)
                }
            }
        }
    }

    private fun sessionPrayers(key: String): List<Prayer> =
        CombineLogic.prayersOf(key)

    private fun launchLock(context: Context) {
        try {
            val i = Intent(context, LockActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            context.startActivity(i)
        } catch (e: Exception) {
            // الإشعار كامل الشاشة هو البديل عند منع التشغيل من الخلفية
        }
    }
}

/** أزرار إجراءات الإشعار الحي، وإعادة نشر ما يُسحب منه. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Notif.ACTION_NOTIF_DISMISSED -> {
                // سُحب إشعار دائم (أندرويد 14+/HONOR يسمحان بذلك رغم ongoing):
                // يُعاد نشره فورًا وتُسجَّل المحاولة. لا يختفي نهائيًا إلا
                // بحذف التطبيق أو إلغاء إذن الإشعارات من إعدادات النظام.
                val id = intent.getIntExtra("notif_id", Notif.ID_SERVICE)
                Protection.log(
                    context, "سحب إشعار دائم",
                    "سُحب إشعار الحارس الدائم (رقم $id) وأُعيد نشره فورًا",
                    throttleKey = "notif_dismissed_$id"
                )
                when (id) {
                    Notif.ID_PROTECTION -> ProtectionHealth.check(context, force = true)
                    Notif.ID_ADHAN, Notif.ID_REPEAT -> {
                        val s = Store.session(context)
                        if (s != null && !s.isTest) {
                            Notif.fullScreenAlert(
                                context,
                                "صلاة ${s.title} لم تُصلَّ بعد",
                                "الجوال مقفول حتى تصلي وتقرأ أذكار ما بعد الصلاة.",
                                repeat = id == Notif.ID_REPEAT
                            )
                        }
                        Notif.refreshLive(context)
                    }
                    else -> {
                        GuardService.start(context)
                        Notif.refreshLive(context)
                    }
                }
            }
            Notif.ACTION_OPEN_APP -> {
                try {
                    context.startActivity(
                        Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                    )
                } catch (e: Exception) { }
            }
            Notif.ACTION_OPEN_LOCK -> {
                if (Store.session(context) != null) {
                    try {
                        context.startActivity(
                            Intent(context, LockActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                    } catch (e: Exception) { }
                }
            }
            Notif.ACTION_AWAKE -> {
                Store.setWakePending(context, false)
                GuardService.start(context)
                Notif.refreshLive(context)
            }
            Notif.ACTION_STOP_ADHAN -> {
                AdhanPlayer.stop()
                GuardService.start(context)
                Notif.refreshLive(context)
            }
            Notif.ACTION_PRAY_NOW -> {
                val s = Store.session(context)
                if (s != null && (s.phase == Phase.GRACE || s.phase == Phase.STRICT)) {
                    Store.setWakePending(context, false)
                    Notif.cancelAlerts(context)
                    val prayEnd = System.currentTimeMillis() + s.minPrayMinutes * 60_000L
                    Store.saveSession(
                        context,
                        Protection.stampNewSession(
                            context, s.copy(phase = Phase.PRAYING, prayEndAt = prayEnd)
                        )
                    )
                    Scheduler.scheduleSessionAlarms(context)
                    GuardService.start(context)
                    Notif.refreshLive(context)
                    try {
                        context.startActivity(
                            Intent(context, LockActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                        )
                    } catch (e: Exception) { }
                }
            }
        }
    }
}
