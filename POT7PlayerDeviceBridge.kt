package com.pot7.dashboard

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

/**
 * Read-only device storage bridge dedicated to MYPOT PLAYER.html.
 * Register on the trusted Player WebView as "POT7PlayerDeviceBridge".
 * This bridge does not depend on index.html or the Dashboard's POT7NativeDevice object.
 */
class Pot7PlayerDeviceBridge(private val activity: MainActivity) {

    @JavascriptInterface
    fun hasAllFilesAccess(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()
    }

    @JavascriptInterface
    fun requestAllFilesAccess() {
        activity.runOnUiThread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                    val intent = Intent(
                        android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${activity.packageName}")
                    )
                    activity.startActivity(intent)
                }
            } catch (_: Exception) {
                try {
                    activity.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Exception) { }
            }
        }
    }

    @JavascriptInterface
    fun getDeviceStorageRoots(): String {
        return try {
            if (!hasAllFilesAccess()) return JSONObject().put("error", "permission_required").toString()
            val roots = JSONArray()
            storageRoots().forEach { root ->
                roots.put(JSONObject()
                    .put("name", root.name.ifBlank { "Internal Storage" })
                    .put("path", root.canonicalPath))
            }
            JSONObject().put("roots", roots).toString()
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "roots_failed").toString()
        }
    }

    /** Lists only the requested folder; child folders are opened on demand like a file manager. */
    @JavascriptInterface
    fun listDeviceDirectory(path: String): String {
        return try {
            if (!hasAllFilesAccess()) return JSONObject().put("error", "permission_required").toString()
            val dir = safeDeviceFile(path) ?: return JSONObject().put("error", "invalid_path").toString()
            if (!dir.isDirectory || !dir.canRead()) {
                return JSONObject().put("error", "not_a_directory_or_unreadable").toString()
            }
            val items = JSONArray()
            val children = dir.listFiles()?.sortedWith(
                compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })
            ) ?: emptyList()
            children.filterNot { it.name.equals(".nomedia", ignoreCase = true) }.forEach { file ->
                items.put(JSONObject()
                    .put("name", file.name)
                    .put("path", file.canonicalPath)
                    .put("directory", file.isDirectory)
                    .put("size", if (file.isFile) file.length() else 0L)
                    .put("modified", file.lastModified()))
            }
            JSONObject()
                .put("name", dir.name.ifBlank { "Internal Storage" })
                .put("path", dir.canonicalPath)
                .put("parent", dir.parentFile?.canonicalPath ?: "")
                .put("items", items)
                .toString()
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "list_failed").toString()
        }
    }

    /** Returns a read-granted FileProvider URI; the original file stays in device storage. */
    @JavascriptInterface
    fun openDeviceFile(path: String): String {
        return try {
            if (!hasAllFilesAccess()) return JSONObject().put("error", "permission_required").toString()
            val file = safeDeviceFile(path) ?: return JSONObject().put("error", "invalid_path").toString()
            if (!file.isFile || !file.canRead()) return JSONObject().put("error", "unreadable").toString()
            val mime = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
            val uri = FileProvider.getUriForFile(
                activity,
                "${activity.packageName}.pot7.files",
                file
            )
            activity.grantUriPermission(activity.packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            JSONObject()
                .put("name", file.name)
                .put("mimeType", mime)
                .put("size", file.length())
                .put("uri", uri.toString())
                .toString()
        } catch (e: Exception) {
            JSONObject().put("error", e.message ?: "open_failed").toString()
        }
    }

    private fun storageRoots(): List<File> {
        val roots = linkedSetOf<File>()
        try { roots.add(Environment.getExternalStorageDirectory().canonicalFile) } catch (_: Exception) { }
        activity.getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
            var root = appDir
            repeat(4) { root = root.parentFile ?: root }
            try {
                if (root.exists() && root.isDirectory && root.canRead()) roots.add(root.canonicalFile)
            } catch (_: Exception) { }
        }
        return roots.toList()
    }

    private fun safeDeviceFile(path: String): File? {
        return try {
            if (path.isBlank()) return null
            val file = File(path).canonicalFile
            val allowed = storageRoots().any { root ->
                file.path == root.path || file.path.startsWith(root.path + File.separator)
            }
            if (allowed) file else null
        } catch (_: Exception) { null }
    }
}
