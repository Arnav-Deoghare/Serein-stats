package com.serein.stats.data

import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import com.serein.stats.data.AutoBackup.Saved
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException

class AutoBackupTest : HistoryTest() {
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")
    private val folder get() = File(ctx.filesDir, "root")

    @Before fun createFolder() {
        folder.mkdirs()
        Robolectric.buildContentProvider(Folder::class.java).create(ProviderInfo().apply {
            authority = AUTHORITY
            exported = true
            grantUriPermissions = true
            readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
            writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
        })
    }

    @Test fun `saves a backup that can be restored`() = runBlocking {
        dao.addApp(AppRecord(1, "a.mail", "Mail"))
        save(visit(1, 1, 9, 10))
        assertFalse(AutoBackup.isDue(ctx))
        AutoBackup.turnOn(ctx, tree)
        assertTrue(AutoBackup.isDue(ctx))

        assertTrue(AutoBackup.run(ctx, now = WEEK))
        assertEquals(AutoBackup.State("My backups", WEEK, null), AutoBackup.state(ctx))
        assertEquals(0, ctx.cacheDir.listFiles().orEmpty().count { it.name.startsWith("backup") })

        AppDatabase.close()
        ctx.deleteDatabase("serein.db")
        assertEquals(1, folder.listFiles()!!.single().inputStream().use { Backup.restore(ctx, it) }.visits)
    }

    @Test fun `runs again after a week`() = runBlocking {
        AutoBackup.turnOn(ctx, tree)
        AutoBackup.run(ctx, now = 10 * WEEK)
        assertFalse(AutoBackup.isDue(ctx, now = 11 * WEEK - 1))
        assertTrue(AutoBackup.isDue(ctx, now = 11 * WEEK))
    }

    @Test fun `keeps the newest four, and files it didn't make`() = runBlocking {
        File(folder, "holiday.zip").writeText("mine")
        AutoBackup.turnOn(ctx, tree)
        repeat(6) { assertTrue(AutoBackup.run(ctx)) }
        assertEquals(5, folder.listFiles()!!.size)
        assertEquals("mine", File(folder, "holiday.zip").readText())
    }

    @Test fun `a folder that is gone is reported and tried again`() = runBlocking {
        AutoBackup.turnOn(ctx, tree)
        AutoBackup.run(ctx, now = WEEK)
        folder.deleteRecursively()
        assertFalse(AutoBackup.run(ctx, now = 2 * WEEK))
        assertNotNull(AutoBackup.state(ctx)!!.error)
        assertEquals(WEEK, AutoBackup.state(ctx)!!.last)
        assertTrue(AutoBackup.isDue(ctx, now = 2 * WEEK))
        folder.mkdirs()
        assertTrue(AutoBackup.run(ctx, now = 2 * WEEK))
        assertNull(AutoBackup.state(ctx)!!.error)
    }

    @Test fun `turning it off keeps the files`() = runBlocking {
        AutoBackup.turnOn(ctx, tree)
        AutoBackup.run(ctx)
        AutoBackup.turnOff(ctx)
        assertNull(AutoBackup.state(ctx))
        assertFalse(AutoBackup.isDue(ctx))
        assertEquals(1, folder.listFiles()!!.size)
    }

    @Test fun `old backups stay when history was lost`() {
        fun saved(vararg visits: Int) = visits.mapIndexed { i, count -> Saved(count, "$i") }
        assertEquals(listOf("0"), AutoBackup.toDelete(saved(1, 2, 3, 3, 4)).map { it.uri })
        assertEquals(emptyList<Saved>(), AutoBackup.toDelete(saved(1, 2, 3, 4)))
        assertEquals(emptyList<Saved>(), AutoBackup.toDelete(saved(10, 20, 30, 40, 2, 3)))
        assertEquals(listOf("0", "1", "2"), AutoBackup.toDelete(saved(10, 20, 30, 2, 3, 4, 31)).map { it.uri })
    }

    /** Stands in for the phone's storage, behind the same interface the folder picker gives access to. */
    class Folder : DocumentsProvider() {
        private fun file(id: String) = File(context!!.filesDir, id)
        override fun onCreate() = true
        override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(emptyArray())
        override fun queryDocument(id: String, projection: Array<String>?): Cursor =
            MatrixCursor(arrayOf(Document.COLUMN_DISPLAY_NAME)).apply { addRow(arrayOf(if (id == "root") "My backups" else file(id).name)) }
        override fun queryChildDocuments(id: String, projection: Array<String>?, order: String?): Cursor = MatrixCursor(emptyArray())
        override fun isChildDocument(parent: String, id: String) = id.startsWith("$parent/")
        override fun createDocument(parent: String, type: String, name: String): String {
            if (!file(parent).isDirectory) throw FileNotFoundException(parent)
            // Like Android's own storage, this picks another name when one is taken.
            val free = generateSequence(0) { it + 1 }.map { if (it == 0) name else "$it $name" }.first { !file("$parent/$it").exists() }
            file("$parent/$free").createNewFile()
            return "$parent/$free"
        }
        override fun deleteDocument(id: String) { file(id).delete() }
        override fun openDocument(id: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor =
            ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(mode))
    }

    private companion object {
        const val AUTHORITY = "com.serein.stats.test.folder"
        const val WEEK = 7 * 86_400_000L
    }
}
