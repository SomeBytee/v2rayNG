package com.v2ray.ang.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.widget.ProgressBar
import com.v2ray.ang.databinding.ActivityAboutBinding
import com.v2ray.ang.util.ModBackup
import com.v2ray.ang.util.ModUpdater
import com.v2ray.ang.util.SpeedtestUtil
import com.v2ray.ang.util.Utils
import com.v2ray.ang.util.ZipUtil
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

class AboutActivity : BaseActivity() {

    private val binding by lazy { ActivityAboutBinding.inflate(layoutInflater) }
    private val extDir by lazy { File(Utils.backupPath(this)) }

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) {
                try {
                    showFileChooser()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            } else {
                toast(R.string.toast_permission_denied)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        title = getString(R.string.title_about)

        binding.tvBackupSummary.text = this.getString(R.string.summary_configuration_backup, extDir)

        binding.tvUpdateSummary.text =
            getString(R.string.summary_check_updates, ModUpdater.currentMod())
        binding.layoutUpdate.setOnClickListener { checkForUpdates() }

        // Mod10: direct link to the latest Mod release page on
        // GitHub, as a manual route beside the in-app updater.
        binding.layoutLatestRelease.setOnClickListener {
            if (!ModUpdater.openLatestRelease(this)) {
                toast(R.string.toast_failure)
            }
        }

        binding.layoutBackup.setOnClickListener {
            val ret = backupConfiguration(extDir.absolutePath)
            if (ret.first) {
                toast(R.string.toast_success)
            } else {
                toast(R.string.toast_failure)
            }
        }

        binding.layoutShare.setOnClickListener {
            val ret = backupConfiguration(cacheDir.absolutePath)
            if (ret.first) {
                startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("application/zip")
                            .setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .putExtra(
                                Intent.EXTRA_STREAM,
                                FileProvider.getUriForFile(
                                    this, BuildConfig.APPLICATION_ID + ".cache", File(ret.second)
                                )
                            ), getString(R.string.title_configuration_share)
                    )
                )
            } else {
                toast(R.string.toast_failure)
            }
        }

        binding.layoutRestore.setOnClickListener { restoreFlow() }

        binding.layoutSoureCcode.setOnClickListener {
            Utils.openUri(this, AppConfig.v2rayNGUrl)
        }

        binding.layoutFeedback.setOnClickListener {
            Utils.openUri(this, AppConfig.v2rayNGIssues)
        }

        binding.layoutOssLicenses.setOnClickListener {
            val webView = android.webkit.WebView(this);
            webView.loadUrl("file:///android_asset/open_source_licenses.html")
            android.app.AlertDialog.Builder(this)
                .setTitle("Open source licenses")
                .setView(webView)
                .setPositiveButton("OK") { dialog, _ -> dialog.dismiss() }
                .show()
        }

        binding.layoutTgChannel.setOnClickListener {
            Utils.openUri(this, AppConfig.TgChannelUrl)
        }

        binding.layoutPrivacyPolicy.setOnClickListener {
            Utils.openUri(this, AppConfig.v2rayNGPrivacyPolicy)
        }

        "v${BuildConfig.VERSION_NAME} (${SpeedtestUtil.getLibVersion()})".also {
            binding.tvVersion.text = it
        }
    }

    fun backupConfiguration(outputZipFilePos: String): Pair<Boolean, String> {
        val backup = ModBackup.createBackup(this, ModUpdater.currentMod())
            ?: return Pair(false, "")
        val dest = File(outputZipFilePos, backup.name)
        return try {
            if (dest.absolutePath != backup.absolutePath) {
                backup.copyTo(dest, overwrite = true)
            }
            Pair(true, dest.absolutePath)
        } catch (e: Exception) {
            Pair(false, "")
        }
    }

    /** Restore: offer a detected Downloads backup first, else a
     *  picker pre-pointed at Downloads. No storage permission. */
    private fun restoreFlow() {
        Thread {
            val found = try {
                ModUpdater.findModBackup(this)
            } catch (e: Throwable) {
                Log.e(AppConfig.ANG_PACKAGE, "mod10: restore detect failed: $e")
                null
            }
            mainHandler.post {
                if (!canShowDialog()) return@post
                if (found != null) {
                    val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                        .format(found.modifiedMs)
                    AlertDialog.Builder(this)
                        .setTitle("Restore backup?")
                        .setMessage(
                            "Found ${found.name} in Downloads ($date).\n\n" +
                                "Restoring replaces your current profiles, " +
                                "subscriptions and settings, then restarts the app."
                        )
                        .setPositiveButton("Restore") { _, _ -> restoreFromUri(found.uri) }
                        .setNeutralButton("Pick another file") { _, _ -> showFileChooser() }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    showFileChooser()
                }
            }
        }.start()
    }

    private fun restoreFromUri(uri: android.net.Uri) {
        Thread {
            val ok = try {
                ModBackup.restoreFromUri(this, uri)
            } catch (e: Throwable) {
                Log.e(AppConfig.ANG_PACKAGE, "mod10: restore failed: $e")
                false
            }
            mainHandler.post {
                if (!ok && canShowDialog()) toast(R.string.toast_failure)
            }
        }.start()
    }

    private fun showFileChooser() {
        val expected = ModBackup.backupFileName(ModUpdater.currentMod())
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/octet-stream")
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(
                    android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    android.provider.DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Download/$expected"
                    )
                )
            }
        }
        try {
            chooseFile.launch(intent)
        } catch (ex: android.content.ActivityNotFoundException) {
            Log.e(AppConfig.ANG_PACKAGE, "File chooser not found: ${ex.message}", ex)
            toast(R.string.toast_require_file_manager)
        }
    }

    private val chooseFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) {
                restoreFromUri(uri)
            }
        }

    // ---------- Mod in-app updater ----------

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var updateCancelled = false

    /** Mod10: stage log so a failed update names where it stopped. */
    private fun ulog(stage: String) {
        Log.i(AppConfig.ANG_PACKAGE, "mod10: updater $stage")
    }

    private fun canShowDialog(): Boolean = !isFinishing && !isDestroyed

    private fun dismissQuietly(dialog: AlertDialog?) {
        try {
            dialog?.dismiss()
        } catch (e: Throwable) {
            // Already gone with the activity; nothing to do.
        }
    }

    /**
     * Mod10: every updater failure is VISIBLE — reason, Retry, and
     * the latest-release page as manual fallback. Never a silent
     * close. Must be called on the main thread.
     */
    private fun showUpdateError(message: String, retry: (() -> Unit)? = null) {
        ulog("error shown: $message")
        if (!canShowDialog()) return
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.title_check_updates)
            .setMessage(message)
            .setNegativeButton("Close", null)
            .setNeutralButton(R.string.title_latest_release) { _, _ ->
                if (!ModUpdater.openLatestRelease(this)) toast(R.string.toast_failure)
            }
        if (retry != null) {
            dialog.setPositiveButton("Retry") { _, _ -> retry() }
        }
        try {
            dialog.show()
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater error dialog failed: $e")
            toast(R.string.toast_failure)
        }
    }

    private fun checkForUpdates() {
        ulog("check start current=Mod${ModUpdater.currentMod()}")
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.title_check_updates)
            .setMessage("Checking SomeBytee/v2rayNG releases…")
            .setCancelable(false)
            .show()
        Thread {
            try {
                val latest = ModUpdater.fetchLatestRelease()
                ulog("check done latest=${latest?.tag}")
                mainHandler.post {
                    dismissQuietly(progress)
                    if (!canShowDialog()) return@post
                    val current = ModUpdater.currentMod()
                    when {
                        latest == null -> showUpdateMessage(
                            "No Mod release found on GitHub yet."
                        )
                        latest.mod <= current -> showUpdateMessage(
                            "You're on the latest version — Mod$current " +
                                "(${BuildConfig.VERSION_NAME}).\n" +
                                "Latest on GitHub: Mod${latest.mod}."
                        )
                        else -> offerUpdate(current, latest)
                    }
                }
            } catch (e: Throwable) {
                Log.e(AppConfig.ANG_PACKAGE, "mod10: updater check failed: $e")
                mainHandler.post {
                    dismissQuietly(progress)
                    showUpdateError(
                        "Update check failed: ${e.message ?: e.javaClass.simpleName}\n" +
                            "Check your connection and try again, or open the " +
                            "latest release page and download the APK manually."
                    ) { checkForUpdates() }
                }
            }
        }.start()
    }

    private fun offerUpdate(current: Int, release: ModUpdater.Release) {
        val asset = ModUpdater.pickAsset(
            release,
            Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            ModUpdater.isFdroidBuild()
        )
        if (asset == null) {
            showUpdateError(
                "Mod${release.mod} is out, but no APK asset matches this device.\n" +
                    "Download it manually from the latest release page."
            )
            return
        }
        ulog("offer Mod${release.mod} asset=${asset.name} size=${asset.size}")
        val sizeMb = String.format(Locale.US, "%.1f", asset.size / 1024.0 / 1024.0)
        val notes = release.notes.trim().take(1200)
        AlertDialog.Builder(this)
            .setTitle("Update available: Mod${release.mod}")
            .setMessage(
                "Current: Mod$current (${BuildConfig.VERSION_NAME})\n" +
                    "Latest: ${release.title} (${release.tag})\n" +
                    "Download: ${asset.name} ($sizeMb MB)\n\n$notes"
            )
            .setPositiveButton("Download") { _, _ -> downloadUpdate(release, asset) }
            .setNeutralButton(R.string.title_latest_release) { _, _ ->
                if (!ModUpdater.openLatestRelease(this)) toast(R.string.toast_failure)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun downloadUpdate(release: ModUpdater.Release, asset: ModUpdater.Asset) {
        updateCancelled = false
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Downloading Mod${release.mod}…")
            .setView(bar)
            .setCancelable(false)
            .setNegativeButton("Cancel") { _, _ -> updateCancelled = true }
            .show()
        val dest = File(cacheDir, asset.name)
        Thread {
            try {
                // Reuse an already-downloaded, verified APK (e.g.
                // after the unknown-sources settings detour) instead
                // of downloading 45 MB again.
                val cachedOk = dest.exists() && asset.size > 0 &&
                    dest.length() == asset.size &&
                    (asset.sha256 == null ||
                        ModUpdater.sha256Of(dest)
                            ?.equals(asset.sha256, ignoreCase = true) == true)
                if (cachedOk) {
                    ulog("download reuse cached ${dest.name}")
                    mainHandler.post { bar.progress = 100 }
                } else {
                    ulog("download start ${asset.name}")
                    ModUpdater.download(asset, dest, { updateCancelled }) { pct ->
                        mainHandler.post { bar.progress = pct }
                    }
                    ulog("download verified ${dest.name} bytes=${dest.length()}")
                }
                mainHandler.post {
                    dismissQuietly(dialog)
                    if (canShowDialog()) onUpdateDownloaded(release, dest)
                }
            } catch (e: Throwable) {
                Log.e(AppConfig.ANG_PACKAGE, "mod10: updater download failed: $e")
                mainHandler.post {
                    dismissQuietly(dialog)
                    if (updateCancelled) {
                        showUpdateMessage("Download cancelled.")
                    } else {
                        showUpdateError(
                            "Download failed: ${e.message ?: e.javaClass.simpleName}\n" +
                                "Retry, or download the APK manually from the " +
                                "latest release page."
                        ) { downloadUpdate(release, asset) }
                    }
                }
            }
        }.start()
    }

    private fun onUpdateDownloaded(release: ModUpdater.Release, apk: File) {
        try {
            when (ModUpdater.certResult(this, apk)) {
                ModUpdater.CertResult.MATCH -> installApk(apk)
                // UNKNOWN used to go straight to the installer,
                // which could just refuse and look like the app
                // closed doing nothing. Route it through the safe
                // backup flow instead; that always ends in a dialog.
                ModUpdater.CertResult.MISMATCH,
                ModUpdater.CertResult.UNKNOWN ->
                    showSignatureMismatch(release, apk)
            }
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater post-download failed: $e")
            showUpdateError(
                "Update downloaded but could not be prepared: " +
                    "${e.message ?: e.javaClass.simpleName}\n" +
                    "Retry, or install the APK manually from the latest release page."
            ) { onUpdateDownloaded(release, apk) }
        }
    }

    private fun installApk(apk: File) {
        if (!ModUpdater.canInstallPackages(this)) {
            AlertDialog.Builder(this)
                .setTitle("Allow installs")
                .setMessage(
                    "Android needs your permission for this app to install updates. " +
                        "Enable \"Allow from this source\" on the next screen, " +
                        "then tap Check for updates again — the download is kept."
                )
                .setPositiveButton("Open settings") { _, _ ->
                    try {
                        ulog("unknown-sources settings")
                        startActivity(ModUpdater.unknownSourcesIntent(this))
                    } catch (e: Throwable) {
                        Log.e(
                            AppConfig.ANG_PACKAGE,
                            "mod10: updater unknown-sources failed: $e"
                        )
                        showUpdateError(
                            "Could not open the install-permission settings: " +
                                "${e.message ?: e.javaClass.simpleName}"
                        )
                    }
                }
                .setNeutralButton(R.string.title_latest_release) { _, _ ->
                    if (!ModUpdater.openLatestRelease(this)) toast(R.string.toast_failure)
                }
                .setNegativeButton("Later", null)
                .show()
            return
        }
        try {
            ulog("installer launch ${apk.name}")
            startActivity(ModUpdater.installIntent(this, apk))
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater installer failed: $e")
            showUpdateError(
                "Could not open the installer: ${e.message ?: e.javaClass.simpleName}\n" +
                    "Install the APK manually from the latest release page instead."
            )
        }
    }

    /**
     * Builds are currently debug-signed with a fresh key per CI build, so
     * Android refuses install-over. Be honest, save backup + APK to Downloads
     * (survives uninstall), then guide uninstall -> install -> restore.
     */
    private fun showSignatureMismatch(release: ModUpdater.Release, apk: File) {
        // Automatic: stop VPN, verified backup + APK to Downloads,
        // then ONE dialog. No extra taps, never strand the user:
        // uninstall is blocked if the backup failed.
        val progress = AlertDialog.Builder(this)
            .setTitle("Preparing update…")
            .setMessage("Saving your backup and the Mod${release.mod} APK to Downloads…")
            .setCancelable(false)
            .show()
        Thread {
            // Mod10 root-cause fix: this thread used to run with NO
            // try/catch, and Utils.stopVService toasts — creating a
            // Toast on a thread without a Looper threw, uncaught,
            // and killed the whole app right after the download:
            // "closes itself and does nothing". The toast is now
            // thread-safe, and this whole stage is guarded so any
            // failure ends in a visible dialog, never a silent exit.
            var backupSaved: String? = null
            var apkSaved: String? = null
            var failure: Throwable? = null
            try {
                ulog("prepare mismatch flow Mod${release.mod}")
                Utils.stopVService(this)
                Thread.sleep(600)
                val backupFile = ModBackup.createBackup(this, release.mod)
                ulog("backup created=${backupFile != null}")
                backupSaved = backupFile?.let {
                    ModUpdater.saveToDownloads(
                        this, it, ModBackup.backupFileName(release.mod),
                        "application/zip"
                    )?.second
                }
                apkSaved = ModUpdater.saveToDownloads(
                    this, apk, apk.name, "application/vnd.android.package-archive"
                )?.second
                ulog("prepare done backup=$backupSaved apk=$apkSaved")
            } catch (e: Throwable) {
                failure = e
                Log.e(AppConfig.ANG_PACKAGE, "mod10: updater prepare failed: $e")
            }
            mainHandler.post {
                dismissQuietly(progress)
                if (!canShowDialog()) return@post
                val prepareFailure = failure
                if (prepareFailure != null) {
                    showUpdateError(
                        "Update downloaded, but preparing it failed: " +
                            "${prepareFailure.message ?: prepareFailure.javaClass.simpleName}\n" +
                            "Your current app and configs are untouched. Retry, " +
                            "or download the APK manually from the latest " +
                            "release page."
                    ) { showSignatureMismatch(release, apk) }
                    return@post
                }
                val backupOk = backupSaved != null
                val dialog = AlertDialog.Builder(this)
                    .setTitle(if (backupOk) "Ready to update" else "Backup failed")
                    .setMessage(
                        if (backupOk) {
                            "Your configs are backed up and the new version is saved.\n\n" +
                                "Downloads:\n" +
                                "• $backupSaved (your backup)\n" +
                                "• ${apkSaved ?: apk.name} (Mod${release.mod})\n\n" +
                                "1. Tap Uninstall now and confirm.\n" +
                                "2. Open Downloads, tap the APK, install it.\n" +
                                "3. Open the app — it will ask to restore your " +
                                "configs. One tap and you're back.\n\n" +
                                "(Android needs this because each build is signed " +
                                "with a fresh key. With a stable signing key, " +
                                "updates install over the top.)"
                        } else {
                            "I could not save a verified backup to Downloads, " +
                                "so I will NOT uninstall — your configs would be lost.\n\n" +
                                "Use Share configuration to save a backup somewhere " +
                                "safe first, then try again."
                        }
                    )
                    .setNegativeButton("Later", null)
                    .setNeutralButton(R.string.title_latest_release) { _, _ ->
                        if (!ModUpdater.openLatestRelease(this)) {
                            toast(R.string.toast_failure)
                        }
                    }
                if (backupOk) {
                    dialog.setPositiveButton("Uninstall now") { _, _ ->
                        try {
                            ulog("uninstall launch")
                            startActivity(ModUpdater.uninstallIntent(this))
                        } catch (e: Throwable) {
                            Log.e(
                                AppConfig.ANG_PACKAGE,
                                "mod10: updater uninstall failed: $e"
                            )
                            showUpdateError(
                                "Could not open the uninstall screen: " +
                                    "${e.message ?: e.javaClass.simpleName}\n" +
                                    "Your backup and the new APK are already " +
                                    "in Downloads — uninstall this app from " +
                                    "Android Settings, then install the APK " +
                                    "from Downloads."
                            )
                        }
                    }
                }
                try {
                    dialog.show()
                } catch (e: Throwable) {
                    Log.e(AppConfig.ANG_PACKAGE, "mod10: updater ready dialog failed: $e")
                    toast(R.string.toast_failure)
                }
            }
        }.start()
    }

    private fun showUpdateMessage(message: String) {
        if (!canShowDialog()) return
        try {
            AlertDialog.Builder(this)
                .setTitle(R.string.title_check_updates)
                .setMessage(message)
                .setPositiveButton("OK", null)
                .setNeutralButton(R.string.title_latest_release) { _, _ ->
                    if (!ModUpdater.openLatestRelease(this)) {
                        toast(R.string.toast_failure)
                    }
                }
                .show()
        } catch (e: Throwable) {
            Log.e(AppConfig.ANG_PACKAGE, "mod10: updater message dialog failed: $e")
        }
    }

    private fun toast(messageResId: Int) {
        Toast.makeText(this, getString(messageResId), Toast.LENGTH_SHORT).show()
    }
}