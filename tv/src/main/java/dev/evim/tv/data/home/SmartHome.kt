package dev.evim.tv.data.home

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.CredentialsUnavailableException.Reason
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
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

internal fun Exception.isHomeConfigFailure(): Boolean =
    this is CredentialsUnavailableException || this is GeneralSecurityException ||
        this is ProviderException || this is IOException || this is JSONException

internal fun Exception.isHomeCredentialLoss(): Boolean =
    this is CredentialsUnavailableException && (reason == Reason.PERMANENT || reason == Reason.INVALID_FORMAT)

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
class SmartHome internal constructor(
    private val stored: File,
    private val cipher: SecretCipher,
    private val scanTuya: () -> Map<String, TuyaLanDevice>,
    private val scanDyson: (Set<String>) -> Map<String, String>,
) {
    constructor(context: Context, cipher: SecretCipher = KeystoreCipher(HOME_KEY_ALIAS)) : this(
        configFile(context), cipher, { TuyaDiscovery(context).scan() }, { DysonDiscovery(context).scan(it) },
    )

    private val lastGood = File(stored.path + ".good")
    @Volatile private var devices = Devices()
    private val tuya get() = devices.tuya
    private val dyson get() = devices.dyson
    private val cameras get() = devices.cameras
    private var lastScan = 0L
    private var lastDysonScan = 0L
    private var lastCameraScan = 0L

    @Volatile var credentialsLost: Boolean = false
        private set

    val isConfigured: Boolean
        get() = devices.let { it.tuya.isNotEmpty() || it.dyson.isNotEmpty() || it.cameras.isNotEmpty() }

    /**
     * Kayıt okunamazsa son sağlam kopya denenir. Taşıma yazılamazsa doğrulanmış cihazlar bellekte kalır.
     */
    fun load() {
        if (!stored.exists()) {
            loadLastGood(null, null, null)
            return
        }
        var text: String? = null
        var raw: JSONObject? = null
        val config = try {
            val json = JSONObject(stored.readText().also { text = it }).also { raw = it }
            parseConfig(json)
        } catch (error: Exception) {
            if (!error.isHomeConfigFailure()) throw error
            loadLastGood(raw, text, error)
            return
        }
        publish(config.devices)
        // Taşıma hatası okuma hatası sayılmaz. Atomik yazma bitene kadar özgün dosya kalır.
        persistLoaded(config)
    }

    private fun loadLastGood(raw: JSONObject?, text: String?, primaryError: Exception?) {
        val recovered = recoverLastGood(primaryError)
        if (recovered == null) {
            if (primaryError != null) throw primaryError
            publish(Devices())
            return
        }

        val temporary = primaryError != null && primaryError !is JSONException && !primaryError.isHomeCredentialLoss()
        // Geçici hatada çalışan cihazların ya da ana dosyanın yerini eski bir kopya almaz.
        if (!temporary || !isConfigured) publish(recovered.devices)
        if (temporary) return
        bestEffortWrite {
            if (text != null) {
                val broken = if (raw == null) {
                    HomeSecrets.sealUnreadableCopy(text) { encrypt(it, recovered.preserveKey) }
                } else {
                    HomeSecrets.stripPlaintextSecrets(raw)
                }
                File(stored.path + ".broken").writeConfig(broken)
            }
            if (!recovered.needsRewrite) stored.writeConfig(recovered.raw)
            persistLoaded(recovered)
        }
    }

    private fun persistLoaded(config: Config) = bestEffortWrite {
        val sealed = if (config.needsRewrite) save(config.opened, config.preserveKey) else config.raw
        writeLastGood(sealed)
    }

    private inline fun bestEffortWrite(write: () -> Unit) {
        try {
            write()
        } catch (error: Exception) {
            if (!error.isHomeConfigFailure()) throw error
        }
    }

    private fun readLastGood(): Config? =
        if (lastGood.exists()) parseConfig(JSONObject(lastGood.readText())) else null

    private fun recoverLastGood(primaryError: Exception?): Config? {
        val recovered = try {
            readLastGood()
        } catch (backupError: Exception) {
            if (!backupError.isHomeCredentialLoss() && backupError !is JSONException) throw backupError
            if (primaryError != null && backupError !== primaryError) primaryError.addSuppressed(backupError)
            if (primaryError == null || primaryError is JSONException) {
                if (backupError.isHomeCredentialLoss()) credentialsLost = true
                throw primaryError ?: backupError
            }
            null
        }
        if (recovered != null) credentialsLost = false
        else if (primaryError?.isHomeCredentialLoss() == true) credentialsLost = true
        return recovered
    }

    private fun parseConfig(raw: JSONObject): Config {
        val opened = HomeSecrets.open(raw, cipher)
        val (devices, removedFeeders) = parseDevices(opened)
        return Config(raw, opened, devices, removedFeeders || HomeSecrets.hasPlaintextSecrets(raw))
    }

    private fun publish(next: Devices) {
        devices = next
        credentialsLost = false
    }

    /** Yapılandırmayı şifresini çözerek okur; dosya yoksa boş JSON döner. */
    private fun readConfig(): JSONObject =
        if (stored.exists()) HomeSecrets.open(JSONObject(stored.readText()), cipher) else JSONObject()

    /**
     * Düzenleme öncesi okur. Anahtar kaybolduysa eski dosya .locked olarak saklanır ve cihaz listeleri
     * temizlenerek yeni eklemelerle kurtarma yapılır.
     */
    private fun readConfigForEdit(allowReset: Boolean = false): Pair<JSONObject, Boolean> {
        val source = if (stored.exists()) stored else lastGood
        if (!source.exists()) return JSONObject() to false
        val raw = JSONObject(source.readText())
        return try {
            val opened = HomeSecrets.open(raw, cipher)
            credentialsLost = false
            opened to HomeSecrets.hasSealedSecrets(raw)
        } catch (error: CredentialsUnavailableException) {
            if (!error.isHomeCredentialLoss()) throw error
            val recovered = if (source == stored) recoverLastGood(error) else {
                credentialsLost = true
                null
            }
            if (recovered == null && !allowReset) throw error
            File(stored.path + ".locked").writeConfig(HomeSecrets.stripPlaintextSecrets(raw))
            if (recovered != null) recovered.opened to recovered.preserveKey else HomeSecrets.stripLocked(raw) to false
        }
    }

    private fun File.writeConfig(json: JSONObject) = writeBackupAtomically(json.toString().toByteArray(Charsets.UTF_8))

    private fun writeLastGood(sealed: JSONObject) {
        runCatching { lastGood.writeConfig(sealed) }
    }

    /** Yedekleme için şifresi çözülmüş tam yapılandırma; dosya yoksa boş JSON döner. */
    internal fun exportConfig(): JSONObject = readConfig()

    /** Yazma yarıda kesilse de eski ya da yeni hâl kalır, yarım dosya kalmaz. */
    private fun save(json: JSONObject, preserveKey: Boolean): JSONObject {
        val sealed = HomeSecrets.seal(json) { encrypt(it, preserveKey) }
        stored.writeConfig(sealed)
        return sealed
    }

    // Yazma tamamlanana kadar diskteki okunabilir kayıt aynı anahtara bağlı kalır.
    private fun encrypt(plain: ByteArray, preserveKey: Boolean): ByteArray =
        if (cipher is KeystoreCipher) cipher.encrypt(plain, allowKeyReplacement = !preserveKey && !hasRecoverableSecrets())
        else cipher.encrypt(plain)

    private fun saveAndPublish(json: JSONObject, preserveKey: Boolean) {
        val (next, _) = parseDevices(json)
        val sealed = save(json, preserveKey)
        publish(next)
        writeLastGood(sealed)
    }

    internal fun restoreBackup(config: JSONObject) {
        val opened = try {
            HomeSecrets.open(config, cipher)
        } catch (error: CredentialsUnavailableException) {
            throw JSONException("Yedekteki akıllı ev anahtarları açılamadı").apply { initCause(error) }
        }
        saveAndPublish(opened, HomeSecrets.hasSealedSecrets(config))
        lastScan = 0L
        lastDysonScan = 0L
        lastCameraScan = 0L
    }

    internal fun hasRecoverableSecrets(): Boolean = stored.hasRecoverableSecrets() || lastGood.hasRecoverableSecrets()

    private fun File.hasRecoverableSecrets(): Boolean {
        if (!exists()) return false
        return try {
            val raw = JSONObject(readText())
            if (!HomeSecrets.hasSealedSecrets(raw)) return false
            HomeSecrets.open(raw, cipher)
            true
        } catch (error: CredentialsUnavailableException) {
            error.reason == Reason.TEMPORARY
        } catch (_: JSONException) {
            false
        } catch (_: ProviderException) {
            true
        } catch (_: GeneralSecurityException) {
            true
        }
    }

    private fun parseDevices(json: JSONObject): Pair<Devices, Boolean> {
        // Mama kapları artık desteklenmiyor; eski kayıtlar atlanır ve yazımda dosyadan çıkarılır.
        val (feeders, tuyaItems) = json.deviceList("tuya").partition { it.isFeeder() }
        val nextTuya = tuyaItems.associate { t ->
            val category = t.optString("category")
            val id = t.requiredText("id")
            val ip = t.optString("ip")
            val version = t.optString("version").ifEmpty { "3.3" }
            val entry = TuyaEntry(
                name = t.requiredText("name"),
                // Eski dosyalarda tip yok; kategoriden çıkarılır
                kind = t.optString("kind").let { kind -> TuyaKind.entries.firstOrNull { it.name == kind } } ?: kindOf(category),
                switchDp = t.optString("switch_dp").ifEmpty { DP_RELAY },
                ip = ip,
                device = TuyaDevice(id, ip, t.requiredText("local_key"), version),
            )
            id to entry
        }
        val nextCameras = json.deviceList("eufy").associate { c ->
            c.requiredText("id") to CameraEntry(
                c.requiredText("name"),
                c.optString("did"),
                EufyCamera(c.requiredText("ip"), c.requiredText("user"), c.requiredText("password")),
            )
        }
        val nextDyson = json.deviceList("dyson").associate { d ->
            val serial = d.requiredText("serial")
            val ip = d.optString("ip")
            serial to DysonEntry(
                name = d.requiredText("name"),
                ip = ip,
                device = DysonDevice(serial, d.requiredText("credential"), d.requiredText("product_type"), ip),
            )
        }
        if (feeders.isNotEmpty()) json.put("tuya", JSONArray(tuyaItems))
        return Devices(nextTuya, nextDyson, nextCameras) to feeders.isNotEmpty()
    }

    /** Cihazı ayar dosyasından siler; anahtarı da onunla gider. */
    fun remove(key: String) {
        if (!stored.exists() && !lastGood.exists()) return
        val (json, preserveKey) = readConfigForEdit()
        for ((list, id) in listOf("tuya" to "id", "dyson" to "serial", "eufy" to "id")) {
            val kept = json.optJSONArray(list).objects().filter { it.optString(id) != key }
            json.put(list, JSONArray(kept))
        }
        saveAndPublish(json, preserveKey)
    }

    /**
     * Hesaptan seçilen Tuya cihazlarını ekler; zaten ekliyse anahtarı, adresi ve tipi yenilenir
     * (yeniden bağlanma da budur). [lan] ev ağında bulunanların adresleri; bulunamayanlar sonra aranır.
     */
    fun addTuya(devices: List<TuyaAccountDevice>, lan: Map<String, TuyaLanDevice>) {
        val (json, preserveKey) = readConfigForEdit(allowReset = true)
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
        saveAndPublish(json, preserveKey)
    }

    /** Dyson cihazlarını ekler ya da parolasını yeniler; [ips] ev ağında bulunanların adresleri. */
    fun addDyson(devices: List<DysonAccountDevice>, ips: Map<String, String>) {
        val (json, preserveKey) = readConfigForEdit(allowReset = true)
        val bySerial = json.optJSONArray("dyson").objects().associateBy { it.getString("serial") }.toMutableMap()
        for (device in devices) {
            val entry = bySerial[device.serial] ?: JSONObject().put("serial", device.serial).put("name", device.name)
            entry.put("credential", device.credential).put("product_type", device.productType)
            ips[device.serial]?.let { entry.put("ip", it) }
            bySerial[device.serial] = entry
        }
        json.put("dyson", JSONArray(bySerial.values))
        saveAndPublish(json, preserveKey)
    }

    val dysonSerials: Set<String> get() = dyson.keys

    /**
     * Kamerayı ekler; aynı P2P kimliği (ya da kimlik bilinmiyorsa aynı adres) zaten varsa adresi, kullanıcı adı
     * ve parolası yenilenir. [did] kameranın P2P kimliği; adresi değişince kamera bununla yeniden bulunur.
     */
    fun addCamera(name: String, camera: EufyCamera, user: String, password: String, did: String?) {
        val (json, preserveKey) = readConfigForEdit(allowReset = true)
        val list = json.optJSONArray("eufy").objects().toMutableList()
        val entry = list.firstOrNull { (did != null && it.optString("did") == did) || it.optString("ip") == camera.ip }
            ?: JSONObject().put("id", "eufy-" + java.util.UUID.randomUUID().toString().take(8)).put("name", name).also { list += it }
        entry.put("ip", camera.ip).put("user", user).put("password", password)
        if (did != null) entry.put("did", did)
        json.put("eufy", JSONArray(list))
        saveAndPublish(json, preserveKey)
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
        if (credentialsLost) {
            try {
                load()
            } catch (error: Exception) {
                if (!error.isHomeConfigFailure()) throw error
            }
        }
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
        val found = runCatching { scanTuya() }.getOrDefault(emptyMap())
        val changes = found.filter { (id, lan) ->
            id in keys && tuya[id]?.let { lan.ip != it.ip } == true
        }
        if (changes.isEmpty()) return false
        devices = devices.copy(tuya = tuya.mapValues { (id, entry) ->
            val lan = changes[id] ?: return@mapValues entry
            entry.copy(ip = lan.ip, device = entry.device.withAddress(lan.ip, lan.version))
        })
        updateDiscoveredAddresses("tuya") { entry ->
            val lan = changes[entry.getString("id")] ?: return@updateDiscoveredAddresses false
            if (!entry.updateIp(lan.ip)) return@updateDiscoveredAddresses false
            entry.put("version", lan.version)
            true
        }
        return true
    }

    /** Cevap vermeyen kameraları P2P kimlikleriyle ev ağında arar; adresi değişen bulunduysa true. */
    private fun rediscoverCameras(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastCameraScan < RESCAN_MS || !stored.exists()) return false
        lastCameraScan = now
        val found = runCatching { EufyDiscovery.scan() }.getOrDefault(emptyMap())
        val changes = cameras.values.mapNotNull { entry ->
            found[entry.did]?.takeIf { it != entry.camera.ip }?.let { entry.did to it }
        }.toMap()
        if (changes.isEmpty()) return false
        devices = devices.copy(cameras = cameras.mapValues { (_, entry) ->
            val ip = changes[entry.did] ?: return@mapValues entry
            entry.copy(camera = entry.camera.withAddress(ip))
        })
        updateDiscoveredAddresses("eufy") { entry ->
            entry.updateIp(changes[entry.optString("did")])
        }
        return true
    }

    private fun rediscoverDyson(serials: Set<String>): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastDysonScan < RESCAN_MS) return false
        lastDysonScan = now
        val found = runCatching { scanDyson(serials) }.getOrDefault(emptyMap())
        val changes = found.filter { (serial, ip) ->
            serial in serials && dyson[serial]?.let { ip != it.ip } == true
        }
        if (changes.isEmpty()) return false
        devices = devices.copy(dyson = dyson.mapValues { (serial, entry) ->
            val ip = changes[serial] ?: return@mapValues entry
            entry.copy(ip = ip, device = entry.device.withAddress(ip))
        })
        updateDiscoveredAddresses("dyson") { entry ->
            entry.updateIp(changes[entry.getString("serial")])
        }
        return true
    }

    private fun JSONObject.updateIp(ip: String?): Boolean {
        if (ip == null || ip == optString("ip")) return false
        put("ip", ip)
        return true
    }

    private fun updateDiscoveredAddresses(section: String, update: (JSONObject) -> Boolean) = bestEffortWrite {
        if (stored.exists()) {
            val raw = JSONObject(stored.readText())
            var changed = false
            for (entry in raw.deviceList(section)) {
                if (update(entry)) changed = true
            }
            if (!changed) return@bestEffortWrite
            val config = parseConfig(raw)
            credentialsLost = false
            // Adresler şifreli alanın dışında; mevcut şifreli alan aynı kalabilir.
            val sealed = if (config.needsRewrite) save(config.opened, config.preserveKey) else raw.also { stored.writeConfig(it) }
            writeLastGood(sealed)
        }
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

    private class Config(val raw: JSONObject, val opened: JSONObject, val devices: Devices, val needsRewrite: Boolean) {
        val preserveKey get() = HomeSecrets.hasSealedSecrets(raw)
    }

    private data class Devices(
        val tuya: Map<String, TuyaEntry> = emptyMap(),
        val dyson: Map<String, DysonEntry> = emptyMap(),
        val cameras: Map<String, CameraEntry> = emptyMap(),
    )

    private data class TuyaEntry(
        val name: String,
        val kind: TuyaKind,
        val switchDp: String,
        val ip: String,
        val device: TuyaDevice,
    )

    private data class DysonEntry(val name: String, val ip: String, val device: DysonDevice)

    private data class CameraEntry(val name: String, val did: String, val camera: EufyCamera)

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
