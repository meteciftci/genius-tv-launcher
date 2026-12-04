package dev.evim.tv.data

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import androidx.core.content.edit

/** Kullanıcının sıralama, gizleme ve renk tercihleri. Cihazda saklanır. */
class LauncherPrefs(private val context: Context) {
    private val sp = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private val settingsPackage by lazy { Intent(Settings.ACTION_SETTINGS).resolveActivity(context.packageManager)?.packageName }

    internal fun backupValues(): Map<String, Any?> = sp.all.filterKeys { backupType(it) != null }

    internal fun replaceBackupValues(values: Map<String, Any?>) = sp.replaceBackupValues(::backupType, values)

    // Yedekteki PIN bilinmeyebilir; izin listesi geri gelir, çocuk modu kapalı başlar.
    internal fun restoreBackupValues(values: Map<String, Any?>) = replaceBackupValues(values + (KEY_KIDS_MODE to false))

    // Kurulum bayrağı, yoksayılan güncelleme ve uyku zamanlayıcısı bu TV'de kalır.
    internal fun backupType(key: String): BackupPrefType? = when (key) {
        KEY_ORDER, KEY_PIN, KEY_REMOTE_TOKEN, KEY_DEVICE_ORDER, KEY_TUYA_USER_CODE,
        KEY_CITY, KEY_REGION -> BackupPrefType.TEXT
        KEY_HIDDEN, KEY_LOCKED, KEY_KIDS_ALLOWED -> BackupPrefType.TEXT_SET
        KEY_REMOTE_ENABLED, KEY_KIDS_MODE -> BackupPrefType.BOOLEAN
        KEY_REMOTE_PORT, KEY_WIDGET_LIMIT -> BackupPrefType.INT
        KEY_LAT, KEY_LON -> BackupPrefType.FLOAT
        else -> when {
            key.startsWith(COLOR_PREFIX) -> BackupPrefType.INT
            key.startsWith(DEVICE_NAME_PREFIX) -> BackupPrefType.TEXT
            else -> null
        }
    }

    internal fun validateBackupValues(values: Map<String, Any?>) {
        (values[KEY_PIN] as? String)?.let { require(PinLock.isValidHash(it)) }
        (values[KEY_REMOTE_TOKEN] as? String)?.let { require(it.matches(Regex("[0-9a-f]{24}"))) }
        (values[KEY_REMOTE_PORT] as? Int)?.let { require(it in 1..65535) }
        (values[KEY_WIDGET_LIMIT] as? Int)?.let { require(it > 0) }
        (values[KEY_LAT] as? Float)?.let { require(it in -90f..90f) }
        (values[KEY_LON] as? Float)?.let { require(it in -180f..180f) }
    }

    var order: List<String>
        get() = sp.getString(KEY_ORDER, "").orEmpty().split(',').filter { it.isNotBlank() }
        set(value) = sp.edit { putString(KEY_ORDER, value.joinToString(",")) }

    /** Evim widget'ındaki cihazların sırası (cihaz anahtarları). */
    var deviceOrder: List<String>
        get() = sp.getString(KEY_DEVICE_ORDER, "").orEmpty().split(',').filter { it.isNotBlank() }
        set(value) = sp.edit { putString(KEY_DEVICE_ORDER, value.joinToString(",")) }

    var hidden: Set<String>
        get() = sp.getStringSet(KEY_HIDDEN, emptySet()).orEmpty().toSet()
        set(value) = sp.edit { putStringSet(KEY_HIDDEN, value) }

    /** Açılırken PIN sorulan kartlar. */
    var locked: Set<String>
        get() = sp.getStringSet(KEY_LOCKED, emptySet()).orEmpty().toSet()
        set(value) = sp.edit { putStringSet(KEY_LOCKED, value) }

    /** [PinLock.hash] çıktısı; null ise kilit kapalı. */
    var pinHash: String?
        get() = sp.getString(KEY_PIN, null)
        set(value) = sp.edit { if (value == null) remove(KEY_PIN) else putString(KEY_PIN, value) }

    val kidsModeEnabled: Boolean
        get() = sp.getBoolean(KEY_KIDS_MODE, false)

    internal val kidsAllowedApps: Set<String>
        get() = sp.getStringSet(KEY_KIDS_ALLOWED, emptySet()).orEmpty().toSet()

    internal fun enableKidsMode(allowedApps: Set<String>) {
        check(pinHash != null)
        sp.edit {
            putStringSet(KEY_KIDS_ALLOWED, allowedApps.filterTo(mutableSetOf(), ::canAllowInKidsMode))
            putBoolean(KEY_KIDS_MODE, true)
        }
    }

    internal fun disableKidsMode() = sp.edit { putBoolean(KEY_KIDS_MODE, false) }

    // Dosyalar ve ayarlar, izin listesinde bulunsalar bile çocuk modunda açılmaz.
    internal fun canAllowInKidsMode(packageName: String): Boolean =
        packageName != context.packageName && packageName != FILES_APP &&
            packageName !in SETTINGS_PACKAGES && packageName != settingsPackage

    fun kidsModeAllows(packageName: String): Boolean = !kidsModeEnabled ||
        (canAllowInKidsMode(packageName) && packageName in sp.getStringSet(KEY_KIDS_ALLOWED, emptySet()).orEmpty())

    /** Ana ekrandaki kartta "Yoksay" denen sürüm; daha yenisi çıkınca kart yeniden görünür. */
    var ignoredUpdate: String?
        get() = sp.getString(KEY_IGNORED_UPDATE, null)
        set(value) = sp.edit { putString(KEY_IGNORED_UPDATE, value) }

    /** Uyku zamanlayıcısının bitişi; 0 ise zamanlayıcı yok. */
    var sleepTimerEndMillis: Long
        get() = sp.getLong(KEY_SLEEP_TIMER_END, 0L)
        set(value) {
            val edit = sp.edit()
            if (value == 0L) edit.remove(KEY_SLEEP_TIMER_END) else edit.putLong(KEY_SLEEP_TIMER_END, value)
            check(edit.commit())
        }

    fun observeSleepTimer(onChanged: (Long) -> Unit): AutoCloseable {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY_SLEEP_TIMER_END) onChanged(sleepTimerEndMillis)
        }
        sp.registerOnSharedPreferenceChangeListener(listener)
        return AutoCloseable { sp.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    /** Telefondan kumanda sunucusu açık mı; varsayılan kapalı. */
    var remoteEnabled: Boolean
        get() = sp.getBoolean(KEY_REMOTE_ENABLED, false)
        set(value) = sp.edit { putBoolean(KEY_REMOTE_ENABLED, value) }

    /** Telefonun adresindeki gizli anahtar; ilk kullanımda üretilir, sıfırlanana kadar aynı kalır. */
    var remoteToken: String
        get() = sp.getString(KEY_REMOTE_TOKEN, null) ?: PhoneRemote.newToken().also { remoteToken = it }
        set(value) = sp.edit { putString(KEY_REMOTE_TOKEN, value) }

    /** Adres yer imi olarak kalsın diye son kullanılan kapı. */
    var remotePort: Int
        get() = sp.getInt(KEY_REMOTE_PORT, PhoneRemote.DEFAULT_PORT)
        set(value) = sp.edit { putInt(KEY_REMOTE_PORT, value) }

    fun customColor(packageName: String): Int? =
        if (sp.contains(colorKey(packageName))) sp.getInt(colorKey(packageName), 0) else null

    fun setCustomColor(packageName: String, argb: Int?) = sp.edit {
        if (argb == null) remove(colorKey(packageName)) else putInt(colorKey(packageName), argb)
    }

    var city: City
        get() = City(
            name = sp.getString(KEY_CITY, null) ?: City.DEFAULT.name,
            latitude = sp.getFloat(KEY_LAT, City.DEFAULT.latitude.toFloat()).toDouble(),
            longitude = sp.getFloat(KEY_LON, City.DEFAULT.longitude.toFloat()).toDouble(),
            region = sp.getString(KEY_REGION, null) ?: City.DEFAULT.region,
        )
        set(value) = sp.edit {
            putString(KEY_CITY, value.name)
            putFloat(KEY_LAT, value.latitude.toFloat())
            putFloat(KEY_LON, value.longitude.toFloat())
            putString(KEY_REGION, value.region)
        }

    /** Kullanıcının launcher'da verdiği cihaz adı; yoksa cihazın kendi adı kullanılır. */
    fun deviceName(key: String): String? = sp.getString(nameKey(key), null)

    fun setDeviceName(key: String, name: String?) = sp.edit {
        if (name.isNullOrBlank()) remove(nameKey(key)) else putString(nameKey(key), name.trim())
    }

    /** Kaldırılan cihazın adı ve sıradaki yeri unutulur. */
    fun forgetDevice(key: String) {
        setDeviceName(key, null)
        deviceOrder = deviceOrder - key
    }

    /** Evim widget'ında en fazla kaç kart gösterilir; fazlası "Diğer" kartına girer. */
    var widgetLimit: Int
        get() = sp.getInt(KEY_WIDGET_LIMIT, 4)
        set(value) = sp.edit { putInt(KEY_WIDGET_LIMIT, value) }

    /** İlk kurulum sihirbazı bir kez gösterildi mi (bitirilse de atlansa da). */
    var setupShown: Boolean
        get() = sp.getBoolean(KEY_SETUP_SHOWN, false)
        set(value) = sp.edit { putBoolean(KEY_SETUP_SHOWN, value) }

    /** Smart Life'taki kullanıcı kodu; hesap şifresi ya da jeton değil, yeniden bağlanırken yazmamak için. */
    var tuyaUserCode: String
        get() = sp.getString(KEY_TUYA_USER_CODE, "").orEmpty()
        set(value) = sp.edit { putString(KEY_TUYA_USER_CODE, value) }

    private fun colorKey(packageName: String) = COLOR_PREFIX + packageName

    private fun nameKey(key: String) = DEVICE_NAME_PREFIX + key

    private companion object {
        const val COLOR_PREFIX = "color_"
        const val DEVICE_NAME_PREFIX = "device_name_"
        const val KEY_ORDER = "order"
        const val KEY_HIDDEN = "hidden"
        const val KEY_LOCKED = "locked"
        const val KEY_PIN = "pin"
        const val KEY_KIDS_MODE = "kids_mode"
        const val KEY_KIDS_ALLOWED = "kids_allowed_apps"
        val SETTINGS_PACKAGES = setOf("com.android.tv.settings", "com.android.settings", "com.google.android.tv.settings")
        const val KEY_REMOTE_ENABLED = "remote_enabled"
        const val KEY_REMOTE_TOKEN = "remote_token"
        const val KEY_REMOTE_PORT = "remote_port"
        const val KEY_IGNORED_UPDATE = "ignored_update"
        const val KEY_SLEEP_TIMER_END = "sleep_timer_end"
        const val KEY_DEVICE_ORDER = "device_order"
        const val KEY_TUYA_USER_CODE = "tuya_user_code"
        const val KEY_SETUP_SHOWN = "setup_shown"
        const val KEY_WIDGET_LIMIT = "widget_limit"
        const val KEY_CITY = "city"
        const val KEY_LAT = "lat"
        const val KEY_LON = "lon"
        const val KEY_REGION = "region"
    }
}
