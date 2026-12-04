package dev.evim.tv

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.evim.tv.data.AdbState
import dev.evim.tv.data.AppRepository
import dev.evim.tv.data.AppUpdate
import dev.evim.tv.data.Backup
import dev.evim.tv.data.BackupSnapshot
import dev.evim.tv.data.City
import dev.evim.tv.data.CleanupApp
import dev.evim.tv.data.DemoMode
import dev.evim.tv.data.Forecast
import dev.evim.tv.data.KeyTarget
import dev.evim.tv.data.LauncherApp
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.PinCheck
import dev.evim.tv.data.RamInfo
import dev.evim.tv.data.SwitchCheck
import dev.evim.tv.data.SystemStatus
import dev.evim.tv.data.Weather
import dev.evim.tv.data.home.CameraFeed
import dev.evim.tv.data.home.isHomeConfigFailure
import dev.evim.tv.data.home.isHomeCredentialLoss
import dev.evim.tv.data.home.DysonAccountDevice
import dev.evim.tv.data.home.DysonChallenge
import dev.evim.tv.data.home.EufyCamera
import dev.evim.tv.data.home.HomeDevice
import dev.evim.tv.data.home.SmartHome
import dev.evim.tv.data.home.TuyaAccountDevice
import dev.evim.tv.data.home.TuyaLanDevice
import dev.evim.tv.data.home.TuyaSession
import dev.evim.tv.state.AppListState
import dev.evim.tv.state.PhoneRemoteState
import dev.evim.tv.state.SetupState
import dev.evim.tv.state.SleepTimerState
import dev.evim.tv.state.SmartHomeState
import dev.evim.tv.state.SystemState
import dev.evim.tv.state.UpdateState
import dev.evim.tv.state.WeatherState
import dev.evim.tv.state.actionErrorText
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

@StringRes
internal fun Exception.homeEditMessage(credentialsLost: Boolean): Int = when {
    credentialsLost && isHomeCredentialLoss() -> R.string.home_credentials_lost
    isHomeConfigFailure() -> R.string.action_failed
    else -> throw this
}

/** Dil değişince de doğru görünsün diye metin değil kaynak kimliği tutulur. */
class RamMessage(@StringRes val text: Int, vararg val args: Any)

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = AppRepository(app)
    private val prefs = LauncherPrefs(app)
    internal val backup by lazy { Backup(app) }
    private val sleepTimer = SleepTimerState(app, viewModelScope, prefs)
    private val setup = SetupState(app, viewModelScope, prefs, ::refresh)
    private val updates = UpdateState(app, viewModelScope, prefs)
    private val appList = AppListState(app, viewModelScope, repo, prefs, ::refresh)
    private val system = SystemState(viewModelScope, repo)
    private val weatherState = WeatherState(viewModelScope, prefs)
    private val smartHome = SmartHomeState(app, viewModelScope, prefs) { remoteEnabled }

    /** Kumanda tuşuyla istenen kilitli uygulama ya da Dosyalar; ana ekran açar, PIN gerekiyorsa sorar. */
    var openRequest by mutableStateOf<String?>(null)

    /** Home tuşuna her basışta artar; ana ekran açık panelleri kapatıp başa döner. */
    var homePresses by mutableIntStateOf(0)
        private set
    var widgetLimit by mutableStateOf(prefs.widgetLimit)
        private set

    init {
        sleepTimer.restoreOnStart()
        weatherState.startWeatherUpdates()
        system.startAdbKeepAlive()
        updates.startChecking()
    }

    private val phoneRemote = PhoneRemoteState(
        app,
        viewModelScope,
        prefs,
        visibleApps = { appList.apps },
        launchApp = appList::launchRemoteApp,
        relays = smartHome::remoteRelays,
        setRelay = smartHome::setRemoteRelay,
    )

    init {
        if (remoteEnabled) refreshRemoteUrl()
    }

    override fun onCleared() {
        phoneRemote.close()
        sleepTimer.close()
        super.onCleared()
    }

    fun refresh() {
        appList.refreshApps()
        refreshRam()
        setup.refreshHomeStatus()
        // Uygulama zorla durdurulunca Android servisi listeden çıkarır; atanmış tuş varsa geri açılır.
        // Tuş öğrenilirken launcher kapandıysa da gereksiz açık kalan servis kapanır.
        appList.syncKeyService()
    }

    fun homePressed() {
        homePresses++
    }

    fun changeWidgetLimit(limit: Int) {
        prefs.widgetLimit = limit
        widgetLimit = limit
    }

    /** README ekran görüntüleri için örnek veriye geçer; süreç kapanana kadar sürer, ayar yazılmaz. */
    fun enterDemo() {
        DemoMode.enabled = true
        weatherState.useDemoCity()
        refresh()
    }

    internal suspend fun saveBackup(location: Backup.Location, includeHome: Boolean, code: String?) =
        SmartHome.withLock { backup.save(location, appVersion, includeHome, code) }

    internal suspend fun restoreBackup(snapshot: BackupSnapshot) = withContext(NonCancellable) {
        val restoreHome = BuildConfig.SMART_HOME && snapshot.smartHome != null
        SmartHome.withLock {
            phoneRemote.restorePreferences {
                backup.restore(snapshot, if (restoreHome) SmartHome.shared(getApplication<Application>()) else null)
            }
        }
        appList.refreshFromPreferences()
        widgetLimit = prefs.widgetLimit
        weatherState.refreshFromPreferences()
        phoneRemote.refreshFromPreferences()
        smartHome.refreshAfterRestore(restoreHome)
        appList.publish()
        refresh()
    }

    @StringRes
    internal fun errorText(error: Throwable): Int = actionErrorText(error)

    val legacyInstalled: Boolean get() = setup.legacyInstalled
    val showLegacyTakeover: Boolean get() = setup.showLegacyTakeover
    val geniusIsHome: Boolean get() = setup.geniusIsHome
    val setupPending: Boolean get() = setup.setupPending
    val isXiaomi: Boolean get() = setup.isXiaomi

    fun dismissLegacy() = setup.dismissLegacy()
    suspend fun takeOverLegacy(): Int? {
        val error = setup.takeOverLegacy()
        // Eski uygulamanın kartı hemen kalksın
        refresh()
        return error
    }
    fun checkHomeSwitch(onResult: (SwitchCheck?, Int?) -> Unit) = setup.checkHomeSwitch(onResult)
    fun setGeniusHome(enabled: Boolean, fromWizard: Boolean = false, onDone: (Int?) -> Unit) =
        setup.setGeniusHome(enabled, fromWizard, onDone)

    fun uninstall(restoreSetup: Boolean, onError: (Int) -> Unit) = setup.uninstall(restoreSetup, onError)
    fun finishSetup() = setup.finishSetup()
    suspend fun adbState(): AdbState = setup.adbState()
    suspend fun cleanupCandidates(): List<CleanupApp> = setup.cleanupCandidates()
    suspend fun removeApps(packages: List<String>): Set<String> = setup.removeApps(packages)
    suspend fun removedSetupAppCount(): Int = setup.removedSetupAppCount()
    suspend fun hasSetupChanges(): Result<Boolean> = setup.hasSetupChanges()
    suspend fun undoSetup(): Int? = setup.undoSetup()

    val appVersion: String get() = updates.appVersion
    val update: AppUpdate? get() = updates.update
    val updateNotice: AppUpdate? get() = updates.updateNotice

    fun ignoreUpdate(target: AppUpdate) = updates.ignoreUpdate(target)
    suspend fun checkUpdate(): Result<AppUpdate?> = updates.checkUpdate()
    suspend fun installUpdate(target: AppUpdate, onProgress: (Float) -> Unit): Int = updates.installUpdate(target, onProgress)

    val apps: List<LauncherApp> get() = appList.apps
    internal val visibleApps: List<LauncherApp> get() = appList.visibleApps
    val hiddenApps: List<LauncherApp> get() = appList.hiddenApps
    val kidsModeEnabled: Boolean get() = appList.kidsModeEnabled
    internal val kidsAllowedApps: Set<String> get() = appList.kidsAllowedApps
    internal val kidsModeCandidates: List<LauncherApp> get() = appList.kidsModeCandidates
    val keyMappings: Map<Int, KeyTarget> get() = appList.keyMappings
    val lockedApps: Set<String> get() = appList.lockedApps
    val hasPin: Boolean get() = appList.hasPin
    internal val canClearAppCache: Boolean get() = appList.canClearAppCache

    suspend fun startKeyLearning(): Int? = appList.startKeyLearning()
    fun stopKeyLearning() = appList.stopKeyLearning()
    fun assignKey(code: Int, target: KeyTarget?) = appList.assignKey(code, target)
    fun launch(app: LauncherApp) = appList.launch(app)
    fun openAppInfo(app: LauncherApp) = appList.openAppInfo(app)
    internal fun canManageApp(app: LauncherApp) = appList.canManageApp(app)
    internal fun canUninstallApp(app: LauncherApp) = appList.canUninstallApp(app)
    internal fun clearAppCache(app: LauncherApp, onDone: (Int?) -> Unit) = appList.clearAppCache(app, onDone)
    internal fun forceStopApp(app: LauncherApp, onDone: (Int?) -> Unit) = appList.forceStopApp(app, onDone)
    internal fun uninstallApp(app: LauncherApp, onDone: (Int?) -> Unit) = appList.uninstallApp(app, onDone)
    fun move(app: LauncherApp, delta: Int) = appList.move(app, delta)
    fun isLocked(app: LauncherApp) = appList.isLocked(app)
    internal fun kidsModeAllows(packageName: String) = appList.kidsModeAllows(packageName)
    internal fun enableKidsMode(allowedApps: Set<String>) = appList.enableKidsMode(allowedApps)
    internal fun disableKidsMode() = appList.disableKidsMode()
    fun setLocked(app: LauncherApp, locked: Boolean) = appList.setLocked(app, locked)
    fun setPin(pin: String) = appList.setPin(pin)
    fun removePin() = appList.removePin()
    fun checkPin(pin: String): PinCheck = appList.checkPin(pin)
    fun hide(app: LauncherApp) = appList.hide(app)
    fun unhide(app: LauncherApp) = appList.unhide(app)
    fun setColor(app: LauncherApp, color: Color?) = appList.setColor(app, color)

    val homeDevices: List<HomeDevice> get() = smartHome.homeDevices
    val homeConfigured: Boolean get() = smartHome.homeConfigured
    val homeCredentialsLost: Boolean get() = smartHome.homeCredentialsLost
    val tuyaAvailable: Boolean get() = smartHome.tuyaAvailable
    val tuyaUserCode: String get() = smartHome.tuyaUserCode
    val tuyaAddedIds: Set<String> get() = smartHome.tuyaAddedIds
    val dysonAddedSerials: Set<String> get() = smartHome.dysonAddedSerials

    fun startHomeUpdates() = smartHome.startHomeUpdates()
    fun stopHomeUpdates() = smartHome.stopHomeUpdates()
    fun toggleRelay(device: HomeDevice.Relay) = smartHome.toggleRelay(device)
    fun setPurifier(device: HomeDevice.Purifier, values: Map<String, String>) = smartHome.setPurifier(device, values)
    fun moveDevice(device: HomeDevice, delta: Int) = smartHome.moveDevice(device, delta)
    fun removeDevice(device: HomeDevice, onDone: () -> Unit) = smartHome.removeDevice(device, onDone)
    suspend fun tuyaStartLogin(userCode: String): Pair<String, String> = smartHome.tuyaStartLogin(userCode)
    suspend fun tuyaAwaitLogin(token: String, userCode: String): TuyaSession? = smartHome.tuyaAwaitLogin(token, userCode)
    suspend fun tuyaCandidates(session: TuyaSession): Pair<List<TuyaAccountDevice>, Map<String, TuyaLanDevice>> =
        smartHome.tuyaCandidates(session)

    suspend fun addTuya(devices: List<TuyaAccountDevice>, lan: Map<String, TuyaLanDevice>) = smartHome.addTuya(devices, lan)
    suspend fun dysonRequestCode(email: String, country: String): DysonChallenge = smartHome.dysonRequestCode(email, country)
    suspend fun dysonVerify(
        challenge: DysonChallenge,
        code: String,
        password: String,
    ): Pair<List<DysonAccountDevice>, Map<String, String>> = smartHome.dysonVerify(challenge, code, password)

    suspend fun dysonFromSticker(ssid: String, password: String): Pair<List<DysonAccountDevice>, Map<String, String>>? =
        smartHome.dysonFromSticker(ssid, password)

    suspend fun addCamera(name: String, ip: String?, user: String, password: String): EufyCamera.Check =
        smartHome.addCamera(name, ip, user, password)

    fun cameraStream(device: HomeDevice.Camera): String? = smartHome.cameraStream(device)
    fun cameraIp(device: HomeDevice.Camera): String? = smartHome.cameraIp(device)
    internal suspend fun cameraShortcut(key: String): CameraFeed? = smartHome.cameraShortcut(key)
    suspend fun addDyson(devices: List<DysonAccountDevice>, ips: Map<String, String>) = smartHome.addDyson(devices, ips)
    fun renameDevice(device: HomeDevice, name: String?) = smartHome.renameDevice(device, name)
    fun hasCustomName(device: HomeDevice) = smartHome.hasCustomName(device)

    val remoteEnabled: Boolean get() = phoneRemote.remoteEnabled
    val remoteUrl: String? get() = phoneRemote.remoteUrl

    fun toggleRemote(on: Boolean) = phoneRemote.toggleRemote(on)
    fun resetRemote() = phoneRemote.resetRemote()
    fun refreshRemoteUrl() = phoneRemote.refreshRemoteUrl()

    val sleepTimerEndMillis: Long get() = sleepTimer.sleepTimerEndMillis

    fun sleepNow(onDone: (Int?) -> Unit) = sleepTimer.sleepNow(onDone)
    fun scheduleSleepTimer(minutes: Int): Int? = sleepTimer.scheduleSleepTimer(minutes)
    fun cancelSleepTimer(): Int? = sleepTimer.cancelSleepTimer()

    val forecast: Forecast? get() = weatherState.forecast
    val weather: Weather? get() = weatherState.weather
    val city: City get() = weatherState.city
    val citySearchResults: List<City> get() = weatherState.citySearchResults
    val citySearching: Boolean get() = weatherState.citySearching

    fun selectCity(selected: City) = weatherState.selectCity(selected)
    fun searchCity(query: String) = weatherState.searchCity(query)

    val ram: RamInfo get() = system.ram
    val status: SystemStatus get() = system.status
    val ramMessage: RamMessage? get() = system.ramMessage

    fun refreshRam() = system.refreshRam()
    fun openSettings(action: String) = system.openSettings(action)
    fun startScreensaver() = system.startScreensaver()
    fun openAccessorySettings() = system.openAccessorySettings()
    fun freeRam() = system.freeRam()
    fun restart(onError: (Int) -> Unit) = system.restart(onError)
}
