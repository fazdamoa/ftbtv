package app.ftbtv.desktop.window

import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.security.SecureRandom
import java.util.HexFormat

/**
 * One ftbtv per user: the first instance holds an exclusive lock on `<dataDir>/instance.lock` and listens on a
 * loopback port written (with a random token) to `<dataDir>/instance.port`. A second launch can't get the lock, sends
 * `activate <token>` to that port (the first instance brings its window to the front) and exits.
 *
 * Everything fails open: if the data dir isn't writable or the socket can't be opened, the app just starts.
 */
class SingleInstance private constructor(
    private val channel: FileChannel?,
    private val lock: FileLock?,
    private val server: ServerSocket?,
    private val portFile: File?,
) {
    /** Called (on the listener thread) when another launch asks this instance to show itself. */
    @Volatile var onActivate: () -> Unit = {}

    private val listener: Thread? = server?.let { s ->
        Thread({ acceptLoop(s) }, "ftbtv-single-instance").apply { isDaemon = true; start() }
    }

    @Volatile private var token: String = ""

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val client = runCatching { s.accept() }.getOrNull() ?: break
            runCatching {
                client.use { c ->
                    c.soTimeout = 2_000
                    val line = c.getInputStream().bufferedReader().readLine().orEmpty()
                    if (token.isNotEmpty() && line == "$ACTIVATE $token") onActivate()
                }
            }
        }
    }

    /** Releases the lock and stops listening (at exit). */
    fun release() {
        runCatching { server?.close() }
        runCatching { portFile?.delete() }
        runCatching { lock?.release() }
        runCatching { channel?.close() }
    }

    sealed interface Result {
        /** This is the first instance. */
        data class Primary(val instance: SingleInstance) : Result

        /** Another instance is running and was asked to come to the front: exit. */
        data object AlreadyRunning : Result
    }

    companion object {
        private const val ACTIVATE = "activate"
        const val LOCK_FILE = "instance.lock"
        const val PORT_FILE = "instance.port"

        fun acquire(dataDir: File): Result {
            val lockFile = File(dataDir, LOCK_FILE)
            val portFile = File(dataDir, PORT_FILE)
            val channel = runCatching {
                dataDir.mkdirs()
                RandomAccessFile(lockFile, "rw").channel
            }.getOrNull() ?: return Result.Primary(SingleInstance(null, null, null, null))
            val lock = runCatching { channel.tryLock() }.getOrNull()
            if (lock == null) {
                runCatching { channel.close() }
                // Someone else has it: ask them to show themselves. If that fails (stale/odd state) start anyway.
                return if (signal(portFile)) Result.AlreadyRunning else Result.Primary(SingleInstance(null, null, null, null))
            }
            val server = runCatching { ServerSocket(0, 4, InetAddress.getLoopbackAddress()) }.getOrNull()
            val token = HexFormat.of().formatHex(ByteArray(16).also { SecureRandom().nextBytes(it) })
            if (server != null) runCatching { portFile.writeText("${server.localPort} $token\n") }
            return Result.Primary(SingleInstance(channel, lock, server, portFile).also { it.token = token })
        }

        /** Sends `activate <token>` to the running instance. */
        fun signal(portFile: File): Boolean = runCatching {
            val (port, token) = portFile.readText().trim().split(" ").let { it[0].toInt() to it[1] }
            Socket().use { s ->
                s.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1_500)
                s.getOutputStream().write("$ACTIVATE $token\n".toByteArray())
                s.getOutputStream().flush()
            }
            true
        }.getOrDefault(false)
    }
}
