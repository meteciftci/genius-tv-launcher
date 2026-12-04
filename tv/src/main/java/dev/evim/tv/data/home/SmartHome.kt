package dev.evim.tv.data.home

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.HOME_KEY_ALIAS
import dev.evim.tv.data.KeystoreCipher
import dev.evim.tv.data.SecretCipher
import dev.evim.tv.data.writeBackupAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/** Evim satırında gösterilen cihazlar; [reachable] false ise son denemede cevap vermedi. */
@Immutable
sealed interface HomeDevice {
    val key: String
    val name: String
    val reachable: Boolean

    data class Relay(override val key: String, override val name: String, override val reachable: Boolean, val on: Boolean) : HomeDevice

    data class Purifier(override val key: String, override val name: String, override val reachable: Boolean, val state: DysonState?) : HomeDevice

    /** Eufy kamera: karta basınca canlı görüntü açılır. */
    data class Camera(override val key: String, override val name: String, override val reachable: Boolean) : HomeDevice

    /** Desteklenmeyen tip: yalnızca ağda cevap verip vermediği gösterilir. */
    data class Other(override val key: String, override val name: String, override val reachable: Boolean) : HomeDevice
}

/** Aynı cihazı başka bir adla döner. */
fun HomeDevice.withName(name: String): HomeDevice = when (this) {
    is HomeDevice.Relay -> copy(name = name)
    is HomeDevice.Purifier -> copy(name = name)
    is HomeDevice.Other -> copy(name = name)
    is HomeDevice.Camera -> copy(name = name)
}

internal data class CameraFeed(val name: String, val url: String, val ip: String) {
    // RTSP adresinde kullanıcı adı ve parola var; günlük ya da hata metinlerine sızmasın.
    override fun toString(): String = "CameraFeed(name=$name, ip=$ip)"
}

/**
 * Cihaz anahtarlarını uygulamanın özel klasöründeki home.json'dan okur ve cihazlarla yerel ağda konuşur.
 * Anahtarlar kaynak kodda değil: akıllı ev panelinden hesapla eklenirken şifrelenerek yazılır.
 */
class SmartHome(
    private val context: Context,
    private val cipher: SecretCipher = KeystoreCipher(HOME_KEY_ALIAS),
) {
    private val stored = configFile(context)
    private val lastGood = File(context.filesDir, "home.json.good")
    private var tuya: Map<String, TuyaEntry> = emptyMap()
    private var dyson: Map<String, DysonEntry> = emptyMap()
    @Volatile private var cameras: Map<String, CameraEntry> = emptyMap()
    private val discovery = TuyaDiscovery(context)
    private val dysonDiscovery = DysonDiscovery(context)
    private var lastScan = 0L
    private var lastDysonScan = 0L
    private var lastCameraScan = 0L

    @Volatile var credentialsLost: Boolean = false
        private set

    val isConfigured: Boolean get() = tuya.isNotEmpty() || dyson.isNotEmpty() || cameras.isNotEmpty()

    /**
     * Kayıt bozuk okunursa son sağlam kopyadan yüklenir; bozuk dosyanın üzerine yazılmaz ki elle kurtarılabilsin.
     * Anahtar kaybında dosyaya dokunulmaz, [credentialsLost] işaretlenir ve hata fırlatılır.
     * Başarılı her okumadan sonra sağlam kopya yalnızca şifreli biçimde yenilenir.
     */
    fun load() {
        if (!stored.exists()) {
            load(JSONObject())
            credentialsLost = false
            return
        }
        val sealed = try {
            val raw = JSONObject(stored.readText())
            val opened = HomeSecrets.open(raw, cipher)
            val rewritten = load(opened)
            // Eski düz metin kayıt varsa ilk başarılı okumada şifreli biçime taşınır.
            rewritten ?: if (HomeSecrets.hasPlaintextSecrets(raw)) save(opened) else raw
        } catch (error: CredentialsUnavailableException) {
            markCredentialsLost()
            throw error
        } catch (error: Exception) {
            // Okunamayan ya da içeriği bozuk kayıt: sağlam kopya varsa ondan yüklenir
            val good = lastGood.takeIf { it.exists() } ?: throw error
            try {
                val goodRaw = JSONObject(good.readText())
                val recovered = HomeSecrets.open(goodRaw, cipher)
                load(recovered, persist = false)
                // Bozuk dosya incelenebilsin diye kenara alınır; sonraki kayıtlar sağlam hâlin üzerine yapılır
                stored.copyTo(File(stored.path + ".broken"), overwrite = true)
                save(recovered)
            } catch (locked: CredentialsUnavailableException) {
                markCredentialsLost()
                throw locked
            }
        }
        credentialsLost = false
        runCatching { lastGood.writeBackupAtomically(sealed.toString().toByteArray(Charsets.UTF_8)) }
    }

    private fun markCredentialsLost() {
        tuya = emptyMap()
        cameras = emptyMap()
        dyson = emptyMap()
        credentialsLost = true
    }

    /** Yapılandırmayı şifresini çözerek okur; dosya yoksa boş JSON döner. */
    private fun readConfig(): JSONObject =
        if (stored.exists()) HomeSecrets.open(JSONObject(stored.readText()), cipher) else JSONObject()

    /**
     * Düzenleme öncesi okur. Anahtar kaybolduysa eski dosya .locked olarak saklanır ve cihaz listeleri
     * temizlenerek yeni eklemelerle kurtarma yapılır.
     */
    private fun readConfigForEdit(): JSONObject {
        if (!stored.exists()) return JSONObject()
        val raw = JSONObject(stored.readText())
        return try {
            HomeSecrets.open(raw, cipher)
        } catch (_: CredentialsUnavailableException) {
            stored.copyTo(File(stored.path + ".locked"), overwrite = true)
            HomeSecrets.stripLocked(raw)
        }
    }

    /** Yedekleme için şifresi çözülmüş tam yapılandırma; dosya yoksa boş JSON döner. */
    internal fun exportConfig(): JSONObject = readConfig()

    /** Yazma yarıda kesilse de eski ya da yeni hâl kalır, yarım dosya kalmaz. */
    private fun save(json: JSONObject): JSONObject {
        val sealed = HomeSecrets.seal(json, cipher)
        stored.writeBackupAtomically(sealed.toString().toByteArray(Charsets.UTF_8))
        return sealed
    }

    internal fun restoreBackup(config: JSONObject) {
        val opened = try {
            HomeSecrets.open(config, cipher)
        } catch (error: CredentialsUnavailableException) {
            throw JSONException("Yedekteki akıllı ev anahtarları açılamadı").apply { initCause(error) }
        }
        val sealed = load(opened, replace = true)
        credentialsLost = false
        if (sealed != null) runCatching { lastGood.writeBackupAtomically(sealed.toString().toByteArray(Charsets.UTF_8)) }
        lastScan = 0L
        lastDysonScan = 0L
        lastCameraScan = 0L
    }

    private fun load(json: JSONObject, replace: Boolean = false, persist: Boolean = true): JSONObject? {
        // Mama kapları artık desteklenmiyor: eski dosyalardaki kayıtları atlanır, dosyadan da silinir
        val (feeders, tuyaItems) = json.deviceList("tuya").partition { it.isFeeder() }
        val nextTuya = tuyaItems.associate { t ->
            val category = t.optString("category")
            val entry = TuyaEntry(
                name = t.requiredText("name"),
                // Eski dosyalarda tip yok; kategoriden çıkarılır
                kind = t.optString("kind").let { kind -> TuyaKind.entries.firstOrNull { it.name == kind } } ?: kindOf(category),
                switchDp = t.optString("switch_dp").ifEmpty { DP_RELAY },
                device = TuyaDevice(t.requiredText("id"), t.optString("ip"), t.requiredText("local_key"), t.optString("version").ifEmpty { "3.3" }),
            )
            t.requiredText("id") to entry
        }
        val nextCameras = json.deviceList("eufy").associate { c ->
            c.requiredText("id") to CameraEntry(c.requiredText("name"), EufyCamera(c.requiredText("ip"), c.requiredText("user"), c.requiredText("password")))
        }
        val nextDyson = json.deviceList("dyson").associate { d ->
            d.requiredText("serial") to DysonEntry(
                name = d.requiredText("name"),
                device = DysonDevice(d.requiredText("serial"), d.requiredText("credential"), d.requiredText("product_type"), d.optString("ip")),
            )
        }
        if (feeders.isNotEmpty()) json.put("tuya", JSONArray(tuyaItems))
        val sealed = if (persist && (replace || feeders.isNotEmpty())) save(json) else null
        tuya = nextTuya
        cameras = nextCameras
        dyson = nextDyson
        return sealed
    }

    /** Cihazı ayar dosyasından siler; anahtarı da onunla gider. */
    fun remove(key: String) {
        if (!stored.exists()) return
        val json = readConfigForEdit()
        for ((list, id) in listOf("tuya" to "id", "dyson" to "serial", "eufy" to "id")) {
            val kept = json.optJSONArray(list).objects().filter { it.optString(id) != key }
            json.put(list, JSONArray(kept))
        }
        save(json)
        load()
    }

    /**
     * Hesaptan seçilen Tuya cihazlarını ekler; zaten ekliyse anahtarı, adresi ve tipi yenilenir
     * (yeniden bağlanma da budur). [lan] ev ağında bulunanların adresleri; bulunamayanlar sonra aranır.
     */
    fun addTuya(devices: List<TuyaAccountDevice>, lan: Map<String, TuyaLanDevice>) {
        val json = readConfigForEdit()
        val byId = json.optJSONArray("tuya").objects().associateBy { it.getString("id") }.toMutableMap()
        for (device in devices) {
            val entry = byId[device.id] ?: JSONObject().put("id", device.id).put("name", device.name)
            entry.put("local_key", device.localKey)
                .put("category", device.category)
                .put("product_id", device.productId)
                .put("kind", device.kind.name)
                .put("switch_dp", device.switchDp ?: "")
            lan[device.id]?.let { entry.put("ip", it.ip).put("version", it.version) }
            byId[device.id] = entry
        }
        json.put("tuya", JSONArray(byId.values))
        save(json)
        load()
    }

    /** Dyson cihazlarını ekler ya da parolasını yeniler; [ips] ev ağında bulunanların adresleri. */
    fun addDyson(devices: List<DysonAccountDevice>, ips: Map<String, String>) {
        val json = readConfigForEdit()
        val bySerial = json.optJSONArray("dyson").objects().associateBy { it.getString("serial") }.toMutableMap()
        for (device in devices) {
            val entry = bySerial[device.serial] ?: JSONObject().put("serial", device.serial).put("name", device.name)
            entry.put("credential", device.credential).put("product_type", device.productType)
            ips[device.serial]?.let { entry.put("ip", it) }
            bySerial[device.serial] = entry
        }
        json.put("dyson", JSONArray(bySerial.values))
        save(json)
        load()
    }

    val dysonSerials: Set<String> get() = dyson.keys

    /**
     * Kamerayı ekler; aynı P2P kimliği (ya da kimlik bilinmiyorsa aynı adres) zaten varsa adresi, kullanıcı adı
     * ve parolası yenilenir. [did] kameranın P2P kimliği; adresi değişince kamera bununla yeniden bulunur.
     */
    fun addCamera(name: String, camera: EufyCamera, user: String, password: String, did: String?) {
        val json = readConfigForEdit()
        val list = json.optJSONArray("eufy").objects().toMutableList()
        val entry = list.firstOrNull { (did != null && it.optString("did") == did) || it.optString("ip") == camera.ip }
            ?: JSONObject().put("id", "eufy-" + java.util.UUID.randomUUID().toString().take(8)).put("name", name).also { list += it }
        entry.put("ip", camera.ip).put("user", user).put("password", password)
        if (did != null) entry.put("did", did)
        json.put("eufy", JSONArray(list))
        save(json)
        load()
    }

    fun streamUrl(key: String): String? = cameras[key]?.camera?.streamUrl

    fun cameraIp(key: String): String? = cameras[key]?.camera?.ip

    internal fun hasCamera(key: String): Boolean = key in cameras

    internal fun cameraFeed(key: String): CameraFeed? = cameras[key]?.let { entry ->
        CameraFeed(entry.name, entry.camera.streamUrl, entry.camera.ip)
    }

    /** Hangi Tuya cihazlarının eklendiği; yeniden bağlanırken seçili gelirler. */
    val tuyaIds: Set<String> get() = tuya.keys

    /** Tüm cihazları sorar; cevap vermeyenler [HomeDevice.reachable] = false olarak döner. */
    fun poll(): List<HomeDevice> {
        var tuyaDevices = pollTuya(tuya)
        // Cevap vermeyen varsa adresi değişmiş olabilir: ağ dinlenir, adresi değişenler yeniden sorulur
        val unreachable = tuyaDevices.filter { !it.reachable }.map { it.key }.toSet()
        if (unreachable.isNotEmpty() && rediscover(unreachable)) {
            val again = pollTuya(tuya.filterKeys { it in unreachable }).associateBy { it.key }
            tuyaDevices = tuyaDevices.map { again[it.key] ?: it }
        }
        var purifiers = dyson.map { (key, entry) -> purifier(key, entry) { entry.device.state() } }
        val lost = purifiers.filter { !it.reachable }.map { it.key }.toSet()
        if (lost.isNotEmpty() && rediscoverDyson(lost)) {
            val again = dyson.filterKeys { it in lost }.map { (key, entry) -> purifier(key, entry) { entry.device.state() } }.associateBy { it.key }
            purifiers = purifiers.map { again[it.key] ?: it }
        }
        var cams = cameras.map { (key, entry) -> HomeDevice.Camera(key, entry.name, entry.camera.reachable()) }
        if (cams.any { !it.reachable } && rediscoverCameras()) {
            cams = cameras.map { (key, entry) -> HomeDevice.Camera(key, entry.name, entry.camera.reachable()) }
        }
        return purifiers + cams + tuyaDevices
    }

    private fun pollTuya(entries: Map<String, TuyaEntry>): List<HomeDevice> = entries.map { (key, entry) ->
        when (entry.kind) {
            TuyaKind.RELAY, TuyaKind.SWITCH -> relay(key, entry) { entry.device.status() }
            TuyaKind.STATUS -> HomeDevice.Other(key, entry.name, reachable = runCatching { entry.device.status() }.isSuccess)
        }
    }

    /** Adresi değişen cihaz bulunduysa true; ağ en fazla birkaç dakikada bir dinlenir. */
    private fun rediscover(keys: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastScan < RESCAN_MS) return false
        lastScan = now
        val found = runCatching { discovery.scan() }.getOrDefault(emptyMap())
        val json = readConfig()
        var changed = false
        json.optJSONArray("tuya").objects().filter { it.getString("id") in keys }.forEach { entry ->
            val lan = found[entry.getString("id")] ?: return@forEach
            if (lan.ip != entry.optString("ip") || lan.version != entry.optString("version")) {
                entry.put("ip", lan.ip).put("version", lan.version)
                changed = true
            }
        }
        if (changed) {
            save(json)
            load()
        }
        return changed
    }

    /** Cevap vermeyen kameraları P2P kimlikleriyle ev ağında arar; adresi değişen bulunduysa true. */
    private fun rediscoverCameras(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastCameraScan < RESCAN_MS || !stored.exists()) return false
        lastCameraScan = now
        val found = runCatching { EufyDiscovery.scan() }.getOrDefault(emptyMap())
        val json = readConfig()
        var changed = false
        json.optJSONArray("eufy").objects().forEach { entry ->
            val ip = found[entry.optString("did")] ?: return@forEach
            if (ip != entry.optString("ip")) {
                entry.put("ip", ip)
                changed = true
            }
        }
        if (changed) {
            save(json)
            load()
        }
        return changed
    }

    private fun rediscoverDyson(serials: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastDysonScan < RESCAN_MS) return false
        lastDysonScan = now
        val found = runCatching { dysonDiscovery.scan(serials) }.getOrDefault(emptyMap())
        val json = readConfig()
        var changed = false
        json.optJSONArray("dyson").objects().filter { it.getString("serial") in serials }.forEach { entry ->
            val ip = found[entry.getString("serial")] ?: return@forEach
            if (ip != entry.optString("ip")) {
                entry.put("ip", ip)
                changed = true
            }
        }
        if (changed) {
            save(json)
            load()
        }
        return changed
    }

    fun toggleRelay(device: HomeDevice.Relay, verify: Boolean = false): HomeDevice {
        val entry = tuya.getValue(device.key)
        val dp = entry.switchDp
        return relay(device.key, entry) {
            val on = !device.on
            val changed = entry.device.set(mapOf(dp to on))[dp]
            val reported = changed ?: if (verify) entry.device.status()[dp] else on
            if (verify) check(reported is Boolean)
            mapOf(dp to (reported ?: on))
        }
    }

    fun setPurifier(device: HomeDevice.Purifier, values: Map<String, String>): HomeDevice {
        val entry = dyson.getValue(device.key)
        return purifier(device.key, entry) { entry.device.set(values) }
    }

    /** Kumanda için yalnızca seçilen cihazın güncel durumunu okur ve widget ile aynı komutu gönderir. */
    internal fun togglePower(key: String): HomeDevice? {
        val keys = setOf(key)
        fun readRelay() = tuya[key]?.takeIf { it.kind != TuyaKind.STATUS }?.let { entry ->
            relay(key, entry) { entry.device.status().also { check(it[entry.switchDp] is Boolean) } }
        }
        fun readPurifier() = dyson[key]?.let { entry -> purifier(key, entry) { entry.device.state() } }

        readRelay()?.let { first ->
            val current = if (!first.reachable && rediscover(keys)) readRelay() ?: return null else first
            return if (current.reachable) toggleRelay(current, verify = true) else current
        }
        val first = readPurifier() ?: return null
        val current = if (!first.reachable && rediscoverDyson(keys)) readPurifier() ?: return null else first
        val state = current.state ?: return current
        return setPurifier(current, mapOf("fpwr" to if (state.power) "OFF" else "ON"))
    }

    private fun relay(key: String, entry: TuyaEntry, read: () -> Map<String, Any>): HomeDevice.Relay {
        val dps = runCatching(read).getOrNull()
        return HomeDevice.Relay(key, entry.name, reachable = dps != null, on = dps?.get(entry.switchDp) == true)
    }

    private fun purifier(key: String, entry: DysonEntry, read: () -> DysonState): HomeDevice.Purifier {
        val state = runCatching(read).getOrNull()
        return HomeDevice.Purifier(key, entry.name, reachable = state != null, state = state)
    }

    private class TuyaEntry(val name: String, val kind: TuyaKind, val switchDp: String, val device: TuyaDevice)

    private class DysonEntry(val name: String, val device: DysonDevice)

    private class CameraEntry(val name: String, val camera: EufyCamera)

    companion object {
        // Widget ve erişilebilirlik servisi cihazlarla ve ayar dosyasıyla aynı sıradan çalışır.
        private var instance: SmartHome? = null
        private val lock = Mutex()

        @Synchronized
        internal fun shared(context: Context): SmartHome =
            instance ?: SmartHome(context.applicationContext).also { instance = it }

        internal suspend fun <T> withLock(action: () -> T): T =
            lock.withLock { withContext(Dispatchers.IO) { action() } }

        internal suspend fun <T> withConfig(context: Context, action: SmartHome.() -> T): T = withLock {
            shared(context).run {
                load()
                action()
            }
        }

        internal fun configFile(context: Context) = File(context.filesDir, "home.json")

        private const val DP_RELAY = "1"
        private const val RESCAN_MS = 3 * 60_000L
        private val RELAY_CATEGORIES = setOf("tdq", "kg", "cz", "pc")

        private fun kindOf(category: String) = when (category) {
            in RELAY_CATEGORIES -> TuyaKind.RELAY
            else -> TuyaKind.STATUS
        }

        // Eski dosyalarda tip yok; ev ağından mama verme komutunu uygulamadıkları için kaldırıldılar
        private fun JSONObject.isFeeder() =
            optString("kind") == "FEEDER" || optString("category") == TuyaCloud.FEEDER_CATEGORY ||
                optString("product_id") in TuyaCloud.FEEDER_PRODUCTS

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).map { getJSONObject(it) }

        private fun JSONObject.deviceList(key: String): List<JSONObject> =
            if (has(key)) getJSONArray(key).objects() else emptyList()

        private fun JSONObject.requiredText(key: String): String = get(key) as? String ?: throw JSONException(key)
    }
}
