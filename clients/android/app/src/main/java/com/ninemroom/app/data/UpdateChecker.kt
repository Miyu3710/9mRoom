package com.ninemroom.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateInfo(
    val latestVersion: String,
    val releaseUrl: String,
    val downloadUrl: String = "",
    val sha256: String = "",
)

object UpdateChecker {
    private const val REPO = "Miyu3710/9mRoom"
    private const val MANIFEST_URL =
        "https://raw.githubusercontent.com/$REPO/main/update-android.json"
    private const val ATOM_URL = "https://github.com/$REPO/releases.atom"

    suspend fun check(currentVersion: String): UpdateInfo? = withContext(Dispatchers.IO) {
        fetchManifest()?.let { manifest ->
            return@withContext manifest.takeIf { compareVersions(it.latestVersion, currentVersion) > 0 }
        }
        fetchAtom(currentVersion)
    }

    suspend fun downloadApk(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val url = info.downloadUrl.ifBlank {
            throw IllegalStateException("该版本缺少直接 APK 下载地址，请前往浏览器下载")
        }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val target = File(dir, "9mRoom-Android-${info.latestVersion}.apk")
        val tmp = File(dir, "9mRoom-Android-${info.latestVersion}.apk.part")
        if (tmp.exists()) tmp.delete()

        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "9mRoom-Android")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("下载失败（HTTP $code）")
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            var lastReported = -1
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReported) {
                                lastReported = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (info.sha256.isNotBlank()) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(info.sha256.trim(), ignoreCase = true)) {
                    tmp.delete()
                    throw IllegalStateException("安装包 SHA-256 校验失败，已中止安装")
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            onProgress(100)
            target
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 拉起系统安装器执行安装。若未授权「安装未知应用」，自动跳转系统授权页并返回 false。
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
        return true
    }

    private fun fetchManifest(): UpdateInfo? {
        return try {
            val body = readUrl(MANIFEST_URL) ?: return null
            val root = JSONObject(body)
            val version = root.optString("version").trim()
            val tag = root.optString("tag").trim()
            val releaseUrl = root.optString("release").trim()
            val androidObj = root.optJSONObject("android")
            val asset = androidObj?.optString("asset").orEmpty().trim()
            val sha256 = androidObj?.optString("sha256").orEmpty().trim()
            val downloadUrl = if (tag.isNotBlank() && asset.isNotBlank()) {
                "https://github.com/$REPO/releases/download/$tag/$asset"
            } else {
                ""
            }
            if (version.isBlank() || releaseUrl.isBlank()) null
            else UpdateInfo(version.removePrefix("v"), releaseUrl, downloadUrl, sha256)
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchAtom(currentVersion: String): UpdateInfo? {
        val body = readUrl(ATOM_URL) ?: return null
        val entries = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
            .findAll(body)
            .map { it.groupValues[1] }

        for (entry in entries) {
            val releaseUrl = Regex("href=\"([^\"]+/releases/tag/[^\"]+)\"")
                .find(entry)?.groupValues?.getOrNull(1).orEmpty()
            val tag = releaseUrl.substringAfterLast('/')
            if (!tag.startsWith("android-v", ignoreCase = true)) {
                continue
            }

            val latest = tag.removePrefix("android-v").removePrefix("v").trim()
            if (latest.isBlank() || releaseUrl.isBlank()) {
                continue
            }

            val downloadUrl = "https://github.com/$REPO/releases/download/$tag/9mRoom-Android-$latest.apk"
            return if (compareVersions(latest, currentVersion) > 0) {
                UpdateInfo(latest, releaseUrl, downloadUrl)
            } else {
                null
            }
        }

        return null
    }

    private fun readUrl(url: String): String? {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "9mRoom-Android")
        }

        return try {
            if (connection.responseCode !in 200..299) {
                null
            } else {
                connection.inputStream.bufferedReader().use { it.readText() }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.trim().removePrefix("v").split('.', '-', '+')
        val b = right.trim().removePrefix("v").split('.', '-', '+')
        val length = maxOf(a.size, b.size)
        for (index in 0 until length) {
            val x = a.getOrNull(index)?.toIntOrNull() ?: 0
            val y = b.getOrNull(index)?.toIntOrNull() ?: 0
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
