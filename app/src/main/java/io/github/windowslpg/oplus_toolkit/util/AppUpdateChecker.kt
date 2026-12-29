package io.github.windowslpg.oplus_toolkit.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import io.github.windowslpg.oplus_toolkit.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AppReleaseInfo(
    val tagName: String,
    val title: String,
    val changelog: String,
    val downloadUrl: String,
    val releasePageUrl: String,
    val isDirectApk: Boolean
)

sealed class UpdateCheckResult {
    data class HasUpdate(val release: AppReleaseInfo) : UpdateCheckResult()
    data object UpToDate : UpdateCheckResult()
    data object SkippedToday : UpdateCheckResult()
    data class Failed(val reason: String) : UpdateCheckResult()
}

object AppUpdateChecker {

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/Windows-LPG/oplus_toolkit/releases/latest"
    private const val PREFS_NAME = "app_update_prefs"
    private const val KEY_LAST_PROMPT_DATE = "last_prompt_date"

    /**
     * 检查 GitHub Releases 最新版本。
     * @param force 为 false 时每天最多提示一次；为 true 时用于手动检查更新。
     */
    suspend fun checkForUpdate(
        context: Context,
        force: Boolean = false
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = getTodayString()

        if (!force && prefs.getString(KEY_LAST_PROMPT_DATE, null) == today) {
            return@withContext UpdateCheckResult.SkippedToday
        }

        try {
            val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "OPlusToolkit/${BuildConfig.VERSION_NAME}")
            }

            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                connection.disconnect()
                return@withContext UpdateCheckResult.Failed("HTTP $code")
            }

            val bodyText = connection.inputStream.bufferedReader().use { it.readText() }
            connection.disconnect()

            val json = JSONObject(bodyText)
            val tagName = json.optString("tag_name").trim()
            if (tagName.isBlank()) {
                return@withContext UpdateCheckResult.Failed("版本号为空")
            }

            if (!isNewerVersion(remoteVersion = tagName, localVersion = BuildConfig.VERSION_NAME)) {
                return@withContext UpdateCheckResult.UpToDate
            }

            val htmlUrl = json.optString(
                "html_url",
                "https://github.com/Windows-LPG/oplus_toolkit/releases/latest"
            )
            val releaseName = json.optString("name").ifBlank { tagName }
            val changelog = json.optString("body").trim()
                .ifBlank { "发现新版本，建议更新以获取最新功能与修复。" }

            // 优先从 Release Assets 中提取 .apk 直链（优先 release 包），找不到则回退到 Release 页面
            val apkUrl = extractApkDownloadUrl(json)
            val downloadUrl = apkUrl ?: htmlUrl

            val releaseInfo = AppReleaseInfo(
                tagName = tagName,
                title = releaseName,
                changelog = changelog,
                downloadUrl = downloadUrl,
                releasePageUrl = htmlUrl,
                isDirectApk = apkUrl != null
            )

            // 仅在检测到新版本并准备弹窗时记录今天日期，确保当天只弹一次
            if (!force) {
                prefs.edit().putString(KEY_LAST_PROMPT_DATE, today).apply()
            }

            UpdateCheckResult.HasUpdate(releaseInfo)
        } catch (e: Exception) {
            UpdateCheckResult.Failed(e.message ?: "网络请求失败")
        }
    }

    /**
     * 调起系统浏览器打开下载链接（APK 直链会自动触发浏览器下载）。
     */
    fun openDownloadInBrowser(context: Context, url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "无法打开浏览器，请手动前往 GitHub Releases 下载", Toast.LENGTH_LONG).show()
        }
    }

    private fun extractApkDownloadUrl(json: JSONObject): String? {
        val assets = json.optJSONArray("assets") ?: return null
        var fallbackApkUrl: String? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name").lowercase(Locale.ROOT)
            val url = asset.optString("browser_download_url")
            if (name.endsWith(".apk") && url.isNotBlank()) {
                if (name.contains("release")) {
                    return url
                }
                if (fallbackApkUrl == null) {
                    fallbackApkUrl = url
                }
            }
        }
        return fallbackApkUrl
    }

    /**
     * 按语义化版本号逐段比较（如 v1.3.1 > 1.3，v1.10 > 1.9）。
     */
    internal fun isNewerVersion(remoteVersion: String, localVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteVersion)
        val localParts = parseVersionParts(localVersion)
        if (remoteParts.isEmpty() || localParts.isEmpty()) return false

        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r > l
        }
        return false
    }

    private fun parseVersionParts(version: String): List<Int> {
        val cleaned = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore("-")
            .substringBefore("+")
        return cleaned.split(".")
            .mapNotNull { part -> part.takeWhile { it.isDigit() }.toIntOrNull() }
    }

    private fun getTodayString(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    }
}
