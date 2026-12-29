package com.mypot.player

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Read-only device storage browser dedicated to the standalone MYPOT Player APK. */
class Pot7PlayerDeviceBridge(private val activity: Activity) {
    @JavascriptInterface
    fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    @JavascriptInterface
    fun requestAllFilesAccess() {
        activity.runOnUiThread {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                try {
                    activity.startActivity(Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${activity.packageName}")
                    ))
                } catch (_: Exception) {
                    try { activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) { }
                }
            }
        }
    }

    @JavascriptInterface
    fun getDeviceStorageRoots(): String { return try {
        if (!hasAllFilesAccess()) return error("permission_required")
        val roots = JSONArray()
        storageRoots().forEach { root -> roots.put(JSONObject().put("name", root.name.ifBlank { "Internal Storage" }).put("path", root.canonicalPath)) }
        JSONObject().put("roots", roots).toString()
    } catch (e: Exception) { error(e.message ?: "roots_failed") } }

    @JavascriptInterface
    fun listDeviceDirectory(path: String): String { return try {
        if (!hasAllFilesAccess()) return error("permission_required")
        val dir = safeDeviceFile(path) ?: return error("invalid_path")
        if (!dir.isDirectory || !dir.canRead()) return error("not_a_directory_or_unreadable")
        val items = JSONArray()
        (dir.listFiles()?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList())
            .filterNot { it.name.equals(".nomedia", true) }.forEach { file ->
                items.put(JSONObject().put("name", file.name).put("path", file.canonicalPath)
                    .put("directory", file.isDirectory).put("size", if (file.isFile) file.length() else 0L)
                    .put("modified", file.lastModified()))
            }
        JSONObject().put("name", dir.name.ifBlank { "Internal Storage" }).put("path", dir.canonicalPath)
            .put("parent", dir.parentFile?.canonicalPath ?: "").put("items", items).toString()
    } catch (e: Exception) { error(e.message ?: "list_failed") } }

    @JavascriptInterface
    fun openDeviceFile(path: String): String { return try {
        if (!hasAllFilesAccess()) return error("permission_required")
        val file = safeDeviceFile(path) ?: return error("invalid_path")
        if (!file.isFile || !file.canRead()) return error("unreadable")
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.pot7.files", file)
        JSONObject().put("name", file.name).put("mimeType", mime).put("size", file.length()).put("uri", uri.toString()).toString()
    } catch (e: Exception) { error(e.message ?: "open_failed") } }

    private fun error(message: String) = JSONObject().put("error", message).toString()

    private fun storageRoots(): List<File> {
        val roots = linkedSetOf<File>()
        try { roots.add(Environment.getExternalStorageDirectory().canonicalFile) } catch (_: Exception) { }
        activity.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
            var root = appDir
            repeat(4) { root = root.parentFile ?: root }
            try { if (root.exists() && root.isDirectory && root.canRead()) roots.add(root.canonicalFile) } catch (_: Exception) { }
        }
        return roots.toList()
    }

    private fun safeDeviceFile(path: String): File? = try {
        if (path.isBlank()) return null
        val file = File(path).canonicalFile
        if (storageRoots().any { root -> file.path == root.path || file.path.startsWith(root.path + File.separator) }) file else null
    } catch (_: Exception) { null }
}
