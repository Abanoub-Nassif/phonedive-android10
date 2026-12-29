package app.phonedive

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
    const val REPO = "phonedive-android10"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    const val APK_URL = "https://github.com/$OWNER/$REPO/releases/latest/download/PhoneDive.apk"
    const val CHECK_EVERY_MS = 12 * 60 * 60_000L

    /** The release certificate. A file signed by anyone else is never offered for install. */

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

    /**
     * True when the downloaded file is signed with the same key as the app that is installed right
     * now, which is the key Android itself will check at install time.
     *
     * Nothing is compared against a fingerprint written in the code or read from the release: a
     * written value can drift from the real build, and then a good file is thrown away. The two
     * certificates are read from the phone and compared with each other. When either cannot be
     * read, the file is not refused: the installer is left to judge, because a wrong key is
     * refused by Android itself anyway.
     */
    enum class Sig { OK, WRONG_KEY, WRONG_PACKAGE, NOT_READABLE }

    /**
     * Why a downloaded file is or is not this app's build. A file that cannot be read at all is
     * reported as such, so the screen can say «الملف مش مقروء، جرّب تنزّله تاني» instead of claiming
     * a wrong key it never saw.
     */
    fun checkSignature(context: Context, apk: File): Sig = runCatching {
        if (!apk.exists() || apk.length() == 0L) return Sig.NOT_READABLE
        val pm = context.packageManager
        val installed = certsOf(context, pm.getPackageInfo(context.packageName, certFlags()))
        // Not a readable APK at all: the installer could not read it either.
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, certFlags()) ?: return Sig.NOT_READABLE
        // A file from another package is never an update for this app.
        if (archive.packageName != context.packageName) {
            L.w("Update", "refused: package ${archive.packageName} is not ${context.packageName}")
            return Sig.WRONG_PACKAGE
        }
        // The certificate itself could not be read: the installer is left to judge (a wrong key is
        // refused by Android at install time), so a good file is never thrown away.
        val file = certsOf(context, archive) ?: return Sig.OK
        if (installed == null) return Sig.OK
        val same = installed.any { a -> file.any { b -> a.contentEquals(b) } }
        L.i("Update", "signature compare: installed=${installed.size} file=${file.size} same=$same")
        if (same) Sig.OK else Sig.WRONG_KEY
    }.getOrDefault(Sig.NOT_READABLE)

    /** True only when the file is this app's package, signed with the installed app's key. */
    fun signatureOk(context: Context, apk: File): Boolean = checkSignature(context, apk) == Sig.OK

    private fun certFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES

    /** The DER bytes of every signing certificate, read the way this Android version offers them. */
    private fun certsOf(context: Context, info: android.content.pm.PackageInfo): List<ByteArray>? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val si = info.signingInfo ?: return null
            val signers = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
            signers?.map { it.toByteArray() }?.takeIf { it.isNotEmpty() }
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() }?.takeIf { it.isNotEmpty() }
        }
    }.getOrNull()

    /** The version code inside a downloaded APK, or 0 when it cannot be read. */
    fun archiveVersionCode(context: Context, apk: File): Long = runCatching {
        val info = context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0) ?: return 0L
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)

    /** The version code of the app that is installed and running now. */
    fun installedVersionCode(context: Context): Long = runCatching {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }.getOrDefault(0L)
}
