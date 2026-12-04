package dev.evim.tv

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dadb.AdbAuthException
import dadb.AdbConnectException
import dev.evim.tv.data.AppRepository
import dev.evim.tv.data.AppUpdate
import dev.evim.tv.data.Backup
import dev.evim.tv.data.BackupSnapshot
import dev.evim.tv.data.CacheClearUnsupportedException
import dev.evim.tv.data.CredentialsUnavailableException
import dev.evim.tv.data.UpdateException
import dev.evim.tv.data.Updater
import dev.evim.tv.data.City
import dev.evim.tv.data.DemoMode
import dev.evim.tv.data.HomeSwitch
import dev.evim.tv.data.HomeSwitchBlockedException
import dev.evim.tv.data.LegacyApp
import dev.evim.tv.data.AdbState
import dev.evim.tv.data.CleanupApp
import dev.evim.tv.data.Setup
import dev.evim.tv.data.SetupJournalException
import dev.evim.tv.data.SwitchCheck
import dev.evim.tv.data.Forecast
import dev.evim.tv.data.LauncherApp
import dev.evim.tv.data.KeyTarget
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.LocalAdb
import dev.evim.tv.data.FILES_APP
import dev.evim.tv.data.PinCheck
import dev.evim.tv.data.PinLock
import dev.evim.tv.data.RamInfo
import dev.evim.tv.data.PhoneRemote
import dev.evim.tv.data.RemoteKeys
import dev.evim.tv.data.SleepTimer
import dev.evim.tv.data.SystemStatus
import dev.evim.tv.data.Weather
import dev.evim.tv.data.WeatherClient
import dev.evim.tv.data.home.CameraFeed
import dev.evim.tv.data.home.HomeDevice
import dev.evim.tv.data.home.SmartHome
import dev.evim.tv.data.home.DysonAccountDevice
import dev.evim.tv.data.home.DysonChallenge
import dev.evim.tv.data.home.DysonCloud
import dev.evim.tv.data.home.DysonDiscovery
import dev.evim.tv.data.home.EufyCamera
import dev.evim.tv.data.home.EufyDiscovery
import dev.evim.tv.data.home.TuyaAccountDevice
import dev.evim.tv.data.home.TuyaCloud
import dev.evim.tv.data.home.TuyaDiscovery
import dev.evim.tv.data.home.TuyaLanDevice
import dev.evim.tv.data.home.TuyaSession
import dev.evim.tv.data.home.isHomeConfigFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import dev.evim.tv.data.home.withName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.SocketTimeoutException

@StringRes
internal fun Exception.homeEditMessage(): Int = when {
    this is CredentialsUnavailableException && reason == CredentialsUnavailableException.Reason.PERMANENT ->
        R.string.home_credentials_lost
    isHomeConfigFailure() -> R.string.action_failed
    else -> throw this
}

/** Dil değişince de doğru görünsün diye metin değil kaynak kimliği tutulur. */
class RamMessage(@StringRes val text: Int, vararg val args: Any)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AppRepository(app)
    private val prefs = LauncherPrefs(app)
    internal val backup by lazy { Backup(app) }
    private val sleepTimer = SleepTimer(app, prefs)
    var sleepTimerEndMillis by mutableLongStateOf(prefs.sleepTimerEndMillis)
        private set
    private val sleepTimerObserver = prefs.observeSleepTimer { sleepTimerEndMillis = it }
    // Lite sürümde akıllı ev nesneleri hiç oluşturulmaz
    private val home by lazy { SmartHome.shared(app) }
    private val homeSwitch = HomeSwitch(app)
    private val legacy = LegacyApp(app)

    /** Eski adıyla (dev.evim.tv) kurulu sürüm hâlâ TV'de; ana ekran devralmayı önerir. "Sonra" denince bu açılışta bir daha sorulmaz. */
    var legacyInstalled by mutableStateOf(false)
        private set
    private var legacyDismissed by mutableStateOf(false)
    val showLegacyTakeover: Boolean get() = legacyInstalled && !legacyDismissed

    fun dismissLegacy() {
        legacyDismissed = true
    }

    /** Home eskisindeyse alır ve eskisini kaldırır; hata olursa metni döner. */
    suspend fun takeOverLegacy(): Int? {
        val error = runCatching { withContext(Dispatchers.IO) { legacy.takeOver() } }.exceptionOrNull()
        legacyInstalled = legacy.installed
        geniusIsHome = homeSwitch.isGeniusHome
        return error?.let(::errorText)
    }
    private val setup = Setup(app)
    private val remoteKeys = RemoteKeys(app)
    private val adb = LocalAdb(app)
    private val updater = Updater(app)
    private val tuyaCloud by lazy { TuyaCloud(BuildConfig.TUYA_CLIENT_ID, BuildConfig.TUYA_SCHEMA) }
    private val tuyaDiscovery by lazy { TuyaDiscovery(app) }
    private val dysonDiscovery by lazy { DysonDiscovery(app) }
    private var installed: List<LauncherApp> = emptyList()
    private var refreshAppsJob: Job? = null

    var apps by mutableStateOf<List<LauncherApp>>(emptyList())
        private set
    internal var visibleApps by mutableStateOf<List<LauncherApp>>(emptyList())
        private set
    var hiddenApps by mutableStateOf<List<LauncherApp>>(emptyList())
        private set
    var kidsModeEnabled by mutableStateOf(prefs.kidsModeEnabled)
        private set
    internal val kidsAllowedApps: Set<String> get() = prefs.kidsAllowedApps
    internal val kidsModeCandidates: List<LauncherApp>
        get() = visibleApps.filter { prefs.canAllowInKidsMode(it.packageName) }

    /** Kumandada başka işe atanmış tuşlar (tuş kodu → iş). */
    var keyMappings by mutableStateOf(remoteKeys.mappings)
        private set

    /** Kumanda tuşuyla istenen kilitli uygulama ya da Dosyalar; ana ekran açar, PIN gerekiyorsa sorar. */
    var openRequest by mutableStateOf<String?>(null)

    /** Açılırken PIN sorulan kartların paket adları. */
    var lockedApps by mutableStateOf(prefs.locked)
        private set

    /** PIN belirlenmişse kilitli kartlar ve Genius ayarları PIN ister. */
    var hasPin by mutableStateOf(prefs.pinHash != null)
        private set
    private var pinFailures = 0
    private var pinBlockedUntil = 0L
    var ram by mutableStateOf(RamInfo(0f, 0))
        private set
    var status by mutableStateOf(SystemStatus(wifiLevel = null, bluetoothOn = false))
        private set
    /** Boşalt düğmesinde geçici olarak gösterilen durum ("+72 MB" gibi); null ise düğme normal. */
    var ramMessage by mutableStateOf<RamMessage?>(null)
        private set
    private var freeRamJob: Job? = null
    var forecast by mutableStateOf<Forecast?>(null)
        private set
    val weather: Weather? get() = forecast?.current
    var city by mutableStateOf(prefs.city)
        private set
    var citySearchResults by mutableStateOf<List<City>>(emptyList())
        private set
    var citySearching by mutableStateOf(false)
        private set

    /** Home tuşu Genius Launcher'ı mı açıyor; ekrana dönülünce yenilenir. */
    var geniusIsHome by mutableStateOf(false)
        private set

    /** Home tuşuna her basışta artar; ana ekran açık panelleri kapatıp başa döner. */
    var homePresses by mutableIntStateOf(0)
        private set
    var widgetLimit by mutableStateOf(prefs.widgetLimit)
        private set

    fun changeWidgetLimit(limit: Int) {
        prefs.widgetLimit = limit
        widgetLimit = limit
    }

    /** İlk açılışta kurulum sihirbazı kendiliğinden gösterilir. */
    var setupPending by mutableStateOf(!prefs.setupShown)
        private set

    var homeDevices by mutableStateOf<List<HomeDevice>>(emptyList())
        private set
    var homeConfigured by mutableStateOf(false)
        private set
    var homeCredentialsLost by mutableStateOf(false)
        private set
    private var homeJob: Job? = null
    private var homeVisible = false
    private var remoteHomeUntil = 0L

    private var weatherJob: Job? = null
    private var searchJob: Job? = null

    init {
        runCatching { sleepTimer.restoreOnStart() }
            .onFailure { Log.w("SleepTimer", "Uyku zamanlayıcısı geri getirilemedi", it) }
        startWeatherUpdates()
        viewModelScope.launch(Dispatchers.IO) {
            while (true) {
                runCatching { repo.keepAdbAuthorized() }
                delay(ADB_KEEPALIVE_MS)
            }
        }
        // Günde üç kez yeni sürüm var mı diye bakılır; açılışta ağın gelmesi için biraz beklenir
        viewModelScope.launch {
            delay(UPDATE_FIRST_CHECK_MS)
            while (true) {
                runCatching { withContext(Dispatchers.IO) { updater.latest() } }.onSuccess { update = it }
                delay(UPDATE_CHECK_MS)
            }
        }
    }

    val appVersion: String get() = updater.currentVersion

    /** Yeni sürüm varsa ayarlarda ve yoksayılmadıysa ana ekrandaki kartta gösterilir. */
    var update by mutableStateOf<AppUpdate?>(null)
        private set
    private var ignoredUpdate by mutableStateOf(prefs.ignoredUpdate)

    /** Ana ekranda kartı gösterilecek sürüm. */
    val updateNotice: AppUpdate? get() = update?.takeIf { it.version != ignoredUpdate }

    fun ignoreUpdate(target: AppUpdate) {
        prefs.ignoredUpdate = target.version
        ignoredUpdate = target.version
    }

    /** Ayarlardaki "Güncellemeleri denetle": yeni sürüm varsa onu döner, ağ hatasında hata metni. */
    suspend fun checkUpdate(): Result<AppUpdate?> =
        runCatching { withContext(Dispatchers.IO) { updater.latest() } }.onSuccess { update = it }

    /**
     * İndirir, doğrular ve kurar. Kurulum başarılıysa launcher kapanıp yeniden açılır, bu fonksiyon dönmez;
     * dönerse hata metniyle döner.
     */
    suspend fun installUpdate(target: AppUpdate, onProgress: (Float) -> Unit): Int =
        runCatching {
            withContext(Dispatchers.IO) {
                // Denetim saatlerce önce yapılmış olabilir; bu arada çıkan daha yeni sürüm kurulsun
                val latest = runCatching { updater.latest() }.getOrNull() ?: target
                val apk = updater.download(latest) { p -> viewModelScope.launch { onProgress(p) } }
                updater.install(apk)
            }
        }.exceptionOrNull().let { error ->
            when {
                error == null -> R.string.update_failed
                error is UpdateException && error.reason == UpdateException.Reason.CORRUPT -> R.string.update_corrupt
                error is UpdateException -> R.string.update_network
                else -> errorText(error)
            }
        }

    fun homePressed() {
        homePresses++
    }

    /** README ekran görüntüleri için örnek veriye geçer; süreç kapanana kadar sürer, ayar yazılmaz. */
    fun enterDemo() {
        DemoMode.enabled = true
        city = DemoMode.CITY
        forecast = null
        startWeatherUpdates()
        refresh()
    }

    fun selectCity(selected: City) {
        prefs.city = selected
        city = selected
        forecast = null
        startWeatherUpdates()
    }

    /** Kumandayla yazarken her harfte istek atmamak için kısa bir bekleme ile arar. */
    fun searchCity(query: String) {
        searchJob?.cancel()
        if (query.trim().length < 2) {
            citySearchResults = emptyList()
            citySearching = false
            return
        }
        searchJob = viewModelScope.launch {
            delay(400)
            citySearching = true
            citySearchResults = runCatching { withContext(Dispatchers.IO) { WeatherClient.searchCities(query) } }
                .getOrDefault(emptyList())
            citySearching = false
        }
    }

    private fun startWeatherUpdates() {
        weatherJob?.cancel()
        weatherJob = viewModelScope.launch {
            while (true) {
                forecast = runCatching { withContext(Dispatchers.IO) { WeatherClient.fetch(city) } }
                    .getOrDefault(forecast)
                delay(WEATHER_REFRESH_MS)
            }
        }
    }

    /** Ekran görünürken veya telefon durum sorarken cihaz durumlarını düzenli yeniler. */
    fun startHomeUpdates() {
        if (!BuildConfig.SMART_HOME) return
        homeVisible = true
        startHomePolling()
    }

    private fun startHomePolling() {
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            homeConfigured = homeIo {
                runCatching { home.load() }
                home.isConfigured
            }
            homeCredentialsLost = home.credentialsLost
            if (!homeConfigured) homeDevices = emptyList()
            while (isActive && homeConfigured && (homeVisible || remoteHomeActive())) {
                homeDevices = present(homeIo { home.poll() })
                homeCredentialsLost = home.credentialsLost
                delay(HOME_REFRESH_MS)
            }
        }
    }

    fun stopHomeUpdates() {
        homeVisible = false
        if (!remoteHomeActive()) homeJob?.cancel()
    }

    private fun remoteHomeActive() = remoteEnabled && SystemClock.elapsedRealtime() < remoteHomeUntil

    private fun remoteRelays(): List<HomeDevice.Relay> {
        remoteHomeUntil = SystemClock.elapsedRealtime() + 2 * HOME_REFRESH_MS
        if (homeJob?.isActive != true) startHomePolling()
        return homeDevices.filterIsInstance<HomeDevice.Relay>()
    }

    fun toggleRelay(device: HomeDevice.Relay) = updateDevice { home.toggleRelay(device) }

    private suspend fun setRemoteRelay(key: String, on: Boolean): HomeDevice.Relay? {
        val device = homeDevices.filterIsInstance<HomeDevice.Relay>().firstOrNull { it.key == key } ?: return null
        // Tuşun istediği durumu gönder; telefondaki liste arada eski kalmış olabilir.
        return applyDeviceUpdate { home.toggleRelay(device.copy(on = !on)) } as? HomeDevice.Relay
    }

    fun setPurifier(device: HomeDevice.Purifier, values: Map<String, String>) = updateDevice { home.setPurifier(device, values) }

    private fun updateDevice(action: () -> HomeDevice) {
        viewModelScope.launch { applyDeviceUpdate(action) }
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
        viewModelScope.launch {
            try {
                editHome { home.remove(device.key) }
            } catch (error: Exception) {
                Toast.makeText(getApplication<Application>(), error.homeEditMessage(), Toast.LENGTH_SHORT).show()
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
        val feed = home.cameraFeed(key) ?: SmartHome.withConfig(getApplication()) { cameraFeed(key) } ?: return null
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

    internal suspend fun saveBackup(location: Backup.Location, includeHome: Boolean, code: String?) =
        homeIo { backup.save(location, appVersion, includeHome, code) }

    internal suspend fun restoreBackup(snapshot: BackupSnapshot) = withContext(NonCancellable) {
        val restoreHome = BuildConfig.SMART_HOME && snapshot.smartHome != null
        homeIo {
            synchronized(remotePrefsLock) {
                backup.restore(snapshot, if (restoreHome) home else null)
                remoteRequest = RemoteRequest(prefs.remoteEnabled)
            }
        }
        lockedApps = prefs.locked
        hasPin = prefs.pinHash != null
        pinFailures = 0
        pinBlockedUntil = 0L
        keyMappings = remoteKeys.mappings
        widgetLimit = prefs.widgetLimit
        val restoredCity = prefs.city
        if (city != restoredCity) {
            city = restoredCity
            forecast = null
            startWeatherUpdates()
        }
        remoteEnabled = prefs.remoteEnabled
        remoteUrl = null
        refreshRemoteUrl()
        if (restoreHome) {
            homeDevices = emptyList()
            homeCredentialsLost = home.credentialsLost
        }
        startHomeUpdates()
        publish()
        refresh()
    }

    fun refresh() {
        // Kaldırmadan önce başlayan tarama, güncel uygulama listesinin üzerine yazmasın.
        refreshAppsJob?.cancel()
        refreshAppsJob = viewModelScope.launch {
            installed = withContext(Dispatchers.Default) { repo.loadApps().let { if (DemoMode.enabled) DemoMode.apps(it) else it } }
            publish()
        }
        refreshRam()
        geniusIsHome = homeSwitch.isGeniusHome
        legacyInstalled = legacy.installed
        // Uygulama zorla durdurulunca Android servisi listeden çıkarır; atanmış tuş varsa geri açılır.
        // Tuş öğrenilirken launcher kapandıysa da gereksiz açık kalan servis kapanır.
        syncKeyService()
    }

    /** Tuş öğrenilebilsin diye servis açılır; hata olursa gösterilecek metin döner. */
    suspend fun startKeyLearning(): Int? = runCatching {
        withContext(Dispatchers.IO) { if (!remoteKeys.serviceEnabled) remoteKeys.setServiceEnabled(adb, true) }
    }.exceptionOrNull()?.let(::errorText)

    /** Öğrenme bitti; atanmış tuş kalmadıysa servis kapanır ki tuşlar boşuna süzülmesin. */
    fun stopKeyLearning() {
        RemoteKeys.learner = null
        syncKeyService()
    }

    /** Telefondan kumanda sunucusu açık mı. Açıksa launcher çalıştığı sürece telefon QR'daki adresle bağlanır. */
    var remoteEnabled by mutableStateOf(prefs.remoteEnabled)
        private set

    /** Telefonun açacağı adres; kapalıysa ya da TV ağa bağlı değilse null. */
    var remoteUrl by mutableStateOf<String?>(null)
        private set
    private class RemoteRequest(val enabled: Boolean)

    private val remotePrefsLock = Any()
    @Volatile private var remoteRequest = RemoteRequest(remoteEnabled)
    private val remoteUpdates = Channel<Unit>(Channel.CONFLATED)
    private val remoteOwner = viewModelScope.launch(Dispatchers.IO) {
        var remote: PhoneRemote? = null
        var handled: RemoteRequest? = null
        try {
            for (signal in remoteUpdates) {
                val request = remoteRequest
                if (request !== handled) {
                    remote?.close()
                    remote = null
                    handled = request
                    // Kapı doluysa sunucu açılamaz; adres boş kalır.
                    if (request.enabled) synchronized(remotePrefsLock) {
                        if (request === remoteRequest) {
                            remote = runCatching {
                                PhoneRemote(getApplication(), prefs, { apps }, ::launchRemoteApp, ::remoteRelays, ::setRemoteRelay)
                            }.getOrNull()
                        }
                    }
                    // Açılamadıysa (kapı geçici olarak meşgul) bir sonraki sinyalde yeniden denenir
                    if (request.enabled && remote == null) handled = null
                }
                if (request !== remoteRequest) {
                    remote?.close()
                    remote = null
                    continue
                }
                val url = remote?.url
                withContext(Dispatchers.Main.immediate) {
                    if (request === remoteRequest) remoteUrl = url
                }
            }
        } finally {
            remote?.close()
        }
    }

    init {
        if (remoteEnabled) refreshRemoteUrl()
    }

    fun toggleRemote(on: Boolean) {
        prefs.remoteEnabled = on
        remoteEnabled = on
        if (on) startRemote() else stopRemote()
    }

    /** Yeni anahtar üretir; eski adresi ve telefondaki yer imlerini geçersiz kılar. */
    fun resetRemote() {
        prefs.remoteToken = PhoneRemote.newToken()
        if (remoteEnabled) startRemote()
    }

    private fun startRemote() {
        remoteRequest = RemoteRequest(true)
        remoteUrl = null
        refreshRemoteUrl()
    }

    /** Adres açılışta ağ henüz yokken boş kalmış olabilir; pencere açıkken yenilenir. */
    fun refreshRemoteUrl() {
        remoteUpdates.trySend(Unit)
    }

    private fun stopRemote() {
        remoteRequest = RemoteRequest(false)
        remoteUrl = null
        refreshRemoteUrl()
    }

    /** [target] null ise tuş eski hâline döner. */
    fun assignKey(code: Int, target: KeyTarget?) {
        remoteKeys.set(code, target)
        keyMappings = remoteKeys.mappings
        syncKeyService()
    }

    private fun syncKeyService() {
        val wanted = keyMappings.isNotEmpty() || RemoteKeys.learner != null
        if (wanted == remoteKeys.serviceEnabled) return
        viewModelScope.launch(Dispatchers.IO) { runCatching { remoteKeys.setServiceEnabled(adb, wanted) } }
    }

    /** Genius Launcher'a geçmeden önce Wi-Fi denetimi; hata olursa ikinci parametrede gösterilecek metin. */
    fun checkHomeSwitch(onResult: (SwitchCheck?, Int?) -> Unit) {
        viewModelScope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { homeSwitch.check() } }
            onResult(result.getOrNull(), result.exceptionOrNull()?.let(::errorText))
        }
    }

    /** [fromWizard] ise sihirbazın geri alabilmesi için kaydedilir. */
    fun setGeniusHome(enabled: Boolean, fromWizard: Boolean = false, onDone: (Int?) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when {
                        !enabled -> homeSwitch.toGoogle()
                        fromWizard -> setup.switchHome(homeSwitch)
                        else -> homeSwitch.toGenius()
                    }
                }
            }
            geniusIsHome = homeSwitch.isGeniusHome
            onDone(result.exceptionOrNull()?.let(::errorText))
        }
    }

    /**
     * Başarılı olursa uygulama kaldırılır ve bu süreç sonlanır; yalnızca hata geri bildirilir.
     * [restoreSetup] ise önce sihirbazın kaldırdığı uygulamalar ve değiştirdiği ayarlar geri getirilir.
     */
    fun uninstall(restoreSetup: Boolean, onError: (Int) -> Unit) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (restoreSetup) setup.undo(includeHome = false)
                    homeSwitch.uninstall()
                }
            }.onFailure { onError(errorText(it)) }
        }
    }

    /** Başarılı olursa kutu yeniden başlar; yalnızca hata geri bildirilir. */
    fun restart(onError: (Int) -> Unit) {
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { repo.restart() } }.onFailure { onError(errorText(it)) }
        }
    }

    fun sleepNow(onDone: (Int?) -> Unit) {
        viewModelScope.launch {
            val error = runCatching { withContext(Dispatchers.IO) { sleepTimer.sleepNow() } }.exceptionOrNull()
            onDone(error?.let(::errorText))
        }
    }

    fun scheduleSleepTimer(minutes: Int): Int? =
        runCatching { sleepTimer.schedule(minutes) }.exceptionOrNull()?.let(::errorText)

    fun cancelSleepTimer(): Int? =
        runCatching { sleepTimer.cancel() }.exceptionOrNull()?.let(::errorText)

    override fun onCleared() {
        remoteOwner.cancel()
        sleepTimerObserver.close()
        super.onCleared()
    }

    fun finishSetup() {
        prefs.setupShown = true
        setupPending = false
    }

    val isXiaomi: Boolean get() = setup.isXiaomi

    suspend fun adbState(): AdbState = withContext(Dispatchers.IO) { setup.adbState() }

    suspend fun cleanupCandidates(): List<CleanupApp> = withContext(Dispatchers.IO) { setup.cleanupCandidates() }

    suspend fun removeApps(packages: List<String>): Set<String> =
        withContext(Dispatchers.IO) { setup.removeApps(packages) }.also { refresh() }

    suspend fun removedSetupAppCount(): Int = withContext(Dispatchers.IO) { setup.removedApps.size }

    suspend fun hasSetupChanges(): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching { setup.hasChanges }
    }

    suspend fun undoSetup(): Int? {
        val error = runCatching { withContext(Dispatchers.IO) { setup.undo(includeHome = true) } }.exceptionOrNull()
        geniusIsHome = homeSwitch.isGeniusHome
        refresh()
        return error?.let(::errorText)
    }

    @StringRes
    internal fun errorText(error: Throwable): Int = when (error) {
        is HomeSwitchBlockedException -> R.string.home_blocked
        is SetupJournalException -> R.string.setup_journal_unreadable
        is AdbAuthException -> R.string.adb_needs_permission
        // TV izin penceresinde cevap gelmezse el sıkışması zaman aşımına uğrayabilir.
        is AdbConnectException -> if (error.cause is SocketTimeoutException) R.string.adb_needs_permission else R.string.adb_off
        is CacheClearUnsupportedException -> R.string.app_cache_clear_unsupported
        // Bağlantı kilidi meşgulken ya da izin beklenirken kısa denemeler doğrudan zaman aşımı fırlatır
        is SocketTimeoutException -> R.string.adb_needs_permission
        else -> R.string.action_failed
    }

    fun refreshRam() {
        ram = repo.ramInfo()
        status = repo.systemStatus()
    }

    fun openSettings(action: String) = repo.openSettings(action)

    fun startScreensaver() {
        viewModelScope.launch(Dispatchers.IO) { runCatching { repo.startScreensaver() } }
    }

    fun openAccessorySettings() {
        viewModelScope.launch(Dispatchers.IO) { repo.openAccessorySettings() }
    }

    fun freeRam() {
        if (freeRamJob?.isActive == true) return
        freeRamJob = viewModelScope.launch {
            ramMessage = RamMessage(R.string.ram_freeing)
            // İlk seferde TV izin soruyor; birkaç saniyede bitmediyse kullanıcıyı uyar
            val hint = launch {
                delay(2500)
                ramMessage = RamMessage(R.string.ram_approve_on_tv)
            }
            val result = runCatching { withContext(Dispatchers.IO) { repo.freeRam() } }
            hint.cancel()
            refreshRam()
            ramMessage = result.fold(
                onSuccess = { freed -> if (freed > 0) RamMessage(R.string.ram_freed, freed) else RamMessage(R.string.ram_already_free) },
                onFailure = { error ->
                    when (error) {
                        is AdbAuthException -> RamMessage(R.string.ram_denied)
                        is AdbConnectException -> RamMessage(R.string.ram_adb_off)
                        else -> RamMessage(R.string.ram_failed)
                    }
                },
            )
            delay(4000)
            ramMessage = null
        }
    }

    fun launch(app: LauncherApp) {
        if (kidsModeAllows(app.packageName)) repo.launch(app.packageName)
    }

    private fun launchRemoteApp(app: LauncherApp) {
        if (!kidsModeAllows(app.packageName)) return
        if (app.packageName == FILES_APP) {
            val context = getApplication<Application>()
            context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_OPEN, FILES_APP),
            )
        } else {
            launch(app)
        }
    }

    fun openAppInfo(app: LauncherApp) = repo.openAppInfo(app.packageName)

    internal var canClearAppCache by mutableStateOf(repo.supportsCacheClear)
        private set

    internal fun canManageApp(app: LauncherApp) = repo.canManageApp(app.packageName)

    internal fun canUninstallApp(app: LauncherApp) = repo.canUninstallApp(app.packageName)

    internal fun clearAppCache(app: LauncherApp, onDone: (Int?) -> Unit) =
        runAppAction(onDone) { repo.clearAppCache(app.packageName) }

    internal fun forceStopApp(app: LauncherApp, onDone: (Int?) -> Unit) =
        runAppAction(onDone) { repo.forceStopApp(app.packageName) }

    internal fun uninstallApp(app: LauncherApp, onDone: (Int?) -> Unit) = runAppAction({ error ->
        // Bağlantı koptuysa bile kaldırma tamamlanmış olabilir.
        refresh()
        onDone(error)
    }) { repo.uninstallApp(app.packageName) }

    private fun runAppAction(onDone: (Int?) -> Unit, action: () -> Unit) {
        viewModelScope.launch {
            val error = runCatching { withContext(Dispatchers.IO) { action() } }.exceptionOrNull()
            if (error is CancellationException) throw error
            if (error is CacheClearUnsupportedException) canClearAppCache = false
            onDone(error?.let(::errorText))
        }
    }

    /** Kartı görünen listede [delta] kadar kaydırır (-1 sola, +1 sağa). */
    fun move(app: LauncherApp, delta: Int) {
        val visible = apps.map { it.packageName }.toMutableList()
        val from = visible.indexOf(app.packageName)
        val to = (from + delta).coerceIn(0, visible.lastIndex)
        if (from < 0 || from == to) return
        visible.add(to, visible.removeAt(from))
        prefs.order = visible + hiddenApps.map { it.packageName }
        publish()
    }

    fun isLocked(app: LauncherApp) = !kidsModeEnabled && app.packageName in lockedApps

    internal fun kidsModeAllows(packageName: String) = prefs.kidsModeAllows(packageName)

    internal fun enableKidsMode(allowedApps: Set<String>) {
        prefs.enableKidsMode(allowedApps)
        publish()
    }

    internal fun disableKidsMode() {
        prefs.disableKidsMode()
        publish()
    }

    fun setLocked(app: LauncherApp, locked: Boolean) {
        prefs.locked = if (locked) prefs.locked + app.packageName else prefs.locked - app.packageName
        lockedApps = prefs.locked
    }

    fun setPin(pin: String) {
        prefs.pinHash = PinLock.hash(pin)
        hasPin = true
    }

    /** Kilidi tamamen kapatır: PIN de kilitli kart listesi de silinir. */
    fun removePin() {
        if (kidsModeEnabled) return
        prefs.pinHash = null
        prefs.locked = emptySet()
        hasPin = false
        lockedApps = emptySet()
    }

    /** Art arda [PIN_TRIES] yanlış denemeden sonra [PIN_WAIT_MS] boyunca PIN kabul edilmez. */
    fun checkPin(pin: String): PinCheck {
        val now = SystemClock.elapsedRealtime()
        if (now < pinBlockedUntil) return PinCheck.BLOCKED
        val stored = prefs.pinHash ?: return if (kidsModeEnabled) PinCheck.WRONG else PinCheck.OK
        if (PinLock.matches(stored, pin)) {
            pinFailures = 0
            return PinCheck.OK
        }
        if (++pinFailures < PIN_TRIES) return PinCheck.WRONG
        pinFailures = 0
        pinBlockedUntil = now + PIN_WAIT_MS
        return PinCheck.BLOCKED
    }

    fun hide(app: LauncherApp) {
        prefs.hidden = prefs.hidden + app.packageName
        publish()
    }

    fun unhide(app: LauncherApp) {
        prefs.hidden = prefs.hidden - app.packageName
        publish()
    }

    /** null: otomatik renge dön. */
    fun setColor(app: LauncherApp, color: Color?) {
        prefs.setCustomColor(app.packageName, color?.toArgb())
        publish()
    }

    private fun publish() {
        kidsModeEnabled = prefs.kidsModeEnabled
        val hidden = if (DemoMode.enabled) emptySet() else prefs.hidden
        val sorted = if (DemoMode.enabled) {
            installed
        } else {
            val order = prefs.order
            installed
                .map { app -> app.copy(color = prefs.customColor(app.packageName)?.let(::Color) ?: app.autoColor) }
                .sortedWith(
                    compareBy<LauncherApp>({ order.indexOf(it.packageName).let { i -> if (i < 0) Int.MAX_VALUE else i } })
                        .thenBy { it.label.lowercase() },
                )
        }
        visibleApps = sorted.filter { it.packageName !in hidden }
        hiddenApps = sorted.filter { it.packageName in hidden }
        // Çocuk modunda gizleme listesi kullanılmaz; uygulamaların normal sırası korunur.
        apps = if (kidsModeEnabled) sorted.filter { kidsModeAllows(it.packageName) } else visibleApps
    }

    private companion object {
        const val WEATHER_REFRESH_MS = 30 * 60 * 1000L
        const val UPDATE_FIRST_CHECK_MS = 30_000L
        const val UPDATE_CHECK_MS = 8 * 60 * 60 * 1000L
        const val HOME_REFRESH_MS = 15_000L
        // 2 saniyede bir, 3 dakika
        const val TUYA_LOGIN_POLLS = 90
        // ADB izni 7 gün kullanılmazsa düşüyor; günde bir yenilemek yeterli
        const val ADB_KEEPALIVE_MS = 24 * 60 * 60 * 1000L
        const val PIN_TRIES = 5
        const val PIN_WAIT_MS = 30_000L
    }
}
