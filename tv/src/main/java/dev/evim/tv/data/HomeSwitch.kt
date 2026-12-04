package dev.evim.tv.data

import android.content.ComponentName
import dev.evim.tv.MainActivity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/** Ana ekrana geçmeden önceki denetimin sonucu. */
sealed interface SwitchCheck {
    /** Bağlı olunan Wi-Fi ağını kapatılacak uygulama kaydetmiş; geçilirse TV internetsiz kalır. */
    data object Blocked : SwitchCheck

    /** Geçilebilir; [erasesOtherNetworks] ise kullanılmayan bazı kayıtlı ağlar silinecek. */
    data class Ready(val erasesOtherNetworks: Boolean) : SwitchCheck
}

class HomeSwitchBlockedException : IllegalStateException()

/** Kayıtlı Wi-Fi ağlarını kaydeden paketler ve son bağlanılan ağın işareti. */
internal fun wifiNetworkOwners(adb: LocalAdb): List<Pair<String, Boolean>> {
    val ownerPattern = Regex("cname=(\\S+)")
    // Döküm günlerce açık kalan TV'de megabaytlarca olabilir; yalnızca ağ kayıt satırları alınır
    return adb.shell("dumpsys wifi | grep 'cname='; true").lineSequence().mapNotNull { line ->
        val owner = ownerPattern.find(line)?.groupValues?.get(1) ?: return@mapNotNull null
        owner to line.contains("mostRecentlyConnected=true")
    }.toList()
}

/**
 * Home tuşunu Genius TV Launcher ile Google TV arasında değiştirir (tools/mibox/ana_ekran.sh'nin uygulama içi hali).
 * Google TV kendi ana ekranı açıkken başka launcher'ları yok sayar; bu yüzden kapatılır (kaldırılmaz).
 * Eski Android TV'nin (Android 9, Mi Box S 1. nesil) ana ekranı da sistem önceliğiyle her zaman kazanır;
 * o da aynı şekilde kapatılır. Hangisi yüklüyse yalnızca ona dokunulur.
 * Sıra Free My TV'den: önce kurulum sihirbazı, sonra ana ekran; tersinde sihirbazın kurtarma ekranı
 * Home'u alır ve orada yeniden başlatmak bir Xiaomi'yi fabrika ayarlarına döndürmüş.
 * ADB çağrıları arka plan iş parçacığından yapılmalı.
 */
class HomeSwitch(private val context: Context) {
    private val adb = LocalAdb(context)

    /** ADB gerektirmez: Home'a basınca açılacak etkinlik bu uygulamanınki mi? */
    val isGeniusHome: Boolean
        get() {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            return resolved?.activityInfo?.packageName == context.packageName
        }

    /**
     * Android kapatılan uygulamanın kaydettiği Wi-Fi ağlarını siler. Bağlı olunan ağı Google TV parçalarından
     * biri kaydettiyse geçiş yapılmaz; başka ağlar silinecekse kullanıcıya söylenir.
     */
    fun check(): SwitchCheck {
        val owners = wifiNetworkOwners(adb).filter { (owner, _) -> owner in GOOGLE_PACKAGES }
        if (owners.any { (_, current) -> current }) return SwitchCheck.Blocked
        return SwitchCheck.Ready(erasesOtherNetworks = owners.isNotEmpty())
    }

    fun toGenius() {
        // applicationId paket adından (dev.evim.tv) farklı olduğu için ".MainActivity" kısaltması kullanılamaz
        val self = ComponentName(context, MainActivity::class.java).flattenToShortString()
        val installed = installedPackages(adb)
        // Onay ekranı açıkken ağ değişmiş olabilir.
        if (check() == SwitchCheck.Blocked) throw HomeSwitchBlockedException()
        adb.shell("cmd package set-home-activity $self")
        if (SETUP_PACKAGE in installed) adb.shell("pm disable-user --user 0 $SETUP_PACKAGE")
        STOCK_HOMES.filter { it.substringBefore('/') in installed }.forEach { adb.shell("pm disable-user --user 0 ${it.substringBefore('/')}") }
        adb.shell("cmd package set-home-activity $self")
    }

    fun toGoogle() = revert(adb)

    /** Home'u Google TV'ye verir ve bu uygulamayı TV'den kaldırır; verileri de onunla birlikte silinir. */
    fun uninstall() {
        toGoogle()
        // Komut bu süreci de sonlandırır; cevabı beklenmez
        runCatching { adb.shell("pm uninstall ${context.packageName}") }
    }

    companion object {
        private const val SETUP_PACKAGE = "com.google.android.tungsten.setupwraith"

        // Sistemin kendi ana ekranları; ikisi birden varsa sonuncu (Google TV) Home'u geri alır
        private val STOCK_HOMES = listOf(
            "com.google.android.tvlauncher/.MainActivity",
            "com.google.android.apps.tv.launcherx/.home.HomeActivity",
        )
        private val GOOGLE_PACKAGES = STOCK_HOMES.map { it.substringBefore('/') }.toSet() + SETUP_PACKAGE

        /** Kapatılmış olanlar da dahil yüklü paketler. */
        private fun installedPackages(adb: LocalAdb): Set<String> =
            adb.shell("pm list packages --user 0").lines().map { it.removePrefix("package:").trim() }.toSet()

        /** Sistemin ana ekranına dönüş; önce ana ekran açılır ki kurulum sihirbazının kurtarma ekranı Home'u almasın. */
        fun revert(adb: LocalAdb) {
            val installed = installedPackages(adb)
            STOCK_HOMES.filter { it.substringBefore('/') in installed }.forEach { home ->
                adb.shell("pm enable ${home.substringBefore('/')}")
                adb.shell("cmd package set-home-activity $home")
            }
            if (SETUP_PACKAGE in installed) adb.shell("pm enable $SETUP_PACKAGE")
        }
    }
}
