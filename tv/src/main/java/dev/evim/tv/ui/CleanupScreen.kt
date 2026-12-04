package dev.evim.tv.ui

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dadb.AdbAuthException
import dev.evim.tv.R
import dev.evim.tv.data.CleanupCategory
import dev.evim.tv.data.CleanupItem
import dev.evim.tv.data.CleanupResult
import dev.evim.tv.data.FileStore
import dev.evim.tv.data.StorageCleaner
import dev.evim.tv.data.StorageRoot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Solda depolama seçimi, sağda tarama sonucu ve işaretlenebilen öğeler. */
@Composable
fun CleanupDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { FileStore(context) }
    val scope = rememberCoroutineScope()
    val firstRoot = remember { FocusRequester() }
    val close = remember { FocusRequester() }
    var access by remember { mutableStateOf<Boolean?>(null) }
    var accessError by remember { mutableIntStateOf(R.string.files_access_adb_off) }
    var roots by remember { mutableStateOf<List<StorageRoot>?>(null) }
    // null: takılı olan bütün depolama alanları
    var chosenRoot by remember { mutableStateOf<File?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<CleanupResult?>(null) }
    val progress = remember(chosenRoot, reload) { MutableStateFlow(0) }
    var candidates by remember(chosenRoot, reload) { mutableStateOf<List<CleanupItem>?>(null) }
    val selection = remember(chosenRoot, reload) { mutableStateMapOf<File, CleanupItem>() }
    var selectedBytes by remember(chosenRoot, reload) { mutableLongStateOf(0L) }

    LaunchedEffect(store) {
        val (granted, error) = withContext(Dispatchers.IO) {
            val failure = if (store.hasAccess) null else runCatching { store.grantAccess() }.exceptionOrNull()
            store.hasAccess to if (failure is AdbAuthException) R.string.files_access_denied else R.string.files_access_adb_off
        }
        accessError = error
        access = granted
    }
    LaunchedEffect(access, chosenRoot, reload) {
        if (access != true) return@LaunchedEffect
        val requested = chosenRoot
        val mounted = withContext(Dispatchers.IO) { store.roots().distinctBy { it.dir } }
        roots = mounted
        val targets = if (requested == null) mounted else mounted.filter { it.dir == requested }
        if (requested != null && targets.isEmpty()) {
            chosenRoot = null
            return@LaunchedEffect
        }
        val found = StorageCleaner.scan(targets) { progress.value = it }
        val defaults = found.filter { it.preselected }
        selection.putAll(defaults.associateBy { it.file })
        selectedBytes = defaults.sumOf { it.size }
        candidates = found
    }

    fun choose(dir: File?) {
        if (deleting || dir == chosenRoot) return
        outcome = null
        chosenRoot = dir
    }

    Dialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val mounted = roots.orEmpty()
        LaunchedEffect(mounted.isNotEmpty(), deleting) {
            if (!deleting) runCatching { (if (mounted.isEmpty()) close else firstRoot).requestFocus() }
        }
        Row(Modifier.fillMaxSize().background(EvimColors.Background).padding(horizontal = 48.dp, vertical = 34.dp)) {
            Column(Modifier.width(250.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(40.dp).background(EvimColors.Accent.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.CleaningServices, null, tint = EvimColors.Accent, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.storage_cleanup_title), color = EvimColors.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(22.dp))
                if (mounted.isNotEmpty()) {
                    val onlyRoot = mounted.singleOrNull()
                    ListRow(
                        title = onlyRoot?.label ?: stringResource(R.string.storage_cleanup_all_storage),
                        icon = if (onlyRoot?.removable == true) Icons.Rounded.Usb else Icons.Rounded.SdStorage,
                        trailing = Trailing.Check(onlyRoot != null || chosenRoot == null),
                        modifier = Modifier.focusRequester(firstRoot),
                        onClick = { if (onlyRoot == null) choose(null) },
                    )
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
                    if (mounted.size > 1) {
                        items(mounted, key = { it.dir.path }) { root ->
                            ListRow(
                                title = root.label,
                                icon = if (root.removable) Icons.Rounded.Usb else Icons.Rounded.SdStorage,
                                trailing = Trailing.Check(chosenRoot == root.dir),
                                onClick = { choose(root.dir) },
                            )
                        }
                    }
                }
                if (!deleting && selection.isNotEmpty()) {
                    PillButton(
                        text = stringResource(R.string.storage_cleanup_delete_selected, Formatter.formatShortFileSize(context, selectedBytes)),
                        danger = true,
                        onClick = { confirming = true },
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (!deleting) {
                    PillButton(stringResource(R.string.storage_cleanup_close), Modifier.focusRequester(close), onClick = onDismiss)
                }
            }
            Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f)) {
                outcome?.let { result ->
                    PanelNote(
                        stringResource(R.string.storage_cleanup_freed, Formatter.formatShortFileSize(context, result.freedBytes)),
                        EvimColors.Online,
                    )
                    if (result.failedCount > 0) {
                        PanelNote(stringResource(R.string.storage_cleanup_delete_failed, result.failedCount), EvimColors.Warning)
                    }
                }
                val found = candidates
                when {
                    access == null -> FilesMessage(stringResource(R.string.files_loading))
                    access == false -> FilesMessage(stringResource(accessError))
                    deleting -> FilesMessage(stringResource(R.string.storage_cleanup_deleting))
                    roots?.isEmpty() == true -> FilesMessage(stringResource(R.string.storage_cleanup_no_storage))
                    found == null -> {
                        val scanned by progress.collectAsState()
                        FilesMessage(stringResource(R.string.storage_cleanup_scanning, scanned))
                    }
                    found.isEmpty() -> FilesMessage(stringResource(R.string.storage_cleanup_empty))
                    else -> key(chosenRoot, reload) {
                        CleanupList(
                            candidates = found,
                            isChecked = { it.file in selection },
                            onToggle = { item ->
                                if (selection.remove(item.file) != null) {
                                    selectedBytes -= item.size
                                } else {
                                    selection[item.file] = item
                                    selectedBytes += item.size
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirming) {
        ConfirmPanel(
            title = stringResource(R.string.storage_cleanup_confirm_title),
            body = stringResource(R.string.storage_cleanup_confirm_body, selection.size),
            confirm = stringResource(R.string.files_delete),
            danger = true,
            onConfirm = {
                confirming = false
                deleting = true
                outcome = null
                val selected = selection.values.toList()
                scope.launch {
                    outcome = StorageCleaner.delete(selected)
                    reload++
                    deleting = false
                }
            },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun CleanupList(candidates: List<CleanupItem>, isChecked: (CleanupItem) -> Boolean, onToggle: (CleanupItem) -> Unit) {
    val context = LocalContext.current
    val groups = remember(candidates) {
        candidates.groupBy { it.category }.mapValues { (_, entries) -> entries to entries.sumOf { it.size } }
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        for (category in CleanupCategory.entries) {
            val (entries, bytes) = groups[category] ?: continue
            item(key = category.name) {
                val title = stringResource(when (category) {
                    CleanupCategory.LARGE -> R.string.storage_cleanup_large
                    CleanupCategory.JUNK -> R.string.storage_cleanup_junk
                    CleanupCategory.EMPTY_FOLDER -> R.string.storage_cleanup_empty_folders
                })
                Text(
                    stringResource(R.string.storage_cleanup_category_size, title, Formatter.formatShortFileSize(context, bytes)),
                    color = EvimColors.TextDim,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp, bottom = 5.dp),
                )
            }
            items(entries, key = { it.file.path }) { entry ->
                val checked = isChecked(entry)
                ListRow(
                    title = entry.relativePath,
                    subtitle = stringResource(R.string.storage_cleanup_category_size, entry.root.label, Formatter.formatShortFileSize(context, entry.size)),
                    trailing = Trailing.Check(checked),
                    modifier = Modifier.semantics {
                        role = Role.Checkbox
                        toggleableState = ToggleableState(checked)
                    },
                    onClick = { onToggle(entry) },
                )
            }
        }
    }
}
