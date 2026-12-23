/*
 * حارس الصلاة (Salah Guard)
 * Copyright (C) 2026 Goma Mohamed
 *
 * هذا البرنامج حر: يمكنك إعادة توزيعه وتعديله بموجب رخصة جنو العمومية
 * الإصدار 3 كما نشرتها مؤسسة البرمجيات الحرة. يُوزَّع دون أي ضمان.
 * النص الكامل في ملف LICENSE.
 */
package com.goma.salahguard

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * مزوّد محتوى بسيط يقدّم ملف تحديث APK المنزّل (في cache/updates فقط)
 * لمثبّت النظام، دون أي تبعية خارجية. غير مصدَّر، والوصول بمنح مؤقت
 * لنية التثبيت وحدها.
 */
class ApkProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "com.goma.salahguard.apkprovider"
    }

    private fun fileFor(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException("no name")
        // اسم ملف بسيط فقط: لا مسارات ولا خروج من مجلد التحديثات
        if (name.contains('/') || name.contains('\\') || name.contains("..") ||
            !name.endsWith(".apk", ignoreCase = true)
        ) {
            throw FileNotFoundException("bad name")
        }
        val dir = File(context!!.cacheDir, "updates")
        val file = File(dir, name)
        if (!file.canonicalPath.startsWith(dir.canonicalPath)) {
            throw FileNotFoundException("outside updates dir")
        }
        return file
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String =
        "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor {
        val file = fileFor(uri)
        val cursor = MatrixCursor(
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        )
        cursor.addRow(arrayOf(file.name, if (file.exists()) file.length() else 0L))
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = fileFor(uri)
        if (!file.exists()) throw FileNotFoundException(file.name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}
