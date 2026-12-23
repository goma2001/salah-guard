/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Toast

class AppPickerActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.apply(this)
        val root = Ui.column(this, 16)
        root.setBackgroundColor(Ui.CREAM)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.CREAM)
        scroll.addView(root)
        Ui.applyBarInsets(scroll, root, 16, root, 16)
        setContentView(scroll)

        root.addView(Ui.text(this, "التطبيقات المحظورة وقت الصلاة", 22f, Ui.GREEN_DARK, bold = true))
        root.addView(Ui.spacer(this, 6))
        root.addView(
            Ui.text(
                this,
                "اختر التطبيقات التي تُقفل من الأذان حتى تتم الصلاة والأذكار. الهاتف ومكالمات الطوارئ لا تُحظر أبدًا.\nإضافة تطبيق للحظر تسري فورًا، وإزالته تخفيف يسري بعد 24 ساعة ويمكن إلغاؤه قبلها.",
                15f, Ui.MUTED
            )
        )
        root.addView(Ui.spacer(this, 14))

        val blocked = Store.blockedApps(this).toMutableSet()
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { (pkg, _) ->
                pkg != packageName && !GuardLogic.isAlwaysAllowed(this, pkg)
            }
            .sortedWith(compareByDescending<Pair<String, String>> { it.first in blocked }
                .thenBy { it.second })

        if (apps.isEmpty()) {
            root.addView(Ui.text(this, "لم يتم العثور على تطبيقات قابلة للتشغيل.", 16f, Ui.MUTED))
        }

        for ((pkg, label) in apps) {
            val card = Ui.card(this)
            val row = Ui.row(this)
            val icon = ImageView(this)
            try {
                icon.setImageDrawable(pm.getApplicationIcon(pkg))
            } catch (e: Exception) { }
            val iconLp = android.widget.LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44))
            iconLp.marginEnd = Ui.dp(this, 12)
            row.addView(icon, iconLp)

            val texts = Ui.column(this, 0)
            val labelView = Ui.text(this, label, 17f, Ui.INK, bold = true)
            labelView.maxLines = 2
            labelView.ellipsize = android.text.TextUtils.TruncateAt.END
            texts.addView(labelView)
            texts.addView(
                Ui.singleLine(Ui.text(this, pkg, 12f, Ui.MUTED), 10, 12),
                Ui.matchWrap()
            )
            val pendingNote = Ui.text(this, "", 12.5f, Ui.RED, bold = true)
            texts.addView(pendingNote, Ui.matchWrap())
            row.addView(texts, Ui.weight())

            val check = CheckBox(this)
            var updatingRow = false
            fun refreshRow() {
                val pending = Protection.pendingFor(
                    this, Protection.KIND_BLOCK_REMOVE, pkg
                )
                updatingRow = true
                check.isChecked = pkg in blocked
                updatingRow = false
                pendingNote.text = if (pending != null) {
                    "إزالة معلّقة: يخرج من الحظر بعد 24 ساعة — اضغط للإلغاء"
                } else ""
            }
            refreshRow()
            check.setOnCheckedChangeListener { _, isChecked ->
                if (updatingRow) return@setOnCheckedChangeListener
                val pending = Protection.pendingFor(
                    this, Protection.KIND_BLOCK_REMOVE, pkg
                )
                when {
                    // إلغاء إزالة معلّقة: يبقى محظورًا
                    pending != null -> {
                        Protection.cancelPending(
                            this, Protection.KIND_BLOCK_REMOVE, pkg
                        )
                        Toast.makeText(
                            this, "أُلغيت الإزالة المعلّقة وبقي $label محظورًا",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    // إضافة للحظر: تشديد فوري
                    isChecked -> {
                        blocked.add(pkg)
                        Store.setBlockedApps(this, blocked)
                    }
                    // إزالة من الحظر: تخفيف بعد 24 ساعة
                    else -> {
                        Protection.requestWeakening(
                            this, Protection.KIND_BLOCK_REMOVE, pkg, 0,
                            "إزالة $label من التطبيقات المحظورة"
                        )
                        Toast.makeText(
                            this,
                            "إزالة $label من الحظر تخفيف يسري بعد 24 ساعة. اضغط مرة أخرى للإلغاء.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                refreshRow()
            }
            row.addView(check)
            card.addView(row, Ui.matchWrap())
            card.isClickable = true
            card.isFocusable = true
            card.minimumHeight = Ui.dp(this, 64)
            card.setOnClickListener { check.isChecked = !check.isChecked }
            root.addView(card, Ui.matchWrap())
        }

        root.addView(Ui.spacer(this, 8))
        val doneBtn = Ui.goldButton(this, "تم", 18f)
        doneBtn.setOnClickListener { finish() }
        root.addView(doneBtn, Ui.matchWrap())
        root.addView(
            Ui.text(
                this, "تُحفظ اختياراتك فورًا عند كل تغيير.",
                13f, Ui.MUTED, gravity = Gravity.CENTER
            )
        )
    }
}
