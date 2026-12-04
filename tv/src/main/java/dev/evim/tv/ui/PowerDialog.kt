package dev.evim.tv.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.evim.tv.LauncherViewModel
import dev.evim.tv.R

private enum class PowerPage { Menu, Timer, Restart }

private val sleepMinutes = listOf(15, 30, 45, 60, 90)

/** Kısayollardaki güç menüsü; yeniden başlatmadan önce ayrıca onay alınır. */
@Composable
fun PowerDialog(vm: LauncherViewModel, onDismiss: () -> Unit) {
    var page by remember { mutableStateOf(PowerPage.Menu) }
    var menuFocus by remember { mutableStateOf(PowerPage.Timer) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun openPage(next: PowerPage) {
        menuFocus = next
        page = next
        error = null
    }

    fun back() {
        if (page == PowerPage.Menu || busy) {
            onDismiss()
        } else {
            page = PowerPage.Menu
            error = null
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        key(page) {
            val first = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { first.requestFocus() } }

            Panel(width = if (page == PowerPage.Timer) 540.dp else 460.dp) {
                when (page) {
                    PowerPage.Menu -> {
                        PanelHeader(stringResource(R.string.power_title), icon = Icons.Rounded.RestartAlt)
                        ListRow(stringResource(R.string.power_sleep_now), icon = Icons.Rounded.Bedtime) {
                            if (!busy) {
                                busy = true
                                error = null
                                vm.sleepNow { failure ->
                                    busy = false
                                    error = failure
                                    if (failure == null) onDismiss()
                                }
                            }
                        }
                        ListRow(
                            stringResource(R.string.power_sleep_timer),
                            icon = Icons.Rounded.Timer,
                            trailing = Trailing.Chevron,
                            modifier = if (menuFocus == PowerPage.Timer) Modifier.focusRequester(first) else Modifier,
                        ) { if (!busy) openPage(PowerPage.Timer) }
                        ListRow(
                            stringResource(R.string.power_restart),
                            icon = Icons.Rounded.RestartAlt,
                            trailing = Trailing.Chevron,
                            modifier = if (menuFocus == PowerPage.Restart) Modifier.focusRequester(first) else Modifier,
                        ) { if (!busy) openPage(PowerPage.Restart) }
                    }
                    PowerPage.Timer -> {
                        PanelHeader(stringResource(R.string.power_sleep_timer), icon = Icons.Rounded.Timer)
                        PanelActions {
                            sleepMinutes.forEachIndexed { index, minutes ->
                                PillButton(
                                    stringResource(R.string.power_timer_minutes, minutes),
                                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                                ) {
                                    error = vm.scheduleSleepTimer(minutes)
                                    if (error == null) onDismiss()
                                }
                            }
                        }
                        PanelActions {
                            PillButton(stringResource(R.string.power_back), onClick = ::back)
                            if (vm.sleepTimerEndMillis != 0L) {
                                PillButton(stringResource(R.string.power_timer_cancel)) {
                                    error = vm.cancelSleepTimer()
                                    if (error == null) onDismiss()
                                }
                            }
                        }
                    }
                    PowerPage.Restart -> {
                        PanelHeader(stringResource(R.string.power_restart), icon = Icons.Rounded.RestartAlt)
                        PanelText(stringResource(R.string.power_body))
                        PanelActions {
                            // Odak "Vazgeç"te başlar ki OK yanlışlıkla kutuyu yeniden başlatmasın.
                            PillButton(stringResource(R.string.cancel), Modifier.focusRequester(first), onClick = ::back)
                            PillButton(stringResource(R.string.power_restart), primary = true) {
                                if (!busy) {
                                    busy = true
                                    error = null
                                    vm.restart { failure ->
                                        busy = false
                                        error = failure
                                    }
                                }
                            }
                        }
                    }
                }
                if (busy) PanelNote(stringResource(R.string.working), EvimColors.Accent)
                error?.let { PanelNote(stringResource(it)) }
            }
        }
    }
}
