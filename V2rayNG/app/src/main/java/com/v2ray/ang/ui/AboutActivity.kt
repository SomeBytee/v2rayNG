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

        binding.layoutRestore.setOnClickListener {
            val permission =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    Manifest.permission.READ_MEDIA_IMAGES
                } else {
                    Manifest.permission.READ_EXTERNAL_STORAGE
                }

            if (ContextCompat.checkSelfPermission(this, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                try {
                    showFileChooser()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            } else {
                requestPermissionLauncher.launch(permission)
            }
        }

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
        val dateFormated = SimpleDateFormat(
            "yyyy-MM-dd-HH-mm-ss",
            Locale.getDefault()
        ).format(System.currentTimeMillis())
        val folderName = "${getString(R.string.app_name)}_${dateFormated}"
        val backupDir = this.cacheDir.absolutePath + "/$folderName"
        val outputZipFilePath = "$outputZipFilePos/$folderName.zip"

        val count = MMKV.backupAllToDirectory(backupDir)
        if (count <= 0) {
            return Pair(false, "")
        }

        if (ZipUtil.zipFromFolder(backupDir, outputZipFilePath)) {
            return Pair(true, outputZipFilePath)
        } else {
            return Pair(false, "")
        }
    }

    fun restoreConfiguration(zipFile: File): Boolean {
        val backupDir = this.cacheDir.absolutePath + "/${System.currentTimeMillis()}"

        if (!ZipUtil.unzipToFolder(zipFile, backupDir)) {
            return false
        }

        val count = MMKV.restoreAllFromDirectory(backupDir)
        return count > 0
    }

    private fun showFileChooser() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }

        try {
            chooseFile.launch(Intent.createChooser(intent, getString(R.string.title_file_chooser)))
        } catch (ex: android.content.ActivityNotFoundException) {
            Log.e(AppConfig.ANG_PACKAGE, "File chooser activity not found: ${ex.message}", ex)
            toast(R.string.toast_require_file_manager)
        }
    }

    private val chooseFile =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = result.data?.data
            if (result.resultCode == RESULT_OK && uri != null) {
                try {
                    val targetFile =
                        File(this.cacheDir.absolutePath, "${System.currentTimeMillis()}.zip")
                    contentResolver.openInputStream(uri).use { input ->
                        targetFile.outputStream().use { fileOut ->
                            input?.copyTo(fileOut)
                        }
                    }
                    if (restoreConfiguration(targetFile)) {
                        toast(R.string.toast_success)
                    } else {
                        toast(R.string.toast_failure)
                    }
                } catch (e: Exception) {
                    Log.e(AppConfig.ANG_PACKAGE, "Error during file restore: ${e.message}", e)
                    toast(R.string.toast_failure)
                }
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
        AlertDialog.Builder(this)
            .setTitle("One extra step needed")
            .setMessage(
                "Mod${release.mod} downloaded and verified, but it is signed with a " +
                    "different key than the installed app (builds currently use a " +
                    "fresh debug key each time), so Android won't install it over " +
                    "the top.\n\n" +
                    "Tap \"Backup & continue\" and I will:\n" +
                    "1. Save a full backup (profiles + subscriptions) to Downloads\n" +
                    "2. Save the Mod${release.mod} APK to Downloads\n" +
                    "3. Open the uninstall screen\n\n" +
                    "After uninstalling, open Downloads, tap the APK to install, " +
                    "then About → Restore configuration and pick the backup zip.\n\n" +
                    "Once a stable signing key is set up (see SIGNING-SETUP), " +
                    "updates will install over the top with one tap."
            )
            .setPositiveButton("Backup & continue") { _, _ ->
                Thread {
                    val backup = backupConfiguration(cacheDir.absolutePath)
                    val backupSaved = if (backup.first) {
                        ModUpdater.copyToDownloads(
                            this, File(backup.second), File(backup.second).name
                        )
                    } else null
                    val apkSaved = ModUpdater.copyToDownloads(this, apk, apk.name)
                    mainHandler.post {
                        if (isFinishing) return@post
                        AlertDialog.Builder(this)
                            .setTitle("Saved to Downloads")
                            .setMessage(
                                "Backup: ${backupSaved ?: "FAILED — use Share configuration first!"}\n" +
                                    "APK: ${apkSaved ?: "FAILED — re-download after uninstall"}\n\n" +
                                    "Now uninstall this app, then install the APK " +
                                    "from Downloads and restore the backup."
                            )
                            .setPositiveButton("Uninstall now") { _, _ ->
                                try {
                                    startActivity(ModUpdater.uninstallIntent(this))
                                } catch (e: Exception) {
                                    toast(R.string.toast_failure)
                                }
                            }
                            .setNegativeButton("Later", null)
                            .show()
                    }
                }.start()
            }
            .setNeutralButton("Try install anyway") { _, _ -> installApk(apk) }
            .setNegativeButton("Later", null)
            .show()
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