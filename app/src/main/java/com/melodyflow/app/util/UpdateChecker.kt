package com.melodyflow.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.melodyflow.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val hasUpdate: Boolean,
    val latestVersion: String,
    val changelog: String,
    val downloadUrl: String,
    val apkSize: Long = 0
)

/** A preset download line (mirror/proxy) for accessing GitHub from China */
data class ProxyLine(
    val id: String,           // stable key for prefs
    val label: String,        // display name
    val apiUrl: String,       // mirror URL for GitHub API
    val downloadPrefix: String, // prefix for APK download URLs; empty = direct
    val description: String = ""
)

/**
 * Checks for app updates from the GitHub Releases API.
 * Supports user-configured HTTP proxy for China network.
 * Downloads APK with progress callback, then triggers install.
 */
class UpdateChecker(private val context: Context) {

    private val prefs by lazy { context.getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE) }

    private data class GitHubAsset(
        @SerializedName("name") val name: String,
        @SerializedName("size") val size: Long = 0,
        @SerializedName("browser_download_url") val browserDownloadUrl: String
    )

    private data class GitHubRelease(
        @SerializedName("tag_name") val tagName: String,
        @SerializedName("body") val body: String?,
        @SerializedName("html_url") val htmlUrl: String,
        @SerializedName("prerelease") val prerelease: Boolean = false,
        @SerializedName("assets") val assets: List<GitHubAsset> = emptyList()
    )

    companion object {
        private const val TAG = "UpdateChecker"
        private const val GITHUB_API = "https://api.github.com/repos/1-20182/melodyflow-android/releases/latest"
        private const val PREF_PROXY_HOST = "proxy_host"
        private const val PREF_PROXY_PORT = "proxy_port"
        private const val PREF_SELECTED_LINE = "selected_proxy_line"

        /** Preset download lines for accessing GitHub from China */
        val PROXY_LINES = listOf(
            ProxyLine(
                id = "direct",
                label = "直连 GitHub",
                apiUrl = GITHUB_API,
                downloadPrefix = "",
                description = "无需代理，直接访问"
            ),
            ProxyLine(
                id = "ghproxy_net",
                label = "GHProxy 镜像",
                apiUrl = "https://ghproxy.net/https://api.github.com/repos/1-20182/melodyflow-android/releases/latest",
                downloadPrefix = "https://ghproxy.net/",
                description = "ghproxy.net 加速"
            ),
            ProxyLine(
                id = "ghproxy_cc",
                label = "GitHubProxy 镜像",
                apiUrl = "https://githubproxy.cc/https://api.github.com/repos/1-20182/melodyflow-android/releases/latest",
                downloadPrefix = "https://githubproxy.cc/",
                description = "githubproxy.cc 加速"
            ),
            ProxyLine(
                id = "gh_llkk",
                label = "LLKK 镜像",
                apiUrl = "https://gh.llkk.cc/https://api.github.com/repos/1-20182/melodyflow-android/releases/latest",
                downloadPrefix = "https://gh.llkk.cc/",
                description = "gh.llkk.cc 加速"
            ),
            ProxyLine(
                id = "ghp_ci",
                label = "GHP CI 镜像",
                apiUrl = "https://ghp.ci/https://api.github.com/repos/1-20182/melodyflow-android/releases/latest",
                downloadPrefix = "https://ghp.ci/",
                description = "ghp.ci 加速"
            )
        )
    }

    /** Build OkHttp client with optional user-configured proxy */
    private fun buildClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)

        val host = prefs.getString(PREF_PROXY_HOST, null)
        val port = prefs.getInt(PREF_PROXY_PORT, 0)
        if (!host.isNullOrBlank() && port > 0) {
            builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
            Log.d(TAG, "Using proxy: $host:$port")
        }

        return builder.build()
    }

    /**
     * Check for the latest release from GitHub.
     * Uses selected proxy line; falls back to trying all lines.
     */
    suspend fun checkForUpdate(): UpdateInfo = withContext(Dispatchers.IO) {
        val selectedLine = getSelectedLine()

        // Try selected line first, then fall back to all lines
        val linesToTry = mutableListOf(selectedLine)
        for (line in PROXY_LINES) {
            if (line.id != selectedLine.id) linesToTry.add(line)
        }

        for (line in linesToTry) {
            val result = tryFetchRelease(line.apiUrl)
            if (result != null) {
                val latestTag = result.tagName.removePrefix("v")
                val currentVersion = BuildConfig.VERSION_NAME
                val hasUpdate = compareVersions(latestTag, currentVersion) > 0

                val apkAsset = result.assets.find {
                    it.name.endsWith(".apk", ignoreCase = true)
                }

                // Apply mirror prefix for download URL if line has one
                val originalUrl = apkAsset?.browserDownloadUrl ?: result.htmlUrl
                val downloadUrl = if (line.downloadPrefix.isNotEmpty() && originalUrl.startsWith("https://github.com")) {
                    line.downloadPrefix + originalUrl
                } else {
                    originalUrl
                }
                val apkSize = apkAsset?.size ?: 0L

                Log.i(TAG, "Fetched release from: ${line.label}, hasUpdate=$hasUpdate, apkUrl=$downloadUrl")
                return@withContext UpdateInfo(
                    hasUpdate = hasUpdate,
                    latestVersion = result.tagName,
                    changelog = result.body ?: "",
                    downloadUrl = downloadUrl,
                    apkSize = apkSize
                )
            }
            Log.w(TAG, "Failed to fetch from: ${line.label}, trying next...")
        }

        Log.e(TAG, "All sources failed, no update info available")
        UpdateInfo(false, "", "", "")
    }

    private fun tryFetchRelease(url: String): GitHubRelease? {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github.v3+json")
                .build()

            val response = buildClient().newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "URL $url returned ${response.code}")
                return null
            }

            val body = response.body?.string() ?: return null
            Gson().fromJson(body, GitHubRelease::class.java)
        } catch (e: Exception) {
            Log.w(TAG, "URL $url error: ${e.message}")
            null
        }
    }

    /**
     * Download APK with progress callback.
     * [onProgress] receives (bytesRead, totalBytes).
     * Returns the downloaded File, or null on failure.
     */
    suspend fun downloadApk(
        downloadUrl: String,
        onProgress: ((Long, Long) -> Unit)? = null
    ): File? = withContext(Dispatchers.IO) {
        try {
            // ponytail: APK 下载也走代理（如果配置了的话）
            val client = OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .also { builder ->
                    val host = prefs.getString(PREF_PROXY_HOST, null)
                    val port = prefs.getInt(PREF_PROXY_PORT, 0)
                    if (!host.isNullOrBlank() && port > 0) {
                        builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port)))
                    }
                }
                .build()

            val request = Request.Builder().url(downloadUrl).build()
            val response = client.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.e(TAG, "Download failed: ${response.code}")
                return@withContext null
            }

            val body = response.body ?: return@withContext null
            val totalBytes = body.contentLength()
            val file = File(context.cacheDir, "melodyflow_update.apk")

            // Clean previous download
            if (file.exists()) file.delete()

            body.byteStream().use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var bytesRead = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        bytesRead += read
                        onProgress?.invoke(bytesRead, if (totalBytes > 0) totalBytes else bytesRead)
                    }
                }
            }

            Log.i(TAG, "APK downloaded: ${file.absolutePath}, size=${file.length()}")
            file
        } catch (e: Exception) {
            Log.e(TAG, "Download error: ${e.message}")
            null
        }
    }

    /**
     * Install the downloaded APK via FileProvider + ACTION_VIEW intent.
     * Returns true if install intent was started, false if permission denied.
     */
    fun installApk(apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Install error: ${e.message}")
            false
        }
    }

    /** Save proxy config to SharedPreferences */
    fun saveProxy(host: String?, port: Int) {
        prefs.edit()
            .putString(PREF_PROXY_HOST, host?.trim()?.takeIf { it.isNotBlank() })
            .putInt(PREF_PROXY_PORT, port)
            .apply()
    }

    /** Get current proxy config */
    fun getProxyConfig(): Pair<String?, Int> {
        val host = prefs.getString(PREF_PROXY_HOST, null)
        val port = prefs.getInt(PREF_PROXY_PORT, 0)
        return Pair(host, port)
    }

    /** Save selected proxy line ID */
    fun saveSelectedLine(lineId: String) {
        prefs.edit().putString(PREF_SELECTED_LINE, lineId).apply()
    }

    /** Get selected proxy line, defaults to "direct" */
    fun getSelectedLine(): ProxyLine {
        val id = prefs.getString(PREF_SELECTED_LINE, "direct") ?: "direct"
        return PROXY_LINES.find { it.id == id } ?: PROXY_LINES[0]
    }

    /**
     * Test latency to a proxy line by HEAD-requesting its API URL.
     * Returns latency in ms, or -1 on failure.
     */
    suspend fun testLatency(line: ProxyLine): Long = withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()

            val request = Request.Builder()
                .url(line.apiUrl)
                .head()
                .build()

            val start = System.currentTimeMillis()
            val response = client.newCall(request).execute()
            val elapsed = System.currentTimeMillis() - start

            if (response.isSuccessful || response.code == 302 || response.code == 301) {
                Log.d(TAG, "Latency to ${line.label}: ${elapsed}ms (code=${response.code})")
                elapsed
            } else {
                Log.w(TAG, "Latency test for ${line.label}: HTTP ${response.code}")
                -1L
            }
        } catch (e: Exception) {
            Log.w(TAG, "Latency test for ${line.label} failed: ${e.message}")
            -1L
        }
    }

    /**
     * Compare two semantic version strings.
     * Returns positive if v1 > v2, negative if v1 < v2, 0 if equal.
     */
    private fun compareVersions(v1: String, v2: String): Int {
        val parts1 = v1.split(".").map { it.toIntOrNull() ?: 0 }
        val parts2 = v2.split(".").map { it.toIntOrNull() ?: 0 }

        val maxLength = maxOf(parts1.size, parts2.size)
        for (i in 0 until maxLength) {
            val p1 = parts1.getOrElse(i) { 0 }
            val p2 = parts2.getOrElse(i) { 0 }
            if (p1 != p2) return p1 - p2
        }
        return 0
    }
}
