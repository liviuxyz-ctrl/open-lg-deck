package dev.openlg.deck

import android.graphics.Color
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import dev.openlg.deck.ui.RemoteApp
import dev.openlg.deck.ui.RemoteViewModel

/**
 * Single-Activity Compose entry point.
 * Enables dark edge-to-edge system bars so the status bar and 3-button / gesture
 * navigation bar blend seamlessly with our obsidian theme while respecting insets.
 *
 * Also intercepts physical Volume Up / Volume Down keys while connected to steer TV volume.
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
        setContent {
            RemoteApp(vm)
        }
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
