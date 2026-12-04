package dev.evim.tv

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.evim.tv.data.CrashGuard
import dev.evim.tv.ui.EvimTheme
import dev.evim.tv.ui.HomeScreen

class MainActivity : ComponentActivity() {
    private val viewModel: LauncherViewModel by viewModels()
    private var cameraKey by mutableStateOf<String?>(null)
    private var returnAfterCamera = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashGuard.install(this)
        if (intent.getBooleanExtra("demo", false)) viewModel.enterDemo()
        viewModel.openRequest = intent.getStringExtra(EXTRA_OPEN)
        openCamera(intent)
        setContent {
            EvimTheme {
                HomeScreen(viewModel, cameraKey, onCameraDismiss = ::closeCamera)
            }
        }
    }

    // Launcher Home olduğu için çoğu zaman zaten açıktır; yeni istek buraya gelir
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra("demo", false)) viewModel.enterDemo()
        // Home tuşu: Dosyalar ya da ayarlar açıkken de ana ekrana dönülür
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            cameraKey = null
            returnAfterCamera = false
            viewModel.homePressed()
        }
        // Kumanda tuşuyla istenen kilitli uygulama ya da Dosyalar; Home'un kapattıklarından sonra açılır
        intent.getStringExtra(EXTRA_OPEN)?.let { viewModel.openRequest = it }
        openCamera(intent)
    }

    companion object {
        const val EXTRA_OPEN = "dev.evim.tv.OPEN"
        private const val EXTRA_CAMERA = "dev.evim.tv.CAMERA"
        private const val EXTRA_CAMERA_RETURN = "dev.evim.tv.CAMERA_RETURN"
        private var resumed = false

        internal fun cameraIntent(context: Context, key: String): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_CAMERA, key)
            .putExtra(EXTRA_CAMERA_RETURN, !resumed)
    }

    private fun openCamera(intent: Intent) {
        if (!BuildConfig.SMART_HOME) return
        val key = intent.getStringExtra(EXTRA_CAMERA) ?: return
        returnAfterCamera = returnAfterCamera || intent.getBooleanExtra(EXTRA_CAMERA_RETURN, false)
        cameraKey = key
        intent.removeExtra(EXTRA_CAMERA)
        intent.removeExtra(EXTRA_CAMERA_RETURN)
    }

    private fun closeCamera() {
        cameraKey = null
        // Başka bir uygulamadan gelindiyse launcher'ı arkaya alıp önceki göreve dönmeyi dene.
        if (returnAfterCamera) moveTaskToBack(true)
        returnAfterCamera = false
    }

    override fun onStart() {
        super.onStart()
        viewModel.startHomeUpdates()
    }

    override fun onStop() {
        super.onStop()
        viewModel.stopHomeUpdates()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        // Uygulama yüklenip kaldırılmış olabilir, RAM değişmiştir
        viewModel.refresh()
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }
}
