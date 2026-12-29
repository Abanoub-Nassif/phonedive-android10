package app.phonedive

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** What the newest release of his own repo offers. */
data class UpdateInfo(val version: String, val sizeBytes: Long, val apkUrl: String)

/**
 * Finds and fetches updates from the user's own repository.
 * Nothing about the user or the phone is sent. A downloaded file is offered only after its
 * signing certificate matches the one every build of this app is signed with.
 */
object Updates {
    const val OWNER = "Abanoub-Nassif"
    const val REPO = "phonedive"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    const val APK_URL = "https://github.com/$OWNER/$REPO/releases/latest/download/PhoneDive.apk"
    const val CHECK_EVERY_MS = 12 * 60 * 60_000L

    /** The release certificate. A file signed by anyone else is never offered for install. */
    const val CERT_SHA256 = "ce02004b8b5d46581aaa80535c54d612eb0cc058a321c255c8890e55cb2b74f4"

    /** The newest release, or null without an answer. */
    suspend fun latest(): UpdateInfo? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").build()
            Http.auth.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val json = JSONObject(res.body?.string().orEmpty())
                val version = json.optString("tag_name").removePrefix("v").trim()
                if (version.isEmpty()) return@runCatching null
                var url = ""
                var size = 0L
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk", true)) {
                            url = a.optString("browser_download_url")
                            size = a.optLong("size")
                            break
                        }
                    }
                }
                UpdateInfo(version, size, url.ifBlank { APK_URL })
            }
        }.getOrNull()
    }

    fun isNewer(latest: String?, current: String): Boolean {
        val a = latest?.split('.')?.map { it.toIntOrNull() ?: return false } ?: return false
        val b = current.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }

    /** Where a downloaded build for this version lives. */
    fun file(context: Context, version: String): File =
        File(File(context.filesDir, "updates").apply { mkdirs() }, "phonedive-$version.apk")

    /** Downloads the APK, reporting 0..100. Returns the file only when it is whole. */
    suspend fun download(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File? =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = file(context, info.version)
                val part = File(target.parentFile, target.name + ".part")
                val req = Request.Builder().url(info.apkUrl).build()
                Http.cloud.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@runCatching null
                    val body = res.body ?: return@runCatching null
                    val total = if (body.contentLength() > 0) body.contentLength() else info.sizeBytes
                    var done = 0L
                    var lastPct = -1
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val pct = ((done * 100) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                                }
                            }
                        }
                    }
                    if (total > 0 && done < total) return@runCatching null
                }
                if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                onProgress(100)
                target
            }.getOrNull()
        }

    /** True only when the file is a PhoneDive APK signed with the release certificate. */
    fun signatureOk(context: Context, apk: File): Boolean = runCatching {
        if (!apk.exists() || apk.length() == 0L) return false
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            ?: return false
        if (info.packageName != context.packageName) return false
        val signers = info.signingInfo?.apkContentsSigners ?: return false
        signers.any { sha256(it.toByteArray()) == CERT_SHA256 }
    }.getOrDefault(false)

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
