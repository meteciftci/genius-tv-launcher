package dev.evim.tv.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dadb.AdbAuthException
import dadb.AdbConnectException
import dev.evim.tv.R
import dev.evim.tv.RamMessage
import dev.evim.tv.data.AppRepository
import dev.evim.tv.data.RamInfo
import dev.evim.tv.data.SystemStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SystemState(
    private val scope: CoroutineScope,
    private val repo: AppRepository,
) {
    var ram by mutableStateOf(RamInfo(0f, 0))
        private set
    var status by mutableStateOf(SystemStatus(wifiLevel = null, bluetoothOn = false))
        private set
    /** Boşalt düğmesinde geçici olarak gösterilen durum ("+72 MB" gibi); null ise düğme normal. */
    var ramMessage by mutableStateOf<RamMessage?>(null)
        private set
    private var freeRamJob: Job? = null

    fun startAdbKeepAlive() {
        scope.launch(Dispatchers.IO) {
            while (true) {
                runCatching { repo.keepAdbAuthorized() }
                delay(ADB_KEEPALIVE_MS)
            }
        }
    }

    /** Başarılı olursa kutu yeniden başlar; yalnızca hata geri bildirilir. */
    fun restart(onError: (Int) -> Unit) {
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { repo.restart() } }.onFailure { onError(actionErrorText(it)) }
        }
    }

    fun refreshRam() {
        ram = repo.ramInfo()
        status = repo.systemStatus()
    }

    fun openSettings(action: String) = repo.openSettings(action)

    fun startScreensaver() {
        scope.launch(Dispatchers.IO) { runCatching { repo.startScreensaver() } }
    }

    fun openAccessorySettings() {
        scope.launch(Dispatchers.IO) { repo.openAccessorySettings() }
    }

    fun freeRam() {
        if (freeRamJob?.isActive == true) return
        freeRamJob = scope.launch {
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

    private companion object {
        // ADB izni 7 gün kullanılmazsa düşüyor; günde bir yenilemek yeterli
        const val ADB_KEEPALIVE_MS = 24 * 60 * 60 * 1000L
    }
}
