package com.example.framedrop

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TransferStorageTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = File(temporary.root, "downloads")

    private fun save(name: String, bytes: ByteArray, directory: Boolean = false): File {
        val wire = ByteArrayOutputStream()
        DataOutputStream(wire).use {
            val filename = name.toByteArray()
            it.writeInt(1 + filename.size + bytes.size)
            it.writeByte(filename.size)
            it.write(filename)
            it.write(bytes)
            if (directory) it.writeBytes("FD-DIR")
        }
        return TransferStorage.save(wire.toByteArray().inputStream(), wire.size().toLong(), root, temporary.root, 0L)
    }

    private fun archive(vararg entries: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((path, value) in entries) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    @Test fun extractsOnlyDirectoryTransfersAndSeparatesSimultaneousSessions() {
        val zip = archive("empty/" to "", "nested/data.txt" to "contents")
        val directory = save("example.zip", zip, directory = true)
        assertEquals("example", directory.name)
        assertTrue(File(directory, "empty").isDirectory)
        assertEquals("contents", File(directory, "nested/data.txt").readText())
        val plain = save("example.zip", zip)
        assertArrayEquals(zip, plain.readBytes())
        assertNotEquals(directory.parent, plain.parent)
        assertEquals(root, plain.parentFile?.parentFile)
        assertTrue(save("empty.zip", archive(), directory = true).isDirectory)
        assertEquals(0L, save("empty.txt", byteArrayOf()).length())
    }

    @Test fun unsafeOrDamagedDirectoryLeavesNoPartialSession() {
        val prior = save("keep.txt", "keep".toByteArray())
        for (bad in listOf(archive("file" to "ok", "../other" to "bad"), byteArrayOf(1))) {
            assertTrue(runCatching { save("dir.zip", bad, directory = true) }.isFailure)
            assertArrayEquals(arrayOf(prior.parentFile), root.listFiles())
        }
        assertEquals("keep", prior.readText())
    }
}
