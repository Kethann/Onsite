package com.onsite.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.google.firebase.firestore.Source
import com.onsite.app.BuildConfig
import com.onsite.app.core.L
import com.onsite.app.data.remote.FirebaseProvider
import com.onsite.app.data.remote.Paths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks `appConfig/latest` { versionCode, apkUrl, notes } in Firestore. If
 * newer than this build, downloads the APK (GitHub Releases) and installs it:
 * silently on Android 12+ once "install unknown apps" is allowed (see SilentInstaller),
 * otherwise through the system confirm screen. Phones with a 64-bit CPU download the
 * smaller per-CPU APK (`apkUrlArm64`) instead of the all-in-one one.
 */
object UpdateChecker {

    data class UpdateInfo(val versionCode: Int, val versionName: String, val apkUrl: String, val notes: String)

    suspend fun check(): UpdateInfo? {
        val fs = FirebaseProvider.db() ?: return null
        return runCatching {
            val d = Paths.appConfig(fs).get(Source.SERVER).await()
            val code = d.getLong("versionCode")?.toInt() ?: return null
            val is64 = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"
            val url = (if (is64) d.getString("apkUrlArm64") else null) ?: d.getString("apkUrl") ?: return null
            if (code <= BuildConfig.VERSION_CODE || !url.startsWith("https://")) return null
            UpdateInfo(code, d.getString("versionName") ?: "v$code", url, d.getString("notes").orEmpty())
        }.onFailure { L.w("update check failed", it) }.getOrNull()
    }

    /** The newest published versionCode (whatever this build is), or null if it can't be read. */
    suspend fun latestVersionCode(): Int? {
        val fs = FirebaseProvider.db() ?: return null
        return runCatching { Paths.appConfig(fs).get(Source.SERVER).await().getLong("versionCode")?.toInt() }.getOrNull()
    }

    /** Downloads into cache/updates/ (exposed via FileProvider). Reports 0..1 progress. */
    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Float) -> Unit): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "onsite-${info.versionCode}.apk")
            var url = URL(info.apkUrl)
            var conn: HttpURLConnection
            var redirects = 0
            while (true) { // follow redirects (GitHub release assets redirect to a CDN)
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects++ < 5) {
                    url = URL(url, conn.getHeaderField("Location"))
                    conn.disconnect()
                    continue
                }
                if (code != 200) error("Download failed: HTTP $code")
                break
            }
            val total = conn.contentLength.toLong() // (getContentLengthLong needs Android 7)
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) onProgress(read.toFloat() / total)
                    }
                }
            }
            conn.disconnect()
            out
        }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    /** Launches the standard "Do you want to install this update?" system dialog. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
