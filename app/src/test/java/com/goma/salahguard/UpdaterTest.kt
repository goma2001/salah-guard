/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {

    @Test
    fun newerPatchDetected() {
        assertTrue(VersionLogic.isNewer("1.2.2", "1.2.1"))
        assertTrue(VersionLogic.isNewer("v1.2.2", "1.2.1"))
        assertTrue(VersionLogic.isNewer("1.3.0", "1.2.9"))
        assertTrue(VersionLogic.isNewer("2.0.0", "1.9.9"))
    }

    @Test
    fun sameOrOlderNotNewer() {
        assertFalse(VersionLogic.isNewer("1.2.2", "1.2.2"))
        assertFalse(VersionLogic.isNewer("v1.2.2", "1.2.2"))
        assertFalse(VersionLogic.isNewer("1.2.1", "1.2.2"))
        assertFalse(VersionLogic.isNewer("", "1.2.2"))
    }

    @Test
    fun unevenLengthsCompare() {
        assertTrue(VersionLogic.isNewer("1.3", "1.2.9"))
        assertFalse(VersionLogic.isNewer("1.2", "1.2.1"))
        assertTrue(VersionLogic.isNewer("1.2.1.1", "1.2.1"))
    }

    @Test
    fun numericNotLexicographic() {
        // 10 أحدث من 9 رقميًا وإن عكس الترتيب الأبجدي
        assertTrue(VersionLogic.isNewer("1.10.0", "1.9.0"))
        assertTrue(VersionLogic.isNewer("1.2.10", "1.2.9"))
    }
}
