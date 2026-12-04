package com.sempr.production

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sempr.production.camera.CameraScreen
import com.sempr.production.camera.CaptureMode
import com.sempr.production.capabilities.CapabilitiesScreen
import com.sempr.production.editor.EditorScreen
import com.sempr.production.ui.HomeScreen
import com.sempr.production.ui.theme.SemColors
import com.sempr.production.ui.theme.SemTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SemTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(SemColors.Black)
                        .safeDrawingPadding(),
                ) {
                    AppRoot()
                }
            }
        }
    }
}

enum class Screen { Home, CameraVideo, CameraPhoto, Capabilities, Editor, Color }

@Composable
fun AppRoot() {
    var screen by rememberSaveable { mutableStateOf(Screen.Home) }
    val goHome = { screen = Screen.Home }
    BackHandler(enabled = screen != Screen.Home) { goHome() }

    when (screen) {
        Screen.Home -> HomeScreen(onOpen = { screen = it })
        Screen.CameraVideo -> PermissionGate(onBack = goHome) {
            CameraScreen(initialMode = CaptureMode.VIDEO, onBack = goHome)
        }
        Screen.CameraPhoto -> PermissionGate(onBack = goHome) {
            CameraScreen(initialMode = CaptureMode.PHOTO, onBack = goHome)
        }
        Screen.Capabilities -> CapabilitiesScreen(onBack = goHome)
        Screen.Editor -> EditorScreen(startOnColor = false, onBack = goHome)
        Screen.Color -> EditorScreen(startOnColor = true, onBack = goHome)
    }
}

@Composable
fun PermissionGate(onBack: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val needed = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
    fun allGranted() = needed.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember { mutableStateOf(allGranted()) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted = allGranted() }

    LaunchedEffect(Unit) { if (!granted) launcher.launch(needed) }

    if (granted) {
        content()
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Для съёмки нужен доступ к камере и микрофону.", color = SemColors.White)
            Spacer(Modifier.height(16.dp))
            Button(onClick = { launcher.launch(needed) }) { Text("Разрешить") }
            TextButton(onClick = onBack) { Text("Назад") }
        }
    }
}
