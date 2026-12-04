package dev.evim.tv.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.text.input.TextFieldValue
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.evim.tv.BuildConfig
import dev.evim.tv.LauncherViewModel
import dev.evim.tv.R
import dev.evim.tv.data.Backup
import dev.evim.tv.data.BackupCodeException
import dev.evim.tv.data.BackupDocument
import dev.evim.tv.data.BackupEdition
import dev.evim.tv.data.BackupFormat
import dev.evim.tv.data.BackupInvalidException
import dev.evim.tv.data.BackupSnapshot
import dev.evim.tv.data.BackupVersionException
import dev.evim.tv.data.CredentialsUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

private sealed interface BackupPage {
    data object Menu : BackupPage
    data object OpenedFile : BackupPage
    data class Files(val items: List<Backup.Candidate>) : BackupPage
    data class Review(val file: File, val snapshot: BackupSnapshot) : BackupPage
    data class Saved(val file: File) : BackupPage
    data class Restored(val skippedHome: Boolean) : BackupPage
}

private sealed interface BackupPin {
    data class Create(val location: Backup.Location) : BackupPin
    data class Unlock(val file: File, val document: BackupDocument.Encrypted) : BackupPin
}

@Composable
internal fun BackupDialog(vm: LauncherViewModel, initialFile: File? = null, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val backup = vm.backup
    var page by remember { mutableStateOf<BackupPage>(if (initialFile == null) BackupPage.Menu else BackupPage.OpenedFile) }
    var locations by remember { mutableStateOf<List<Backup.Location>>(emptyList()) }
    var includeHome by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var pin by remember { mutableStateOf<BackupPin?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(page, busy, pin) {
        if (!busy && pin == null) runCatching { first.requestFocus() }
    }

    fun work(failure: Int, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                error = when (failed) {
                    is BackupVersionException -> R.string.backup_version_error
                    is BackupInvalidException -> R.string.backup_invalid
                    is BackupCodeException -> R.string.backup_code_error
                    is CredentialsUnavailableException -> R.string.home_credentials_lost
                    else -> failure
                }
                if (failed !is BackupCodeException) pin = null
            } finally {
                busy = false
            }
        }
    }

    fun loadLocations() = work(R.string.backup_access_error) {
        locations = withContext(Dispatchers.IO) { backup.locations() }
    }

    fun open(file: File) = work(R.string.backup_read_error) {
        when (val document = withContext(Dispatchers.IO) { backup.read(file) }) {
            is BackupDocument.Encrypted -> pin = BackupPin.Unlock(file, document)
            is BackupSnapshot -> page = BackupPage.Review(file, document)
        }
    }

    fun save(location: Backup.Location, code: String?) = work(R.string.backup_write_error) {
        pin = null
        page = BackupPage.Saved(vm.saveBackup(location, includeHome, code))
    }

    fun back() {
        if (busy) return
        error = null
        when (page) {
            BackupPage.Menu, BackupPage.OpenedFile, is BackupPage.Restored -> onDismiss()
            is BackupPage.Review -> if (initialFile != null) onDismiss() else {
                work(R.string.backup_access_error) {
                    val items = withContext(Dispatchers.IO) { backup.candidates(locations) }
                    page = BackupPage.Files(items)
                }
            }
            else -> page = BackupPage.Menu
        }
    }

    LaunchedEffect(initialFile) {
        if (initialFile == null) loadLocations() else open(initialFile)
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Panel(width = 530.dp) {
            when (val current = page) {
                BackupPage.Menu -> {
                    PanelHeader(stringResource(R.string.backup_title), icon = Icons.Rounded.Restore)
                    if (locations.isNotEmpty()) {
                        Column(Modifier.heightIn(max = 224.dp).verticalScroll(rememberScrollState())) {
                            locations.filter { it.writable }.forEachIndexed { index, location ->
                                ListRow(
                                    title = if (location.usb) stringResource(R.string.backup_to_usb, location.label)
                                        else stringResource(R.string.backup_to_download),
                                    icon = if (location.usb) Icons.Rounded.Usb else Icons.Rounded.Download,
                                    enabled = !busy,
                                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                                ) {
                                    if (!busy) {
                                        if (includeHome) pin = BackupPin.Create(location) else save(location, null)
                                    }
                                }
                            }
                            ListRow(
                                title = stringResource(R.string.backup_restore),
                                icon = Icons.Rounded.Restore,
                                trailing = Trailing.Chevron,
                                enabled = !busy,
                            ) {
                                work(R.string.backup_access_error) {
                                    val (available, files) = withContext(Dispatchers.IO) {
                                        val available = backup.locations()
                                        available to backup.candidates(available)
                                    }
                                    locations = available
                                    page = BackupPage.Files(files)
                                }
                            }
                        }
                        if (BuildConfig.SMART_HOME) {
                            ListRow(
                                title = stringResource(R.string.backup_include_home),
                                icon = Icons.Rounded.Lock,
                                trailing = Trailing.Check(includeHome),
                                enabled = !busy,
                            ) { if (!busy) includeHome = !includeHome }
                        }
                        PanelNote(stringResource(if (includeHome) R.string.backup_home_warning else R.string.backup_plain_warning))
                    }
                    PanelActions {
                        PillButton(
                            stringResource(R.string.done),
                            if (locations.isEmpty() && error == null) Modifier.focusRequester(first) else Modifier,
                            onClick = ::back,
                        )
                        if (locations.isEmpty() && error != null) {
                            PillButton(stringResource(R.string.backup_retry), Modifier.focusRequester(first), onClick = ::loadLocations)
                        }
                    }
                }
                BackupPage.OpenedFile -> {
                    PanelHeader(stringResource(R.string.backup_restore), initialFile?.name, Icons.Rounded.Restore)
                    PanelActions {
                        PillButton(stringResource(R.string.cancel), Modifier.focusRequester(first), onClick = ::back)
                    }
                }
                is BackupPage.Files -> {
                    PanelHeader(stringResource(R.string.backup_restore), icon = Icons.Rounded.Restore)
                    if (current.items.isEmpty()) PanelText(stringResource(R.string.backup_no_files))
                    Column(Modifier.heightIn(max = 235.dp).verticalScroll(rememberScrollState())) {
                        current.items.forEachIndexed { index, item ->
                            ListRow(
                                title = item.file.name,
                                subtitle = stringResource(R.string.backup_file_location, item.location.label, backupDate(item.modified)),
                                icon = if (item.location.usb) Icons.Rounded.Usb else Icons.Rounded.Download,
                                enabled = !busy,
                                modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                            ) { open(item.file) }
                        }
                    }
                    PanelActions {
                        PillButton(
                            stringResource(R.string.cancel),
                            if (current.items.isEmpty()) Modifier.focusRequester(first) else Modifier,
                            onClick = ::back,
                        )
                    }
                }
                is BackupPage.Review -> {
                    val snapshot = current.snapshot
                    val skipHome = !BuildConfig.SMART_HOME && snapshot.smartHome != null
                    PanelHeader(stringResource(R.string.backup_review), current.file.name, Icons.Rounded.Restore)
                    val edition = stringResource(
                        if (snapshot.edition == BackupEdition.FULL) R.string.backup_edition_full else R.string.backup_edition_lite,
                    )
                    PanelText(stringResource(
                        R.string.backup_details, backupDate(snapshot.createdAt.toEpochMilli()), snapshot.appVersion, edition, BackupFormat.VERSION,
                    ))
                    val sections = listOfNotNull(
                        stringResource(R.string.backup_section_launcher),
                        stringResource(R.string.keys_title),
                        if (snapshot.smartHome != null) stringResource(R.string.backup_section_home) else null,
                    ).joinToString(stringResource(R.string.backup_section_separator))
                    PanelText(stringResource(R.string.backup_contents, sections))
                    PanelText(stringResource(R.string.backup_replace_warning))
                    if (skipHome) PanelNote(stringResource(R.string.backup_home_skipped))
                    PanelActions {
                        PillButton(stringResource(R.string.cancel), Modifier.focusRequester(first), onClick = ::back)
                        PillButton(stringResource(R.string.backup_restore), primary = true) {
                            work(R.string.backup_restore_error) {
                                vm.restoreBackup(snapshot)
                                page = BackupPage.Restored(skipHome)
                            }
                        }
                    }
                }
                is BackupPage.Saved -> {
                    PanelHeader(stringResource(R.string.backup_saved), icon = Icons.Rounded.Download)
                    PanelText(current.file.absolutePath)
                    PanelActions {
                        PillButton(stringResource(R.string.done), Modifier.focusRequester(first), onClick = ::back)
                    }
                }
                is BackupPage.Restored -> {
                    PanelHeader(stringResource(R.string.backup_restored), icon = Icons.Rounded.Restore)
                    if (current.skippedHome) PanelNote(stringResource(R.string.backup_home_skipped))
                    PanelActions {
                        PillButton(stringResource(R.string.done), Modifier.focusRequester(first), onClick = ::back)
                    }
                }
            }
            if (busy) PanelNote(stringResource(R.string.working), EvimColors.Accent)
            error?.takeUnless { it == R.string.backup_code_error && pin != null }?.let { PanelNote(stringResource(it)) }
        }
    }

    if (!busy) when (val entry = pin) {
        null -> Unit
        is BackupPin.Create -> PasswordDialog(
            title = stringResource(R.string.backup_code_create),
            subtitle = stringResource(R.string.backup_code_choose),
            confirm = true,
            onSuccess = { save(entry.location, it) },
            onDismiss = { pin = null },
        )
        is BackupPin.Unlock -> key(entry) {
            PasswordDialog(
                title = stringResource(R.string.backup_code_enter),
                subtitle = stringResource(error ?: R.string.backup_code_prompt),
                confirm = false,
                onSuccess = { code ->
                    work(R.string.backup_read_error) {
                        val snapshot = withContext(Dispatchers.IO) { backup.unlock(entry.document, code) }
                        pin = null
                        page = BackupPage.Review(entry.file, snapshot)
                    }
                },
                onDismiss = {
                    pin = null
                    error = null
                    if (initialFile != null) onDismiss()
                },
            )
        }
    }
}

@Composable
private fun backupDate(millis: Long): String {
    val context = LocalContext.current
    val date = Date(millis)
    return "${DateFormat.getDateFormat(context).format(date)} ${DateFormat.getTimeFormat(context).format(date)}"
}

/** Yedek parolası. [confirm] ise yeni parola iki kez yazdırılır; en az [BackupFormat.MIN_PASSWORD_LENGTH] karakter. */
@Composable
private fun PasswordDialog(title: String, subtitle: String, confirm: Boolean, onSuccess: (String) -> Unit, onDismiss: () -> Unit) {
    var first by remember { mutableStateOf(TextFieldValue("")) }
    var second by remember { mutableStateOf(TextFieldValue("")) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Panel(width = 440.dp) {
            PanelHeader(title, subtitle, Icons.Rounded.Lock)
            TextInput(first, { first = it; problem = null }, Modifier.focusRequester(field), secret = true)
            if (confirm) {
                Spacer(Modifier.height(10.dp))
                TextInput(second, { second = it; problem = null }, secret = true)
            }
            problem?.let { PanelNote(stringResource(it)) }
            PanelActions {
                PillButton(stringResource(R.string.cancel), onClick = onDismiss)
                PillButton(stringResource(R.string.done), primary = true) {
                    problem = when {
                        first.text.length < BackupFormat.MIN_PASSWORD_LENGTH -> R.string.backup_code_short
                        confirm && first.text != second.text -> R.string.backup_code_mismatch
                        else -> null
                    }
                    if (problem == null) onSuccess(first.text)
                }
            }
        }
    }
}
