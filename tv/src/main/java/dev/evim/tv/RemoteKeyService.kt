package dev.evim.tv

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import dev.evim.tv.data.AppRepository
import dev.evim.tv.data.FILES_APP
import dev.evim.tv.data.KeyTarget
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.LocalAdb
import dev.evim.tv.data.RemoteKeys
import dev.evim.tv.data.SleepTimer
import dev.evim.tv.data.home.HomeDevice
import dev.evim.tv.data.home.SmartHome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

/**
 * Kumandanın atanmış tuşlarını, hangi uygulama açık olursa olsun uygulamalara ulaşmadan yakalar.
 * Apps tuşu (ALL_APPS) gibi bazılarını Android hiçbir pencereye vermediği için erişilebilirlik servisi gerekiyor.
 * Atanmamış tuşlar olduğu gibi geçer; bildirim ya da ekran içeriği okunmaz.
 */
class RemoteKeyService : AccessibilityService() {
    private lateinit var keys: RemoteKeys
    private var mappings: Map<Int, KeyTarget> = emptyMap()
    // Basışı yutulan tuşun bırakılışı da yutulsun; yoksa uygulama yalnızca bırakılışı görür
    private val swallowed = mutableSetOf<Int>()
    // Bu yoldan işlenen tuşlar; getevent aynı basışı ikinci kez çalıştırmasın
    private val handled = mutableSetOf<Int>()
    private val main = Handler(Looper.getMainLooper())
    private val shortcuts = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile private var watching = false
    @Volatile private var rawKeys: AutoCloseable? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mappings = keys.mappings }

    override fun onServiceConnected() {
        keys = RemoteKeys(this)
        mappings = keys.mappings
        getSharedPreferences(RemoteKeys.PREFS, MODE_PRIVATE).registerOnSharedPreferenceChangeListener(listener)
        if (Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) {
            watching = true
            thread(isDaemon = true) { watchRawKeys() }
        }
    }

    override fun onDestroy() {
        shortcuts.cancel()
        watching = false
        rawKeys?.let { thread { runCatching { it.close() } } }
        if (::keys.isInitialized) getSharedPreferences(RemoteKeys.PREFS, MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(listener)
        super.onDestroy()
    }

    /** Sistemin bu servise vermediği tuşlar için; servis açıkken sürer, bağlantı koparsa yeniden kurulur. */
    private fun watchRawKeys() {
        val adb = LocalAdb(this)
        while (watching) {
            runCatching {
                val layout = RemoteKeys.parseKeyLayout(adb.shell(RemoteKeys.KEY_LAYOUT_COMMAND))
                adb.stream("getevent", {
                    rawKeys = it
                    if (!watching) it.close()
                }) { line ->
                    RemoteKeys.releasedKey(line, layout)?.let { code -> main.post { onRawKey(code) } }
                }
            }
            rawKeys = null
            if (watching) Thread.sleep(RAW_RETRY_MS)
        }
    }

    private fun onRawKey(code: Int) {
        if (handled.remove(code)) return
        val learner = RemoteKeys.learner
        if (learner != null) learner(code) else mappings[code]?.let(::run)
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_UP) return swallowed.remove(code)
        val learner = RemoteKeys.learner
        if (learner != null && code !in RemoteKeys.RESERVED) {
            if (event.repeatCount == 0) learner(code)
            swallowed += code
            handled += code
            return true
        }
        val target = mappings[code] ?: return false
        if (event.repeatCount == 0) run(target)
        swallowed += code
        handled += code
        return true
    }

    private fun run(target: KeyTarget) {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val prefs = LauncherPrefs(this)
        // Çocuk modunda yalnızca izinli uygulamalar açılır; akıllı ev ve kamera da ekranda gizli olduğu için çalışmaz
        if (prefs.kidsModeEnabled) {
            val allowed = when (target) {
                KeyTarget.Home, KeyTarget.Sleep -> true
                is KeyTarget.App -> prefs.kidsModeAllows(target.packageName)
                is KeyTarget.ToggleDevice, is KeyTarget.Camera -> false
            }
            if (!allowed) return
        }
        when (target) {
            KeyTarget.Home -> runCatching { startActivity(home) }
            is KeyTarget.App -> {
                // Kilitli uygulama PIN'siz açılmasın: launcher açılır ve PIN'i o sorar. Dosyalar da launcher'ın ekranı.
                if (target.packageName == FILES_APP || prefs.pinHash != null && target.packageName in prefs.locked) {
                    runCatching { startActivity(home.putExtra(MainActivity.EXTRA_OPEN, target.packageName)) }
                } else {
                    AppRepository(this).launch(target.packageName)
                }
            }
            is KeyTarget.ToggleDevice -> if (BuildConfig.SMART_HOME) runShortcut {
                val updated = SmartHome.withConfig(applicationContext) { togglePower(target.deviceKey) }
                showDeviceResult(updated)
            }
            is KeyTarget.Camera -> if (BuildConfig.SMART_HOME) runShortcut {
                val exists = SmartHome.withConfig(applicationContext) { hasCamera(target.deviceKey) }
                if (exists) startActivity(MainActivity.cameraIntent(this, target.deviceKey))
                else toast(getString(R.string.keys_device_unavailable))
            }
            KeyTarget.Sleep -> runShortcut {
                withContext(Dispatchers.IO) {
                    val app = applicationContext
                    SleepTimer(app, LauncherPrefs(app)).sleepNow()
                }
            }
        }
    }

    private fun runShortcut(action: suspend () -> Unit) {
        shortcuts.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Kumanda kısayolu çalıştırılamadı", error)
                toast(getString(R.string.action_failed))
            }
        }
    }

    private fun showDeviceResult(device: HomeDevice?) {
        if (device == null) {
            toast(getString(R.string.keys_device_unavailable))
            return
        }
        val on = when (device) {
            is HomeDevice.Relay -> device.on.takeIf { device.reachable }
            is HomeDevice.Purifier -> device.state?.power
            else -> null
        }
        val name = LauncherPrefs(this).deviceName(device.key) ?: device.name
        val status = when (on) {
            true -> R.string.remote_on
            false -> R.string.remote_off
            null -> R.string.home_unreachable
        }
        toast(getString(R.string.keys_device_result, name, getString(status)))
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    private companion object {
        const val TAG = "RemoteKeyService"
        const val RAW_RETRY_MS = 5000L
    }
}
