package dev.evim.tv.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dadb.AdbAuthException
import dev.evim.tv.R
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Temizlikte önerilen ya da seçilebilen bir sistem uygulaması. */
data class CleanupApp(
    val packageName: String,
    val label: String,
    val recommended: Boolean,
    /** Bağlı olunan Wi-Fi ağını bu uygulama kaydetmiş; kaldırılırsa ağ silinir, bu yüzden seçilemez. */
    val ownsCurrentWifi: Boolean,
)

enum class AdbState { READY, NEEDS_PERMISSION, OFF }

class SetupJournalException(cause: Throwable) : IOException("Kurulum kaydı okunamadı, yedek: setup.json.bak", cause)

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
        val mayNeedPermission = generateSequence(it) { error -> error.cause }
            .any { error -> error is AdbAuthException || error is SocketTimeoutException }
        if (mayNeedPermission) AdbState.NEEDS_PERMISSION else AdbState.OFF
    }

    val isXiaomi: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    /** Kaldırılabilir olarak bilinen ve bu TV'de hâlâ yüklü olanlar; önerilenler önce. */
    fun cleanupCandidates(): List<CleanupApp> {
        val installed = installedPackages()
        val wifiOwners = currentWifiOwners()
        val known = (if (isXiaomi) XIAOMI else emptyMap()) + COMMON
        return known.filterKeys { it in installed }.map { (pkg, recommended) ->
            CleanupApp(pkg, label(pkg), recommended, ownsCurrentWifi = pkg in wifiOwners)
        }.sortedWith(compareByDescending<CleanupApp> { it.recommended }.thenBy { it.label })
    }

    /** Seçilenleri kaldırır ve kaldırılan paketleri döner. */
    fun removeApps(packages: List<String>): Set<String> = synchronized(journalLock) {
        val log = read()
        val removed = log.optJSONArray(KEY_REMOVED).strings().toMutableSet()
        val pending = log.optJSONArray(KEY_PENDING_REMOVALS).strings().toMutableSet()
        val completed = mutableSetOf<String>()
        for (pkg in packages.distinct()) {
            // Komutla son kayıt arasında süreç kesilirse geri alma bekleyen paketi de görür.
            val newlyPending = pending.add(pkg)
            if (newlyPending) write(log.put(KEY_PENDING_REMOVALS, JSONArray(pending)))
            val owners = runCatching { currentWifiOwners() }.getOrNull()
            if (owners == null || pkg in owners) {
                if (newlyPending) pending.remove(pkg)
            } else {
                val success = runCatching { adb.shell("pm uninstall -k --user 0 $pkg") }
                    .getOrNull()?.lineSequence()?.any { it.trim() == "Success" } == true
                // Bağlantı koptuysa komut TV'de tamamlanmış olabilir.
                val stillInstalled = if (success) false else runCatching { pkg in installedPackages() }.getOrNull()
                if (stillInstalled == false) {
                    removed += pkg
                    completed += pkg
                }
                if (stillInstalled != null) pending.remove(pkg)
            }
            write(log.put(KEY_REMOVED, JSONArray(removed)).put(KEY_PENDING_REMOVALS, JSONArray(pending)))
        }
        completed
    }

    private fun currentWifiOwners(): Set<String> =
        wifiNetworkOwners(adb).filter { (_, current) -> current }.map { (owner, _) -> owner }.toSet()

    private fun installedPackages(): Set<String> =
        adb.shell("pm list packages --user 0").lines().map { it.removePrefix("package:").trim() }.toSet()

    val removedApps: List<String> get() = synchronized(journalLock) { read().optJSONArray(KEY_REMOVED).strings() }

    fun switchHome(homeSwitch: HomeSwitch) = synchronized(journalLock) {
        val log = read()
        homeSwitch.toGenius()
        write(log.put(KEY_HOME, true))
    }

    val hasChanges: Boolean
        get() = synchronized(journalLock) {
            val log = read()
            log.removalsToUndo().isNotEmpty() || log.has(KEY_SETTINGS) || log.optBoolean(KEY_HOME)
        }

    /**
     * Kaldırılan uygulamaları geri getirir ve önceki sürümlerden kalan uyku ayarlarını geri yükler.
     * [includeHome] ise Home tuşu da Google TV'ye verilir (kaldırma bunu zaten kendisi yapar).
     */
    fun undo(includeHome: Boolean) = synchronized(journalLock) {
        val log = read()
        val failed = mutableListOf<String>()
        log.removalsToUndo().forEach { pkg ->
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

    private fun read(): JSONObject {
        if (!file.exists()) return JSONObject()
        val bytes = file.readBytes()
        try {
            val parser = JSONTokener(bytes.toString(Charsets.UTF_8))
            val log = parser.nextValue() as? JSONObject ?: throw JSONException("Kurulum kaydı nesne olmalı")
            if (parser.nextClean() != '\u0000') throw JSONException("Kurulum kaydının sonunda fazladan veri var")
            for (key in listOf(KEY_REMOVED, KEY_PENDING_REMOVALS)) {
                if (log.has(key)) log.getJSONArray(key).strings()
            }
            if (log.has(KEY_SETTINGS)) log.getJSONObject(KEY_SETTINGS)
            if (log.has(KEY_HOME)) log.getBoolean(KEY_HOME)
            return log
        } catch (error: JSONException) {
            val backup = File(file.parentFile, "${file.name}.bak")
            if (!backup.exists()) writeAtomically(backup, bytes)
            throw SetupJournalException(error)
        }
    }

    private fun write(json: JSONObject) = writeAtomically(file, json.toString().toByteArray())

    private fun writeAtomically(destination: File, bytes: ByteArray) {
        val temp = File.createTempFile(destination.name, ".tmp", destination.parentFile)
        try {
            FileOutputStream(temp).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            Files.move(temp.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun JSONObject.removalsToUndo(): Set<String> =
        (optJSONArray(KEY_REMOVED).strings() + optJSONArray(KEY_PENDING_REMOVALS).strings()).toSet()

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }

    private companion object {
        val journalLock = Any()
        const val KEY_REMOVED = "removed"
        const val KEY_PENDING_REMOVALS = "pendingRemovals"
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
