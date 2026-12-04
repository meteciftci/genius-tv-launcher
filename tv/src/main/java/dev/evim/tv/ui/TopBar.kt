package dev.evim.tv.ui

import android.text.format.DateFormat
import androidx.compose.ui.platform.LocalContext
import dev.evim.tv.BuildConfig
import dev.evim.tv.R
import androidx.compose.ui.res.stringResource
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.ui.draw.alpha
import androidx.tv.material3.Border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.ChildCare
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.NetworkWifi1Bar
import androidx.compose.material.icons.rounded.NetworkWifi2Bar
import androidx.compose.material.icons.rounded.NetworkWifi3Bar
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.tv.material3.Icon
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.evim.tv.LauncherViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TopBar(
    vm: LauncherViewModel,
    onSmartHome: () -> Unit,
    onGeniusSettings: () -> Unit,
    onPhoneRemote: () -> Unit,
    onCleanup: () -> Unit,
    onPower: () -> Unit,
    onExitKidsMode: () -> Unit,
    firstActionModifier: Modifier = Modifier,
) {
    val kidsMode = vm.kidsModeEnabled
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(kidsMode) {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
            if (!kidsMode) vm.refreshRam()
        }
    }

    // Saat biçimi ve tarih sistemin dil ve 12/24 saat ayarına uyar
    val context = LocalContext.current
    val locale = Locale.getDefault()
    val timeFormat = remember(locale) {
        SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", locale)
    }
    val dateFormat = remember(locale) { SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "EEEdMMM"), locale) }
    val timerEnd = vm.sleepTimerEndMillis
    val timerMinutes = if (timerEnd == 0L) {
        null
    } else {
        val remaining = (timerEnd - System.currentTimeMillis()).coerceAtLeast(0L)
        (remaining + 59_999L) / 60_000L
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Chip {
            Text(timeFormat.format(Date(now)), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text(dateFormat.format(Date(now)), color = EvimColors.TextDim, fontSize = 11.sp)
        }
        Spacer(Modifier.weight(1f))
        if (kidsMode) {
            Chip(startPadding = 4.dp, endPadding = 4.dp) {
                IconButton(
                    Icons.Rounded.ChildCare,
                    stringResource(R.string.kids_mode_disable),
                    modifier = firstActionModifier,
                    label = stringResource(R.string.kids_mode_title),
                    onClick = onExitKidsMode,
                )
                IconButton(Icons.Rounded.Tune, stringResource(R.string.settings_title), onClick = onGeniusSettings)
            }
        } else {
            if (BuildConfig.SMART_HOME) {
                HomeChip(vm = vm, onClick = onSmartHome, modifier = firstActionModifier)
                Spacer(Modifier.width(8.dp))
            }
            ShortcutsChip(
                vm = vm,
                onGeniusSettings = onGeniusSettings,
                onPhoneRemote = onPhoneRemote,
                onCleanup = onCleanup,
                onPower = onPower,
                timerMinutes = timerMinutes,
                wifiModifier = if (BuildConfig.SMART_HOME) Modifier else firstActionModifier,
            )
            Spacer(Modifier.width(8.dp))
            RamChip(vm = vm)
        }
    }
}

/** Evim kutusu: akıllı ev panelini açar; cihaz yokken eklemeye çağırır. */
@Composable
private fun HomeChip(vm: LauncherViewModel, onClick: () -> Unit, modifier: Modifier) {
    val devices = vm.homeDevices
    Surface(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
        border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, EvimColors.ChipBorder))),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = EvimColors.ChipSolid,
            contentColor = Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF111111),
        ),
    ) {
        Row(Modifier.fillMaxHeight().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("⌂", fontSize = 13.sp)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.home_title), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            val status = if (devices.isEmpty()) stringResource(R.string.home_add_device) else stringResource(R.string.home_device_count, devices.size)
            Text(status, fontSize = 11.sp, modifier = Modifier.alpha(0.7f))
            if (devices.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                // Yeşil: tüm cihazlar cevap veriyor; sarı: biri ulaşılamıyor
                val healthy = devices.all { it.reachable }
                Box(Modifier.size(5.dp).background(if (healthy) EvimColors.Online else EvimColors.Warning, CircleShape))
            }
        }
    }
}

/** Google TV'deki gibi hızlı ayar kısayolları; Wi-Fi ve Bluetooth simgeleri durumu da gösterir. */
@Composable
private fun ShortcutsChip(
    vm: LauncherViewModel,
    onGeniusSettings: () -> Unit,
    onPhoneRemote: () -> Unit,
    onCleanup: () -> Unit,
    onPower: () -> Unit,
    timerMinutes: Long?,
    wifiModifier: Modifier,
) {
    val status = vm.status
    val wifiIcon = when (status.wifiLevel) {
        null -> Icons.Rounded.WifiOff
        0, 1 -> Icons.Rounded.NetworkWifi1Bar
        2 -> Icons.Rounded.NetworkWifi2Bar
        3 -> Icons.Rounded.NetworkWifi3Bar
        else -> Icons.Rounded.Wifi
    }
    Chip(startPadding = 4.dp, endPadding = 4.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(wifiIcon, stringResource(R.string.shortcut_wifi), modifier = wifiModifier) {
                vm.openSettings(Settings.ACTION_WIFI_SETTINGS)
            }
            IconButton(
                if (status.bluetoothOn) Icons.Rounded.Bluetooth else Icons.Rounded.BluetoothDisabled,
                stringResource(R.string.shortcut_bluetooth),
            ) { vm.openAccessorySettings() }
            IconButton(Icons.Rounded.Tv, stringResource(R.string.shortcut_display_sound)) { vm.openSettings(Settings.ACTION_SOUND_SETTINGS) }
            IconButton(Icons.Rounded.CleaningServices, stringResource(R.string.storage_cleanup_title), onClick = onCleanup)
            IconButton(Icons.Rounded.Settings, stringResource(R.string.shortcut_settings)) { vm.openSettings(Settings.ACTION_SETTINGS) }
            IconButton(Icons.Rounded.PhoneAndroid, stringResource(R.string.remote_title), onClick = onPhoneRemote)
            IconButton(Icons.Rounded.Tune, stringResource(R.string.settings_title), onClick = onGeniusSettings)
            IconButton(
                Icons.Rounded.RestartAlt,
                stringResource(R.string.power_title),
                label = timerMinutes?.let { "☾ ${stringResource(R.string.power_timer_minutes, it)}" },
                onClick = onPower,
            )
        }
    }
}

@Composable
private fun IconButton(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = if (label == null) modifier.size(26.dp) else modifier.height(26.dp),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = EvimColors.TextDim,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF111111),
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = description, modifier = Modifier.size(15.dp))
            }
            if (label != null) {
                Text(label, fontSize = 11.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 6.dp))
            }
        }
    }
}


@Composable
private fun RamChip(vm: LauncherViewModel) {
    val used = vm.ram.usedFraction
    val message = vm.ramMessage?.let { stringResource(it.text, *it.args) }
    Chip(endPadding = 4.dp) {
        // Kutunun genişliği hep normal hâlinkine eşit: mesajlar ("TV'de izni onaylayın") daha uzun olunca üst çubuk
        // taşıyor, son öğe olan bu kutu daralıyor ve düğmenin yazısı alt satıra kayıp kırpılıyordu
        Box(contentAlignment = Alignment.CenterEnd) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.alpha(if (message == null) 1f else 0f)) {
                Text(stringResource(R.string.ram_label), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("  " + stringResource(R.string.percent, (used * 100).toInt()), color = EvimColors.TextDim, fontSize = 11.sp)
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier
                        .width(54.dp)
                        .height(3.dp)
                        .background(Color(0x33FFFFFF), RoundedCornerShape(50)),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(used.coerceIn(0f, 1f))
                            .background(EvimColors.Warning, RoundedCornerShape(50)),
                    )
                }
                Spacer(Modifier.width(8.dp))
                // Düğmenin normal genişliğini ayırır; düğme bunun üstünde durur
                RamButtonText(stringResource(R.string.ram_free))
            }
            // Mesaj varken düğme bütün kutuyu kaplar; aynı Surface kaldığı için odak kaybolmaz
            Surface(
                onClick = vm::freeRam,
                modifier = if (message == null) Modifier else Modifier.matchParentSize(),
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
                scale = ClickableSurfaceDefaults.scale(focusedScale = 1.05f),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = EvimColors.Warning.copy(alpha = 0.18f),
                    contentColor = EvimColors.Warning,
                    focusedContainerColor = EvimColors.Warning,
                    focusedContentColor = Color(0xFF111111),
                ),
            ) {
                Box(if (message == null) Modifier else Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    RamButtonText(message ?: stringResource(R.string.ram_free))
                }
            }
        }
    }
}

@Composable
private fun RamButtonText(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
    )
}

/** RAM kutusunun altında yeni sürümü duyurur. */
@Composable
fun UpdateCard(version: String, onUpdate: () -> Unit, onIgnore: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .background(EvimColors.ChipSolid, RoundedCornerShape(18.dp))
            .border(1.dp, EvimColors.ChipBorder, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = EvimColors.Online, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(stringResource(R.string.update_available), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.about_version, version), color = EvimColors.TextDim, fontSize = 11.sp)
        }
        Spacer(Modifier.width(16.dp))
        PillButton(stringResource(R.string.update_now), primary = true, onClick = onUpdate)
        Spacer(Modifier.width(8.dp))
        PillButton(stringResource(R.string.update_ignore), onClick = onIgnore)
    }
}

@Composable
private fun Chip(
    startPadding: androidx.compose.ui.unit.Dp = 14.dp,
    endPadding: androidx.compose.ui.unit.Dp = 14.dp,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(32.dp)
            // Arkadaki renk sürekli değiştiği için koyu, sade bir zemin: yazı her renkte okunur
            .background(EvimColors.ChipSolid, RoundedCornerShape(50))
            .border(1.dp, EvimColors.ChipBorder, RoundedCornerShape(50))
            .padding(start = startPadding, end = endPadding),
        content = content,
    )
}
