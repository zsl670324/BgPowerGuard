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

    fun checkUpdate(callback: (ReleaseInfo?, String?) -> Unit) {
        executor.execute {
            try {
                val conn = URL(API).openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.setRequestProperty("User-Agent", "BgPowerGuard/${BuildConfig.VERSION_NAME}")
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                val code = conn.responseCode
                if (code != 200) {
                    callback(null, "GitHub 返回 HTTP $code")
                    return@execute
                }
                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val json = JSONObject(text)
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
                callback(null, "检查更新失败：${t.message}")
            }
        }
    }

    /** 下载 APK 并调起系统安装器；进度 0..100，-1 表示未知 */
    fun downloadAndInstall(
        ctx: Context,
        info: ReleaseInfo,
        onProgress: (Int, String) -> Unit
    ) {
        executor.execute {
            var file: File? = null
            try {
                onProgress(0, "正在连接…")
                val conn = URL(info.apkUrl).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "BgPowerGuard/${BuildConfig.VERSION_NAME}")
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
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
                file = outFile
                onProgress(100, "下载完成，正在调起安装…")
                val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            } catch (t: Throwable) {
                onProgress(-1, "下载/安装失败：${t.message}")
            }
        }
    }
}
