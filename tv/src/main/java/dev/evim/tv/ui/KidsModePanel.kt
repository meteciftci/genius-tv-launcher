package dev.evim.tv.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.evim.tv.LauncherViewModel
import dev.evim.tv.R

@Composable
internal fun KidsModePanel(
    vm: LauncherViewModel,
    first: FocusRequester,
    onModeChanged: () -> Unit,
    onBack: () -> Unit,
) {
    val enabled = vm.kidsModeEnabled
    val candidates = if (enabled) emptyList() else vm.kidsModeCandidates
    var allowed by remember { mutableStateOf(vm.kidsAllowedApps) }
    var showPin by remember { mutableStateOf(false) }

    fun enable() {
        vm.enableKidsMode(allowed)
        onModeChanged()
    }

    PanelHeader(
        stringResource(R.string.kids_mode_title),
        stringResource(if (enabled) R.string.kids_mode_exit_hint else R.string.kids_mode_choose_apps),
        Icons.Rounded.ChildCare,
    )
    // Uzun listelerde açma düğmesine ulaşmak için en sona inmek gerekmesin.
    PanelActions {
        PillButton(
            stringResource(if (enabled) R.string.kids_mode_disable else R.string.kids_mode_enable),
            modifier = if (candidates.isEmpty()) Modifier.focusRequester(first) else Modifier,
            primary = true,
        ) {
            if (enabled || !vm.hasPin) showPin = true else enable()
        }
        PillButton(stringResource(R.string.cancel), onClick = onBack)
    }
    if (!enabled) {
        Spacer(Modifier.height(12.dp))
        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
            candidates.forEachIndexed { index, app ->
                val checked = app.packageName in allowed
                ListRow(
                    app.label,
                    trailing = Trailing.Check(checked),
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                ) {
                    allowed = if (checked) allowed - app.packageName else allowed + app.packageName
                }
            }
        }
    }
    if (showPin) {
        PinDialog(
            title = stringResource(if (enabled) R.string.pin_enter_title else R.string.pin_create_title),
            subtitle = if (enabled) stringResource(R.string.kids_mode_exit_hint) else null,
            create = !enabled,
            check = vm::checkPin,
            onSuccess = { pin ->
                showPin = false
                if (enabled) {
                    vm.disableKidsMode()
                    onModeChanged()
                } else {
                    vm.setPin(pin)
                    enable()
                }
            },
            onDismiss = { showPin = false },
        )
    }
}
