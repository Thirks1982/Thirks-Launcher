package dev.thirks.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Exposes a single verified APK to the system installer through a temporary URI grant. */
class UpdateApkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String? =
        if (apk(uri) != null) LauncherUpdates.PACKAGE_MIME else null

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val file = apk(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val values = columns.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        return MatrixCursor(columns).apply { addRow(values) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Updates are read-only")
        return ParcelFileDescriptor.open(apk(uri) ?: throw FileNotFoundException(), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun apk(uri: Uri): File? {
        val context = context ?: return null
        if (uri.authority != "${context.packageName}.updates") return null
        val name = uri.pathSegments.singleOrNull() ?: return null
        val version = name.removePrefix("ThirksLauncher-").removeSuffix(".apk")
        if (versionNumber(version) == null || LauncherRelease(version).assetName != name) return null
        return File(context.cacheDir, "updates/$name").takeIf { it.isFile }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
