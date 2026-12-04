package dev.evim.tv.data

import android.content.Context
import dadb.AdbConnectException
import dadb.AdbKeyPair
import dadb.AdbStreamOpenException
import dadb.Dadb
import dadb.SyncResult
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * TV'nin kendi ADB'sine cihazın içinden (127.0.0.1:5555) bağlanır.
 *
 * Android 14'te normal bir uygulama başka uygulamaların süreçlerini kapatamıyor, ana ekranı
 * da değiştiremiyor; bunlar için shell yetkisi gerekiyor. İlk bağlantıda TV
 * "USB hata ayıklamaya izin verilsin mi?" diye sorar; "Her zaman izin ver" onaylanınca
 * anahtar hatırlanır. TV'de USB hata ayıklamanın açık kalması gerekir.
 */
class LocalAdb(context: Context) {
    private val keyDir = File(context.filesDir, "adb")
    private val privateKey = File(keyDir, "adbkey")
    private val publicKey = File(keyDir, "adbkey.pub")

    /** Komutu shell yetkisiyle çalıştırır; bağlanamazsa ya da komut başarısız olursa hata fırlatır. */
    fun shell(command: String): String = shell(command, null)

    internal fun shell(command: String, client: ShellClient?): String {
        val timeout = if ("pm install" in command) INSTALL_TIMEOUT_MS else COMMAND_TIMEOUT_MS
        return useShared(timeout, client = client) { adb ->
            val response = adb.shell(command)
            check(response.exitCode == 0) { "'$command' başarısız (${response.exitCode}): ${response.allOutput}" }
            response.output
        }
    }

    /** Dosyayı shell'in okuyabildiği bir yere kopyalar. */
    fun push(file: File, remotePath: String) {
        useShared(INSTALL_TIMEOUT_MS) { adb ->
            val result = adb.push(file, remotePath, PUSH_MODE, System.currentTimeMillis())
            check(result is SyncResult.Success) { "'$remotePath' kopyalanamadı: $result" }
        }
    }

    /**
     * Komutun çıktısını satır satır [onLine]'a verir; komut bitene ya da bağlantı kopana kadar döner. Terminal açılır:
     * çıktı boruya gitse getevent gibi komutlar satırları biriktirip yığın hâlinde verir, tuş basışları gecikir.
     * [onOpen]'a verilen nesne kapatılınca akış sonlanır.
     */
    fun stream(command: String, onOpen: (AutoCloseable) -> Unit, onLine: (String) -> Unit) {
        Socket().use { socket ->
            onOpen(socket)
            // Akışın el sıkışması kısa komutların izin isteğiyle aynı anda başlamasın.
            commands.withLock { SocketAdb(socket, keyPair()) }.use { adb ->
                adb.open("shell:$command").use { shell ->
                    socket.soTimeout = 0
                    while (true) onLine(shell.source.readUtf8Line() ?: return)
                }
            }
        }
    }

    /** İzin penceresi açıkken bağlantı cevapsız kalabileceği için kısa süreyle dener. */
    fun probe() {
        useShared(PROBE_TIMEOUT_MS, probe = true) { adb -> check(adb.shell("true").exitCode == 0) }
    }

    /** Anahtar üretildiyse iki dosya da vardır. */
    val hasKey: Boolean get() = privateKey.isFile && publicKey.isFile

    /**
     * Android, "her zaman izin ver" denmiş anahtarı 7 gün kullanılmazsa unutup yeniden sorar.
     * Zararsız bir komutla bağlanıp bu süreyi yeniler.
     */
    fun keepAlive() {
        if (hasKey) shell("true")
    }

    private fun keyPair(): AdbKeyPair = synchronized(keyLock) {
        if (!hasKey) {
            Files.createDirectories(keyDir.toPath())
            val tempPrivate = File(keyDir, "adbkey.tmp")
            val tempPublic = File(keyDir, "adbkey.pub.tmp")
            try {
                AdbKeyPair.generate(tempPrivate, tempPublic)
                // İzin penceresinde "unknown@unknown" yerine uygulamanın adı görünsün.
                tempPublic.writeText(tempPublic.readText().substringBefore(' ') + " genius-tv-launcher@tv")
                // Yarım kalan üretimde eski bir açık anahtar yeni özel anahtarla eşleşmesin.
                Files.deleteIfExists(publicKey.toPath())
                Files.move(tempPrivate.toPath(), privateKey.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                Files.move(tempPublic.toPath(), publicKey.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                tempPrivate.delete()
                tempPublic.delete()
            }
        }
        AdbKeyPair.read(privateKey, publicKey)
    }

    private fun <T> useShared(
        timeout: Int,
        probe: Boolean = false,
        client: ShellClient? = null,
        operation: (Dadb) -> T,
    ): T {
        // Kilidi bekleyen çağrılar, başlamış el sıkışmasının hatasını da paylaşır.
        val initial = connectionAttempt()
        when {
            client != null -> client.lockCommands()
            probe -> {
                if (!commands.tryLock(PROBE_TIMEOUT_MS.toLong(), MILLISECONDS)) {
                    throw SocketTimeoutException("ADB bağlantısı meşgul")
                }
            }
            else -> commands.lock()
        }
        try {
            initial.failure?.let { throw it }
            idleClose?.cancel(false)
            repeat(2) { retry ->
                val attempt = connectionAttempt()
                val socket = attempt.socket
                client?.attach(socket)
                try {
                    val adb = attempt.adb ?: try {
                        SocketAdb(socket, keyPair()).also { attempt.adb = it }
                    } catch (error: Exception) {
                        if (client?.closed != true) attempt.failure = error
                        discard(attempt)
                        throw error
                    }
                    try {
                        socket.soTimeout = timeout
                        return operation(adb)
                    } catch (error: IOException) {
                        if (error is AdbStreamOpenException) throw error
                        discard(attempt)
                        if (retry > 0 || client?.closed == true) throw error
                    }
                } finally {
                    client?.detach(socket)
                    if (attempt.adb != null && socket.isClosed) discard(attempt)
                }
            }
            error("ADB komutu tamamlanamadı")
        } finally {
            scheduleIdleClose()
            commands.unlock()
        }
    }

    /** Kapatılırken yalnızca bu istemcinin o anda kullandığı soket kesilir. */
    internal class ShellClient : AutoCloseable {
        @Volatile var closed = false
            private set
        private var active: Socket? = null
        private val waiting = mutableSetOf<Thread>()

        fun lockCommands() {
            val thread = Thread.currentThread()
            synchronized(this) {
                if (closed) throw IOException("ADB istemcisi kapalı")
                waiting.add(thread)
            }
            try {
                commands.lockInterruptibly()
            } finally {
                synchronized(this) { waiting.remove(thread) }
            }
        }

        @Synchronized
        fun attach(socket: Socket) {
            if (closed) throw IOException("ADB istemcisi kapalı")
            active = socket
        }

        @Synchronized
        fun detach(socket: Socket) {
            if (active === socket) active = null
        }

        @Synchronized
        override fun close() {
            closed = true
            waiting.forEach(Thread::interrupt)
            active?.close()
        }
    }

    private class SocketAdb(private val socket: Socket, keys: AdbKeyPair) : Dadb {
        private val connection = try {
            socket.soTimeout = PROBE_TIMEOUT_MS
            socket.connect(InetSocketAddress(HOST, PORT), CONNECT_TIMEOUT_MS)
        } catch (error: IOException) {
            throw AdbConnectException("ADB bağlantısı kurulamadı", error)
        }.let { AdbSocketTransport(socket, keys) }

        override fun supportsFeature(feature: String): Boolean = connection.supportsFeature(feature)

        override fun open(destination: String) = connection.open(destination)

        override fun close() {
            socket.close()
            connection.close()
        }
    }

    private class ConnectionAttempt {
        val socket = Socket()
        var adb: SocketAdb? = null
        var failure: Exception? = null
    }

    private companion object {
        const val HOST = "127.0.0.1"
        const val PORT = 5555
        const val CONNECT_TIMEOUT_MS = 3_000
        const val PROBE_TIMEOUT_MS = 15_000
        const val COMMAND_TIMEOUT_MS = 30_000
        const val INSTALL_TIMEOUT_MS = 120_000
        const val IDLE_TIMEOUT_MS = 60_000L
        const val PUSH_MODE = 420 // 0644

        val keyLock = Any()
        val commands = ReentrantLock(true)
        private val connectionLock = Any()
        private var current: ConnectionAttempt? = null
        private val idleExecutor = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "adb-idle").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        private var idleClose: ScheduledFuture<*>? = null
        private var idleSince = 0L

        private fun connectionAttempt(): ConnectionAttempt = synchronized(connectionLock) {
            current ?: ConnectionAttempt().also { current = it }
        }

        private fun discard(attempt: ConnectionAttempt) {
            synchronized(connectionLock) { if (current === attempt) current = null }
            runCatching { attempt.adb?.close() ?: attempt.socket.close() }
            attempt.adb = null
        }

        private fun scheduleIdleClose() {
            idleClose?.cancel(false)
            val attempt = synchronized(connectionLock) { current } ?: return
            if (attempt.adb == null) return
            val stamp = System.nanoTime()
            idleSince = stamp
            idleClose = idleExecutor.schedule({
                commands.withLock {
                    if (idleSince == stamp) discard(attempt)
                }
            }, IDLE_TIMEOUT_MS, MILLISECONDS)
        }
    }
}
