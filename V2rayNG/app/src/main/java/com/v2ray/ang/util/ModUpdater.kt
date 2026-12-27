package com.v2ray.ang.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import com.v2ray.ang.AppConfig
import androidx.core.content.FileProvider
import com.v2ray.ang.BuildConfig
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * In-app updater for the Mod builds. Checks ONLY SomeBytee/v2rayNG GitHub
 * Releases for tags of the form 1.9.39-modN and downloads the matching APK.
 * Never points at upstream 2dust releases.
 */
object ModUpdater {

    private const val RELEASES_API =
        "https://api.github.com/repos/SomeBytee/v2rayNG/releases?per_page=20"

    /**
     * Latest Mod release page (Mod10). GitHub resolves /releases/latest
     * to the newest non-draft, non-prerelease release; every ModN
     * release is published that way, so this always lands on the
     * newest Mod build. Manual fallback if the in-app updater fails.
     */
    const val LATEST_RELEASE_URL =
        "https://github.com/SomeBytee/v2rayNG/releases/latest"

    /** Open the latest release page in the browser. Never throws. */
    fun openLatestRelease(context: Context): Boolean {
        return try {
            Log.i(AppConfig.ANG_PACKAGE, "mod10: updater open-latest-release")
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(LATEST_RELEASE_URL))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
            )
            true
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater open-latest failed: $e")
            false
        }
    }

    /** SHA-256 hex of a file, or null. Blocking; call off-main. */
    fun sha256Of(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Throwable) {
            null
        }
    }

    private val TAG_REGEX = Regex("""^1\.9\.39-mod(\d+)$""")
    private val VERSION_REGEX = Regex("""mod(\d+)""", RegexOption.IGNORE_CASE)

    data class Asset(
        val name: String,
        val url: String,
        val size: Long,
        val sha256: String? // hex, from API digest "sha256:<hex>"
    )

    data class Release(
        val mod: Int,
        val tag: String,
        val title: String,
        val notes: String,
        val assets: List<Asset>
    )

    enum class CertResult { MATCH, MISMATCH, UNKNOWN }

    class UpdateException(message: String) : Exception(message)

    /** Mod number of the running build, e.g. "1.9.39-mod3" -> 3. -1 if unknown. */
    fun currentMod(): Int =
        VERSION_REGEX.find(BuildConfig.VERSION_NAME)?.groupValues?.get(1)?.toIntOrNull() ?: -1

    fun modFromTag(tag: String): Int? =
        TAG_REGEX.matchEntire(tag.trim())?.groupValues?.get(1)?.toIntOrNull()

    /** Pick the APK asset for this device: ABI match first, universal fallback. */
    fun pickAsset(release: Release, abis: List<String>, fdroidBuild: Boolean): Asset? {
        val apks = release.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val flavor = apks.filter { it.name.contains("-fdroid") == fdroidBuild }
        val pool = if (flavor.isNotEmpty()) flavor else apks
        for (abi in abis) {
            pool.firstOrNull { it.name.endsWith("_$abi.apk", ignoreCase = true) }
                ?.let { return it }
        }
        return pool.firstOrNull { it.name.endsWith("_universal.apk", ignoreCase = true) }
            ?: pool.firstOrNull()
    }

    fun isFdroidBuild(): Boolean = BuildConfig.APPLICATION_ID.endsWith(".fdroid")

    /** Latest Mod release from GitHub, or null if none published. Blocking; call off-main. */
    fun fetchLatestRelease(): Release? {
        val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 15000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "v2rayNG-Mod/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code == 403 || code == 429) {
                throw UpdateException(
                    "GitHub rate limit hit (HTTP $code). Wait a few minutes and try again."
                )
            }
            if (code != 200) throw UpdateException("GitHub returned HTTP $code.")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return parseReleases(body)
        } finally {
            conn.disconnect()
        }
    }

    /** Parse the releases JSON array; highest ModN wins, drafts/prereleases skipped. */
    fun parseReleases(json: String): Release? {
        val arr = JSONArray(json)
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft") || obj.optBoolean("prerelease")) continue
            val tag = obj.optString("tag_name")
            val mod = modFromTag(tag) ?: continue
            val assets = mutableListOf<Asset>()
            val assetArr = obj.optJSONArray("assets")
            if (assetArr != null) {
                for (j in 0 until assetArr.length()) {
                    val a = assetArr.optJSONObject(j) ?: continue
                    val digest = a.optString("digest")
                    assets += Asset(
                        name = a.optString("name"),
                        url = a.optString("browser_download_url"),
                        size = a.optLong("size"),
                        sha256 = digest.removePrefix("sha256:")
                            .takeIf { digest.startsWith("sha256:") && it.length == 64 }
                    )
                }
            }
            val release = Release(
                mod = mod,
                tag = tag,
                title = obj.optString("name").ifBlank { "v2rayNG 1.9.39 Mod$mod" },
                notes = obj.optString("body"),
                assets = assets
            )
            if (best == null || mod > best.mod) best = release
        }
        return best
    }

    /**
     * Download [asset] to [dest] with progress (0..100, -1 = unknown size).
     * Verifies byte size and SHA-256 when the API provided them. Blocking.
     */
    fun download(
        asset: Asset,
        dest: File,
        isCancelled: () -> Boolean,
        onProgress: (Int) -> Unit
    ) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        tmp.delete()
        val conn = (URL(asset.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "v2rayNG-Mod/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code != 200) throw UpdateException("Download failed: HTTP $code.")
            val total = if (asset.size > 0) asset.size else conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var lastPct = -1
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isCancelled()) throw UpdateException("Download cancelled.")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                }
            }
            if (asset.size > 0 && done != asset.size) {
                throw UpdateException("Download incomplete: $done of ${asset.size} bytes.")
            }
            if (asset.sha256 != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(asset.sha256, ignoreCase = true)) {
                    throw UpdateException("SHA-256 mismatch — download corrupted, try again.")
                }
            }
            dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            onProgress(100)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Compare the signing certificate of a downloaded APK with the installed app.
     * MATCH = install-over will work. MISMATCH = Android will refuse (fresh debug
     * key per CI build until a stable keystore is configured).
     */
    fun certResult(context: Context, apk: File): CertResult {
        return try {
            val pm = context.packageManager
            val archive = archiveInfo(pm, apk) ?: return CertResult.UNKNOWN
            if (archive.packageName != context.packageName) return CertResult.UNKNOWN
            val installed = installedInfo(pm, context.packageName) ?: return CertResult.UNKNOWN
            val a = certHashes(archive)
            val b = certHashes(installed)
            val result = if (a.isEmpty() || b.isEmpty()) CertResult.UNKNOWN
            else if (a == b) CertResult.MATCH else CertResult.MISMATCH
            Log.i(AppConfig.ANG_PACKAGE, "mod10: updater cert=$result")
            result
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater cert failed: $e")
            CertResult.UNKNOWN
        }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(pm: PackageManager, apk: File): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return pm.getPackageArchiveInfo(apk.absolutePath, flags)
    }

    @Suppress("DEPRECATION")
    private fun installedInfo(pm: PackageManager, pkg: String): PackageInfo? {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        return try {
            pm.getPackageInfo(pkg, flags)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun certHashes(info: PackageInfo): Set<String> {
        val certs: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo ?: return emptySet()
            val signers = if (signing.hasMultipleSigners()) {
                signing.apkContentsSigners
            } else {
                signing.signingCertificateHistory
            }
            signers?.map { it.toByteArray() } ?: emptyList()
        } else {
            info.signatures?.map { it.toByteArray() } ?: emptyList()
        }
        return certs.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    fun canInstallPackages(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun unknownSourcesIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        )

    /** Launch the system installer for an APK inside cacheDir (FileProvider .cache). */
    fun installIntent(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(
            context, BuildConfig.APPLICATION_ID + ".cache", apk
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun uninstallIntent(context: Context): Intent =
        Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))

    data class DetectedBackup(
        val uri: Uri, val name: String, val modifiedMs: Long, val size: Long
    )

    /**
     * Save a file into public Downloads (survives uninstall).
     * Deletes our own previous same-name entry first, returns the
     * ACTUAL display name (MediaProvider may rename on collision).
     */
    fun saveToDownloads(
        context: Context, src: File, displayName: String, mimeType: String
    ): Pair<Uri, String>? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.DISPLAY_NAME}=?",
                    arrayOf(displayName), null
                )?.use { c ->
                    while (c.moveToNext()) {
                        resolver.delete(
                            android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)
                            ), null, null
                        )
                    }
                }
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                } ?: return null
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                val actual = resolver.query(
                    uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null
                )?.use { if (it.moveToFirst()) it.getString(0) else displayName }
                    ?: displayName
                uri to actual
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                )
                dir.mkdirs()
                val dest = File(dir, displayName)
                src.copyTo(dest, overwrite = true)
                Uri.fromFile(dest) to displayName
            }
        } catch (e: Throwable) {
            Log.e(
                AppConfig.ANG_PACKAGE,
                "mod10: updater save-to-downloads failed name=$displayName: $e"
            )
            null
        }
    }

    fun copyToDownloads(context: Context, src: File, displayName: String): String? =
        saveToDownloads(context, src, displayName, "application/octet-stream")?.second

    /**
     * Best-effort auto-detect of a Mod backup in Downloads.
     * NOTE: after uninstall/reinstall on API 33+, scoped storage
     * hides the previous install's non-media Downloads files, so
     * this returns null and the caller falls back to a picker
     * pre-pointed at Downloads. Blocking; call off-main.
     */
    fun findModBackup(context: Context): DetectedBackup? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val proj = arrayOf(
                    MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.DATE_MODIFIED, MediaStore.Downloads.SIZE
                )
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj,
                    "${MediaStore.Downloads.DISPLAY_NAME} LIKE 'v2rayNG-Mod%-backup.zip'",
                    null, "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                )?.use { c ->
                    if (c.moveToFirst()) {
                        return DetectedBackup(
                            android.content.ContentUris.withAppendedId(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)
                            ),
                            c.getString(1), c.getLong(2) * 1000, c.getLong(3)
                        )
                    }
                }
                null
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS
                )
                dir.listFiles()
                    ?.filter { it.name.matches(Regex("""v2rayNG-Mod\d+-backup\.zip""")) }
                    ?.maxByOrNull { it.lastModified() }
                    ?.let { DetectedBackup(Uri.fromFile(it), it.name, it.lastModified(), it.length()) }
            }
        } catch (e: Exception) {
            null
        }
    }
}

