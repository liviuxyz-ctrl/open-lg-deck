package dev.openlg.deck.protocol

import kotlinx.coroutines.delay

sealed interface MacroStep {
    data class SwitchInput(val inputId: String) : MacroStep
    data class SetVolume(val volume: Int) : MacroStep
    data class SetMute(val mute: Boolean) : MacroStep
    data class LaunchApp(val appId: String) : MacroStep
    data class Toast(val message: String) : MacroStep
    data class Button(val name: String) : MacroStep
    data class Delay(val ms: Long) : MacroStep
    data object Pause : MacroStep
    data object ScreenOff : MacroStep
}

data class TvMacro(
    val id: String,
    val name: String,
    val description: String,
    val steps: List<MacroStep>
)

/**
 * ⚡ Multi-Step Living-Room Macro Engine.
 * Why tap 6 tiny buttons when one tap sets the whole vibe? 🍿🌙
 */
object MacroEngine {
    val builtins = listOf(
        TvMacro(
            id = "movie-night",
            name = "Movie Night",
            description = "HDMI 2, unmute, volume 18, cinema toast",
            steps = listOf(
                MacroStep.SwitchInput("HDMI_2"),
                MacroStep.SetMute(false),
                MacroStep.SetVolume(18),
                MacroStep.Toast("Movie Night activated")
            )
        ),
        TvMacro(
            id = "night-mode",
            name = "Night Mode",
            description = "Unmute and cap volume at 10 for late viewing",
            steps = listOf(
                MacroStep.SetMute(false),
                MacroStep.SetVolume(10),
                MacroStep.Toast("Night Mode: volume capped at 10")
            )
        ),
        TvMacro(
            id = "oled-music",
            name = "OLED Music Saver",
            description = "Launch Spotify and turn off the OLED panel while audio plays",
            steps = listOf(
                MacroStep.LaunchApp("spotify-beehive"),
                MacroStep.Toast("Audio-only mode enabled"),
                MacroStep.Delay(350),
                MacroStep.ScreenOff
            )
        ),
        TvMacro(
            id = "boss-panic",
            name = "Panic Mute",
            description = "Mute audio, pause playback, and jump to Home",
            steps = listOf(
                MacroStep.SetMute(true),
                MacroStep.Pause,
                MacroStep.Button("HOME")
            )
        )
    )

    suspend fun run(client: WebOsClient, macro: TvMacro) {
        for (step in macro.steps) {
            when (step) {
                is MacroStep.SwitchInput -> client.switchInput(step.inputId)
                is MacroStep.SetVolume -> client.setVolume(step.volume)
                is MacroStep.SetMute -> client.setMute(step.mute)
                is MacroStep.LaunchApp -> client.launchApp(step.appId)
                is MacroStep.Toast -> client.createToast(step.message)
                is MacroStep.Button -> client.sendButton(step.name)
                is MacroStep.Delay -> delay(step.ms.coerceAtMost(5000))
                MacroStep.Pause -> client.pause()
                MacroStep.ScreenOff -> client.turnOffScreen()
            }
        }
    }
}
