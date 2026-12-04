package dev.evim.tv.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dadb.AdbAuthException
import dev.evim.tv.R
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.SocketTimeoutException

/** Temizlikte önerilen ya da seçilebilen bir sistem uygulaması. */
data class CleanupApp(
    val packageName: String,
    val label: String,
    val recommended: Boolean,
    /** Bağlı olunan Wi-Fi ağını bu uygulama kaydetmiş; kaldırılırsa ağ silinir, bu yüzden seçilemez. */
    val ownsCurrentWifi: Boolean,
)

enum class AdbState { READY, NEEDS_PERMISSION, OFF }

/**
 * İlk kurulum sihirbazı Home tuşu değişikliğini ve kaldırdığı sistem uygulamalarını files/setup.json'a yazar.
 * Geri alma, önceki sürümlerin bu dosyaya kaydettiği uyku ayarlarını da eski değerlerine döndürür.
 * Uygulamalar `pm uninstall -k --user 0` ile kaldırılır, `install-existing` ile geri gelir.
 * ADB çağrıları arka plan iş parçacığından yapılmalı.
 */
class Setup(private val context: Context) {
    private val adb = LocalAdb(context)
    private val file = File(context.filesDir, "setup.json")

    // Bağlantı kurulup cevap gelmiyorsa TV izin soruyordur; hiç bağlanılamıyorsa hata ayıklama kapalıdır
    fun adbState(): AdbState = runCatching { adb.probe(); AdbState.READY }.getOrElse {
        if (it is AdbAuthException || it is SocketTimeoutException) AdbState.NEEDS_PERMISSION else AdbState.OFF
    }

    val isXiaomi: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /** Kaldırılabilir olarak bilinen ve bu TV'de hâlâ yüklü olanlar; önerilenler önce. */
    fun cleanupCandidates(): List<CleanupApp> {
        val installed = adb.shell("pm list packages --user 0").lines().map { it.removePrefix("package:").trim() }.toSet()
        val wifiOwners = adb.shell("dumpsys wifi | grep 'cname='; true").lines()
            .filter { it.contains("mostRecentlyConnected=true") }
            .mapNotNull { Regex("cname=(\\S+)").find(it)?.groupValues?.get(1) }
            .toSet()
        val known = (if (isXiaomi) XIAOMI else emptyMap()) + COMMON
        return known.filterKeys { it in installed }.map { (pkg, recommended) ->
            CleanupApp(pkg, label(pkg), recommended, ownsCurrentWifi = pkg in wifiOwners)
        }.sortedWith(compareByDescending<CleanupApp> { it.recommended }.thenBy { it.label })
    }

    /** Seçilenleri kaldırır; kaldırılabilenleri kaydeder ve sayısını döner. */
    fun removeApps(packages: List<String>): Int {
        val log = read()
        val removed = log.optJSONArray(KEY_REMOVED).strings().toMutableSet()
        var count = 0
        for (pkg in packages) {
            if (runCatching { adb.shell("pm uninstall -k --user 0 $pkg") }.getOrNull()?.contains("Success") == true) {
                removed += pkg
                count++
            }
        }
        write(log.put(KEY_REMOVED, JSONArray(removed)))
        return count
    }

    val removedApps: List<String> get() = read().optJSONArray(KEY_REMOVED).strings()

    /** Kaldırılan uyku ayarları adımını geri almak için eski kaydı denetler. */
    private val hasLegacySettings: Boolean get() = read().has(KEY_SETTINGS)

    fun recordHome() = write(read().put(KEY_HOME, true))

    val changedHome: Boolean get() = read().optBoolean(KEY_HOME)

    val hasChanges: Boolean get() = removedApps.isNotEmpty() || hasLegacySettings || changedHome

    /**
     * Kaldırılan uygulamaları geri getirir ve önceki sürümlerden kalan uyku ayarlarını geri yükler.
     * [includeHome] ise Home tuşu da Google TV'ye verilir (kaldırma bunu zaten kendisi yapar).
     */
    fun undo(includeHome: Boolean) {
        val log = read()
        val failed = mutableListOf<String>()
        log.optJSONArray(KEY_REMOVED).strings().forEach { pkg ->
            if (runCatching { adb.shell("cmd package install-existing $pkg") }.isFailure) failed += pkg
        }
        log.optJSONObject(KEY_SETTINGS)?.let { saved ->
            saved.keys().forEach { id ->
                val (namespace, key) = id.split('/', limit = 2)
                val old = saved.getString(id)
                adb.shell(if (old == "null" || old.isEmpty()) "settings delete $namespace $key" else "settings put $namespace $key $old")
            }
        }
        if (includeHome && log.optBoolean(KEY_HOME)) HomeSwitch.revert(adb)
        // Geri gelemeyen uygulama kalırsa kayıtta durur ki tekrar denenebilsin
        write(JSONObject().apply { if (failed.isNotEmpty()) put(KEY_REMOVED, JSONArray(failed)) })
    }

    // Adı bir şey anlatmayan paketler için açıklayıcı ad ("Device configuration", "Market Feedback Agent")
    private fun label(pkg: String): String = LABELS[pkg]?.let(context::getString) ?: runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES)).toString()
    }.getOrDefault(pkg)

    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

    private fun write(json: JSONObject) = file.writeText(json.toString())

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }

    private companion object {
        const val KEY_REMOVED = "removed"
        const val KEY_SETTINGS = "settings"
        const val KEY_HOME = "home"

        // Paket → önerilir mi. Xiaomi listesi Mi Box S 1. ve 2. nesilde ve Mi TV Stick'te (Android 9) denendi;
        // güncelleme servisi bilerek yok
        val XIAOMI = mapOf(
            "com.xiaomi.statistic" to true,
            "com.miui.tv.analytics" to true,
            "com.xm.webcontent" to true,
            "com.mitv.tvhome.oemtab" to true,
            "com.mitv.tvhome.atv" to false,
            "com.xiaomo.tv.milegal" to true,
            "com.xiaomi.mitv.smartshare" to false,
            "com.mitv.tvhome.michannel" to false,
            "com.mitv.tvhome.mitvplus" to false,
            "com.xiaomi.mimusic2" to false,
            "com.mitv.gallery" to false,
            // Mi Wallpaper (Mi TV Stick): Xiaomi'nin ekran koruyucusu; seçiliyse kaldırılınca Android varsayılanına döner
            "com.mitv.dream" to false,
            "com.mitv.videoplayer" to false,
            "com.mitv.milinkservice" to false,
            // Mi Box S 1. nesil (Android 9)
            "android.autoinstalls.config.xioami.mibox3" to true,
            "com.xiaomi.mitv.mediaexplorer" to false,
        )
        val COMMON = mapOf(
            "tv.alphonso.alphonso_eula" to true,
            // Mi Box S 2. nesil (Google TV); Play'in iş ortağı uygulamalarını kendiliğinden kurmasını sağlar
            "android.autoinstalls.config.soc.amlogic" to true,
            "com.google.android.partnersetup" to true,
            "com.google.android.feedback" to true,
            "com.google.android.tv.bugreportsender" to true,
            // Yalnızca sistemin ana ekranındaki öneri satırlarını besler
            "com.google.android.tvrecommendations" to true,
            "com.google.android.youtube.tvkids" to false,
            // Google Play Müzik; hizmet 2020'de kapandı
            "com.google.android.music" to false,
            "com.android.printspooler" to false,
            "com.google.android.videos" to false,
            "com.netflix.ninja" to false,
            "com.google.android.youtube.tvmusic" to false,
            "com.google.android.play.games" to false,
            "com.amazon.amazonvideo.livingroom" to false,
            // MiTV-AYFR0'da görüldü. Bilerek yok: com.google.android.tv.remote.service (kumandanın sesli komutu ona bağlı
            // olabilir), com.google.android.tts (metin okuma; erişilebilirlik ve bazı uygulamalar kullanır) ve
            // com.xiaomi.wfdsinkhelperservice (Miracast ile ekran yansıtma)
            "com.google.android.syncadapters.calendar" to false,
        )

        val LABELS = mapOf(
            "android.autoinstalls.config.xioami.mibox3" to R.string.cleanup_label_autoinstall,
            "android.autoinstalls.config.soc.amlogic" to R.string.cleanup_label_autoinstall,
            "com.google.android.partnersetup" to R.string.cleanup_label_partnersetup,
            "com.google.android.feedback" to R.string.cleanup_label_feedback,
            "com.google.android.tv.bugreportsender" to R.string.cleanup_label_bugreport,
            "com.google.android.tvrecommendations" to R.string.cleanup_label_recommendations,
            "com.google.android.syncadapters.calendar" to R.string.cleanup_label_calendar,
        )
    }
}
