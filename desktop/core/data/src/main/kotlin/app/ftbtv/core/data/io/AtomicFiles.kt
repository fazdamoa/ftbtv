package app.ftbtv.core.data.io

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions

/** Small-file persistence for the desktop stores: write a temp file next to the target, then rename over it. */
object AtomicFiles {
    /** Writes [bytes] to [file] atomically. [private] = owner read/write only (POSIX 600) where supported. */
    @Throws(IOException::class)
    fun write(file: File, bytes: ByteArray, private: Boolean = false) {
        val dir = file.absoluteFile.parentFile
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.delete()
        if (private) createPrivate(tmp)
        tmp.writeBytes(bytes)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        if (private) restrict(file)
    }

    fun writeText(file: File, text: String, private: Boolean = false) = write(file, text.toByteArray(Charsets.UTF_8), private)

    fun readTextOrNull(file: File): String? = try {
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    } catch (_: IOException) {
        null
    }

    private fun createPrivate(file: File) {
        try {
            Files.createFile(file.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        } catch (_: UnsupportedOperationException) {
            // Windows: the file inherits %APPDATA%'s per-user ACL; secrets are DPAPI-encrypted anyway.
        }
    }

    private fun restrict(file: File) {
        try {
            Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------"))
        } catch (_: UnsupportedOperationException) {
        }
    }
}
