package dev.evim.tv.state

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.data.AdbState
import dev.evim.tv.data.CleanupApp
import dev.evim.tv.data.HomeSwitch
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.LegacyApp
import dev.evim.tv.data.Setup
import dev.evim.tv.data.SwitchCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SetupState(
    app: Application,
    private val scope: CoroutineScope,
    private val prefs: LauncherPrefs,
    private val refreshLauncher: () -> Unit,
) {
    private val homeSwitch = HomeSwitch(app)
    private val legacy = LegacyApp(app)
    private val setup = Setup(app)

    /** Home tuşu Genius Launcher'ı mı açıyor; ekrana dönülünce yenilenir. */
    var geniusIsHome by mutableStateOf(false)
        private set

    /** İlk açılışta kurulum sihirbazı kendiliğinden gösterilir. */
    var setupPending by mutableStateOf(!prefs.setupShown)
        private set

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
        return error?.let(::actionErrorText)
    }

    fun refreshHomeStatus() {
        geniusIsHome = homeSwitch.isGeniusHome
        legacyInstalled = legacy.installed
    }

    /** Genius Launcher'a geçmeden önce Wi-Fi denetimi; hata olursa ikinci parametrede gösterilecek metin. */
    fun checkHomeSwitch(onResult: (SwitchCheck?, Int?) -> Unit) {
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { homeSwitch.check() } }
            onResult(result.getOrNull(), result.exceptionOrNull()?.let(::actionErrorText))
        }
    }

    /** [fromWizard] ise sihirbazın geri alabilmesi için kaydedilir. */
    fun setGeniusHome(enabled: Boolean, fromWizard: Boolean, onDone: (Int?) -> Unit) {
        scope.launch {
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
            onDone(result.exceptionOrNull()?.let(::actionErrorText))
        }
    }

    /**
     * Başarılı olursa uygulama kaldırılır ve bu süreç sonlanır; yalnızca hata geri bildirilir.
     * [restoreSetup] ise önce sihirbazın kaldırdığı uygulamalar ve değiştirdiği ayarlar geri getirilir.
     */
    fun uninstall(restoreSetup: Boolean, onError: (Int) -> Unit) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    if (restoreSetup) setup.undo(includeHome = false)
                    homeSwitch.uninstall()
                }
            }.onFailure { onError(actionErrorText(it)) }
        }
    }

    fun finishSetup() {
        prefs.setupShown = true
        setupPending = false
    }

    val isXiaomi: Boolean get() = setup.isXiaomi

    suspend fun adbState(): AdbState = withContext(Dispatchers.IO) { setup.adbState() }

    suspend fun cleanupCandidates(): List<CleanupApp> = withContext(Dispatchers.IO) { setup.cleanupCandidates() }

    suspend fun removeApps(packages: List<String>): Set<String> =
        withContext(Dispatchers.IO) { setup.removeApps(packages) }.also { refreshLauncher() }

    suspend fun removedSetupAppCount(): Int = withContext(Dispatchers.IO) { setup.removedApps.size }

    suspend fun hasSetupChanges(): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching { setup.hasChanges }
    }

    suspend fun undoSetup(): Int? {
        val error = runCatching { withContext(Dispatchers.IO) { setup.undo(includeHome = true) } }.exceptionOrNull()
        geniusIsHome = homeSwitch.isGeniusHome
        refreshLauncher()
        return error?.let(::actionErrorText)
    }
}
