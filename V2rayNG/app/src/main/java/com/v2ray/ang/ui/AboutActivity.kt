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
            val found = ModUpdater.findModBackup(this)
            mainHandler.post {
                if (isFinishing) return@post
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
            val ok = ModBackup.restoreFromUri(this, uri)
            mainHandler.post {
                if (!ok && !isFinishing) toast(R.string.toast_failure)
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

    private fun checkForUpdates() {
        val progress = AlertDialog.Builder(this)
            .setTitle(R.string.title_check_updates)
            .setMessage("Checking SomeBytee/v2rayNG releases…")
            .setCancelable(false)
            .show()
        Thread {
            try {
                val latest = ModUpdater.fetchLatestRelease()
                mainHandler.post {
                    progress.dismiss()
                    if (isFinishing) return@post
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
            } catch (e: Exception) {
                mainHandler.post {
                    progress.dismiss()
                    if (!isFinishing) showUpdateMessage(
                        "Update check failed: ${e.message ?: e.javaClass.simpleName}\n" +
                            "Check your connection and try again."
                    )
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
            showUpdateMessage(
                "Mod${release.mod} is out, but no APK asset matches this device.\n" +
                    "Download it manually from the GitHub Releases page."
            )
            return
        }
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
                ModUpdater.download(asset, dest, { updateCancelled }) { pct ->
                    mainHandler.post { bar.progress = pct }
                }
                mainHandler.post {
                    dialog.dismiss()
                    if (!isFinishing) onUpdateDownloaded(release, dest)
                }
            } catch (e: Exception) {
                mainHandler.post {
                    dialog.dismiss()
                    if (!isFinishing) showUpdateMessage(
                        "Download failed: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
            }
        }.start()
    }

    private fun onUpdateDownloaded(release: ModUpdater.Release, apk: File) {
        when (ModUpdater.certResult(this, apk)) {
            ModUpdater.CertResult.MATCH, ModUpdater.CertResult.UNKNOWN ->
                installApk(apk)
            ModUpdater.CertResult.MISMATCH -> showSignatureMismatch(release, apk)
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
                        startActivity(ModUpdater.unknownSourcesIntent(this))
                    } catch (e: Exception) {
                        toast(R.string.toast_failure)
                    }
                }
                .setNegativeButton("Later", null)
                .show()
            return
        }
        try {
            startActivity(ModUpdater.installIntent(this, apk))
        } catch (e: Exception) {
            showUpdateMessage("Could not open the installer: ${e.message}")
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
            Utils.stopVService(this)
            Thread.sleep(600)
            val backupFile = ModBackup.createBackup(this, release.mod)
            val backupSaved = backupFile?.let {
                ModUpdater.saveToDownloads(
                    this, it, ModBackup.backupFileName(release.mod), "application/zip"
                )?.second
            }
            val apkSaved = ModUpdater.saveToDownloads(
                this, apk, apk.name, "application/vnd.android.package-archive"
            )?.second
            mainHandler.post {
                progress.dismiss()
                if (isFinishing) return@post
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
                if (backupOk) {
                    dialog.setPositiveButton("Uninstall now") { _, _ ->
                        try {
                            startActivity(ModUpdater.uninstallIntent(this))
                        } catch (e: Exception) {
                            toast(R.string.toast_failure)
                        }
                    }
                }
                dialog.show()
            }
        }.start()
    }

    private fun showUpdateMessage(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.title_check_updates)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun toast(messageResId: Int) {
        Toast.makeText(this, getString(messageResId), Toast.LENGTH_SHORT).show()
    }
}