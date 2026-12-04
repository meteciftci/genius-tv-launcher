package dev.evim.tv.state

import android.app.Application
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.evim.tv.MainActivity
import dev.evim.tv.data.AppRepository
import dev.evim.tv.data.CacheClearUnsupportedException
import dev.evim.tv.data.DemoMode
import dev.evim.tv.data.FILES_APP
import dev.evim.tv.data.KeyTarget
import dev.evim.tv.data.LauncherApp
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.LocalAdb
import dev.evim.tv.data.PinCheck
import dev.evim.tv.data.PinLock
import dev.evim.tv.data.RemoteKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AppListState(
    private val context: Application,
    private val scope: CoroutineScope,
    private val repo: AppRepository,
    private val prefs: LauncherPrefs,
    private val refreshLauncher: () -> Unit,
) {
    private val remoteKeys = RemoteKeys(context)
    private val adb = LocalAdb(context)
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

    /** Açılırken PIN sorulan kartların paket adları. */
    var lockedApps by mutableStateOf(prefs.locked)
        private set

    /** PIN belirlenmişse kilitli kartlar ve Genius ayarları PIN ister. */
    var hasPin by mutableStateOf(prefs.pinHash != null)
        private set
    private var pinFailures = 0
    private var pinBlockedUntil = 0L
    internal var canClearAppCache by mutableStateOf(repo.supportsCacheClear)
        private set

    fun refreshApps() {
        // Kaldırmadan önce başlayan tarama, güncel uygulama listesinin üzerine yazmasın.
        refreshAppsJob?.cancel()
        refreshAppsJob = scope.launch {
            installed = withContext(Dispatchers.Default) { repo.loadApps().let { if (DemoMode.enabled) DemoMode.apps(it) else it } }
            publish()
        }
    }

    /** Tuş öğrenilebilsin diye servis açılır; hata olursa gösterilecek metin döner. */
    suspend fun startKeyLearning(): Int? = runCatching {
        withContext(Dispatchers.IO) { if (!remoteKeys.serviceEnabled) remoteKeys.setServiceEnabled(adb, true) }
    }.exceptionOrNull()?.let(::actionErrorText)

    /** Öğrenme bitti; atanmış tuş kalmadıysa servis kapanır ki tuşlar boşuna süzülmesin. */
    fun stopKeyLearning() {
        RemoteKeys.learner = null
        syncKeyService()
    }

    /** [target] null ise tuş eski hâline döner. */
    fun assignKey(code: Int, target: KeyTarget?) {
        remoteKeys.set(code, target)
        keyMappings = remoteKeys.mappings
        syncKeyService()
    }

    fun syncKeyService() {
        val wanted = keyMappings.isNotEmpty() || RemoteKeys.learner != null
        if (wanted == remoteKeys.serviceEnabled) return
        scope.launch(Dispatchers.IO) { runCatching { remoteKeys.setServiceEnabled(adb, wanted) } }
    }

    fun launch(app: LauncherApp) {
        if (kidsModeAllows(app.packageName)) repo.launch(app.packageName)
    }

    fun launchRemoteApp(app: LauncherApp) {
        if (!kidsModeAllows(app.packageName)) return
        if (app.packageName == FILES_APP) {
            context.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_OPEN, FILES_APP),
            )
        } else {
            launch(app)
        }
    }

    fun openAppInfo(app: LauncherApp) = repo.openAppInfo(app.packageName)

    internal fun canManageApp(app: LauncherApp) = repo.canManageApp(app.packageName)

    internal fun canUninstallApp(app: LauncherApp) = repo.canUninstallApp(app.packageName)

    internal fun clearAppCache(app: LauncherApp, onDone: (Int?) -> Unit) =
        runAppAction(onDone) { repo.clearAppCache(app.packageName) }

    internal fun forceStopApp(app: LauncherApp, onDone: (Int?) -> Unit) =
        runAppAction(onDone) { repo.forceStopApp(app.packageName) }

    internal fun uninstallApp(app: LauncherApp, onDone: (Int?) -> Unit) = runAppAction({ error ->
        // Bağlantı koptuysa bile kaldırma tamamlanmış olabilir.
        refreshLauncher()
        onDone(error)
    }) { repo.uninstallApp(app.packageName) }

    private fun runAppAction(onDone: (Int?) -> Unit, action: () -> Unit) {
        scope.launch {
            val error = runCatching { withContext(Dispatchers.IO) { action() } }.exceptionOrNull()
            if (error is CancellationException) throw error
            if (error is CacheClearUnsupportedException) canClearAppCache = false
            onDone(error?.let(::actionErrorText))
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

    fun publish() {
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

    fun refreshFromPreferences() {
        lockedApps = prefs.locked
        hasPin = prefs.pinHash != null
        pinFailures = 0
        pinBlockedUntil = 0L
        keyMappings = remoteKeys.mappings
    }

    private companion object {
        const val PIN_TRIES = 5
        const val PIN_WAIT_MS = 30_000L
    }
}
