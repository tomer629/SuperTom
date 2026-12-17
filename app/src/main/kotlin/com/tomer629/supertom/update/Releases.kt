package com.tomer629.supertom.update

import android.app.*
import android.content.*
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tomer629.supertom.*
import com.tomer629.supertom.data.repository.Archive
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.*

private const val REPO = "tomer629/SuperTom"
private const val APK_NAME = "SuperTom-release.apk"
private const val MAX_BYTES = 300_000_000L
data class Release(val tag: String, val notes: String, val asset: String?, val size: Long, val sha256: String?)

internal fun parseRelease(data: JsonObject, installed: String): Release? {
    val tag = data["tag_name"]?.asString ?: throw UpdateError("Missing version tag")
    if (data["draft"]?.asBoolean == true || data["prerelease"]?.asBoolean == true ||
        !newer(tag, installed)) return null
    val notes = data["body"]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    val files = data.getAsJsonArray("assets").map { it.asJsonObject }
        .filter { it["name"]?.asString == APK_NAME }
    if (files.isEmpty()) return Release(tag, notes, null, 0, null)
    val asset = files.singleOrNull() ?: throw UpdateError("Ambiguous release assets")
    val url = "https://github.com/$REPO/releases/download/$tag/$APK_NAME"
    if (asset["browser_download_url"]?.asString != url || asset["state"]?.asString != "uploaded")
        throw UpdateError("Unexpected release source or incomplete upload")
    val size = asset["size"]?.asLong ?: 0L
    if (size !in 1..MAX_BYTES) throw UpdateError("Unexpected APK size")
    val digest = asset["digest"]?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
    if (!digest.matches(Regex("sha256:[a-fA-F0-9]{64}")))
        throw UpdateError("Missing release checksum. Update stopped.")
    return Release(tag, notes, url, size, digest.substringAfter(':').lowercase())
}

internal suspend fun verifiedCopy(release: Release, input: InputStream, out: OutputStream, progress: (Float) -> Unit) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > release.size) throw UpdateError("APK exceeds the published size")
        digest.update(buffer, 0, n)
        out.write(buffer, 0, n)
        progress(total.toFloat() / release.size)
    }
    if (total != release.size || digest.digest().toHexString() != release.sha256)
        throw UpdateError("The download does not match the published APK. Update stopped.")
}

fun newer(tag: String, installed: String): Boolean {
    fun parts(version: String): List<Int>? {
        val raw = version.removePrefix("v")
        if (!Regex("[0-9]+\\.[0-9]+\\.[0-9]+").matches(raw)) return null
        return raw.split('.').map { it.toIntOrNull() ?: return null }
    }
    val a = parts(tag) ?: return false
    val b = parts(installed) ?: return false
    for (i in a.indices) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

private fun connect(url: URL) = (url.openConnection() as HttpURLConnection).apply {
    instanceFollowRedirects = false
    connectTimeout = 10000
    readTimeout = 30000
    setRequestProperty("User-Agent", "SuperTom/${BuildConfig.VERSION_NAME}")
}

class UpdateError(val reason: String) : Exception(reason)

suspend fun latest(): Release? = withContext(Dispatchers.IO) {
    val conn = connect(URL("https://api.github.com/repos/$REPO/releases/latest"))
    try {
        if (conn.responseCode != 200) throw UpdateError("No public release available (HTTP ${conn.responseCode})")
        val data = conn.inputStream.bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        parseRelease(data, BuildConfig.VERSION_NAME)
    } finally { conn.disconnect() }
}

private suspend fun download(release: Release, file: File, progress: (Float) -> Unit) {
    var url = URL(requireNotNull(release.asset))
    if (release.size !in 1..MAX_BYTES || release.sha256 == null) throw UpdateError("Unverified release")
    repeat(5) {
        require(url.protocol == "https" && url.userInfo == null && url.port in setOf(-1, 443) &&
            url.host in setOf("github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com", "github-releases.githubusercontent.com"))
        val conn = connect(url)
        try {
            if (conn.responseCode in 300..399) {
                url = URL(url, conn.getHeaderField("Location"))
                return@repeat
            }
            if (conn.responseCode != 200) throw UpdateError("APK download failed")
            conn.inputStream.use { input ->
                file.outputStream().use { out -> verifiedCopy(release, input, out, progress) }
            }
            return
        } finally { conn.disconnect() }
    }
    throw UpdateError("Too many download redirects")
}

@Suppress("DEPRECATION")
suspend fun install(app: SuperApp, release: Release, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
    val file = File.createTempFile("upgrade", ".apk", app.cacheDir)
    try {
        download(release, file, progress)
        val manager = app.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val current = manager.getPackageInfo(app.packageName, flags)
        val update = manager.getPackageArchiveInfo(file.path, flags)
        val expected = current.signingInfo?.apkContentsSigners?.toSet()
        if (update == null || update.packageName != app.packageName || expected.isNullOrEmpty() ||
            update.signingInfo?.apkContentsSigners?.toSet() != expected ||
            update.longVersionCode <= current.longVersionCode || update.versionName != release.tag.removePrefix("v"))
            throw UpdateError("Incompatible APK. Check the signing key, package and version.")
        val dir = app.getExternalFilesDir("backups") ?: throw UpdateError("Backup storage unavailable")
        saveUpdateBackup(dir) { Archive(app.home.db).export(it) }
        currentCoroutineContext().ensureActive()
        val installer = manager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                val callback = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable)
                session.commit(callback.intentSender)
            }
        } catch (e: Exception) {
            installer.abandonSession(id)
            throw e
        }
    } finally { file.delete() }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val prompt = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                Toast.makeText(context, "Android blocked the update. Keep Play Protect enabled.", Toast.LENGTH_LONG).show()
            else -> Toast.makeText(context, "Update canceled or failed", Toast.LENGTH_LONG).show()
        }
    }
}
