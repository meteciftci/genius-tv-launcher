package dev.evim.tv.data

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Ev ağındaki küçük web sunucularının (dosya alma, telefondan kumanda) ortak parçaları. */
internal object Http {
    private const val MAX_CLIENTS = 8
    private const val MAX_HEAD = 16 * 1024
    private const val MAX_BODY = 8 * 1024L
    private const val READ_TIMEOUT_MS = 10_000L
    private const val UPLOAD_TIMEOUT_MS = 60 * 60_000L
    private const val UPLOAD_PROGRESS_BYTES = 64 * 1024
    private val headerName = Regex("[!#$%&'*+.^_`|~0-9a-zA-Z-]+")

    class Server(port: Int, private val name: String) : Closeable {
        private val listener = ServerSocket().apply {
            try {
                reuseAddress = true
                bind(InetSocketAddress(port))
            } catch (e: IOException) {
                runCatching { close() }
                throw e
            }
        }
        private val workers = ThreadPoolExecutor(0, MAX_CLIENTS, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
            Thread(task, "$name-client").apply { isDaemon = true }
        }
        private val clients = mutableSetOf<Socket>()
        val port: Int get() = listener.localPort
        @Volatile var isOpen = true
            private set

        fun start(serve: (Socket) -> Unit) {
            thread(isDaemon = true, name = "$name-accept") {
                while (isOpen) {
                    val client = try {
                        listener.accept()
                    } catch (_: IOException) {
                        break
                    }
                    if (!startClient(client, serve)) runCatching { client.close() }
                }
            }
        }

        private fun startClient(client: Socket, serve: (Socket) -> Unit): Boolean = synchronized(clients) {
            if (!isOpen) return@synchronized false
            clients.add(client)
            try {
                workers.execute {
                    try {
                        client.use(serve)
                    } catch (_: IOException) {
                        // Karşı uç bağlantıyı kapatmış olabilir.
                    } finally {
                        synchronized(clients) { clients.remove(client) }
                    }
                }
                true
            } catch (_: RejectedExecutionException) {
                clients.remove(client)
                false
            }
        }

        override fun close() {
            val active = synchronized(clients) {
                if (!isOpen) return
                isOpen = false
                clients.toList()
            }
            runCatching { listener.close() }
            active.forEach { runCatching { it.close() } }
            workers.shutdown()
        }
    }

    class Request internal constructor(
        val method: String,
        val path: String,
        val query: String,
        val length: Long?,
        val turkish: Boolean,
        private val input: DeadlineInput,
        private val output: OutputStream,
        private val expectContinue: Boolean,
    ) {
        fun body(upload: Boolean = false): InputStream {
            if (upload) input.startUpload()
            if (expectContinue) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                output.flush()
            }
            return input
        }

        fun text(): String {
            val size = length?.takeIf { it > 0 } ?: throw Rejected(400)
            val bytes = ByteArray(size.toInt())
            DataInputStream(body()).readFully(bytes)
            return bytes.toString(Charsets.UTF_8)
        }

        fun reply(status: Int, body: String = "", type: String = "text/plain; charset=utf-8") {
            respond(output, status, type, body.toByteArray())
        }
    }

    fun serve(
        socket: Socket,
        lanAddress: String?,
        uploadPath: String? = null,
        uploadLimit: Long = 0,
        handle: (Request) -> Unit,
    ) {
        val input = DeadlineInput(socket)
        val output = socket.getOutputStream()
        try {
            val lines = readHead(input).split("\r\n")
            val requestLine = lines.first().split(' ')
            if (requestLine.size != 3 || (requestLine[2] != "HTTP/1.0" && requestLine[2] != "HTTP/1.1")) {
                throw Rejected(400)
            }
            val (method, target) = requestLine
            if (!headerName.matches(method) || !target.startsWith('/') || target.startsWith("//") ||
                target.any { it <= ' ' || it == '#' || it == '\u007f' }) {
                throw Rejected(400)
            }
            val headers = mutableMapOf<String, String>()
            for (line in lines.drop(1)) {
                val name = line.substringBefore(':')
                if (name.length == line.length || !headerName.matches(name)) throw Rejected(400)
                val value = line.substringAfter(':').trim(' ', '\t')
                if (value.any { (it < ' ' && it != '\t') || it == '\u007f' }) throw Rejected(400)
                if (headers.put(name.lowercase(), value) != null) throw Rejected(400)
            }

            val host = headers["host"] ?: throw Rejected(400)
            val allowedHosts = listOfNotNull(lanAddress, "localhost", "127.0.0.1", "[::1]")
            val port = socket.localPort
            val allowedHost = allowedHosts.any {
                host.equals("$it:$port", ignoreCase = true) || (port == 80 && host.equals(it, ignoreCase = true))
            }
            if (!allowedHost) {
                throw Rejected(403)
            }
            if (method != "GET" && method != "HEAD") {
                if (headers["origin"]?.let { !sameOrigin(it, host, originOnly = true) } == true ||
                    headers["referer"]?.let { !sameOrigin(it, host, originOnly = false) } == true) {
                    throw Rejected(403)
                }
            }
            if ("transfer-encoding" in headers) throw Rejected(400)

            val path = target.substringBefore('?')
            val upload = method == "POST" && path == uploadPath
            val limit = if (upload) uploadLimit else MAX_BODY
            val length = headers["content-length"]?.let { value ->
                if (value.isEmpty() || value.any { it !in '0'..'9' }) throw Rejected(400)
                val parsed = value.toLongOrNull() ?: throw Rejected(413)
                if (parsed > limit) throw Rejected(413)
                parsed
            }
            val expect = headers["expect"]
            if (expect != null && !expect.equals("100-continue", ignoreCase = true)) throw Rejected(417)
            val turkish = headers["accept-language"].orEmpty().startsWith("tr", ignoreCase = true)
            handle(Request(method, path, target.substringAfter('?', ""), length, turkish, input, output, expect != null))
        } catch (error: Rejected) {
            respond(output, error.status, "text/plain; charset=utf-8", ByteArray(0))
        } catch (_: SocketTimeoutException) {
            respond(output, 408, "text/plain; charset=utf-8", ByteArray(0))
        } catch (_: EOFException) {
            respond(output, 400, "text/plain; charset=utf-8", ByteArray(0))
        } catch (_: RuntimeException) {
            respond(output, 500, "text/plain; charset=utf-8", ByteArray(0))
        }
    }

    private fun sameOrigin(value: String, host: String, originOnly: Boolean): Boolean {
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        val hostname = uri.host ?: return false
        val authority = "$hostname:${if (uri.port == -1) 80 else uri.port}"
        return uri.scheme.equals("http", ignoreCase = true) &&
            uri.rawUserInfo == null && uri.rawFragment == null &&
            authority.equals(if (':' in host) host else "$host:80", ignoreCase = true) &&
            (!originOnly || (uri.rawPath.isNullOrEmpty() && uri.rawQuery == null))
    }

    /** İstek satırı ve başlıklar ilk boş satıra kadar okunur. */
    private fun readHead(input: DeadlineInput): String {
        val bytes = ByteArrayOutputStream()
        var match = 0
        val end = byteArrayOf(13, 10, 13, 10)
        while (bytes.size() < MAX_HEAD) {
            val b = input.read()
            if (b < 0) throw EOFException()
            bytes.write(b)
            match = if (b.toByte() == end[match]) match + 1 else if (b == 13) 1 else 0
            if (match == 4) return bytes.toString(Charsets.ISO_8859_1.name()).dropLast(4)
        }
        throw Rejected(431)
    }

    /** Başlık ve küçük gövde aynı süreyi paylaşır; yükleme veri geldikçe süre kazanır. */
    class DeadlineInput(private val socket: Socket) : FilterInputStream(socket.getInputStream().buffered()) {
        private val readWindow = TimeUnit.MILLISECONDS.toNanos(READ_TIMEOUT_MS)
        private var readDeadline = System.nanoTime() + readWindow
        private var uploadDeadline: Long? = null
        private var uploadProgress = 0
        private var appliedTimeout = 0

        fun startUpload() {
            val now = System.nanoTime()
            readDeadline = now + readWindow
            uploadDeadline = now + TimeUnit.MILLISECONDS.toNanos(UPLOAD_TIMEOUT_MS)
        }

        private fun setTimeout() {
            val now = System.nanoTime()
            val remaining = minOf(readDeadline - now, uploadDeadline?.minus(now) ?: Long.MAX_VALUE)
            if (remaining <= 0) throw SocketTimeoutException()
            val timeout = TimeUnit.NANOSECONDS.toMillis(remaining).coerceIn(1, READ_TIMEOUT_MS).toInt()
            if (appliedTimeout != timeout) {
                socket.soTimeout = timeout
                appliedTimeout = timeout
            }
        }

        override fun read(): Int {
            setTimeout()
            return super.read()
        }

        override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
            setTimeout()
            val count = super.read(bytes, offset, length)
            if (uploadDeadline != null && count > 0) {
                uploadProgress += count
                if (uploadProgress >= UPLOAD_PROGRESS_BYTES) {
                    uploadProgress %= UPLOAD_PROGRESS_BYTES
                    readDeadline = System.nanoTime() + readWindow
                }
            }
            return count
        }
    }

    private class Rejected(val status: Int) : Exception()

    private fun respond(out: OutputStream, status: Int, type: String, body: ByteArray) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            408 -> "Request Timeout"
            413 -> "Content Too Large"
            417 -> "Expectation Failed"
            431 -> "Request Header Fields Too Large"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            507 -> "Insufficient Storage"
            else -> "Error"
        }
        val headers = "HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\n" +
            "Referrer-Policy: same-origin\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray())
        out.write(body)
        out.flush()
    }
}
