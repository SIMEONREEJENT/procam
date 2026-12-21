package com.example.procam

import android.Manifest.permission.CAMERA
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.procam.camera.HardwareKeyEvent
import com.example.procam.ui.CameraScreen
import com.example.procam.ui.ProCamTheme

val LocalVolumeKeyRegistrar = compositionLocalOf<(((HardwareKeyEvent) -> Boolean)?) -> Unit> { {} }

class MainActivity : ComponentActivity() {
    private var volumeKeyHandler: ((HardwareKeyEvent) -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            CompositionLocalProvider(LocalVolumeKeyRegistrar provides { volumeKeyHandler = it }) {
                ProCamTheme { PermissionGate() }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val mapped = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> HardwareKeyEvent.VOLUME_UP
                KeyEvent.KEYCODE_VOLUME_DOWN -> HardwareKeyEvent.VOLUME_DOWN
                else -> null
            }
            if (mapped != null && volumeKeyHandler?.invoke(mapped) == true) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    @Composable
    private fun PermissionGate() {
        fun has(p: String) = checkSelfPermission(p) == PERMISSION_GRANTED
        var camera by remember { mutableStateOf(has(CAMERA)) }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camera = it }
        // Re-check when returning from system settings.
        val owner = LocalLifecycleOwner.current
        DisposableEffect(owner) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, _ -> camera = has(CAMERA) }
            owner.lifecycle.addObserver(observer)
            onDispose { owner.lifecycle.removeObserver(observer) }
        }
        if (camera) CameraScreen() else Column(
            Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally
        ) {
            Text("ProCam needs the camera to show a preview and capture.")
            Button({ request.launch(CAMERA) }) { Text("Allow camera") }
            TextButton({
                startActivity(android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null)))
            }) { Text("Open app settings") }
        }
    }
}
