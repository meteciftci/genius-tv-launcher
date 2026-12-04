package dev.evim.tv.data

import android.content.ComponentName
import dev.evim.tv.MainActivity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Eski adıyla (Genius Launcher, `dev.evim.tv`) kurulu sürümden geçiş. Yayın anahtarı kaybolduğu için uygulama
 * yeni bir paket adıyla yayınlanıyor; eski sürümün güncelleyicisi yeni APK'yı ayrı bir uygulama olarak kurar.
 * Yeni uygulama açılınca eskisini bulur, Home tuşu eskisindeyse kendine alır ve eskisini kaldırır.
 * Eskinin ayarları taşınamaz: verisi başka imzalı bir uygulamaya kapalı. ADB çağrıları arka plan iş parçacığından.
 */
class LegacyApp(private val context: Context) {
    private val adb = LocalAdb(context)

    val installed: Boolean
        get() = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess

    /** Home'a basınca eski uygulama mı açılıyor? Öyleyse sistemin ana ekranı zaten kapatılmıştır. */
    private val isHome: Boolean
        get() {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            return context.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == PACKAGE
        }

    /** Home eskisindeyse önce yenisine verilir ki kaldırılınca TV ana ekransız kalmasın; sonra eskisi kaldırılır. */
    fun takeOver() {
        if (isHome) adb.shell("cmd package set-home-activity --user 0 ${ComponentName(context, MainActivity::class.java).flattenToShortString()}")
        // Yalnızca TV'nin ana kullanıcısından; başka bir kullanıcı profili varsa onunki kalır
        adb.shell("pm uninstall --user 0 $PACKAGE")
    }

    companion object {
        const val PACKAGE = "dev.evim.tv"
    }
}
