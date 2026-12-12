package com.example.framedrop

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

internal object TransferStorage {
    private val directoryMarker = "FD-DIR".toByteArray(Charsets.US_ASCII)

    class ChecksumMismatch : IOException("Transfer SHA-256 mismatch")

    fun save(input: InputStream, length: Long, root: File, cache: File, started: Long,
             checksumRequired: Boolean = false): File {
        val source = DataInputStream(input.buffered())
        val digest = if (checksumRequired) MessageDigest.getInstance("SHA-256") else null
        val expected = ByteArray(digest?.digestLength ?: 0)
        source.readFully(expected)
        val data = if (digest == null) source else DataInputStream(DigestInputStream(source, digest))
        fun verify() {
            if (digest != null && !MessageDigest.isEqual(expected, digest.digest())) throw ChecksumMismatch()
        }
        val payloadSize = data.readInt()
        val nameSize = data.readUnsignedByte()
        require(nameSize > 0 && payloadSize >= 1 + nameSize)
        val nameBytes = ByteArray(nameSize)
        data.readFully(nameBytes)
        val name = nameBytes.toString(Charsets.UTF_8)
        require(safeComponent(name))

        val trailerSize = length - expected.size - 4 - payloadSize
        require(trailerSize == 0L || trailerSize == directoryMarker.size.toLong())
        val isDirectory = trailerSize > 0
        val outputName = if (isDirectory) name.removeSuffix(".zip") else name
        require(safeComponent(outputName))

        check(root.mkdirs() || root.isDirectory) { "Cannot create receive folder" }
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(started))
        var session = File(root, stamp)
        var suffix = 2
        while (!session.mkdir()) {
            if (!session.exists()) throw IOException("Cannot create transfer folder")
            session = File(root, "$stamp-${suffix++}")
        }

        val target = File(session, outputName)
        try {
            if (isDirectory) {
                val archive = File.createTempFile("framedrop-", ".zip", cache)
                try {
                    val archiveSize = payloadSize - 1 - nameSize
                    archive.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var remaining = archiveSize
                        while (remaining > 0) {
                            val count = minOf(remaining, buffer.size)
                            data.readFully(buffer, 0, count)
                            output.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                    val marker = ByteArray(directoryMarker.size)
                    data.readFully(marker)
                    require(marker.contentEquals(directoryMarker))
                    verify()
                    extract(archive, target)
                } finally {
                    archive.delete()
                }
            } else {
                val staged = File.createTempFile(".receiving-", ".tmp", session)
                val written = staged.outputStream().use { data.copyTo(it) }
                require(written == (payloadSize - 1 - nameSize).toLong())
                verify()
                check(staged.renameTo(target)) { "Cannot publish received file" }
            }
            return target
        } catch (e: Exception) {
            session.deleteRecursively()
            throw e
        }
    }

    private fun safeComponent(name: String) =
        name.isNotEmpty() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || it == '\u0000' }

    private fun extract(archive: File, directory: File) {
        check(directory.mkdir())
        ZipFile(archive).use { zip ->
            for (entry in zip.entries()) {
                val path = entry.name.removeSuffix("/")
                require(path.split('/').all(::safeComponent))
                val target = File(directory, path)
                require(target.canonicalPath.startsWith(directory.canonicalPath + File.separator))
                val parent = if (entry.isDirectory) target else target.parentFile!!
                check(parent.mkdirs() || parent.isDirectory)
                if (entry.isDirectory) continue

                require(entry.size in 0..directory.usableSpace) { "Insufficient space for entry" }
                check(target.createNewFile()) { "Duplicate archive entry" }
                CheckedInputStream(zip.getInputStream(entry), CRC32()).use { source ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var written = 0L
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            written += count
                            require(written <= entry.size)
                            output.write(buffer, 0, count)
                        }
                        require(written == entry.size && source.checksum.value == entry.crc)
                    }
                }
            }
        }
    }
}
