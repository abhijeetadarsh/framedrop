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

    private fun envelope(name: String, bytes: ByteArray, directory: Boolean): ByteArray {
        val wire = ByteArrayOutputStream()
        DataOutputStream(wire).use {
            val filename = name.toByteArray()
            it.writeInt(1 + filename.size + bytes.size)
            it.writeByte(filename.size)
            it.write(filename)
            it.write(bytes)
            if (directory) it.writeBytes("FD-DIR")
        }
        return wire.toByteArray()
    }

    private fun receive(wire: ByteArray, checked: Boolean) =
        TransferStorage.save(wire.inputStream(), wire.size.toLong(), root, temporary.root, 0L, checked)

    private fun save(name: String, bytes: ByteArray, directory: Boolean = false) =
        receive(envelope(name, bytes, directory), false)

    private fun checked(payload: ByteArray): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(payload) + payload

    @Test fun verifiesFilesAndDirectoryArchives() {
        val bytes = ByteArray(4096) { it.toByte() }
        assertArrayEquals(bytes, receive(checked(envelope("file", bytes, false)), true).readBytes())
        assertEquals(0L, receive(checked(envelope("empty", byteArrayOf(), false)), true).length())
        val zip = archive("nested/file" to "verified")
        val directory = receive(checked(envelope("dir.zip", zip, true)), true)
        assertEquals("verified", File(directory, "nested/file").readText())
    }

    @Test fun checksumFailureLeavesNoFileOrExtractedDirectory() {
        for (dir in listOf(false, true)) {
            val bytes = if (dir) archive("a" to "data") else "data".toByteArray()
            val payload = envelope("transfer.zip", bytes, dir)
            val wire = checked(payload)
            val firstContentByte = 32 + 5 + "transfer.zip".length
            wire[firstContentByte] = (wire[firstContentByte].toInt() xor 1).toByte()
            assertTrue(runCatching { receive(wire, true) }.exceptionOrNull() is TransferStorage.ChecksumMismatch)
            assertTrue(runCatching { receive(payload, true) }.isFailure)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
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
