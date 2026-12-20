package org.ncaanext.textures

import android.app.Activity
import android.app.AlertDialog
import android.os.Environment
import android.widget.*
import java.io.File

/** Shared-storage browser: never copies large provider files into private app storage. */
object FileBrowser {
    fun pick(activity: Activity, folders: Boolean, extensions: Set<String> = emptySet(), writable: Boolean = folders, selected: (File) -> Unit) {
        val roots = (listOf(Environment.getExternalStorageDirectory()) + activity.getExternalFilesDirs(null).filterNotNull().map { File(it.absolutePath.substringBefore("/Android/")) } +
            File("/storage").listFiles().orEmpty().filter { it.name !in setOf("emulated", "self") }).filter { it.isDirectory && it.canRead() }.distinctBy { it.canonicalPath }
        require(roots.isNotEmpty()) { "Grant file access to browse internal storage and SD cards." }
        var current = roots.first()
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 12, 20, 12) }
        val location = TextView(activity).apply { setTextIsSelectable(true); textSize = 14f }
        val list = ListView(activity)
        val dialog = AlertDialog.Builder(activity).setTitle(if (folders) "Choose folder" else "Choose file")
            .setView(layout).setNegativeButton("Cancel", null).setNeutralButton("Storage", null)
            .apply { if (folders) setPositiveButton("Use this folder", null) }.create()
        val toolbar = LinearLayout(activity)
        val up = Button(activity).apply { text = "Up"; isAllCaps = false }
        val newFolder = Button(activity).apply { text = "New folder"; isAllCaps = false }
        toolbar.addView(up, LinearLayout.LayoutParams(0, -2, 1f)); toolbar.addView(newFolder, LinearLayout.LayoutParams(0, -2, 1f))
        layout.addView(location); layout.addView(toolbar); layout.addView(list, LinearLayout.LayoutParams(-1, (activity.resources.displayMetrics.heightPixels * .48).toInt()))
        var entries = emptyList<File>()
        fun refresh() {
            location.text = current.absolutePath
            entries = current.listFiles().orEmpty().filter { it.canRead() && (it.isDirectory || !folders && (extensions.isEmpty() || it.extension.lowercase() in extensions)) &&
                it.absolutePath !in setOf("/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb") && it.name != "." && it.name != ".." }
                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            list.adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, entries.map { (if (it.isDirectory) "[Folder] " else "") + it.name })
        }
        up.setOnClickListener { val parent = current.parentFile; if (parent != null && roots.any { parent.canonicalPath == it.canonicalPath || parent.canonicalPath.startsWith(it.canonicalPath + File.separator) }) { current = parent; refresh() } }
        newFolder.setOnClickListener {
            val field = EditText(activity).apply { hint = "Folder name" }
            AlertDialog.Builder(activity).setTitle("New folder").setView(field).setNegativeButton("Cancel", null).setPositiveButton("Create") { _, _ ->
                val name = field.text.toString().trim()
                if (name.isNotEmpty() && name !in setOf(".", "..") && name.none { it in "/\\:\u0000" } && File(current, name).mkdir()) refresh()
                else Toast.makeText(activity, "Cannot create that folder.", Toast.LENGTH_LONG).show()
            }.show()
        }
        list.setOnItemClickListener { _, _, position, _ -> val file = entries[position]; if (file.isDirectory) { current = file; refresh() } else { dialog.dismiss(); selected(file) } }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { AlertDialog.Builder(activity).setTitle("Storage").setItems(roots.map { it.absolutePath }.toTypedArray()) { _, index -> current = roots[index]; refresh() }.show() }
            if (folders) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (!writable || current.canWrite()) { dialog.dismiss(); selected(current) } else Toast.makeText(activity, "This folder is not writable.", Toast.LENGTH_LONG).show() }
        }
        dialog.show(); refresh()
    }
}

