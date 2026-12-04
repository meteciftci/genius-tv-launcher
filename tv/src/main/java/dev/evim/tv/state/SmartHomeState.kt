package dev.evim.tv.state

import android.app.Application
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.BuildConfig
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.homeEditMessage
import dev.evim.tv.data.home.CameraFeed
import dev.evim.tv.data.home.DysonAccountDevice
import dev.evim.tv.data.home.DysonChallenge
import dev.evim.tv.data.home.DysonCloud
import dev.evim.tv.data.home.DysonDiscovery
import dev.evim.tv.data.home.EufyCamera
import dev.evim.tv.data.home.EufyDiscovery
import dev.evim.tv.data.home.HomeDevice
import dev.evim.tv.data.home.SmartHome
import dev.evim.tv.data.home.TuyaAccountDevice
import dev.evim.tv.data.home.TuyaCloud
import dev.evim.tv.data.home.TuyaDiscovery
import dev.evim.tv.data.home.TuyaLanDevice
import dev.evim.tv.data.home.TuyaSession
import dev.evim.tv.data.home.isHomeConfigFailure
import dev.evim.tv.data.home.withName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SmartHomeState(
    private val app: Application,
    private val scope: CoroutineScope,
    private val prefs: LauncherPrefs,
    private val isRemoteEnabled: () -> Boolean,
) {
    // Lite sürümde akıllı ev nesneleri hiç oluşturulmaz
    private val home by lazy { SmartHome.shared(app) }
    private val tuyaCloud by lazy { TuyaCloud(BuildConfig.TUYA_CLIENT_ID, BuildConfig.TUYA_SCHEMA) }
    private val tuyaDiscovery by lazy { TuyaDiscovery(app) }
    private val dysonDiscovery by lazy { DysonDiscovery(app) }

    var homeDevices by mutableStateOf<List<HomeDevice>>(emptyList())
        private set
    var homeConfigured by mutableStateOf(false)
        private set
    var homeCredentialsLost by mutableStateOf(false)
        private set
    private var homeJob: Job? = null
    private var homeVisible = false
    private var remoteHomeUntil = 0L

    /** Ekran görünürken veya telefon durum sorarken cihaz durumlarını düzenli yeniler. */
    fun startHomeUpdates() {
        if (!BuildConfig.SMART_HOME) return
        homeVisible = true
        startHomePolling()
    }

    private fun startHomePolling() {
        homeJob?.cancel()
        homeJob = scope.launch {
            var reload = true
            while (isActive && (homeVisible || remoteHomeActive())) {
                if (reload || !homeConfigured) {
                    homeConfigured = homeIo {
                        runCatching { home.load() }
                        home.isConfigured
                    }
                    reload = false
                }
                homeDevices = if (homeConfigured) present(homeIo { home.poll() }) else emptyList()
                homeConfigured = home.isConfigured
                homeCredentialsLost = home.credentialsLost
                delay(HOME_REFRESH_MS)
            }
        }
    }

    fun stopHomeUpdates() {
        homeVisible = false
        if (!remoteHomeActive()) homeJob?.cancel()
    }

    private fun remoteHomeActive() = isRemoteEnabled() && SystemClock.elapsedRealtime() < remoteHomeUntil

    fun remoteRelays(): List<HomeDevice.Relay> {
        remoteHomeUntil = SystemClock.elapsedRealtime() + 2 * HOME_REFRESH_MS
        if (homeJob?.isActive != true) startHomePolling()
        return homeDevices.filterIsInstance<HomeDevice.Relay>()
    }

    fun toggleRelay(device: HomeDevice.Relay) = updateDevice { home.toggleRelay(device) }

    suspend fun setRemoteRelay(key: String, on: Boolean): HomeDevice.Relay? {
        val device = homeDevices.filterIsInstance<HomeDevice.Relay>().firstOrNull { it.key == key } ?: return null
        // Tuşun istediği durumu gönder; telefondaki liste arada eski kalmış olabilir.
        return applyDeviceUpdate { home.toggleRelay(device.copy(on = !on)) } as? HomeDevice.Relay
    }

    fun setPurifier(device: HomeDevice.Purifier, values: Map<String, String>) = updateDevice { home.setPurifier(device, values) }

    private fun updateDevice(action: () -> HomeDevice) {
        scope.launch {
            try {
                applyDeviceUpdate(action)
            } catch (_: NoSuchElementException) {
                // Cihaz komut gönderilmeden önce listeden kaldırılmış olabilir.
            }
        }
    }

    private suspend fun applyDeviceUpdate(action: () -> HomeDevice): HomeDevice {
        val updated = present(listOf(homeIo(action))).single()
        homeDevices = homeDevices.map { if (it.key == updated.key) updated else it }
        return updated
    }

    /** Cihazı widget sırasında [delta] kadar kaydırır (-1 yukarı, +1 aşağı). */
    fun moveDevice(device: HomeDevice, delta: Int) {
        val keys = homeDevices.map { it.key }.toMutableList()
        val from = keys.indexOf(device.key)
        val to = (from + delta).coerceIn(0, keys.lastIndex)
        if (from < 0 || from == to) return
        keys.add(to, keys.removeAt(from))
        prefs.deviceOrder = keys
        homeDevices = present(homeDevices)
    }

    fun removeDevice(device: HomeDevice, onDone: () -> Unit) {
        scope.launch {
            try {
                editHome { home.remove(device.key) }
            } catch (error: Exception) {
                Toast.makeText(app, error.homeEditMessage(homeCredentialsLost), Toast.LENGTH_SHORT).show()
                return@launch
            }
            prefs.forgetDevice(device.key)
            homeDevices = homeDevices.filter { it.key != device.key }
            homeConfigured = home.isConfigured
            homeCredentialsLost = home.credentialsLost
            onDone()
        }
    }

    /** İstemci kimliği local.properties'te yoksa Tuya ile ekleme kapalıdır. */
    val tuyaAvailable: Boolean get() = BuildConfig.TUYA_CLIENT_ID.isNotEmpty()

    val tuyaUserCode: String get() = prefs.tuyaUserCode

    /** QR girişini başlatır; okutulacak QR içeriği ve beklenecek jeton döner. */
    suspend fun tuyaStartLogin(userCode: String): Pair<String, String> = withContext(Dispatchers.IO) {
        val token = tuyaCloud.startLogin(userCode)
        prefs.tuyaUserCode = userCode
        tuyaCloud.qrContent(token) to token
    }

    /** Kullanıcı uygulamada onaylayana kadar bekler; süre dolarsa null. */
    suspend fun tuyaAwaitLogin(token: String, userCode: String): TuyaSession? = withContext(Dispatchers.IO) {
        repeat(TUYA_LOGIN_POLLS) {
            runCatching { tuyaCloud.loginResult(token, userCode) }.getOrNull()?.let { return@withContext it }
            delay(2_000)
        }
        null
    }

    /** Hesaptaki cihazlar ve ev ağında duyulanlar; ikisi aynı anda yapılır. */
    suspend fun tuyaCandidates(session: TuyaSession): Pair<List<TuyaAccountDevice>, Map<String, TuyaLanDevice>> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val lan = async { runCatching { tuyaDiscovery.scan() }.getOrDefault(emptyMap()) }
                val devices = tuyaCloud.devices(session)
                devices to lan.await()
            }
        }

    val tuyaAddedIds: Set<String> get() = home.tuyaIds

    suspend fun addTuya(devices: List<TuyaAccountDevice>, lan: Map<String, TuyaLanDevice>) {
        editHome { home.addTuya(devices, lan) }
        homeConfigured = home.isConfigured
        homeCredentialsLost = home.credentialsLost
        startHomeUpdates()
    }

    suspend fun dysonRequestCode(email: String, country: String): DysonChallenge =
        withContext(Dispatchers.IO) { DysonCloud.requestCode(email, country) }

    /** Giriş ve ev ağı taraması; ağda bulunan cihazların adresleriyle döner. */
    suspend fun dysonVerify(challenge: DysonChallenge, code: String, password: String): Pair<List<DysonAccountDevice>, Map<String, String>> =
        withContext(Dispatchers.IO) {
            val devices = DysonCloud.verify(challenge, code, password)
            devices to dysonScan(devices)
        }

    suspend fun dysonFromSticker(ssid: String, password: String): Pair<List<DysonAccountDevice>, Map<String, String>>? =
        withContext(Dispatchers.IO) {
            val device = DysonCloud.fromSticker(ssid, password) ?: return@withContext null
            listOf(device) to dysonScan(listOf(device))
        }

    private fun dysonScan(devices: List<DysonAccountDevice>) =
        runCatching { dysonDiscovery.scan(devices.map { it.serial }.toSet()) }.getOrDefault(emptyMap())

    val dysonAddedSerials: Set<String> get() = home.dysonSerials

    /**
     * Kamerayı ekler. [ip] verilmezse ev ağında Eufy kameraları aranır ve kullanıcı adı ile parolayı kabul eden
     * ilki alınır; hiç kamera bulunamazsa UNREACHABLE döner ve arayüz adresi sorar.
     */
    suspend fun addCamera(name: String, ip: String?, user: String, password: String): EufyCamera.Check = withContext(Dispatchers.IO) {
        val found = runCatching { EufyDiscovery.scan() }.getOrDefault(emptyMap())
        val candidates = if (ip != null) listOf(found.entries.firstOrNull { it.value == ip }?.key to ip) else found.map { it.key to it.value }
        var result = EufyCamera.Check.UNREACHABLE
        for ((did, address) in candidates) {
            val camera = EufyCamera(address, user, password)
            val check = camera.check()
            if (check == EufyCamera.Check.OK) {
                editHome { home.addCamera(name, camera, user, password, did) }
                withContext(Dispatchers.Main) {
                    homeConfigured = home.isConfigured
                    homeCredentialsLost = home.credentialsLost
                    startHomeUpdates()
                }
                return@withContext check
            }
            // Birden çok kamera varsa en anlamlı hata gösterilir: parola reddi, yayın yok, cevap yok
            if (check == EufyCamera.Check.WRONG_LOGIN || result == EufyCamera.Check.UNREACHABLE) result = check
        }
        result
    }

    fun cameraStream(device: HomeDevice.Camera): String? = home.streamUrl(device.key)

    fun cameraIp(device: HomeDevice.Camera): String? = home.cameraIp(device.key)

    /** Canlı yayın için cihaz listesinin ağ yoklamasını beklemeye gerek yok. */
    internal suspend fun cameraShortcut(key: String): CameraFeed? {
        val feed = home.cameraFeed(key) ?: SmartHome.withConfig(app) { cameraFeed(key) } ?: return null
        return prefs.deviceName(key)?.let { feed.copy(name = it) } ?: feed
    }

    suspend fun addDyson(devices: List<DysonAccountDevice>, ips: Map<String, String>) {
        editHome { home.addDyson(devices, ips) }
        homeConfigured = home.isConfigured
        homeCredentialsLost = home.credentialsLost
        startHomeUpdates()
    }

    /** Boş ad verilirse cihazın kendi adına döner. */
    fun renameDevice(device: HomeDevice, name: String?) {
        prefs.setDeviceName(device.key, name)
        // Kendi adı bir sonraki yoklamada geri gelir; o zamana kadar listedeki ad kalsın
        homeDevices = present(homeDevices)
        if (name.isNullOrBlank()) startHomeUpdates()
    }

    fun hasCustomName(device: HomeDevice) = prefs.deviceName(device.key) != null

    /** Kullanıcının sırasını ve verdiği adları uygular. */
    private fun present(devices: List<HomeDevice>): List<HomeDevice> {
        val order = prefs.deviceOrder
        // Sıralanmamış yeni cihazlar sona, geldikleri sırayla eklenir
        return devices
            .sortedBy { order.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }
            .map { device -> prefs.deviceName(device.key)?.let(device::withName) ?: device }
    }

    private suspend fun <T> homeIo(block: () -> T): T = SmartHome.withLock(block)

    private suspend fun editHome(block: () -> Unit) {
        try {
            homeIo(block)
        } catch (error: Exception) {
            if (error.isHomeConfigFailure()) {
                withContext(Dispatchers.Main) { homeCredentialsLost = home.credentialsLost }
            }
            throw error
        }
    }

    fun refreshAfterRestore(restoreHome: Boolean) {
        if (restoreHome) {
            homeDevices = emptyList()
            homeCredentialsLost = home.credentialsLost
        }
        startHomeUpdates()
    }

    private companion object {
        const val HOME_REFRESH_MS = 15_000L
        // 2 saniyede bir, 3 dakika
        const val TUYA_LOGIN_POLLS = 90
    }
}
