package dev.evim.tv.state

import androidx.annotation.StringRes
import dadb.AdbAuthException
import dadb.AdbConnectException
import dev.evim.tv.R
import dev.evim.tv.data.CacheClearUnsupportedException
import dev.evim.tv.data.HomeSwitchBlockedException
import dev.evim.tv.data.SetupJournalException
import java.net.SocketTimeoutException

@StringRes
internal fun actionErrorText(error: Throwable): Int = when (error) {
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
