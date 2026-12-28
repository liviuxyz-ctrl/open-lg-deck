package dev.openlg.deck

import android.graphics.Color
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import dev.openlg.deck.ui.RemoteApp
import dev.openlg.deck.ui.RemoteViewModel

/**
 * Single-Activity Compose entry point.
 *
 * Uses root-level WindowInsets padding on `android.R.id.content` so the entire Compose UI
 * dynamically clears both the top status bar/cutout AND the bottom navigation bar — working
 * identically for 3-button navigation, gesture navigation, and capacitive-key phones across
 * Android 8 through Android 15 (targetSdk 35).
 */
class MainActivity : ComponentActivity() {
    private val vm: RemoteViewModel by lazy {
        ViewModelProvider(this)[RemoteViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        // Paint the window behind the status bar & 3-button/gesture nav bar solid obsidian (#0C0D10)
        window.decorView.setBackgroundColor(0xFF0C0D10.toInt())

        setContent {
            RemoteApp(vm)
        }

        // Physically inset the root content container to the exact hardware system bar bounds
        val contentRoot = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(contentRoot)
    }

    override fun onResume() {
        super.onResume()
        vm.onAppResumed()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isVolumeKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN

        if (isVolumeKey && vm.shouldHijackVolumeRocker()) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                    vm.volumeUp()
                } else {
                    vm.volumeDown()
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
