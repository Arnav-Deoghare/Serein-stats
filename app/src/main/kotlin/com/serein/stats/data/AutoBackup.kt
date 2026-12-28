package com.serein.stats.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * A backup a week in a folder someone picked. It is off until they pick one. Only the newest
 * [KEEP] are kept, and Serein only ever deletes files it made itself.
 */
object AutoBackup {
    private const val KEEP = 4
    private val WEEK = TimeUnit.DAYS.toMillis(7)

    private const val FOLDER = "folder"
    private const val FOLDER_NAME = "folder_name"
    private const val LAST = "last"
    private const val ERROR = "error"
    private const val FILES = "files"

    /** [error] is set when the latest try failed, and cleared by the next one that works. */
    data class State(val folderName: String, val last: Long?, val error: String?)

    /** A backup Serein made, and how many visits were in it. */
    internal data class Saved(val visits: Int, val uri: String)

    private val running = Mutex()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("serein_auto_backup", Context.MODE_PRIVATE)
    private fun folder(ctx: Context): Uri? = prefs(ctx).getString(FOLDER, null)?.let(Uri::parse)

    /** Null while automatic backups are off. */
    fun state(ctx: Context): State? = prefs(ctx).run {
        if (!contains(FOLDER)) null
        else State(getString(FOLDER_NAME, null) ?: "the folder you picked", getLong(LAST, 0L).takeIf { it > 0 }, getString(ERROR, null))
    }

    /** Starts weekly backups into [tree], a folder from Android's folder picker. */
    suspend fun turnOn(ctx: Context, tree: Uri) = withContext(Dispatchers.IO) {
        ctx.contentResolver.takePersistableUriPermission(tree, ACCESS)
        val old = folder(ctx)
        if (old != null && old != tree) release(ctx, old)
        // Earlier backups stay where they are, but Serein stops managing the ones in another folder.
        prefs(ctx).edit().apply {
            if (old != tree) remove(FILES).remove(LAST)
            putString(FOLDER, tree.toString()).putString(FOLDER_NAME, nameOf(ctx, tree)).remove(ERROR)
        }.apply()
    }

    /** Stops the weekly backups. The files already made stay. */
    fun turnOff(ctx: Context) {
        folder(ctx)?.let { release(ctx, it) }
        prefs(ctx).edit().clear().apply()
    }

    fun isDue(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val state = state(ctx) ?: return false
        return state.last == null || now - state.last >= WEEK || state.last > now
    }

    /** Makes a backup now. Returns false when it failed; [state] then says why. */
    suspend fun run(ctx: Context, now: Long = System.currentTimeMillis()): Boolean = withContext(Dispatchers.IO) {
        running.withLock {
            val tree = folder(ctx) ?: return@withLock false
            if (UsageHelper.hasPermission(ctx)) try {
                UsageHelper.sync(ctx)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* back up what is saved */ }
            // The backup is written to a private file first, so a slow folder doesn't hold up the database and never gets half a file.
            val temp = File.createTempFile("backup", ".zip", ctx.cacheDir)
            var target: Uri? = null
            try {
                val made = temp.outputStream().use { Backup.write(ctx, it) }
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                target = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/zip", "serein-auto-${LocalDate.now()}.zip")
                    ?: throw BackupException(NO_FOLDER)
                (ctx.contentResolver.openOutputStream(target) ?: throw BackupException(NO_FOLDER)).use { out ->
                    temp.inputStream().use { it.copyTo(out) }
                }
                // Turned off or moved to another folder in the meantime: the file stays, but isn't tracked.
                if (folder(ctx) != tree) return@withLock true
                val saved = files(ctx) + Saved(made.visits, target.toString())
                val old = toDelete(saved)
                old.forEach { runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, Uri.parse(it.uri)) } }
                prefs(ctx).edit().putLong(LAST, now).remove(ERROR)
                    .putString(FILES, (saved - old.toSet()).joinToString("\n") { "${it.visits} ${it.uri}" }).apply()
                true
            } catch (e: CancellationException) {
                discard(ctx, target)
                throw e
            } catch (e: Exception) {
                discard(ctx, target)
                val reason = if (e is SecurityException || e is IllegalArgumentException || e is BackupException) NO_FOLDER
                    else "The backup couldn't be saved. The phone may be out of space."
                if (folder(ctx) == tree) prefs(ctx).edit().putString(ERROR, reason).apply()
                false
            } finally {
                temp.delete()
            }
        }
    }

    /**
     * The backups to delete, oldest first. Serein never deletes history, so a new backup with fewer visits
     * than an old one means something was lost, and then every old backup is kept.
     */
    internal fun toDelete(saved: List<Saved>): List<Saved> {
        val newest = saved.lastOrNull() ?: return emptyList()
        return if (saved.any { it.visits > newest.visits }) emptyList() else saved.dropLast(KEEP)
    }

    private fun files(ctx: Context): List<Saved> = prefs(ctx).getString(FILES, null).orEmpty().lines()
        .filter { it.isNotEmpty() }.map { Saved(it.substringBefore(' ').toInt(), it.substringAfter(' ')) }

    private fun discard(ctx: Context, target: Uri?) {
        if (target != null) runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, target) }
    }

    private fun release(ctx: Context, tree: Uri) {
        runCatching { ctx.contentResolver.releasePersistableUriPermission(tree, ACCESS) }
    }

    private fun nameOf(ctx: Context, tree: Uri): String? = runCatching {
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        ctx.contentResolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private const val NO_FOLDER = "The folder couldn't be opened. Pick it again."
}
