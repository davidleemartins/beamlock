package io.github.davidleemartins.beamlock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.davidleemartins.beamlock.Controller

internal const val REPO = "https://github.com/davidleemartins/beamlock"

@Composable
fun BeamlockApp(
    controller: Controller,
    hasPermissions: Boolean,
    requestPermissions: () -> Unit,
    wallpaperColors: Boolean,
    setWallpaperColors: (Boolean) -> Unit,
) {
    var alphaSeen by remember { mutableStateOf(controller.prefs.alphaSeen) }
    var showSettings by remember { mutableStateOf(false) }
    var showCheck by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            !alphaSeen -> AlphaNotice { check ->
                controller.prefs.alphaSeen = true; alphaSeen = true
                showCheck = check
                if (!hasPermissions) requestPermissions()
            }
            !hasPermissions -> PermissionScreen(requestPermissions)
            showCheck -> CameraCheckScreen(controller) { showCheck = false }
            else -> Box(Modifier.fillMaxSize()) {
                // The camera keeps running under Settings so the lock isn't lost.
                CameraScreen(controller, openCheck = { showCheck = true }) { showSettings = true }
                if (showSettings) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SettingsScreen(controller, wallpaperColors, setWallpaperColors, openCheck = { showSettings = false; showCheck = true }) { showSettings = false }
                }
            }
        }
    }
}
