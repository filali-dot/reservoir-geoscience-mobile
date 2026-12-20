package com.reservoirgeoscience.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.reservoirgeoscience.mobile.data.GeoscienceDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Whole project in one file (.rgproj = ZIP): the database of the phone
 * (wells, curves, tops, cores, settings) and the core photos.
 * Opening a project or starting a new one replaces the current project and
 * restarts the app.
 */
object ProjectFiles {
    private const val DB = "geoscience.db"
    private const val PHOTOS = "core-photos"
    private const val MARK = "rgproj.txt"

    private fun prefs(c: Context) = c.getSharedPreferences("display", Context.MODE_PRIVATE)
    fun name(c: Context): String = prefs(c).getString("project_name", null) ?: "Untitled project"
    private fun setName(c: Context, n: String) = prefs(c).edit().putString("project_name", n).commit()
    fun fileName(c: Context) = name(c).replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".rgproj"

    suspend fun save(c: Context, uri: Uri, displayName: String?) = withContext(Dispatchers.IO) {
        GeoscienceDatabase.checkpoint(c)
        val dbFile = c.getDatabasePath(DB)
        val photos = File(c.filesDir, PHOTOS)
        c.contentResolver.openOutputStream(uri, "wt")!!.use { os ->
            ZipOutputStream(os.buffered()).use { z ->
                z.putNextEntry(ZipEntry(MARK)); z.write("Reservoir Geoscience Mobile project\nversion=1\n".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry(DB)); dbFile.inputStream().use { it.copyTo(z) }; z.closeEntry()
                photos.listFiles()?.filter { it.isFile }?.forEach { f ->
                    z.putNextEntry(ZipEntry("$PHOTOS/${f.name}")); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                }
            }
        }
        displayName?.let { setName(c, it.removeSuffix(".rgproj").removeSuffix(".zip")) }
    }

    /** Reads the file into a temporary folder first, so a wrong file leaves the current project untouched. */
    suspend fun open(c: Context, uri: Uri, displayName: String?) = withContext(Dispatchers.IO) {
        val tmp = File(c.cacheDir, "open-project").apply { deleteRecursively(); mkdirs() }
        var hasDb = false
        c.contentResolver.openInputStream(uri)!!.use { ins ->
            ZipInputStream(ins.buffered()).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    val n = e.name
                    val ok = n == DB || n == MARK || (n.startsWith("$PHOTOS/") && !n.contains("..") && n.count { it == '/' } == 1)
                    if (!ok || e.isDirectory) continue
                    val out = File(tmp, n); out.parentFile?.mkdirs()
                    out.outputStream().use { z.copyTo(it) }
                    if (n == DB) hasDb = true
                }
            }
        }
        if (!hasDb) { tmp.deleteRecursively(); error("this file is not a Reservoir Geoscience Mobile project (.rgproj)") }
        replace(c) { dbFile, photos ->
            File(tmp, DB).copyTo(dbFile, overwrite = true)
            File(tmp, PHOTOS).listFiles()?.forEach { it.copyTo(File(photos, it.name), overwrite = true) }
        }
        tmp.deleteRecursively()
        setName(c, (displayName ?: "Project").removeSuffix(".rgproj").removeSuffix(".zip"))
    }

    suspend fun newProject(c: Context) = withContext(Dispatchers.IO) {
        replace(c) { _, _ -> }
        setName(c, "Untitled project")
    }

    private fun replace(c: Context, fill: (File, File) -> Unit) {
        GeoscienceDatabase.closeNow()
        val dbFile = c.getDatabasePath(DB)
        listOf("", "-wal", "-shm", "-journal").forEach { File(dbFile.path + it).delete() }
        val photos = File(c.filesDir, PHOTOS).apply { deleteRecursively(); mkdirs() }
        dbFile.parentFile?.mkdirs()
        fill(dbFile, photos)
    }

    /** Starts the app again on the new project. */
    fun restart(a: Activity) {
        val i = a.packageManager.getLaunchIntentForPackage(a.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        a.startActivity(i)
        a.finishAffinity()
        Runtime.getRuntime().exit(0)
    }
}
