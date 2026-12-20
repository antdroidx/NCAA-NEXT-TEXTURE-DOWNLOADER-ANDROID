// SPDX-License-Identifier: MIT
package org.ncaanext.textures

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.method.ScrollingMovementMethod
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Simple NCAA NEXT texture installer for Android. Choose the emulator data
 * folder, choose a release, review what changes, then download and install.
 * Nothing emulates a game and no game data is bundled.
 */
class MainActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val running = AtomicBoolean(false)
    private val cancelFlag = AtomicBoolean(false)
    private var root: File? = null
    private var selectedTag: String = "latest"
    private var tags: List<String> = listOf("(checking…)")
    private var plan: TextureInstaller.Plan? = null

    private lateinit var body: LinearLayout
    private lateinit var headline: TextView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var progress: ProgressBar
    private lateinit var chooseFolder: Button
    private lateinit var chooseVersion: Button
    private lateinit var checkButton: Button
    private lateinit var installMissing: Button
    private lateinit var installReplace: Button
    private lateinit var recoverButton: Button

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = savedInstanceState?.getString("root")?.let(::File)
        selectedTag = savedInstanceState?.getString("version") ?: "latest"
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        setContentView(ScrollView(this).apply { addView(body) })
        if (Build.VERSION.SDK_INT >= 30) {
            body.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(20) + bars.left, dp(12) + bars.top, dp(20) + bars.right, dp(12) + bars.bottom)
                insets
            }
        }
        title = "NCAA NEXT Textures"

        headline = TextView(this).apply {
            text = "NCAA NEXT Texture Installer"
            textSize = 22f
            setTextColor(Color.rgb(150, 110, 220))
        }
        body.addView(headline)
        body.addView(TextView(this).apply {
            text = "Downloads official NCAA NEXT 27 textures into the NCAA NEXT Android (ARMSX2) data folder you select. Files are copied under textures/SLUS-21214/replacements. No game, BIOS or emulator files are bundled or changed."
            textSize = 14f
            setTextColor(Color.rgb(170, 178, 188))
            setPadding(0, dp(10), 0, dp(4))
        })

        status = TextView(this).apply {
            text = if (storageReady()) "1. Choose your NCAA NEXT data folder." else "Grant file access first."
            textSize = 16f
            setTextColor(Color.rgb(230, 230, 235))
            setPadding(0, dp(12), 0, dp(2))
        }
        body.addView(status)
        detail = TextView(this).apply {
            text = savedFolderText()
            textSize = 13f
            setTextColor(Color.rgb(165, 175, 185))
            movementMethod = ScrollingMovementMethod()
        }
        body.addView(detail)

        chooseFolder = button("Choose data folder") { browseRoot() }
        chooseVersion = button("Choose texture version: latest") { browseVersion() }
        checkButton = button("Check official textures") { checkTextures() }
        installMissing = button("Download missing textures") { install(replace = false) }
        installReplace = button("Replace outdated (backs up originals)") { install(replace = true) }
        recoverButton = button("Recover interrupted install") { recover() }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
        }
        body.addView(progress)
        refreshButtons()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("root", root?.absolutePath)
        outState.putString("version", selectedTag)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun storedButton(view: Button, title: String, action: () -> Unit): Button = view.apply {
        text = title
        isAllCaps = false
        minHeight = dp(48)
        gravity = Gravity.CENTER
        body.addView(this)
        setOnClickListener { guard(action) }
    }

    private fun button(title: String, action: () -> Unit): Button = storedButton(Button(this), title, action)

    private fun guard(action: () -> Unit) {
        try { action() } catch (error: Exception) {
            showError(error.message ?: error.toString())
        }
    }

    private fun storageReady(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                // Preferred: this app's own manage-storage page (toggle at top).
                startActivity(android.content.Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    android.net.Uri.parse("package:$packageName")))
            } catch (first: Exception) {
                try {
                    // Fallback for vendor builds that drop the per-app page.
                    startActivity(android.content.Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (second: Exception) {
                    showError("Open Settings > Apps > NCAA NEXT Textures > Permissions > Files and media, and allow Manage all files.")
                }
            }
        } else {
            requestPermissions(arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
        }
    }

    private fun savedFolderText(): String = root?.let { "Folder: ${it.path}" } ?: "No folder selected."

    private fun browseRoot() {
        if (!storageReady()) { requestAccess(); return }
        FileBrowser.pick(this, folders = true) { folder ->
            try {
                val metadata = File(folder, TextureInstaller.METADATA)
                check(!metadata.isFile) { "This folder has an installer file in the way." }
                root = folder
                plan = null
                detail.text = savedFolderText()
                status.text = "Folder set. Now choose a version and check textures."
                refreshButtons()
            } catch (error: Exception) {
                showError(error.message ?: "Could not use that folder.")
            }
        }
    }

    private fun browseVersion() {
        if (running.get()) return
        setStatus("Checking releases…")
        setBusy(true)
        worker.execute {
            var failure: Exception? = null
            try {
                tags = GitHubRelease.list(10)
            } catch (error: Exception) {
                failure = error
            }
            runOnUiThread {
                failure?.let { showError(it.message ?: "Could not list releases.") } ?: showVersionChoices()
                setBusy(false)
                refreshButtons()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun showVersionChoices() {
        AlertDialog.Builder(this)
            .setTitle("Choose texture version")
            .setItems(tags.toTypedArray()) { _, which ->
                selectedTag = if (which == 0) "latest" else tags[which]
                plan = null
                chooseVersion.text = "Choose texture version: ${display(selectedTag)}"
                status.text = "Version set. Now check official textures."
                refreshButtons()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun display(tag: String): String =
        if (tag == "latest") "latest (${tags.firstOrNull()?.takeIf { !it.startsWith("(") } ?: "…"})" else tag

    private fun checkTextures() {
        val folder = root?.canonicalFile ?: throw IOException("Choose your data folder first.")
        setBusy(true)
        worker.execute {
            var failure: Exception? = null
            var loaded: TextureManifest? = null
            var newPlan: TextureInstaller.Plan? = null
            try {
                loaded = GitHubRelease.manifest(selectedTag)
                val installer = TextureInstaller({ update -> runOnUiThread { showProgress(update) } }, cancelFlag::get)
                newPlan = installer.plan(folder, loaded)
                plan = newPlan
            } catch (error: Exception) {
                failure = error
            }
            runOnUiThread {
                failure?.let { showError(it.message ?: "Check failed.") } ?: let {
                    val active = newPlan!!
                    val manifest = loaded!!
                    val gib = { bytes: Long -> "%.2f".format(bytes / 1073741824.0) + " GiB" }
                    status.text = "Review: ${active.additions.size} missing, ${active.conflicts.size} different, " +
                        "${active.identical} already current (of ${manifest.entries.size} official textures)."
                    detail.text = "Release: ${display(selectedTag)}\n" +
                        "Download needed: ${gib(active.needed(false))} for missing files, " +
                        "${gib(active.needed(true))} including replacements.\n" +
                        "Install into: ${folder.path}/${TextureInstaller.DESTINATION}\n" +
                        "Replaced originals are backed up under .ncaa-next-textures."
                }
                setBusy(false)
                refreshButtons()
            }
        }
    }

    private fun install(replace: Boolean) {
        val active = plan ?: throw IOException("Check official textures first.")
        if (replace && active.conflicts.isEmpty()) throw IOException("No differing files to replace.")
        if (!replace && active.additions.isEmpty()) throw IOException("No missing files to download.")
        val required = active.needed(replace)
        if (active.root.usableSpace < required) {
            throw IOException("Not enough free space: needs ${required / 1073741824} GiB including the safety margin.")
        }
        confirm(
            title = if (replace) "Replace ${active.conflicts.size} files" else "Download ${active.additions.size} textures",
            message = if (replace) {
                "The ${active.conflicts.size} different files move to a backup, then the release versions are installed. Custom edits stay in the backup folder."
            } else {
                "Only ${active.additions.size} missing textures are downloaded from the official Source ZIP and installed."
            }
        ) {
            setBusy(true)
            worker.execute {
                var failure: Exception? = null
                var result: TextureInstaller.Result? = null
                try {
                    val installer = TextureInstaller({ update -> runOnUiThread { showProgress(update) } }, cancelFlag::get)
                    result = installer.install(active, replace)
                    plan = null
                } catch (error: Exception) {
                    failure = error
                }
                runOnUiThread {
                    failure?.let { showError(it.message ?: "Install failed.") } ?: let {
                        val done = result!!
                        status.text = "Installed: ${done.added} added, ${done.replaced} replaced, ${done.preserved} unchanged."
                        detail.text = if (done.backupKept) {
                            "Backups are saved under ${active.root.path}/.ncaa-next-textures. Restart the game to load the textures."
                        } else {
                            "Restart NCAA NEXT Android and open the game to use the textures."
                        }
                    }
                    setBusy(false)
                    refreshButtons()
                }
            }
        }
    }

    private fun recover() {
        val folder = root?.canonicalFile ?: throw IOException("Choose your data folder first.")
        setBusy(true)
        worker.execute {
            var failure: Exception? = null
            var message: String? = null
            try {
                message = TextureInstaller({ _ -> }, cancelFlag::get).recover(folder)
                plan = null
            } catch (error: Exception) {
                failure = error
            }
            runOnUiThread {
                failure?.let { showError(it.message ?: "Recovery failed.") } ?: run {
                    status.text = message
                    refreshButtons()
                }
                setBusy(false)
                refreshButtons()
            }
        }
    }

    @SuppressLint("SetTextI18n")
    private fun showProgress(update: TextureInstaller.Progress) {
        status.text = update.phase
        progress.progress = if (update.total > 0) (update.done * 100 / update.total).toInt().coerceIn(0, 100) else 0
        detail.text = if (update.total > 0) {
            "${update.done / 1048576} MiB of ${update.total / 1048576} MiB · ${update.detail}".trim()
        } else update.detail
    }

    private fun refreshButtons() {
        val busy = running.get()
        val active = plan
        installMissing.isEnabled = !busy && active != null && active.additions.isNotEmpty() &&
            active.root.usableSpace >= active.needed(false)
        installReplace.isEnabled = !busy && active != null && active.conflicts.isNotEmpty() &&
            active.root.usableSpace >= active.needed(true)
        checkButton.isEnabled = !busy && root != null
        chooseFolder.isEnabled = !busy
        chooseVersion.isEnabled = !busy
        recoverButton.isEnabled = !busy && root != null
    }

    private fun setBusy(value: Boolean) {
        running.set(value)
        cancelFlag.set(false)
        runOnUiThread { refreshButtons() }
    }

    private fun setStatus(text: String) {
        runOnUiThread { status.text = text }
    }

    private fun confirm(title: String, message: String, action: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Start") { _, _ -> action() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showError(message: String) {
        status.text = "Problem: $message"
        AlertDialog.Builder(this)
            .setTitle("Problem")
            .setMessage(message)
            .setPositiveButton("Close", null)
            .show()
    }

    override fun onDestroy() {
        cancelFlag.set(true)
        worker.shutdown()
        super.onDestroy()
    }
}


