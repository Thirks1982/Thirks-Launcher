package dev.thirks.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

private const val REPOSITORY = "Thirks1982/Thirks-Launcher"
private const val MAX_APK_BYTES = 32L * 1024 * 1024
private val releaseVersion = Regex("""(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})\.(0|[1-9]\d{0,2})""")

internal fun versionNumber(version: String): Int? =
    releaseVersion.matchEntire(version)?.groupValues?.drop(1)?.fold(0) { number, part ->
        number * 1000 + part.toInt()
    }

internal data class LauncherRelease(val version: String) {
    val assetName get() = "ThirksLauncher-$version.apk"
    val assetUrl get() = "https://github.com/$REPOSITORY/releases/download/v$version/$assetName"
}

internal fun newerRelease(installed: String, tag: String): LauncherRelease? {
    val current = versionNumber(installed) ?: return null
    if (!tag.startsWith("v")) return null
    val version = tag.drop(1)
    val next = versionNumber(version) ?: return null
    return if (next > current) LauncherRelease(version) else null
}

internal object LauncherUpdates {
    const val PACKAGE_MIME = "application/vnd.android.package-archive"

    fun check(installed: String): LauncherRelease? {
        return request("https://api.github.com/repos/$REPOSITORY/releases/latest", allowMissing = true) { input ->
            val metadata = java.io.ByteArrayOutputStream()
            copyLimited(input, metadata, 1024 * 1024L)
            val release = JSONObject(metadata.toString("UTF-8"))
            if (release.optBoolean("draft") || release.optBoolean("prerelease")) return@request null
            val candidate = newerRelease(installed, release.optString("tag_name")) ?: return@request null
            val assets = release.getJSONArray("assets")
            check((0 until assets.length()).any { index ->
                val asset = assets.getJSONObject(index)
                asset.optString("name") == candidate.assetName &&
                    asset.optString("browser_download_url") == candidate.assetUrl
            }) { "This GitHub release is missing its installable APK." }
            candidate
        }
    }

    fun download(context: Context, release: LauncherRelease): File {
        val directory = File(context.cacheDir, "updates").apply { mkdirs() }
        val temporary = File.createTempFile("launcher-", ".apk", directory)
        try {
            request(release.assetUrl) { input ->
                temporary.outputStream().use { copyLimited(input, it, MAX_APK_BYTES) }
            }
            validate(context, temporary, release.version)
            val apk = File(directory, release.assetName)
            check(temporary.renameTo(apk)) { "The update could not be saved." }
            directory.listFiles()?.filter { it != apk }?.forEach { it.delete() }
            return apk
        } finally {
            temporary.delete()
        }
    }

    fun installIntent(context: Context, file: File): Intent {
        val uri = Uri.Builder().scheme("content").authority("${context.packageName}.updates")
            .appendPath(file.name).build()
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, PACKAGE_MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun validate(context: Context, apk: File, version: String) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val candidate = pm.getPackageArchiveInfo(apk.path, flags)
        check(candidate != null && candidate.packageName == installed.packageName &&
            candidate.versionName == version && candidate.longVersionCode > installed.longVersionCode) {
            "This APK is not a newer ThirksLauncher build."
        }
        val existing = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        check(existing.isNotEmpty() && existing == candidate.signingInfo?.apkContentsSigners.orEmpty().toSet()) {
            "The GitHub APK uses a different signing key than this installed copy."
        }
    }

    private fun copyLimited(input: InputStream, output: OutputStream, maximum: Long) {
        val buffer = ByteArray(16384)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count == -1) break
            total += count
            check(total <= maximum) { "The update response is larger than expected." }
            output.write(buffer, 0, count)
        }
    }

    private fun <T> request(address: String, allowMissing: Boolean = false, read: (InputStream) -> T): T? {
        var url = URL(address)
        repeat(5) {
            check(url.protocol == "https" && url.host in setOf(
                "api.github.com", "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"
            )) { "GitHub returned an unexpected update address." }
            val connection = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("User-Agent", "ThirksLauncher")
            }
            try {
                when (val status = connection.responseCode) {
                    200 -> return connection.inputStream.use(read)
                    301, 302, 303, 307, 308 -> {
                        val location = connection.getHeaderField("Location") ?: error("GitHub returned an incomplete redirect.")
                        url = URL(url, location)
                    }
                    404 -> if (allowMissing) return null else error("The GitHub APK is unavailable.")
                    else -> error("GitHub returned HTTP $status.")
                }
            } finally {
                connection.disconnect()
            }
        }
        error("GitHub returned too many redirects.")
    }
}
