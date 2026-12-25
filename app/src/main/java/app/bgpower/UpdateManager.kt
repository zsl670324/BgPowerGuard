package app.bgpower

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class ReleaseInfo(
    val versionName: String,
    val apkUrl: String,
    val notes: String,
    val htmlUrl: String,
    val apkName: String
) {
    val newer: Boolean get() = UpdateManager.compareVersion(versionName, BuildConfig.VERSION_NAME) > 0
}

object UpdateManager {
    private const val OWNER = "zsl670324"
    private const val REPO = "BgPowerGuard"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"

    // 国内镜像（2026-12-25 实测）：gh-proxy.com / gh-proxy.org 可代理 api.github.com，
    // ghproxy.net 只代理 github.com 下载（releases/archive/raw），不代理 API。
    private val API_ENDPOINTS = listOf(
        API,
        "https://gh-proxy.com/$API",
        "https://gh-proxy.org/$API"
    )

    // releases.atom 是普通网页端点，不走 api.github.com 的未认证限流
    // （60 次/小时/IP，代理/镜像共享出口极易撞 403，2026-12-25 实测）。
    // 2026-12-25 实测直连与 gh-proxy.com/.org 镜像均可返回 atom；
    // ghproxy.net 不支持 atom，只留作下载镜像。
    private const val ATOM = "https://github.com/$OWNER/$REPO/releases.atom"
    private val ATOM_ENDPOINTS = listOf(
        ATOM,
        "https://gh-proxy.com/$ATOM",
        "https://gh-proxy.org/$ATOM"
    )
    // Release 附件名约定固定为 app-release.apk（v2.2 起），atom 里没有附件信息，
    // 按 tag 拼下载地址；若以后改附件名，需同步改这里或回退 API 解析。
    private const val APK_ASSET_NAME = "app-release.apk"
    private val DOWNLOAD_MIRRORS = listOf(
        "https://gh-proxy.com/",
        "https://gh-proxy.org/",
        "https://ghproxy.net/"
    )

    private const val TIMEOUT_MS = 30_000

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "bgpower-update").apply { isDaemon = true }
    }

    /** 比较点分版本号，如 1.10 > 1.9 */
    fun compareVersion(a: String, b: String): Int {
        val pa = a.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x - y
        }
        return 0
    }

    private fun openGet(url: String, accept: String? = null): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "BgPowerGuard/${BuildConfig.VERSION_NAME}")
        if (accept != null) conn.setRequestProperty("Accept", accept)
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        return conn
    }

    /** 依次尝试直连与镜像，全部失败后整体重试一次；返回响应文本 */
    private fun fetchLatestReleaseJson(): String {
        var lastError: Throwable? = null
        repeat(2) {
            for (endpoint in API_ENDPOINTS) {
                try {
                    val conn = openGet(endpoint, "application/vnd.github+json")
                    val code = conn.responseCode
                    if (code != 200) throw IllegalStateException("HTTP $code")
                    return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } catch (t: Throwable) {
                    lastError = t
                }
            }
        }
        throw lastError ?: IllegalStateException("网络不可用")
    }

    /** 从 releases.atom 解析最新 Release；失败抛异常，由调用方回退 API */
    private fun fetchLatestFromAtom(): ReleaseInfo {
        var lastError: Throwable? = null
        for (endpoint in ATOM_ENDPOINTS) {
            try {
                val conn = openGet(endpoint, "application/atom+xml")
                val code = conn.responseCode
                if (code != 200) throw IllegalStateException("HTTP $code")
                val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val entry = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
                    .find(xml)?.groupValues?.get(1)
                    ?: throw IllegalStateException("atom 无条目")
                val tag = Regex("""/releases/tag/(v?[\d.]+)""").find(entry)?.groupValues?.get(1)
                    ?: Regex("""Repository/\d+/(v?[\d.]+)</id>""").find(entry)?.groupValues?.get(1)
                    ?: throw IllegalStateException("atom 无版本号")
                val version = tag.removePrefix("v")
                val rawNotes = Regex("""<content[^>]*>(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
                    .find(entry)?.groupValues?.get(1) ?: ""
                val notes = rawNotes
                    .replace(Regex("""&lt;[^&]*?&gt;"""), " ")
                    .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                    .replace(Regex("""\s+"""), " ").trim().take(600)
                return ReleaseInfo(
                    versionName = version,
                    apkUrl = "https://github.com/$OWNER/$REPO/releases/download/v$version/$APK_ASSET_NAME",
                    notes = notes,
                    htmlUrl = "https://github.com/$OWNER/$REPO/releases/tag/v$version",
                    apkName = APK_ASSET_NAME
                )
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("atom 不可用")
    }

    fun checkUpdate(callback: (ReleaseInfo?, String?) -> Unit) {
        executor.execute {
            // 先走 atom（不限流），失败再回退 api.github.com
            try {
                callback(fetchLatestFromAtom(), null)
                return@execute
            } catch (_: Throwable) {
                // 继续走下面的 API 路径
            }
            try {
                val json = JSONObject(fetchLatestReleaseJson())
                val tag = json.optString("tag_name", "")
                val version = Regex("""(\d+(\.\d+)+)""").find(tag)?.groupValues?.get(1)
                    ?: json.optString("name").let { Regex("""(\d+(\.\d+)+)""").find(it)?.groupValues?.get(1) }
                    ?: ""
                if (version.isBlank()) {
                    callback(null, "无法解析版本号：$tag")
                    return@execute
                }
                val assets = json.optJSONArray("assets")
                var apkUrl = ""
                var apkName = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        val n = a.optString("name", "")
                        if (n.endsWith(".apk", true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            apkName = n
                            break
                        }
                    }
                }
                if (apkUrl.isBlank()) {
                    callback(null, "最新 Release 中没有 APK 附件")
                    return@execute
                }
                callback(
                    ReleaseInfo(
                        versionName = version,
                        apkUrl = apkUrl,
                        notes = json.optString("body", "").take(600),
                        htmlUrl = json.optString("html_url", "https://github.com/$OWNER/$REPO/releases"),
                        apkName = apkName
                    ),
                    null
                )
            } catch (t: Throwable) {
                callback(null, "检查更新失败：${t.message}（直连与镜像均不可用）")
            }
        }
    }

    /** 下载 APK 并调起系统安装器；进度 0..100，-1 表示未知。直连失败自动切镜像 */
    fun downloadAndInstall(
        ctx: Context,
        info: ReleaseInfo,
        onProgress: (Int, String) -> Unit
    ) {
        executor.execute {
            val candidates = listOf(info.apkUrl) + DOWNLOAD_MIRRORS.map { it + info.apkUrl }
            var lastError: Throwable? = null
            for ((index, url) in candidates.withIndex()) {
                try {
                    onProgress(0, if (index == 0) "正在连接…" else "直连失败，切换镜像 $index…")
                    val conn = openGet(url)
                    val code = conn.responseCode
                    if (code != 200) throw IllegalStateException("HTTP $code")
                    val total = conn.contentLengthLong
                    val outFile = File(ctx.cacheDir, "update-${info.versionName}.apk")
                    if (outFile.exists()) outFile.delete()
                    FileOutputStream(outFile).use { out ->
                        conn.inputStream.use { input ->
                            val buf = ByteArray(16 * 1024)
                            var read: Int
                            var done = 0L
                            while (input.read(buf).also { read = it } > 0) {
                                out.write(buf, 0, read)
                                done += read
                                val pct = if (total > 0) (done * 100 / total).toInt() else -1
                                onProgress(pct, "已下载 ${done / 1024} KB" + if (total > 0) " / ${total / 1024} KB" else "")
                            }
                        }
                    }
                    if (total > 0 && outFile.length() != total) {
                        throw IllegalStateException("下载不完整 ${outFile.length()}/$total")
                    }
                    onProgress(100, "下载完成，正在调起安装…")
                    val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
                    val intent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    ctx.startActivity(intent)
                    return@execute
                } catch (t: Throwable) {
                    lastError = t
                }
            }
            onProgress(-1, "下载/安装失败：${lastError?.message}（直连与镜像均不可用）")
        }
    }
}
