package dev.evim.tv.state

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.data.LauncherPrefs
import dev.evim.tv.data.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class SleepTimerState(
    app: Application,
    private val scope: CoroutineScope,
    prefs: LauncherPrefs,
) {
    private val sleepTimer = SleepTimer(app, prefs)
    var sleepTimerEndMillis by mutableLongStateOf(prefs.sleepTimerEndMillis)
        private set
    private val sleepTimerObserver = prefs.observeSleepTimer { sleepTimerEndMillis = it }

    fun restoreOnStart() {
        runCatching { sleepTimer.restoreOnStart() }
            .onFailure { Log.w("SleepTimer", "Uyku zamanlayıcısı geri getirilemedi", it) }
    }

    fun sleepNow(onDone: (Int?) -> Unit) {
        scope.launch {
            val error = runCatching { withContext(Dispatchers.IO) { sleepTimer.sleepNow() } }.exceptionOrNull()
            onDone(error?.let(::actionErrorText))
        }
    }

    fun scheduleSleepTimer(minutes: Int): Int? =
        runCatching { sleepTimer.schedule(minutes) }.exceptionOrNull()?.let(::actionErrorText)

    fun cancelSleepTimer(): Int? =
        runCatching { sleepTimer.cancel() }.exceptionOrNull()?.let(::actionErrorText)

    fun close() {
        sleepTimerObserver.close()
    }
}
