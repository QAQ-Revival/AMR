package org.qaqrevival.amr

import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.qaqrevival.amr.library.ArchiveBatch
import org.qaqrevival.amr.library.Staged
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveBatchTest {
    @get:Rule val temp = TemporaryFolder()

    private fun zip(file: File, text: String, password: String? = null): File {
        if (password == null) {
            ZipOutputStream(file.outputStream()).use {
                it.putNextEntry(ZipEntry("mod.ab"))
                it.write(text.toByteArray())
            }
        } else {
            ZipFile(file, password.toCharArray()).use {
                it.addStream(text.byteInputStream(), ZipParameters().apply {
                    fileNameInZip = "mod.ab"
                    isEncryptFiles = true
                    encryptionMethod = EncryptionMethod.AES
                })
            }
        }
        return file
    }

    private fun source(file: File) = Staged(file.name, "title", file, "batch")

    @Test fun folderAndMultiselectFinishBeforeAskingAndRetryOnlyUnresolvedFiles() = runBlocking {
        val folder = temp.newFolder("in")
        val files = (1..130).map { i ->
            zip(File(folder, "$i.zip"), i.toString(), if (i in 100..102) "test$i" else null)
        }
        for (sources in listOf(listOf(source(folder)), files.map(::source))) {
            val batch = ArchiveBatch(temp.newFolder()) { false }
            val saved = mutableListOf<String>()
            val steps = mutableListOf<Pair<Int, Int>>()
            suspend fun run(answers: Map<Int, String>? = null) = batch.run(
                sources, answers,
                { _, done, total, _ -> steps += done to total },
                { _, e -> fail("Unexpected extraction failure: $e") },
            ) { unit, _, _ -> saved += File(unit.root, "mod.ab").readText() }

            val locked = run()
            assertEquals(127, saved.size)
            assertTrue("130" in saved)
            assertEquals((0..130).toList(), steps.map { it.first }.distinct())
            assertTrue(steps.all { it.second == 130 })
            assertEquals(130 to 130, steps.last())
            assertEquals(3, locked.size)
            assertTrue(locked.none { it.wrong })
            val correct = locked.single { it.name.endsWith("100.zip") }
            val wrong = locked.single { it.name.endsWith("101.zip") }
            val remaining = run(mapOf(correct.id to "test100", wrong.id to "no"))
            assertEquals(128, saved.size)
            assertEquals("100", saved.last())
            assertEquals(1, remaining.size)
            assertTrue(remaining.single().wrong)
            assertTrue(remaining.single().name.endsWith("101.zip"))
            assertTrue(batch.skipped.single().endsWith("102.zip"))
            assertTrue(run(mapOf(remaining.single().id to "test101")).isEmpty())
            assertEquals(129, saved.size)
            assertEquals(saved.size, saved.distinct().size)
        }
    }

    @Test fun nestedSameNameAndCancellationPreserveEarlierWork() = runBlocking {
        val outer = temp.newFile("outer.zip")
        val inner = zip(temp.newFile("inner.zip"), "locked", "a")
        ZipOutputStream(outer.outputStream()).use {
            for (dir in listOf("one", "two")) {
                it.putNextEntry(ZipEntry("$dir/same.zip"))
                it.write(inner.readBytes())
            }
            it.putNextEntry(ZipEntry("loose.ab"))
            it.write("original".toByteArray())
        }
        val broken = temp.newFile("broken.rar").apply { writeBytes("Rar!bad archive".toByteArray()) }
        val batch = ArchiveBatch(temp.newFolder()) { false }
        val saved = mutableListOf<String>()
        val failed = mutableListOf<String>()
        suspend fun run(answers: Map<Int, String>? = null) = batch.run(
            listOf(source(broken), source(outer)), answers, { _, _, _, _ -> }, { file, _ -> failed += file },
        ) { unit, _, _ -> saved += unit.root.walk().filter { it.extension == "ab" }.map { it.readText() } }
        val locked = run()
        assertEquals(listOf("original"), saved)
        assertEquals(listOf("broken.rar"), failed)
        assertEquals(2, locked.map { it.id }.distinct().size)
        assertEquals(2, locked.map { it.name }.distinct().size)
        assertTrue(run(emptyMap()).isEmpty())
        assertEquals(2, batch.skipped.size)
        assertEquals(listOf("original"), saved)
    }
}
