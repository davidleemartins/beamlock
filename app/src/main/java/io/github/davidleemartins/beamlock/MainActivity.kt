package io.github.davidleemartins.beamlock

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.davidleemartins.beamlock.ui.BeamlockApp
import io.github.davidleemartins.beamlock.ui.BeamlockTheme

class MainActivity : ComponentActivity() {

    override fun onStart() {
        super.onStart()
        if (::controller.isInitialized) controller.resume()
    }

    override fun onStop() {
        // Leaving the app (e.g. to watch a clip): release the camera; reopen on return.
        if (::controller.isInitialized) controller.pause()
        super.onStop()
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if ((keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) &&
            event?.repeatCount == 0 && ::controller.isInitialized && controller.shutter()) return true
        if ((keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) &&
            ::controller.isInitialized && controller.state.value.cameraReady) return true
        return super.onKeyDown(keyCode, event)
    }


    private lateinit var prefs: Prefs
    lateinit var controller: Controller
        private set
    private var hasPermissions by mutableStateOf(false)
    private var wallpaperColors by mutableStateOf(false)

    private val askPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasPermissions = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        prefs = Prefs(this)
        wallpaperColors = prefs.wallpaperColors
        DebugLog.init(applicationContext)
        controller = Controller(applicationContext, lifecycleScope, prefs)
        hasPermissions = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        setContent {
            BeamlockTheme(wallpaperColors) {
                BeamlockApp(
                    controller = controller,
                    hasPermissions = hasPermissions,
                    requestPermissions = {
                        askPermissions.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                    },
                    wallpaperColors = wallpaperColors,
                    setWallpaperColors = { prefs.wallpaperColors = it; wallpaperColors = it },
                )
            }
        }
    }

}
