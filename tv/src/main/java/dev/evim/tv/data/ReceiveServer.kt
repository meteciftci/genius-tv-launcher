package dev.evim.tv.data

import android.content.Context
import android.net.ConnectivityManager
import android.os.StatFs
import java.io.Closeable
import java.io.File
import java.io.EOFException
import java.io.IOException
import java.net.Inet4Address
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.security.SecureRandom

/** Telefondan gelen bir dosya. [received] / [total] ilerleme; [file] bitince dolar. */
data class Incoming(val id: Int, val name: String, val total: Long, val received: Long, val state: State, val file: File? = null) {
    enum class State { RECEIVING, DONE, FAILED, NO_SPACE }
}

/**
 * "Dosya al" ekranı açıkken ev ağında çalışan küçük bir web sunucusu. Telefon QR koddaki adresi açınca bir
 * yükleme sayfası gelir; seçilen dosyalar [folder] klasörüne yazılır. Adres her açılışta değişen rastgele bir
 * anahtar içerir, anahtarsız istekler reddedilir. Ekran kapanınca sunucu da kapanır.
 */
class ReceiveServer(context: Context, private val folder: File, private val onChange: (List<Incoming>) -> Unit) : Closeable {
    private val token = ByteArray(12).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    private val server = Http.Server(0, "receive")
    private val items = linkedMapOf<Int, Incoming>()
    private var nextId = 0
    private var reservedBytes = 0L
    private val address = localAddress(context)

    /** Telefonun açacağı adres; TV ev ağına bağlı değilse null. */
    val url: String? = address?.let { "http://$it:${server.port}/$token/" }

    init {
        server.start { socket ->
            Http.serve(socket, address, uploadPath = "/$token/upload", uploadLimit = MAX_UPLOAD) { request ->
                when {
                    request.method == "GET" && (request.path == "/$token/" || request.path == "/$token") -> {
                        request.reply(200, UploadPage.html(request.turkish), "text/html; charset=utf-8")
                    }
                    request.method == "POST" && request.path == "/$token/upload" -> {
                        val name = request.query.split('&').firstOrNull { it.startsWith("name=") }?.let {
                            runCatching { URLDecoder.decode(it.removePrefix("name="), "UTF-8") }.getOrNull()
                        }
                        val length = request.length
                        if (name == null || length == null) {
                            request.reply(400)
                        } else {
                            val status = receive(request, cleanName(name), length)
                            request.reply(status, """{"status":$status}""", "application/json")
                        }
                    }
                    else -> request.reply(404)
                }
            }
        }
    }

    /** Yarım dosya geçici adda kalır; asıl ad ancak yazma ve yeniden adlandırma tamamlanınca görünür. */
    private fun receive(request: Http.Request, name: String, length: Long): Int {
        val id = synchronized(this) { nextId++ }
        if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) {
            update(Incoming(id, name, length, 0, Incoming.State.FAILED))
            return 500
        }
        val reserved = synchronized(this) {
            if (!server.isOpen) return 500
            val available = runCatching { StatFs(folder.path).availableBytes }.getOrDefault(0)
            if (available - FREE_MARGIN - reservedBytes < length) false
            else {
                reservedBytes += length
                true
            }
        }
        if (!reserved) {
            update(Incoming(id, name, length, 0, Incoming.State.NO_SPACE))
            return 507
        }

        var part: File? = null
        var received = 0L
        var accounted = 0L
        var status = 500
        var target: File? = null
        try {
            update(Incoming(id, name, length, 0, Incoming.State.RECEIVING))
            val staged = File.createTempFile(".receive-", ".part", folder)
            part = staged
            val input = request.body(upload = true)
            staged.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (received < length) {
                    if (!server.isOpen) throw SocketException()
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), length - received).toInt())
                    if (n < 0) throw EOFException()
                    output.write(buffer, 0, n)
                    received += n
                    if (received - accounted >= REPORT_BYTES) {
                        // Diske yazılan kısım boş alan hesabına zaten yansır.
                        synchronized(this) { reservedBytes -= received - accounted }
                        accounted = received
                        update(Incoming(id, name, length, received, Incoming.State.RECEIVING))
                    }
                }
            }
            target = synchronized(this) {
                if (!server.isOpen) throw SocketException()
                uniqueFile(name).also { if (!staged.renameTo(it)) throw IOException() }
            }
            status = 200
        } catch (_: SocketTimeoutException) {
            status = 408
        } catch (_: EOFException) {
            status = 400
        } catch (_: IOException) {
            // Kapanan bağlantı, yazma ya da yeniden adlandırma hatası.
        } finally {
            if (target == null) part?.delete()
            synchronized(this) { reservedBytes -= length - accounted }
        }
        if (target != null) update(Incoming(id, target.name, length, length, Incoming.State.DONE, target))
        else update(Incoming(id, name, length, received, Incoming.State.FAILED))
        return status
    }

    private fun update(item: Incoming) {
        synchronized(items) {
            if (server.isOpen) {
                items[item.id] = item
                onChange(items.values.toList())
            }
        }
    }

    /** "foto.jpg" varsa "foto (1).jpg", "foto (2).jpg"… */
    private fun uniqueFile(name: String): File {
        var file = File(folder, name)
        var n = 1
        val base = name.substringBeforeLast('.', name)
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty() || it == name) "" else ".$it" }
        while (file.exists()) file = File(folder, "$base (${n++})$ext")
        return file
    }

    override fun close() {
        synchronized(this) { server.close() }
    }

    companion object {
        private const val MAX_UPLOAD = 16L * 1024 * 1024 * 1024
        private const val REPORT_BYTES = 512 * 1024L
        // Dosya yazılırken TV'nin kendisine de yer kalsın
        private const val FREE_MARGIN = 200L * 1024 * 1024

        /** Klasör yolu ve görünmez karakterler atılır; "../" ile dışarı çıkılamaz. */
        fun cleanName(name: String): String {
            val clean = name.substringAfterLast('/').substringAfterLast('\\')
                .filter { it >= ' ' && it != '\u007f' }
                .trim().trimStart('.')
                .take(180)
            return clean.ifEmpty { "dosya" }
        }

        fun localAddress(context: Context): String? {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            val links = connectivity.getLinkProperties(connectivity.activeNetwork) ?: return null
            return links.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
        }
    }
}
