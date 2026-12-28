package dev.openlg.deck

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelProvider
import dev.openlg.deck.ui.RemoteApp
import dev.openlg.deck.ui.RemoteViewModel

/**
 * 🚀 Single-Activity Compose entry point.
 * Compare this to 2,101 ad SDK classes and a splash-screen paywall. Enjoy the silence. 🧘‍♂️
 *
 * Also intercepts your phone's physical Volume Up / Volume Down rocker while connected
 * to your LG TV so you can adjust living-room volume eyes-free with crispy haptics! 🎛️🔊
 */
class MainActivity : ComponentActivity() {
    private val vm: RemoteViewModel by lazy {
        ViewModelProvider(this)[RemoteViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            RemoteApp(vm)
        }
    }

    /**
     * 🎛️ Physical Volume Rocker Hijack!
     * When OpenLG Deck is open, connected to an LG TV, and the user has Volume Rocker Hijack
     * enabled, pressing the phone's hardware volume keys steers the TV's volume directly
     * instead of nudging Android's media volume bar.
     */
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
            // Swallow both ACTION_DOWN and ACTION_UP so Android's volume HUD stays tucked away 🤫
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}
