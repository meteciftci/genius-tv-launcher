package dev.evim.tv.ui

import android.widget.Toast
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.rememberCoroutineScope
import dev.evim.tv.BuildConfig
import dev.evim.tv.R
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import dev.evim.tv.LauncherViewModel
import dev.evim.tv.data.FILES_APP
import dev.evim.tv.data.LauncherApp
import dev.evim.tv.data.home.CameraFeed
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import kotlinx.coroutines.flow.first
import java.util.Calendar

// Son kartta sağ oku durdurmak için FocusRequester.Cancel
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(vm: LauncherViewModel, cameraKey: String?, onCameraDismiss: () -> Unit) {
    val kidsMode = vm.kidsModeEnabled
    var focused by remember { mutableStateOf<LauncherApp?>(null) }
    var menuFor by remember { mutableStateOf<LauncherApp?>(null) }
    var showHidden by remember { mutableStateOf(false) }
    var movingPackage by remember { mutableStateOf<String?>(null) }
    var showWeather by remember { mutableStateOf(false) }
    var pickingCity by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var settingsAtUpdate by remember { mutableStateOf(false) }
    var showSmartHome by remember { mutableStateOf(false) }
    var showWizard by remember { mutableStateOf(false) }
    var showFiles by remember { mutableStateOf(false) }
    var showCleanup by remember { mutableStateOf(false) }
    var showPower by remember { mutableStateOf(false) }
    var showPhoneRemote by remember { mutableStateOf(false) }
    // PIN doğru girilince yapılacak iş; PIN yoksa önce oluşturulup sonra yapılacak iş
    var afterPin by remember { mutableStateOf<(() -> Unit)?>(null) }
    var afterNewPin by remember { mutableStateOf<(() -> Unit)?>(null) }
    // PIN belirlenmişse Genius ayarları da PIN ister; çocuk modunda bu denetim zorunlu.
    val withPin: (() -> Unit) -> Unit = { action -> if (kidsMode || vm.hasPin) afterPin = action else action() }
    // Dosyalar kartı bir uygulama değil, launcher'ın kendi ekranını açar
    val launch: (LauncherApp) -> Unit = { app ->
        if (vm.kidsModeAllows(app.packageName)) {
            if (app.packageName == FILES_APP) showFiles = true else vm.launch(app)
        }
    }
    val open: (LauncherApp) -> Unit = { app -> if (vm.isLocked(app)) afterPin = { launch(app) } else launch(app) }
    // Şehir ayarlardan seçildiyse sonunda hava paneline değil ayarlara dönülür
    var cityFromSettings by remember { mutableStateOf(false) }
    val firstCard = remember { FocusRequester() }
    val firstTopAction = remember { FocusRequester() }
    val weatherFocus = remember { FocusRequester() }
    val appRowState = rememberLazyListState()
    val windowInfo = LocalWindowInfo.current

    // Odaktaki uygulama listede değiştiyse (renk, sıra) güncel halini kullan
    val current = focused?.let { f -> vm.apps.firstOrNull { it.packageName == f.packageName } } ?: vm.apps.firstOrNull()
    // Animasyonlu renk yalnızca çizim aşamasında okunur; her karede ekran yeniden kurulmaz
    val accentState = animateColorAsState(current?.color ?: EvimColors.Picks.last(), tween(500), label = "accent")
    val accent: () -> Color = { accentState.value }

    // Açılışta ve mod değişince ilk karta, izinli kart yoksa hava durumuna odaklan.
    val firstKidsApp = if (kidsMode) vm.apps.firstOrNull()?.packageName else null
    LaunchedEffect(kidsMode, firstKidsApp) {
        snapshotFlow {
            windowInfo.isWindowFocused && !showWizard && (kidsMode || !vm.setupPending && vm.apps.isNotEmpty())
        }.first { it }
        if (kidsMode && firstKidsApp == null) {
            weatherFocus.requestFocus()
            return@LaunchedEffect
        }
        if (appRowState.firstVisibleItemIndex != 0) appRowState.scrollToItem(0)
        snapshotFlow {
            val firstPackage = vm.apps.firstOrNull()?.packageName
            windowInfo.isWindowFocused && appRowState.layoutInfo.visibleItemsInfo.any { it.index == 0 && it.key == firstPackage }
        }.first { it }
        firstCard.requestFocus()
    }

    // Home tuşu açık olan her şeyi kapatır; kurulum sihirbazı bitmediyse açık kalır
    LaunchedEffect(vm.homePresses) {
        if (vm.homePresses == 0) return@LaunchedEffect
        menuFor = null
        showHidden = false
        movingPackage = null
        showWeather = false
        pickingCity = false
        cityFromSettings = false
        showSettings = false
        showSmartHome = false
        showWizard = false
        showFiles = false
        showCleanup = false
        showPower = false
        showPhoneRemote = false
        afterPin = null
        afterNewPin = null
        val homeFocus = if (kidsMode && vm.apps.isEmpty()) weatherFocus else firstCard
        runCatching { homeFocus.requestFocus() }
    }

    // Kumanda tuşuyla istenen kilitli uygulama ya da Dosyalar: kartla açılıyormuş gibi
    LaunchedEffect(vm.openRequest, vm.apps, kidsMode) {
        val pkg = vm.openRequest ?: return@LaunchedEffect
        if (!vm.kidsModeAllows(pkg)) {
            vm.openRequest = null
            return@LaunchedEffect
        }
        val app = vm.apps.firstOrNull { it.packageName == pkg } ?: (vm.hiddenApps.firstOrNull { it.packageName == pkg })
        if (app == null && vm.apps.isEmpty()) return@LaunchedEffect
        vm.openRequest = null
        if (app != null) open(app)
    }

    // Ana ekranda geri tuşu hiçbir yere gitmez: taşıma modundaysa modu bitirir,
    // Google TV'deki gibi art arda iki basış ekran koruyucuyu başlatır
    var lastBack by remember { mutableLongStateOf(0L) }
    BackHandler {
        if (kidsMode) return@BackHandler
        if (movingPackage != null) {
            movingPackage = null
            return@BackHandler
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBack < DOUBLE_BACK_MS) {
            lastBack = 0L
            vm.startScreensaver()
        } else {
            lastBack = now
        }
    }

    // Zemin rengini pencere teması çiziyor (themes.xml); burada ikinci kez boyamıyoruz
    Box(Modifier.fillMaxSize()) {
        HeroBackground(accent = accent)

        // Alt boşluk dar: uygulama kartları ekranın altına yakın dursun
        Column(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 30.dp, bottom = 14.dp)) {
            TopBar(
                vm = vm,
                onSmartHome = { showSmartHome = true },
                onGeniusSettings = { withPin { settingsAtUpdate = false; showSettings = true } },
                onPhoneRemote = { withPin { showPhoneRemote = true } },
                onCleanup = {
                    if (FILES_APP in vm.lockedApps) withPin { showCleanup = true } else showCleanup = true
                },
                onPower = { showPower = true },
                onExitKidsMode = { afterPin = vm::disableKidsMode },
                firstActionModifier = Modifier
                    .focusRequester(firstTopAction)
                    .focusProperties {
                        start = weatherFocus
                        if (kidsMode) down = weatherFocus
                    },
            )
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth()) {
                WeatherWidget(
                    city = vm.city.name,
                    forecast = vm.forecast,
                    onWeatherClick = { showWeather = true },
                    modifier = Modifier.focusRequester(weatherFocus).focusProperties {
                        up = firstTopAction
                        if (kidsMode || !BuildConfig.SMART_HOME || vm.homeDevices.isEmpty()) end = firstTopAction
                    },
                )
                if (!kidsMode) vm.updateNotice?.let { update ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        UpdateCard(
                            version = update.version,
                            onUpdate = { withPin { settingsAtUpdate = true; showSettings = true } },
                            onIgnore = { vm.ignoreUpdate(update) },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            Hero(app = current, accent = accent)

            Spacer(Modifier.height(34.dp))

            Row(verticalAlignment = Alignment.Bottom) {
                Text(stringResource(R.string.apps_title), color = EvimColors.TextFaint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("  ${vm.apps.size}", color = EvimColors.TextFaint, fontSize = 9.sp)
                Spacer(Modifier.width(14.dp))
                MoveHint(moving = movingPackage != null)
            }
            LazyRow(
                state = appRowState,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                // Odakta büyüyen kart ve arkasındaki hale kesilmesin
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 18.dp),
                modifier = Modifier.offset(x = (-6).dp, y = (-10).dp),
            ) {
                itemsIndexed(vm.apps, key = { _, app -> app.packageName }) { index, app ->
                    AppCard(
                        app = app,
                        moving = movingPackage == app.packageName,
                        locked = vm.isLocked(app),
                        modifier = (if (index == 0) Modifier.focusRequester(firstCard) else Modifier).focusProperties {
                            if (kidsMode || index == 0) up = weatherFocus
                            // Satırın sonunda sağ ok yerinde kalsın; yoksa odak en yakın öğeye, sağ üstteki Boşalt'a sıçrıyor
                            if (index == vm.apps.lastIndex) right = FocusRequester.Cancel
                        },
                        onFocused = { focused = app },
                        onClick = {
                            if (movingPackage != null) movingPackage = null else open(app)
                        },
                        onLongClick = { if (!kidsMode && movingPackage == null) menuFor = app },
                        onMove = { delta -> vm.move(app, delta) },
                    )
                }
            }
        }

        // Sağ üstte, büyük harfin eski yerinde; lite sürümde akıllı ev yok, sağ taraf boş kalır
        if (!kidsMode && BuildConfig.SMART_HOME) HomeWidget(
            vm = vm,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 86.dp, end = 48.dp)
                .width(300.dp),
        )

        menuFor?.let { app ->
            AppMenu(
                app = app,
                onDismiss = { menuFor = null },
                onOpen = { menuFor = null; open(app) },
                onMove = { menuFor = null; movingPackage = app.packageName },
                onHide = { menuFor = null; vm.hide(app) },
                onColor = { vm.setColor(app, it) },
                // Uygulama bilgisi ekranında "Aç" düğmesi var; kilitli kartta o da PIN ister
                onInfo = {
                    menuFor = null
                    if (vm.isLocked(app)) afterPin = { vm.openAppInfo(app) } else vm.openAppInfo(app)
                }.takeIf { app.packageName != FILES_APP },
                locked = vm.isLocked(app),
                onLock = {
                    menuFor = null
                    when {
                        vm.isLocked(app) -> afterPin = { vm.setLocked(app, false) }
                        vm.hasPin -> vm.setLocked(app, true)
                        else -> afterNewPin = { vm.setLocked(app, true) }
                    }
                },
            )
        }
        if (showFiles) {
            FilesDialog(vm, onDismiss = { showFiles = false })
        }
        if (showCleanup) CleanupDialog(onDismiss = { showCleanup = false })
        // Eski paket adıyla kurulu sürümden geçiş: Home'u devralıp eskisini kaldırmayı önerir
        if (!kidsMode && vm.showLegacyTakeover) {
            val legacyScope = rememberCoroutineScope()
            var legacyError by remember { mutableStateOf<Int?>(null) }
            ConfirmPanel(
                title = stringResource(R.string.legacy_title),
                body = legacyError?.let { stringResource(it) } ?: stringResource(R.string.legacy_body),
                confirm = stringResource(R.string.legacy_confirm),
                danger = false,
                onConfirm = { legacyScope.launch { legacyError = vm.takeOverLegacy() } },
                onDismiss = vm::dismissLegacy,
            )
        }
        if (showPhoneRemote) PhoneRemoteDialog(vm = vm, onDismiss = { showPhoneRemote = false })
        if (showPower) {
            PowerDialog(vm = vm, onDismiss = { showPower = false })
        }
        afterPin?.let { action ->
            PinDialog(
                title = stringResource(R.string.pin_enter_title),
                subtitle = null,
                check = vm::checkPin,
                onSuccess = { afterPin = null; action() },
                onDismiss = { afterPin = null },
            )
        }
        afterNewPin?.let { action ->
            PinDialog(
                title = stringResource(R.string.pin_create_title),
                subtitle = null,
                create = true,
                onSuccess = { pin -> vm.setPin(pin); afterNewPin = null; action() },
                onDismiss = { afterNewPin = null },
            )
        }
        // İlk açılışta kendiliğinden, sonra Genius ayarlarından
        if (showWizard || !kidsMode && vm.setupPending) {
            SetupWizardDialog(vm = vm, onDismiss = { showWizard = false })
        }
        if (BuildConfig.SMART_HOME && showSmartHome) {
            // Cihaz yokken panel doğrudan eklemeyle açılır
            val empty = remember { vm.homeDevices.isEmpty() }
            SmartHomeDialog(vm = vm, startAtAdd = empty, onDismiss = { showSmartHome = false })
        }
        // Gizli uygulamalar ve şehir seçimi bu panelin üstünde açılır; kapanınca panele dönülür
        if (showSettings) {
            SettingsDialog(
                startAtUpdate = settingsAtUpdate,
                vm = vm,
                onHiddenApps = { showHidden = true },
                onCity = { cityFromSettings = true; pickingCity = true },
                onWizard = { showSettings = false; showWizard = true },
                onDismiss = { showSettings = false },
            )
        }
        if (showWeather) {
            WeatherDialog(
                city = vm.city,
                forecast = vm.forecast,
                onChangeCity = {
                    showWeather = false
                    if (kidsMode) withPin { pickingCity = true } else pickingCity = true
                },
                onDismiss = { showWeather = false },
            )
        }
        if (pickingCity) {
            CityPickerDialog(
                results = vm.citySearchResults,
                searching = vm.citySearching,
                onQueryChange = vm::searchCity,
                onSelect = { city ->
                    vm.selectCity(city)
                    pickingCity = false
                    if (!cityFromSettings) showWeather = true
                    cityFromSettings = false
                },
                // Vazgeçilirse açıldığı panele geri dön
                onDismiss = {
                    pickingCity = false
                    if (!cityFromSettings) showWeather = true
                    cityFromSettings = false
                },
            )
        }
        if (showHidden) {
            HiddenAppsDialog(
                apps = vm.hiddenApps,
                onUnhide = vm::unhide,
                onDismiss = { showHidden = false },
            )
        }
        if (BuildConfig.SMART_HOME && cameraKey != null) {
            key(cameraKey) {
                val context = LocalContext.current
                var camera by remember { mutableStateOf<CameraFeed?>(null) }
                BackHandler(enabled = camera == null, onBack = onCameraDismiss)
                LaunchedEffect(Unit) {
                    val error = try {
                        camera = vm.cameraShortcut(cameraKey)
                        if (camera == null) R.string.keys_device_unavailable else null
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        R.string.action_failed
                    }
                    if (error != null) {
                        Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                        onCameraDismiss()
                    }
                }
                camera?.let { CameraDialog(it.name, it.url, it.ip, onDismiss = onCameraDismiss) }
            }
        }
    }
}

private const val DOUBLE_BACK_MS = 700L

@Composable
private fun Hero(app: LauncherApp?, accent: () -> Color) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(20.dp).height(2.dp).drawBehind { drawRect(accent().lighter(0.15f)) })
            Spacer(Modifier.width(8.dp))
            Text(greeting(), color = EvimColors.TextDim, fontSize = 14.sp)
        }
        AnimatedContent(
            targetState = app?.label.orEmpty(),
            transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
            label = "title",
        ) { label ->
            Text(
                text = label,
                color = Color.White,
                fontSize = 64.sp,
                lineHeight = 70.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-2).sp,
                maxLines = 1,
            )
        }
    }
}

/** Yalnızca taşıma modunda görünür. */
@Composable
private fun MoveHint(moving: Boolean, modifier: Modifier = Modifier) {
    Row(modifier.height(14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (moving) {
            Text(stringResource(R.string.move_hint), color = EvimColors.Warning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.move_hint_done), color = EvimColors.TextFaint, fontSize = 10.sp)
        }
    }
}

/** Sağ tarafa yayılan renk ve ince eğri çizgiler. */
@Composable
private fun HeroBackground(accent: () -> Color) {
    // Tam ekran radyal degradeyi her karede hesaplamak Mi Box'ta ~18 ms sürüyor.
    // Bunun yerine degradenin gri tonlu halini bir kez küçük bir resme çizip ekrana geriyoruz;
    // renk geçişi yalnızca resmin renk filtresini değiştiriyor.
    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val mask = glowMask()
                val dst = IntSize(size.width.toInt(), size.height.toInt())
                onDrawBehind {
                    drawImage(
                        mask,
                        dstSize = dst,
                        colorFilter = ColorFilter.tint(accent(), BlendMode.Modulate),
                        filterQuality = FilterQuality.Low,
                    )
                }
            },
    )
    // Çizgiler ve koyulaştırma değişmez: ekran dışı katmanda bir kez çizilip doku olarak saklanır
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithCache {
                val lines = Path().apply {
                    val count = 34
                    for (i in 0 until count) {
                        val y = size.height * (i / count.toFloat()) * 1.1f
                        moveTo(size.width * 0.42f, y + size.height * 0.35f)
                        cubicTo(
                            size.width * 0.62f, y + size.height * 0.05f,
                            size.width * 0.82f, y - size.height * 0.08f,
                            size.width * 1.02f, y - size.height * 0.22f,
                        )
                    }
                }
                val lineStroke = Stroke(width = 1.2f)
                // Metnin okunması için soldan ve alttan koyulaştır
                val leftFade = Brush.horizontalGradient(
                    0f to EvimColors.Background,
                    0.35f to EvimColors.Background.copy(alpha = 0.85f),
                    0.65f to Color.Transparent,
                )
                val bottomFade = Brush.verticalGradient(0.55f to Color.Transparent, 1f to EvimColors.Background)
                onDrawBehind {
                    drawPath(lines, Color.White.copy(alpha = 0.045f), style = lineStroke)
                    drawRect(leftFade)
                    drawRect(bottomFade)
                }
            },
    )
}

/**
 * Renkli parıltının şablonu: merkezde beyaz, ortada yarı koyu, kenarda saydam.
 * Modulate ile boyanınca vurgu renginin 0.95 → koyulaşmış 0.55 → saydam degradesini verir.
 */
private fun glowMask(): ImageBitmap {
    val w = 384
    val h = 216
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val paint = android.graphics.Paint().apply {
        shader = android.graphics.RadialGradient(
            w * 0.78f, h * 0.18f, w * 0.62f,
            intArrayOf(
                android.graphics.Color.argb(242, 255, 255, 255),
                android.graphics.Color.argb(140, 128, 128, 128),
                android.graphics.Color.argb(0, 0, 0, 0),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }
    android.graphics.Canvas(bitmap).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    return bitmap.asImageBitmap()
}

@Composable
private fun greeting(): String = stringResource(
    when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
        in 5..11 -> R.string.greeting_morning
        in 12..17 -> R.string.greeting_afternoon
        in 18..22 -> R.string.greeting_evening
        else -> R.string.greeting_night
    },
)
