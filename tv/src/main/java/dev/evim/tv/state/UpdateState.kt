package dev.evim.tv.state

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.R
import dev.evim.tv.data.AppUpdate
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.UpdateException
import dev.evim.tv.data.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class UpdateState(
    app: Application,
    private val scope: CoroutineScope,
    private val prefs: LauncherPrefs,
) {
    private val updater = Updater(app)

    val appVersion: String get() = updater.currentVersion

    /** Yeni sürüm varsa ayarlarda ve yoksayılmadıysa ana ekrandaki kartta gösterilir. */
    var update by mutableStateOf<AppUpdate?>(null)
        private set
    private var ignoredUpdate by mutableStateOf(prefs.ignoredUpdate)

    /** Ana ekranda kartı gösterilecek sürüm. */
    val updateNotice: AppUpdate? get() = update?.takeIf { it.version != ignoredUpdate }

    fun startChecking() {
        // Günde üç kez yeni sürüm var mı diye bakılır; açılışta ağın gelmesi için biraz beklenir
        scope.launch {
            delay(UPDATE_FIRST_CHECK_MS)
            while (true) {
                runCatching { withContext(Dispatchers.IO) { updater.latest() } }.onSuccess { update = it }
                delay(UPDATE_CHECK_MS)
            }
        }
    }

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
                val apk = updater.download(latest) { p -> scope.launch { onProgress(p) } }
                updater.install(apk)
            }
        }.exceptionOrNull().let { error ->
            when {
                error == null -> R.string.update_failed
                error is UpdateException && error.reason == UpdateException.Reason.CORRUPT -> R.string.update_corrupt
                error is UpdateException -> R.string.update_network
                else -> actionErrorText(error)
            }
        }

    private companion object {
        const val UPDATE_FIRST_CHECK_MS = 30_000L
        const val UPDATE_CHECK_MS = 8 * 60 * 60 * 1000L
    }
}
