package dev.evim.tv.data

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.KeyEvent
import dev.evim.tv.BuildConfig
import dev.evim.tv.data.home.HomeDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.net.URI
import java.security.SecureRandom

/**
 * Telefondaki tarayıcıdan TV'yi yönetmek için ev ağında çalışan küçük web sunucusu. Adres QR kodla verilir ve
 * gizli bir anahtar içerir; anahtarsız istekler reddedilir. Tuşlar TV'nin kendi ADB'siyle gönderilir, yani
 * hangi uygulama açık olursa olsun çalışır. Yazı, panoya konup yapıştırma tuşuna basılarak yazılır; böylece
 * ç, ğ, ı, ö, ş, ü da çıkar.
 */
internal class PhoneRemote(
    private val context: Context,
    private val prefs: LauncherPrefs,
    private val visibleApps: () -> List<LauncherApp>,
    private val launchApp: (LauncherApp) -> Unit,
    private val relays: () -> List<HomeDevice.Relay>,
    private val setRelay: suspend (String, Boolean) -> HomeDevice.Relay?,
) : Closeable {
    private val token = prefs.remoteToken
    private val server = Http.Server(prefs.remotePort, "remote").also { prefs.remotePort = it.port }
    private val adb = LocalAdb(context)

    /** Telefonun açacağı adres; TV ev ağına bağlı değilse null. */
    val url: String? get() = ReceiveServer.localAddress(context)?.let { "http://$it:${server.port}/$token/" }

    init {
        server.start { socket ->
            Http.serve(socket, ReceiveServer.localAddress(context), handle = ::serve)
        }
    }

    private fun serve(request: Http.Request) {
        val path = request.path
        if (request.method == "GET") {
            when (path) {
                "/$token/", "/$token" -> request.reply(200, RemotePage.html(context, request.turkish), "text/html; charset=utf-8")
                "/$token/state" -> {
                    val state = onMain { state() }
                    if (state == null) request.reply(503) else request.reply(200, state.toString(), "application/json")
                }
                else -> request.reply(404)
            }
            return
        }
        if (request.method != "POST") return request.reply(404)
        when (path) {
            "/$token/key" -> {
                val code = KEYS[request.query.removePrefix("k=")] ?: return request.reply(400)
                request.reply(if (send("input keyevent $code")) 200 else 500)
            }
            "/$token/text" -> {
                val length = request.length ?: return request.reply(400)
                if (length > MAX_TEXT) return request.reply(413)
                val text = request.text()
                val done = if (request.query == "mode=keys") typeKeys(text) else type(text)
                request.reply(if (done) 200 else 500)
            }
            "/$token/url" -> {
                val text = request.text()
                val result = onMain { openUrl(text) } ?: Result(503)
                request.reply(result.status, result.error)
            }
            "/$token/app" -> {
                val packageName = request.text()
                val result = onMain { openApp(packageName) } ?: Result(503)
                request.reply(result.status, result.error)
            }
            "/$token/relay" -> {
                // Çocuk modunda akıllı ev TV'de gizli; telefondan da değiştirilemez
                if (!BuildConfig.SMART_HOME || prefs.kidsModeEnabled) return request.reply(404)
                val on = when (request.query) {
                    "on=1" -> true
                    "on=0" -> false
                    else -> return request.reply(400)
                }
                val key = request.text()
                val result = onMain(RELAY_TIMEOUT_MS) {
                    try {
                        val relay = setRelay(key, on)
                        when {
                            relay == null -> Result(404, "relay_unavailable")
                            !relay.reachable || relay.on != on -> Result(503, "relay_unavailable")
                            else -> Result(200)
                        }
                    } catch (_: NoSuchElementException) {
                        Result(404, "relay_unavailable")
                    }
                } ?: Result(503, "relay_unavailable")
                request.reply(result.status, result.error)
            }
            else -> request.reply(404)
        }
    }

    private fun state(): JSONObject {
        val locked = if (prefs.kidsModeEnabled) emptySet() else prefs.locked
        val apps = JSONArray()
        visibleApps().forEach {
            apps.put(JSONObject().put("id", it.packageName).put("name", it.label).put("locked", it.packageName in locked))
        }
        return JSONObject().put("apps", apps).apply {
            if (BuildConfig.SMART_HOME && !prefs.kidsModeEnabled) {
                val devices = JSONArray()
                relays().forEach {
                    devices.put(JSONObject().put("id", it.key).put("name", it.name).put("on", it.on).put("reachable", it.reachable))
                }
                put("relays", devices)
            }
        }
    }

    private fun openApp(packageName: String): Result {
        if (!prefs.kidsModeAllows(packageName)) return Result(403, "app_unavailable")
        val app = visibleApps().firstOrNull { it.packageName == packageName } ?: return Result(404, "app_unavailable")
        if (!prefs.kidsModeEnabled && packageName in prefs.locked) return Result(403, "locked")
        return if (runCatching { launchApp(app) }.isSuccess) Result(200) else Result(500, "app_unavailable")
    }

    private fun openUrl(text: String): Result {
        val uri = runCatching { URI(text.trim()) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        val host = uri?.host?.lowercase()?.trimEnd('.')
        if (uri == null || host.isNullOrEmpty() || (scheme != "http" && scheme != "https") || uri.port > 65535) {
            return Result(400, "bad_url")
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri.toASCIIString()).normalizeScheme())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val locked = if (prefs.kidsModeEnabled) emptySet() else prefs.locked
        val youtubeLink = (host == "youtu.be" && uri.path.startsWith("/") && uri.path.length > 1) ||
            ((host == "youtube.com" || host.endsWith(".youtube.com")) &&
                (uri.path == "/watch" || uri.path.startsWith("/shorts/")))
        if (youtubeLink) {
            if (!prefs.kidsModeAllows(YOUTUBE)) return Result(403, "app_unavailable")
            if (YOUTUBE in locked) return Result(403, "locked")
            if (start(Intent(intent).setPackage(YOUTUBE))) return Result(200)
        }

        // Alan adına bağlı derin bağlantılar yerine tarayıcıları bul; kilitli paket seçiciye de düşmesin.
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        val pm = context.packageManager
        val browsers = pm.queryIntentActivities(Intent(intent).setData(Uri.parse("$scheme:")), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }.distinct()
            // Android TV'nin "uygulama yok" sayfası tarayıcı sayılmaz; yoksa bağlantı açılmış gibi görünürdü
            .filter { it != STUBS_PACKAGE && it != context.packageName }
            .filter(prefs::kidsModeAllows)
        val preferred = intent.resolveActivity(pm)?.packageName
        for (browser in browsers.sortedBy { it != preferred }) {
            if (browser !in locked && start(Intent(intent).setPackage(browser))) return Result(200)
        }
        return if (browsers.isNotEmpty() && browsers.all { it in locked }) Result(403, "locked")
        else Result(404, "no_url_handler")
    }

    private fun start(intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private data class Result(val status: Int, val error: String = "")

    // Uygulama listesi ve akıllı ev durumu TV arayüzüyle aynı iş parçacığında okunur.
    private fun <T> onMain(timeout: Long = MAIN_TIMEOUT_MS, action: suspend () -> T): T? = runBlocking {
        withTimeoutOrNull(timeout) {
            withContext(Dispatchers.Main.immediate) { if (server.isOpen) action() else null }
        }
    }

    /** Yazıyı panoya koyar ve odaktaki alana yapıştırır. */
    private fun type(text: String): Boolean {
        val copied = onMain {
            runCatching {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("genius", text))
            }.isSuccess
        }
        return copied == true && send("input keyevent ${KeyEvent.KEYCODE_PASTE}")
    }

    /**
     * Kendi klavyesini kullanan uygulamalar (YouTube) yapıştırmayı kabul etmez; tuş vuruşları ise arama kutusuna gider.
     * Tuşlarla yalnızca harf, rakam ve boşluk yazılabilir; Türkçe harfler ASCII karşılığıyla gönderilir.
     */
    private fun typeKeys(text: String): Boolean {
        val ascii = text.map {
            when (it) { 'ç', 'Ç' -> 'c'; 'ğ', 'Ğ' -> 'g'; 'ı', 'İ' -> 'i'; 'ö', 'Ö' -> 'o'; 'ş', 'Ş' -> 's'; 'ü', 'Ü' -> 'u'; else -> it.lowercaseChar() }
        }
        val codes = ascii.mapNotNull {
            when (it) {
                in 'a'..'z' -> KeyEvent.KEYCODE_A + (it - 'a')
                in '0'..'9' -> KeyEvent.KEYCODE_0 + (it - '0')
                ' ' -> KeyEvent.KEYCODE_SPACE
                else -> null
            }
        }
        if (codes.isEmpty()) return true
        return codes.chunked(40).all { send("input keyevent ${it.joinToString(" ")}") }
    }

    private fun send(command: String): Boolean =
        server.isOpen && runCatching { adb.shell(command) }.isSuccess

    override fun close() = server.close()

    companion object {
        private const val STUBS_PACKAGE = "com.android.tv.frameworkpackagestubs"
        const val DEFAULT_PORT = 8765
        private const val MAIN_TIMEOUT_MS = 2_000L
        private const val RELAY_TIMEOUT_MS = 20_000L
        private const val MAX_TEXT = 4000L
        private const val YOUTUBE = "com.google.android.youtube.tv"

        /** Sayfanın gönderebildiği tuşlar; başka kod kabul edilmez. */
        private val KEYS = mapOf(
            "up" to KeyEvent.KEYCODE_DPAD_UP,
            "down" to KeyEvent.KEYCODE_DPAD_DOWN,
            "left" to KeyEvent.KEYCODE_DPAD_LEFT,
            "right" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ok" to KeyEvent.KEYCODE_DPAD_CENTER,
            "back" to KeyEvent.KEYCODE_BACK,
            "home" to KeyEvent.KEYCODE_HOME,
            "volup" to KeyEvent.KEYCODE_VOLUME_UP,
            "voldown" to KeyEvent.KEYCODE_VOLUME_DOWN,
            "mute" to KeyEvent.KEYCODE_VOLUME_MUTE,
            "play" to KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            "delete" to KeyEvent.KEYCODE_DEL,
            "enter" to KeyEvent.KEYCODE_ENTER,
        )

        fun newToken(): String = ByteArray(12).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
