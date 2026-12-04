package dev.evim.tv.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.evim.tv.LauncherViewModel
import dev.evim.tv.R
import dev.evim.tv.data.home.EufyCamera
import dev.evim.tv.homeEditMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private sealed interface CameraStep {
    data object Intro : CameraStep
    data object User : CameraStep
    data class Password(val user: String) : CameraStep
    /** Kamera ev ağında bulunamadı; adresi sorulur. */
    data class Ip(val user: String, val password: String) : CameraStep
    data object Checking : CameraStep
    data class Failed(val message: Int) : CameraStep
}

/**
 * Eufy kamera ekleme: kameranın RTSP yayını açılır, IP adresi ile RTSP kullanıcı adı ve parolası yazılır.
 * Kaydetmeden önce kamerayla konuşulup bilgiler denenir. Bilgiler yalnızca bu TV'de, uygulamanın kendi
 * deposunda kalır.
 */
@Composable
internal fun EufyAddFlow(vm: LauncherViewModel, focus: FocusRequester, onDone: () -> Unit) {
    var step by remember { mutableStateOf<CameraStep>(CameraStep.Intro) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(step) { runCatching { focus.requestFocus() } }
    val defaultName = stringResource(R.string.camera_default_name)

    PanelHeader(stringResource(R.string.card_camera_title), stringResource(R.string.brand_eufy), Icons.Rounded.Videocam, EvimColors.Camera)
    fun add(user: String, password: String, ip: String?) {
        step = CameraStep.Checking
        scope.launch {
            step = try {
                when (vm.addCamera(defaultName, ip, user, password)) {
                    EufyCamera.Check.OK -> return@launch onDone()
                    EufyCamera.Check.WRONG_LOGIN -> CameraStep.Failed(R.string.camera_wrong_login)
                    EufyCamera.Check.NO_STREAM -> CameraStep.Failed(R.string.camera_no_stream)
                    // Kendiliğinden bulunamadıysa adres sorulur; yazılan adreste de yoksa hata
                    EufyCamera.Check.UNREACHABLE -> if (ip == null) CameraStep.Ip(user, password) else CameraStep.Failed(R.string.camera_unreachable)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                CameraStep.Failed(error.homeEditMessage(vm.homeCredentialsLost))
            }
        }
    }

    when (val current = step) {
        CameraStep.Intro -> {
            PanelText(stringResource(R.string.camera_intro))
            PanelActions { PillButton(stringResource(R.string.tuya_continue), Modifier.focusRequester(focus), primary = true) { step = CameraStep.User } }
        }
        CameraStep.User -> Field(stringResource(R.string.camera_user_body), "", KeyboardType.Ascii, secret = false, focus) { user ->
            step = CameraStep.Password(user)
        }
        is CameraStep.Password -> Field(stringResource(R.string.camera_password_body), "", KeyboardType.Password, secret = true, focus) { password ->
            add(current.user, password, ip = null)
        }
        is CameraStep.Ip -> {
            PanelNote(stringResource(R.string.camera_not_found))
            Field(stringResource(R.string.camera_ip_body), "192.168.", KeyboardType.Decimal, secret = false, focus) { ip ->
                add(current.user, current.password, ip)
            }
        }
        CameraStep.Checking -> {
            PanelNote(stringResource(R.string.camera_checking), EvimColors.Accent)
            PanelActions { PillButton(stringResource(R.string.cancel), Modifier.focusRequester(focus)) { step = CameraStep.User } }
        }
        is CameraStep.Failed -> {
            PanelNote(stringResource(current.message), EvimColors.Danger)
            PanelActions { PillButton(stringResource(R.string.tuya_retry), Modifier.focusRequester(focus), primary = true) { step = CameraStep.User } }
        }
    }
}
