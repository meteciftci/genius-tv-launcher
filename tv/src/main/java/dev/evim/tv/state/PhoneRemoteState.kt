package dev.evim.tv.state

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.data.LauncherApp
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.PhoneRemote
import dev.evim.tv.data.home.HomeDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PhoneRemoteState(
    app: Application,
    scope: CoroutineScope,
    private val prefs: LauncherPrefs,
    visibleApps: () -> List<LauncherApp>,
    launchApp: (LauncherApp) -> Unit,
    relays: () -> List<HomeDevice.Relay>,
    setRelay: suspend (String, Boolean) -> HomeDevice.Relay?,
) {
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
    private val remoteOwner = scope.launch(Dispatchers.IO) {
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
                                PhoneRemote(app, prefs, visibleApps, launchApp, relays, setRelay)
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

    fun restorePreferences(restore: () -> Unit) {
        // Yedek geri yüklenirken sunucu eski ayarlarla yeniden açılmasın.
        synchronized(remotePrefsLock) {
            restore()
            remoteRequest = RemoteRequest(prefs.remoteEnabled)
        }
    }

    fun refreshFromPreferences() {
        remoteEnabled = prefs.remoteEnabled
        remoteUrl = null
        refreshRemoteUrl()
    }

    fun close() {
        remoteOwner.cancel()
    }
}
