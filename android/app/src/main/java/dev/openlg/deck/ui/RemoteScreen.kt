package dev.openlg.deck.ui

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SettingsInputHdmi
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openlg.deck.protocol.MacroEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

private val QuickToastPresets = listOf("Dinner is ready", "Pause it", "Bedtime")
private val ENERGY_MODES = listOf("off", "min", "med", "max", "auto")
private val SOUND_MODES = listOf("standard", "cinema", "music", "sports", "clearVoice3", "game")

private data class NavTab(val label: String, val icon: ImageVector)
private val LG_NAV_TABS = listOf(
    NavTab("Remote", Icons.Rounded.SettingsRemote),
    NavTab("Channels", Icons.Rounded.Tv),
    NavTab("YouTube", Icons.Rounded.PlayCircle),
    NavTab("More", Icons.Rounded.Tune)
)
private val SAMSUNG_NAV_TABS = listOf(
    NavTab("Remote", Icons.Rounded.SettingsRemote),
    NavTab("Guide", Icons.Rounded.Dialpad),
    NavTab("YouTube", Icons.Rounded.PlayCircle),
    NavTab("More", Icons.Rounded.Tune)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteApp(vm: RemoteViewModel) {
    val state by vm.ui.collectAsState()
    val isSamsung = state.tvBrand.equals("samsung", ignoreCase = true)
    val navTabs = if (isSamsung) SAMSUNG_NAV_TABS else LG_NAV_TABS
    var selectedTab by remember { mutableIntStateOf(0) }
    var showConnectSheet by remember { mutableStateOf(false) }
    var showTrackpadSheet by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current

    fun click(action: () -> Unit) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        action()
    }

    // Quiet auto-dismissing snackbar for important status events
    LaunchedEffect(state.status) {
        val msg = state.status.trim()
        if (msg.isNotEmpty() && !msg.startsWith("Button:") && !msg.startsWith("Volume ")) {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    // Open connection sheet automatically only when user explicitly taps the top TV pill or awaits PIN
    LaunchedEffect(state.awaitingPin) {
        if (state.awaitingPin) showConnectSheet = true
    }

    MaterialTheme(colorScheme = OpenLgColorScheme) {
        Scaffold(
            containerColor = SurfaceDeep,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(snackbarHostState) { data ->
                    Snackbar(
                        snackbarData = data,
                        containerColor = SurfaceKey,
                        contentColor = TextPrimary,
                        shape = RoundedCornerShape(12.dp)
                    )
                }
            },
            bottomBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(SurfaceDeep)
                ) {
                    HorizontalDivider(thickness = 1.dp, color = Hairline.copy(alpha = 0.6f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        navTabs.forEachIndexed { idx, tab ->
                            val selected = selectedTab == idx
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { click { selectedTab = idx } }
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = if (selected) AccentAmber else TextSecondary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) AccentAmber else TextSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // Minimal 52dp Top Header — zero wasted vertical space
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // TV Selector Pill -> opens Connection & Multi-Home BottomSheet
                    Surface(
                        onClick = { click { showConnectSheet = true } },
                        shape = RoundedCornerShape(24.dp),
                        color = SurfaceCard,
                        border = BorderStroke(1.dp, if (state.connected) Hairline else AccentAmber.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            state.connected -> AccentGreen
                                            state.scanning || state.awaitingPin -> AccentAmber
                                            else -> TextSecondary.copy(alpha = 0.5f)
                                        }
                                    )
                            )
                            Text(
                                text = if (state.connected) {
                                    state.tvNickname.ifBlank { state.tvModelLabel.substringBefore(" ·").ifBlank { state.tvIp } }
                                } else {
                                    "Connect TV"
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "Switch TV",
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Brand-aware hardware top keys: LG gets [OLED Off, Power]; Samsung gets [Source, Power]
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isSamsung) {
                            CircleIconKey(
                                icon = Icons.Rounded.SettingsInputHdmi,
                                contentDescription = "Switch HDMI source",
                                size = 40.dp,
                                iconSize = 19.dp,
                                onClick = { click { vm.sendButton("SOURCE") } }
                            )
                        } else {
                            CircleIconKey(
                                icon = if (state.screenOn) Icons.Rounded.Bedtime else Icons.Rounded.WbSunny,
                                contentDescription = "Toggle OLED screen",
                                size = 40.dp,
                                iconSize = 19.dp,
                                accent = !state.screenOn,
                                onClick = { click { vm.toggleOledScreen() } }
                            )
                        }
                        CircleIconKey(
                            icon = Icons.Rounded.PowerSettingsNew,
                            contentDescription = "Power off",
                            size = 40.dp,
                            iconSize = 19.dp,
                            danger = true,
                            onClick = { click { vm.powerOff() } }
                        )
                    }
                }

                // Active Tab Canvas — Brand-Aware 4-Tab Architecture
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (selectedTab) {
                        0 -> RemoteTab(
                            state = state,
                            vm = vm,
                            click = ::click,
                            onOpenConnect = { showConnectSheet = true },
                            onOpenTrackpad = { showTrackpadSheet = true }
                        )
                        1 -> if (isSamsung) {
                            SamsungGuideTab(state, vm, ::click, onOpenConnect = { showConnectSheet = true })
                        } else {
                            ExpertChannelsTab(state, vm, ::click)
                        }
                        2 -> YouTubeLiveTab(state, vm, ::click)
                        else -> MoreTab(
                            state = state,
                            vm = vm,
                            click = ::click,
                            onOpenConnect = { showConnectSheet = true },
                            onOpenTrackpad = { showTrackpadSheet = true }
                        )
                    }
                }
            }
        }

        // Slide-Up TV Connection & Multi-Home BottomSheet (zero inline clutter!)
        if (showConnectSheet) {
            ConnectionBottomSheet(
                state = state,
                vm = vm,
                click = ::click,
                onDismiss = { showConnectSheet = false }
            )
        }

        // Slide-Up LG Magic Trackpad + Keyboard + Beam Sheet (1 tap from Remote or More!)
        if (showTrackpadSheet) {
            ModalBottomSheet(
                onDismissRequest = { showTrackpadSheet = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = SurfaceDeep
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(540.dp)
                        .navigationBarsPadding()
                ) {
                    TouchTab(state, vm, ::click)
                }
            }
        }
    }
}

// =========================================================================
// TAB 1: REMOTE — Brand-Aware Ergonomic Single-Viewport Physical Remote
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteTab(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onOpenConnect: () -> Unit,
    onOpenTrackpad: () -> Unit
) {
    val isSamsung = state.tvBrand.equals("samsung", ignoreCase = true)
    var showNumpadSheet by remember { mutableStateOf(false) }
    var showAudioSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Quiet Now Playing / Connection Status Strip
        if (state.connected) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = SurfaceCard
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Tv, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(16.dp))
                        val stripText = if (isSamsung) {
                            state.samsungTransportLabel.ifBlank { "Samsung TV connected" }
                        } else {
                            val chSuffix = if (state.foregroundAppId == "com.webos.app.livetv" && state.currentChannel.number.isNotBlank()) {
                                "  #${state.currentChannel.number} ${state.currentChannel.name}"
                            } else ""
                            "${state.foregroundAppLabel}$chSuffix"
                        }
                        Text(
                            text = stripText,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!isSamsung) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (state.foregroundAppId.isNotBlank()) {
                                IconButton(onClick = { click { vm.closeApp(state.foregroundAppId) } }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Close app", tint = TextSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                            IconButton(onClick = { click { vm.refreshTvInfo() } }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Sync", tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else {
                        SoftBadge(
                            text = if (state.samsungLegacyMode) "LEGACY" else "TIZEN",
                            color = AccentAmber,
                            bgColor = AccentAmberSoft
                        )
                    }
                }
            }
        } else {
            PillActionKey(
                label = "Find your TV on Wi-Fi",
                icon = Icons.Rounded.WifiFind,
                accent = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = { click { onOpenConnect() } }
            )
        }

        // HERO: Tactile Circular D-Pad Wheel
        Box(
            modifier = Modifier
                .size(226.dp)
                .clip(CircleShape)
                .background(SurfaceCard)
                .border(1.5.dp, Hairline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            // Up
            IconButton(
                onClick = { click { vm.sendButton("UP") } },
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(56.dp)
            ) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Up", tint = TextPrimary, modifier = Modifier.size(32.dp))
            }
            // Down
            IconButton(
                onClick = { click { vm.sendButton("DOWN") } },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).size(56.dp)
            ) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Down", tint = TextPrimary, modifier = Modifier.size(32.dp))
            }
            // Left
            IconButton(
                onClick = { click { vm.sendButton("LEFT") } },
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(56.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Left", tint = TextPrimary, modifier = Modifier.size(32.dp))
            }
            // Right
            IconButton(
                onClick = { click { vm.sendButton("RIGHT") } },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).size(56.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Right", tint = TextPrimary, modifier = Modifier.size(32.dp))
            }
            // Center OK Disc
            Surface(
                onClick = { click { vm.sendButton("ENTER") } },
                modifier = Modifier.size(82.dp),
                shape = CircleShape,
                color = SurfaceKey,
                border = BorderStroke(2.dp, AccentAmber)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "OK",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentAmber,
                        letterSpacing = 0.8.sp
                    )
                }
            }
        }

        // Clean Navigation Row: Back / Home / Menu / Info
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            CircleIconKey(icon = Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", size = 50.dp) { click { vm.sendButton("BACK") } }
            CircleIconKey(icon = Icons.Rounded.Home, contentDescription = "Home", size = 50.dp) { click { vm.sendButton("HOME") } }
            CircleIconKey(icon = Icons.Rounded.Menu, contentDescription = "Menu", size = 50.dp) { click { vm.sendButton("MENU") } }
            CircleIconKey(icon = Icons.Rounded.Info, contentDescription = "Info", size = 50.dp) { click { vm.sendButton("INFO") } }
        }

        // Physical Side-by-Side Rockers: Volume | Center Quick Buttons | Channel
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left Vertical Volume Rocker
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(28.dp),
                color = SurfaceCard,
                border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    IconButton(onClick = { click { vm.volumeUp() } }, modifier = Modifier.fillMaxWidth().height(42.dp)) {
                        Icon(Icons.Rounded.Add, contentDescription = "Volume up", tint = TextPrimary)
                    }
                    Text(
                        text = when {
                            state.muted -> "MUTE"
                            isSamsung -> "VOL"
                            else -> "${state.volume}%"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = if (state.muted) AccentRed else AccentAmber
                    )
                    IconButton(onClick = { click { vm.volumeDown() } }, modifier = Modifier.fillMaxWidth().height(42.dp)) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Volume down", tint = TextPrimary)
                    }
                }
            }

            // Center 2x2 Brand-Aware Cluster:
            // LG: [Mute, Trackpad] / [Audio Output, Numpad]
            // Samsung: [Mute, Source] / [Guide, Numpad]
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircleIconKey(
                        icon = if (state.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = "Mute",
                        size = 44.dp,
                        iconSize = 19.dp,
                        danger = state.muted,
                        onClick = { click { vm.toggleMute() } }
                    )
                    if (isSamsung) {
                        CircleIconKey(
                            icon = Icons.Rounded.SettingsInputHdmi,
                            contentDescription = "Source",
                            size = 44.dp,
                            iconSize = 19.dp,
                            onClick = { click { vm.sendButton("SOURCE") } }
                        )
                    } else {
                        CircleIconKey(
                            icon = Icons.Rounded.TouchApp,
                            contentDescription = "Trackpad and keyboard",
                            size = 44.dp,
                            iconSize = 19.dp,
                            accent = true,
                            onClick = { click { onOpenTrackpad() } }
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isSamsung) {
                        CircleIconKey(
                            icon = Icons.Rounded.Tv,
                            contentDescription = "TV Guide",
                            size = 44.dp,
                            iconSize = 19.dp,
                            onClick = { click { vm.sendButton("GUIDE") } }
                        )
                    } else {
                        CircleIconKey(
                            icon = Icons.Rounded.Speaker,
                            contentDescription = "Audio output",
                            size = 44.dp,
                            iconSize = 19.dp,
                            onClick = { click { showAudioSheet = true } }
                        )
                    }
                    CircleIconKey(
                        icon = Icons.Rounded.Dialpad,
                        contentDescription = "Numpad",
                        size = 44.dp,
                        iconSize = 19.dp,
                        onClick = { click { showNumpadSheet = true } }
                    )
                }
            }

            // Right Vertical Channel Rocker
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(28.dp),
                color = SurfaceCard,
                border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
            ) {
                Column(
                    modifier = Modifier.padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    IconButton(onClick = { click { vm.channelUp() } }, modifier = Modifier.fillMaxWidth().height(42.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Channel up", tint = TextPrimary)
                    }
                    Text(
                        text = "CH",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextSecondary
                    )
                    IconButton(onClick = { click { vm.channelDown() } }, modifier = Modifier.fillMaxWidth().height(42.dp)) {
                        Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Channel down", tint = TextPrimary)
                    }
                }
            }
        }

        // Slim Media Transport Row
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleIconKey(icon = Icons.Rounded.Replay10, contentDescription = "Rewind", size = 44.dp) { click { vm.media("rewind") } }
            CircleIconKey(icon = Icons.Rounded.PlayArrow, contentDescription = "Play", size = 46.dp, accent = true) { click { vm.media("play") } }
            CircleIconKey(icon = Icons.Rounded.Pause, contentDescription = "Pause", size = 46.dp) { click { vm.media("pause") } }
            CircleIconKey(icon = Icons.Rounded.Forward10, contentDescription = "Fast forward", size = 44.dp) { click { vm.media("ff") } }
        }
    }

    // Numpad BottomSheet
    if (showNumpadSheet) {
        ModalBottomSheet(
            onDismissRequest = { showNumpadSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SurfaceCard
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 24.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Numpad", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { d ->
                            PillActionKey(
                                label = d.toString(),
                                modifier = Modifier.weight(1f).height(50.dp),
                                onClick = { click { vm.sendNumber(d) } }
                            )
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillActionKey(label = "Dash", modifier = Modifier.weight(1f).height(50.dp), onClick = { click { vm.sendButton("DASH") } })
                    PillActionKey(label = "0", modifier = Modifier.weight(1f).height(50.dp), onClick = { click { vm.sendNumber(0) } })
                    PillActionKey(label = "List", modifier = Modifier.weight(1f).height(50.dp), onClick = { click { vm.sendButton("LIST") } })
                }
            }
        }
    }

    // Audio Output & Volume Rocker Hijack BottomSheet
    if (showAudioSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAudioSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SurfaceCard
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Audio & volume", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)

                // Direct Volume Slider
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(20.dp))
                    Slider(
                        value = state.volume.toFloat(),
                        onValueChange = { vm.setVolume(it.toInt()) },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(thumbColor = TextPrimary, activeTrackColor = AccentAmber, inactiveTrackColor = SurfaceKey),
                        modifier = Modifier.weight(1f)
                    )
                    Text("${state.volume}%", fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = AccentAmber)
                }

                // Output Sinks
                LG_SOUND_OUTPUTS.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { opt ->
                            val sel = state.soundOutput.equals(opt.id, ignoreCase = true)
                            PillActionKey(
                                label = opt.label,
                                icon = if (sel) Icons.Rounded.Check else Icons.Rounded.Speaker,
                                accent = sel,
                                modifier = Modifier.weight(1f),
                                onClick = { click { vm.changeSoundOutput(opt.id, opt.label) } }
                            )
                        }
                    }
                }

                // Physical Volume Keys Hijack Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Hardware volume keys control TV", fontSize = 13.sp, color = TextPrimary)
                            Text("Use your phone side buttons for TV volume", fontSize = 11.sp, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = state.volumeRockerHijack,
                        onCheckedChange = { click { vm.toggleVolumeRockerHijack(it) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SurfaceDeep,
                            checkedTrackColor = AccentAmber,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceKey
                        )
                    )
                }
            }
        }
    }
}

// =========================================================================
// TAB 2: TOUCH — Full-Screen Precision Trackpad + Clean Action Dock
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TouchTab(state: RemoteUiState, vm: RemoteViewModel, click: (() -> Unit) -> Unit) {
    var showKeyboardSheet by remember { mutableStateOf(false) }
    var showBeamSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Massive Edge-to-Edge Trackpad (~80% of viewport!)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(SurfaceCard)
                .border(1.dp, Hairline, RoundedCornerShape(24.dp))
                .pointerInput(state.pointerSensitivity) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var totalMove = 0f
                        var hadMultiTouch = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedChanges = event.changes.filter { it.pressed }
                            if (pressedChanges.isEmpty()) break

                            if (pressedChanges.size >= 2) {
                                hadMultiTouch = true
                                var sumX = 0f
                                var sumY = 0f
                                for (change in pressedChanges) {
                                    val delta = change.positionChange()
                                    sumX += delta.x
                                    sumY += delta.y
                                    change.consume()
                                }
                                val avgX = sumX / pressedChanges.size
                                val avgY = sumY / pressedChanges.size
                                totalMove += abs(avgX) + abs(avgY)
                                val sdx = (avgX * state.pointerSensitivity * 0.6f).toInt()
                                val sdy = (avgY * state.pointerSensitivity * 0.6f).toInt()
                                if (sdx != 0 || sdy != 0) vm.scrollPointer(sdx, sdy)
                            } else if (!hadMultiTouch) {
                                val change = pressedChanges.first()
                                val delta = change.positionChange()
                                if (delta != Offset.Zero) {
                                    totalMove += abs(delta.x) + abs(delta.y)
                                    val dx = (delta.x * state.pointerSensitivity).toInt()
                                    val dy = (delta.y * state.pointerSensitivity).toInt()
                                    if (dx != 0 || dy != 0) vm.movePointer(dx, dy)
                                    change.consume()
                                }
                            }
                        }
                        if (!hadMultiTouch && totalMove < 14f) {
                            click { vm.clickPointer() }
                        }
                    }
                }
        ) {
            // Subtle center guide
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.TouchApp,
                    contentDescription = null,
                    tint = TextSecondary.copy(alpha = 0.28f),
                    modifier = Modifier.size(44.dp)
                )
                Text("Swipe to move, tap to click", fontSize = 13.sp, color = TextSecondary.copy(alpha = 0.55f))
                Text("Two-finger drag to scroll", fontSize = 11.sp, color = TextSecondary.copy(alpha = 0.38f))
            }

            // Quiet sensitivity toggle chip in top-right corner
            Surface(
                onClick = {
                    val next = when {
                        state.pointerSensitivity < 1.5f -> 1.8f
                        state.pointerSensitivity < 2.4f -> 2.6f
                        state.pointerSensitivity < 3.2f -> 3.4f
                        else -> 1.2f
                    }
                    click { vm.updatePointerSensitivity(next) }
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                shape = RoundedCornerShape(10.dp),
                color = SurfaceKey.copy(alpha = 0.9f)
            ) {
                Text(
                    text = String.format(Locale.US, "%.1fx", state.pointerSensitivity),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = AccentAmber,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }

        // Clean 1-Row Bottom Dock
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PillActionKey(
                label = "Back",
                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                modifier = Modifier.weight(1f),
                onClick = { click { vm.sendButton("BACK") } }
            )
            PillActionKey(
                label = "Keyboard",
                icon = Icons.Rounded.Keyboard,
                accent = true,
                modifier = Modifier.weight(1f),
                onClick = { click { showKeyboardSheet = true } }
            )
            PillActionKey(
                label = "Beam",
                icon = Icons.Rounded.Language,
                modifier = Modifier.weight(1f),
                onClick = { click { showBeamSheet = true } }
            )
        }
    }

    if (showKeyboardSheet) {
        var kbText by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showKeyboardSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SurfaceCard
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("TV keyboard", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                OutlinedTextField(
                    value = kbText,
                    onValueChange = { kbText = it },
                    label = { Text("Type into TV search bar") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillActionKey(label = "Backspace", icon = Icons.AutoMirrored.Rounded.Backspace, modifier = Modifier.weight(1f), onClick = { click { vm.backspace() } })
                    PillActionKey(label = "Enter", icon = Icons.AutoMirrored.Rounded.KeyboardReturn, modifier = Modifier.weight(1f), onClick = { click { vm.sendEnter() } })
                    PillActionKey(
                        label = "Send",
                        filledAccent = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (kbText.isNotEmpty()) {
                                click { vm.sendText(kbText) }
                                kbText = ""
                            }
                        }
                    )
                }
            }
        }
    }

    if (showBeamSheet) {
        var ytQuery by remember { mutableStateOf("") }
        var urlText by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showBeamSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SurfaceCard
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("Beam to TV", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                OutlinedTextField(
                    value = ytQuery,
                    onValueChange = { ytQuery = it },
                    label = { Text("YouTube link or search query") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                PillActionKey(
                    label = "Play on YouTube TV",
                    icon = Icons.Rounded.PlayArrow,
                    filledAccent = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (ytQuery.isNotBlank()) {
                            click { vm.playYoutubeNative(ytQuery) }
                            ytQuery = ""
                            showBeamSheet = false
                        }
                    }
                )
                HorizontalDivider(color = Hairline)
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Web URL for TV browser") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                PillActionKey(
                    label = "Open in TV browser",
                    icon = Icons.Rounded.Language,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        if (urlText.isNotBlank()) {
                            click { vm.openUrl(urlText) }
                            urlText = ""
                            showBeamSheet = false
                        }
                    }
                )
            }
        }
    }
}

// =========================================================================
// TAB 4: MORE — Brand-Aware Tools, Inputs & Apps (Zero dead LG-only rows on Samsung!)
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MoreTab(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onOpenConnect: () -> Unit,
    onOpenTrackpad: () -> Unit
) {
    val isSamsung = state.tvBrand.equals("samsung", ignoreCase = true)
    var activeSheet by remember { mutableStateOf<String?>(null) }
    var appSearch by remember { mutableStateOf("") }
    val filteredApps = remember(state.apps, appSearch) {
        val q = appSearch.trim().lowercase(Locale.US)
        if (q.isBlank()) state.apps else state.apps.filter { "${it.title} ${it.id}".lowercase(Locale.US).contains(q) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (isSamsung) {
            // Samsung Tools — ONLY features that actually work on Samsung TVs!
            item {
                SoftPanel {
                    if (!state.samsungLegacyMode) {
                        DeckListRow(
                            icon = Icons.Rounded.Keyboard,
                            title = "TV keyboard",
                            subtitle = "Type text directly into Samsung search fields",
                            onClick = { click { activeSheet = "samsung_kb" } }
                        )
                        HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    if (state.tvMac.isNotBlank()) {
                        DeckListRow(
                            icon = Icons.Rounded.Bolt,
                            title = "Wake TV (Wake-on-LAN)",
                            subtitle = "Send wake packet to ${state.tvMac}",
                            onClick = { click { vm.wakeTv() } }
                        )
                        HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    DeckListRow(
                        icon = Icons.Rounded.Memory,
                        title = "TV info & activity",
                        subtitle = state.samsungTransportLabel.ifBlank { "Model, IP, MAC, and connection log" },
                        onClick = { click { activeSheet = "telemetry" } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.Bluetooth,
                        title = "Bluetooth remote (no Wi-Fi)",
                        subtitle = "Pair over Bluetooth as a keyboard & mouse",
                        onClick = { click { activeSheet = "bt" } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.WifiFind,
                        title = "Switch or add TV",
                        subtitle = "Scan Wi-Fi, manage saved TVs, or export backup",
                        onClick = { click { onOpenConnect() } }
                    )
                }
            }

            // Hardware Volume Keys toggle right in More for Samsung
            item {
                SoftPanel {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Rounded.PhoneAndroid, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(20.dp))
                            Column {
                                Text("Hardware volume keys", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                                Text("Use phone side buttons for TV volume", fontSize = 12.sp, color = TextSecondary)
                            }
                        }
                        Switch(
                            checked = state.volumeRockerHijack,
                            onCheckedChange = { click { vm.toggleVolumeRockerHijack(it) } },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = SurfaceDeep,
                                checkedTrackColor = AccentAmber,
                                uncheckedThumbColor = TextSecondary,
                                uncheckedTrackColor = SurfaceKey
                            )
                        )
                    }
                }
            }
        } else {
            // LG webOS Tools — Full LG Suite + Trackpad & Keyboard
            item {
                SoftPanel {
                    DeckListRow(
                        icon = Icons.Rounded.TouchApp,
                        title = "Trackpad & keyboard",
                        subtitle = "Magic cursor, typing, and beam web links",
                        onClick = { click { onOpenTrackpad() } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.Tune,
                        title = "Picture & sound",
                        subtitle = "Backlight, brightness, contrast, energy & sound mode",
                        onClick = { click { activeSheet = "settings" } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.Bolt,
                        title = "Macros & sleep timer",
                        subtitle = "One-tap routines and OLED auto-off timer",
                        badge = if (state.sleepEndsAtMs != null) "ACTIVE" else null,
                        onClick = { click { activeSheet = "macros" } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.ChatBubbleOutline,
                        title = "TV toast & alert dialog",
                        subtitle = "Send on-screen notifications or modal prompts",
                        onClick = { click { activeSheet = "alerts" } }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.Memory,
                        title = "System apps & TV info",
                        subtitle = "Hidden webOS apps, hardware MACs, live event log",
                        badge = if (state.systemApps.isNotEmpty()) "${state.systemApps.size}" else null,
                        onClick = {
                            click {
                                if (state.connected && state.systemApps.isEmpty() && !state.loadingExpert) vm.loadExpertData()
                                activeSheet = "telemetry"
                            }
                        }
                    )
                    HorizontalDivider(color = Hairline.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                    DeckListRow(
                        icon = Icons.Rounded.Bluetooth,
                        title = "Bluetooth remote (no Wi-Fi)",
                        subtitle = "Control TVs or PCs over Bluetooth HID",
                        onClick = { click { activeSheet = "bt" } }
                    )
                }
            }

            // HDMI Inputs strip (LG)
            if (state.inputs.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionTitle("HDMI inputs")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            state.inputs.forEach { input ->
                                PillActionKey(
                                    label = input.label,
                                    icon = Icons.Rounded.SettingsInputHdmi,
                                    onClick = { click { vm.switchInput(input.id) } }
                                )
                            }
                        }
                    }
                }
            }

            // Installed LG TV Apps (clean 2-column grid)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionTitle("TV apps (${filteredApps.size})")
                    if (state.apps.size > 6) {
                        OutlinedTextField(
                            value = appSearch,
                            onValueChange = { appSearch = it },
                            placeholder = { Text("Filter apps", fontSize = 13.sp, color = TextSecondary) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = deckTextFieldColors(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (filteredApps.isEmpty()) {
                item {
                    Text(
                        text = if (state.connected) "No matching apps." else "Connect to your TV to load installed apps.",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                }
            } else {
                items(filteredApps.chunked(2)) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        pair.forEach { app ->
                            val running = state.foregroundAppId == app.id
                            PillActionKey(
                                label = app.title,
                                icon = Icons.Rounded.Apps,
                                accent = running,
                                modifier = Modifier.weight(1f).height(46.dp),
                                onClick = { click { vm.launchApp(app.id) } }
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        item { Spacer(Modifier.height(10.dp)) }
    }

    // Tool Sheets
    when (activeSheet) {
        "settings" -> PictureSoundSheet(state, vm, click) { activeSheet = null }
        "macros" -> MacrosSleepSheet(state, vm, click) { activeSheet = null }
        "alerts" -> AlertsToastSheet(vm, click) { activeSheet = null }
        "telemetry" -> TelemetrySystemAppsSheet(state, vm, click) { activeSheet = null }
        "bt" -> BluetoothHidSheet(state, vm, click) { activeSheet = null }
        "samsung_kb" -> {
            var kbText by remember { mutableStateOf("") }
            ModalBottomSheet(
                onDismissRequest = { activeSheet = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = SurfaceCard
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Samsung TV keyboard", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    OutlinedTextField(
                        value = kbText,
                        onValueChange = { kbText = it },
                        label = { Text("Type into TV search bar") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = deckTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillActionKey(label = "Back", icon = Icons.AutoMirrored.Rounded.Backspace, modifier = Modifier.weight(1f), onClick = { click { vm.backspace() } })
                        PillActionKey(label = "Enter", icon = Icons.AutoMirrored.Rounded.KeyboardReturn, modifier = Modifier.weight(1f), onClick = { click { vm.sendEnter() } })
                        PillActionKey(
                            label = "Send",
                            filledAccent = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (kbText.isNotEmpty()) {
                                    click { vm.sendText(kbText) }
                                    kbText = ""
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

// =========================================================================
// CLEAN MODAL BOTTOM SHEETS (Zero inline screen clutter!)
// =========================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionBottomSheet(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var showAdvanced by remember { mutableStateOf(false) }
    var editingProfileId by remember { mutableStateOf<String?>(null) }
    var editingName by remember { mutableStateOf("") }
    var userInitiatedConnect by remember { mutableStateOf(false) }
    var initialActiveId by remember { mutableStateOf(state.activeProfileId) }
    var hasScannedOnce by remember { mutableStateOf(false) }

    // Automatically scan the current Wi-Fi the moment the TV picker opens
    LaunchedEffect(Unit) {
        vm.clearConnectError()
        if (!state.scanning) {
            vm.scanLan()
        }
        hasScannedOnce = true
    }

    // Auto-close sheet once a user-initiated connect succeeds
    LaunchedEffect(state.connected, state.activeProfileId, state.connectingIp) {
        if (userInitiatedConnect && state.connected && state.connectingIp.isBlank() &&
            (state.activeProfileId != initialActiveId || initialActiveId.isBlank())
        ) {
            userInitiatedConnect = false
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Clean Header: Title + Scan button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Choose a TV",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Text(
                        text = if (state.scanning) {
                            "Looking for LG and Samsung TVs on Wi-Fi..."
                        } else if (state.connected) {
                            "Connected to ${state.tvNickname.ifBlank { state.tvIp }}"
                        } else {
                            "Tap a TV below to connect"
                        },
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
                PillActionKey(
                    label = if (state.scanning) "Scanning" else "Scan",
                    icon = Icons.Rounded.WifiFind,
                    accent = state.scanning,
                    onClick = { click { vm.scanLan() } }
                )
            }

            if (state.scanning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = AccentAmber,
                    trackColor = SurfaceDeep
                )
            }

            // Live Pairing / Waiting Banner (keeps user informed while TV shows Allow/Accept/PIN!)
            if (state.connectingIp.isNotBlank() || state.awaitingPin) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = AccentAmberSoft,
                    border = BorderStroke(1.dp, AccentAmber.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (!state.awaitingPin) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = AccentAmber
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = if (state.awaitingPin) "Enter TV PIN" else "Confirm on your TV",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AccentAmber
                                )
                                Text(
                                    text = state.pairingHint.ifBlank { "Waiting for TV to respond..." },
                                    fontSize = 12.sp,
                                    color = TextPrimary
                                )
                            }
                            IconButton(
                                onClick = {
                                    userInitiatedConnect = false
                                    click { vm.cancelConnect() }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Cancel", tint = TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }

                        if (state.awaitingPin) {
                            var pin by remember { mutableStateOf("") }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = pin,
                                    onValueChange = { pin = it },
                                    label = { Text("8-digit PIN shown on TV") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = deckTextFieldColors(),
                                    modifier = Modifier.weight(1f)
                                )
                                PillActionKey(
                                    label = "Verify",
                                    filledAccent = true,
                                    onClick = {
                                        userInitiatedConnect = true
                                        click { vm.submitPin(pin) }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // Clear Inline Connection Error Banner
            if (state.connectError.isNotBlank() && state.connectingIp.isBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = AccentRedSoft,
                    border = BorderStroke(1.dp, AccentRed.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Couldn't connect", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentRed)
                            Text(state.connectError, fontSize = 12.sp, color = TextPrimary)
                        }
                        IconButton(onClick = { vm.clearConnectError() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            // SECTION 1: Nearby TVs on this Wi-Fi (Vertical cards — zero truncation!)
            SectionTitle(
                title = "Nearby on Wi-Fi",
                trailing = if (state.discovered.isNotEmpty()) {
                    {
                        Text(
                            text = "${state.discovered.size} found",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                } else null
            )

            if (state.discovered.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.discovered.forEach { tv ->
                        val isSamsung = tv.brand.equals("samsung", ignoreCase = true)
                        val matchedSaved = state.savedProfiles.firstOrNull {
                            (tv.mac.isNotBlank() && it.mac.equals(tv.mac, ignoreCase = true)) ||
                                (it.ip == tv.ip && it.brand.equals(tv.brand, ignoreCase = true))
                        }
                        val isConnectedHere = state.connected && state.tvIp == tv.ip &&
                            state.tvBrand.equals(tv.brand, ignoreCase = true)
                        val isConnectingHere = state.connectingIp == tv.ip
                        val displayName = matchedSaved?.nickname?.takeIf { it.isNotBlank() } ?: tv.name
                        val brandLabel = if (isSamsung) "Samsung" else "LG"

                        Surface(
                            onClick = {
                                if (!isConnectedHere && !isConnectingHere) {
                                    initialActiveId = state.activeProfileId
                                    userInitiatedConnect = true
                                    click { vm.connectDiscovered(tv) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = if (isConnectedHere) AccentGreenSoft else SurfaceKey,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    isConnectedHere -> AccentGreen.copy(alpha = 0.45f)
                                    isConnectingHere -> AccentAmber.copy(alpha = 0.55f)
                                    else -> Hairline.copy(alpha = 0.8f)
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isConnectedHere) AccentGreen.copy(alpha = 0.16f) else SurfaceDeep),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Tv,
                                        contentDescription = null,
                                        tint = when {
                                            isConnectedHere -> AccentGreen
                                            isSamsung -> AccentAmber
                                            else -> TextPrimary
                                        },
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = displayName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(brandLabel)
                                            append("  •  ")
                                            append(tv.ip)
                                            if (matchedSaved != null && !isConnectedHere) append("  •  Saved")
                                        },
                                        fontSize = 12.sp,
                                        color = if (isConnectedHere) AccentGreen else TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                when {
                                    isConnectingHere -> {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = AccentAmber
                                        )
                                    }
                                    isConnectedHere -> {
                                        SoftBadge(
                                            text = "Connected",
                                            color = AccentGreen,
                                            bgColor = AccentGreen.copy(alpha = 0.18f)
                                        )
                                    }
                                    else -> {
                                        SoftBadge(
                                            text = "Connect",
                                            color = AccentAmber,
                                            bgColor = AccentAmberSoft
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (!state.scanning && hasScannedOnce) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = SurfaceDeep,
                    border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "No TVs found on this Wi-Fi",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                        Text(
                            text = "Make sure your LG or Samsung TV is turned on and connected to the same Wi-Fi network, or add its IP under Manual setup below.",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillActionKey(
                                label = "Scan again",
                                icon = Icons.Rounded.Refresh,
                                accent = true,
                                onClick = { click { vm.scanLan() } }
                            )
                            PillActionKey(
                                label = "Manual setup",
                                icon = Icons.Rounded.Tune,
                                onClick = { showAdvanced = true }
                            )
                        }
                    }
                }
            }

            // SECTION 2: Saved TVs (Multi-home + Wake-on-LAN + Inline Rename)
            if (state.savedProfiles.isNotEmpty()) {
                SectionTitle("Saved TVs")
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.savedProfiles.forEach { prof ->
                        val isActive = state.connected && state.activeProfileId == prof.id
                        val isConnectingHere = state.connectingIp == prof.ip && state.tvBrand.equals(prof.brand, ignoreCase = true)
                        val isEditing = editingProfileId == prof.id
                        val brandLabel = if (prof.isSamsung) "Samsung" else "LG"

                        Surface(
                            onClick = {
                                if (!isActive && !isConnectingHere && !isEditing) {
                                    initialActiveId = state.activeProfileId
                                    userInitiatedConnect = true
                                    click { vm.connectSavedProfile(prof) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = if (isActive) AccentGreenSoft else SurfaceKey,
                            border = BorderStroke(
                                1.dp,
                                if (isActive) AccentGreen.copy(alpha = 0.45f) else Hairline.copy(alpha = 0.7f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = prof.displayLabel,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                append(brandLabel)
                                                if (prof.ip.isNotBlank()) append("  •  ${prof.ip}")
                                                if (prof.hasYouTube) append("  •  YouTube")
                                            },
                                            fontSize = 12.sp,
                                            color = if (isActive) AccentGreen else TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    // 1-tap Rename button
                                    IconButton(
                                        onClick = {
                                            if (isEditing) {
                                                editingProfileId = null
                                            } else {
                                                editingProfileId = prof.id
                                                editingName = prof.nickname
                                            }
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Edit,
                                            contentDescription = "Rename TV",
                                            tint = TextSecondary,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }

                                    // 1-tap Wake-on-LAN button for sleeping TVs with a saved MAC
                                    if (!isActive && prof.mac.isNotBlank()) {
                                        CircleIconKey(
                                            icon = Icons.Rounded.Bolt,
                                            contentDescription = "Wake TV",
                                            size = 34.dp,
                                            iconSize = 17.dp,
                                            accent = true,
                                            onClick = { click { vm.wakeProfile(prof) } }
                                        )
                                    }

                                    // Right-most status / Disconnect action
                                    if (isConnectingHere) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = AccentAmber
                                        )
                                    } else if (isActive) {
                                        CircleIconKey(
                                            icon = Icons.Rounded.LinkOff,
                                            contentDescription = "Disconnect",
                                            size = 34.dp,
                                            iconSize = 17.dp,
                                            danger = true,
                                            onClick = { click { vm.disconnect() } }
                                        )
                                    }
                                }

                                if (isEditing) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = editingName,
                                            onValueChange = { editingName = it },
                                            label = { Text("Room name (e.g. Living Room)") },
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            colors = deckTextFieldColors(),
                                            modifier = Modifier.weight(1f)
                                        )
                                        PillActionKey(
                                            label = "Save",
                                            filledAccent = true,
                                            onClick = {
                                                click { vm.renameProfile(prof, editingName) }
                                                editingProfileId = null
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // SECTION 3: Collapsible Manual Setup & Backup (Hidden by default so main view stays spotless!)
            HorizontalDivider(color = Hairline.copy(alpha = 0.6f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { showAdvanced = !showAdvanced }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = "Manual setup & backup",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextPrimary
                        )
                        Text(
                            text = "Enter IP, Wake-on-LAN MAC, PIN mode, or export TVs",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
                Icon(
                    imageVector = if (showAdvanced) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = if (showAdvanced) "Collapse" else "Expand",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = showAdvanced) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Brand Selector: LG webOS | Samsung Tizen
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceDeep
                    ) {
                        Row(Modifier.padding(3.dp)) {
                            listOf("lg" to "LG webOS", "samsung" to "Samsung Tizen").forEach { (brandId, label) ->
                                val sel = state.tvBrand.equals(brandId, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (sel) SurfaceKey else SurfaceDeep)
                                        .clickable { click { vm.updateBrand(brandId) } }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (sel) AccentAmber else TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = state.tvIp,
                            onValueChange = vm::updateIp,
                            label = { Text(if (state.tvBrand == "samsung") "Samsung TV IP" else "LG TV IP") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = deckTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        PillActionKey(
                            label = "Connect",
                            filledAccent = true,
                            onClick = {
                                initialActiveId = state.activeProfileId
                                userInitiatedConnect = true
                                click { vm.connect() }
                            }
                        )
                    }

                    OutlinedTextField(
                        value = state.tvNickname,
                        onValueChange = vm::updateNickname,
                        label = { Text("Room name (optional, e.g. Living Room)") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = deckTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = state.tvMac,
                            onValueChange = vm::updateMac,
                            label = { Text("MAC address (for Wake-on-LAN)") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = deckTextFieldColors(),
                            modifier = Modifier.weight(1f)
                        )
                        PillActionKey(
                            label = "Wake",
                            icon = Icons.Rounded.Bolt,
                            onClick = { click { vm.wakeTv() } }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = state.useTls, onCheckedChange = vm::toggleTls)
                            Text(
                                text = if (state.tvBrand == "samsung") {
                                    "Secure token connection (2018+ Samsung TVs)"
                                } else {
                                    "Encrypted connection (2021+ LG TVs)"
                                },
                                fontSize = 12.sp,
                                color = TextPrimary
                            )
                        }
                        if (state.tvBrand != "samsung") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(checked = state.usePinPairing, onCheckedChange = vm::togglePinPairing)
                                Text("Pair with 8-digit PIN on TV", fontSize = 12.sp, color = TextPrimary)
                            }
                        }
                    }

                    // Backup & Restore TV Profiles (JSON via Android SAF)
                    val ctx = LocalContext.current
                    val scope = rememberCoroutineScope()
                    val exportLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.CreateDocument("application/json")
                    ) { uri ->
                        if (uri != null) {
                            scope.launch {
                                runCatching {
                                    val json = vm.buildBackupJson()
                                    withContext(Dispatchers.IO) {
                                        ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                                    }
                                }
                            }
                        }
                    }
                    val importLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            scope.launch {
                                val json = withContext(Dispatchers.IO) {
                                    runCatching {
                                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                                    }.getOrNull()
                                }
                                if (!json.isNullOrBlank()) vm.importBackupJson(json)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillActionKey(
                            label = "Export backup",
                            icon = Icons.Rounded.Upload,
                            modifier = Modifier.weight(1f),
                            onClick = { click { exportLauncher.launch("openlg-deck-backup.json") } }
                        )
                        PillActionKey(
                            label = "Import backup",
                            icon = Icons.Rounded.Download,
                            modifier = Modifier.weight(1f),
                            onClick = { click { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) } }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PictureSoundSheet(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) {
        if (state.connected && state.settings.picture.isEmpty() && !state.loadingExpert) vm.loadExpertData()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        val s = state.settings
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Picture & sound", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            if (s.locked) {
                Text("Settings require expanded permission on your TV. Tap below and accept once on TV.", fontSize = 13.sp, color = TextSecondary)
                PillActionKey(
                    label = "Re-pair to unlock settings",
                    filledAccent = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { click { vm.connect(forceFresh = true) } }
                )
            } else {
                listOf("backlight" to "Backlight", "brightness" to "Brightness", "contrast" to "Contrast", "color" to "Color").forEach { (key, label) ->
                    val current = s.picture[key]?.toIntOrNull()
                    var sliderVal by remember(current) { mutableFloatStateOf((current ?: 50).toFloat()) }
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, fontSize = 13.sp, color = TextPrimary)
                            Text(current?.toString() ?: "-", fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = AccentAmber)
                        }
                        Slider(
                            value = sliderVal,
                            onValueChange = { sliderVal = it },
                            onValueChangeFinished = { vm.setPictureSetting(key, sliderVal.toInt()) },
                            valueRange = 0f..100f,
                            colors = SliderDefaults.colors(thumbColor = TextPrimary, activeTrackColor = AccentAmber, inactiveTrackColor = SurfaceKey)
                        )
                    }
                }
                SectionTitle("Energy saving")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val cur = s.picture["energySaving"].orEmpty()
                    ENERGY_MODES.forEach { mode ->
                        FilterChip(
                            selected = cur.equals(mode, true),
                            onClick = { click { vm.setPictureSetting("energySaving", mode) } },
                            label = { Text(mode, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceKey, labelColor = TextPrimary, selectedContainerColor = AccentAmberSoft, selectedLabelColor = AccentAmber),
                            border = null
                        )
                    }
                }
                SectionTitle("Sound mode")
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val cur = s.sound["soundMode"].orEmpty()
                    SOUND_MODES.forEach { mode ->
                        FilterChip(
                            selected = cur.equals(mode, true),
                            onClick = { click { vm.setSoundSetting("soundMode", mode) } },
                            label = { Text(mode, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(containerColor = SurfaceKey, labelColor = TextPrimary, selectedContainerColor = AccentAmberSoft, selectedLabelColor = AccentAmber),
                            border = null
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MacrosSleepSheet(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var sleepTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.sleepEndsAtMs) {
        while (state.sleepEndsAtMs != null) {
            sleepTick = System.currentTimeMillis()
            delay(1000)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Sleep timer", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                state.sleepEndsAtMs?.let { ends ->
                    SoftBadge(text = "${formatDurationSec(((ends - sleepTick) / 1000L).coerceAtLeast(0L).toDouble())} left")
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillActionKey(label = "15m OLED", modifier = Modifier.weight(1f), onClick = { click { vm.startSleepTimer(15, "screen_off") } })
                PillActionKey(label = "30m OLED", modifier = Modifier.weight(1f), onClick = { click { vm.startSleepTimer(30, "screen_off") } })
                PillActionKey(label = "60m Off", modifier = Modifier.weight(1f), onClick = { click { vm.startSleepTimer(60, "power_off") } })
            }
            if (state.sleepEndsAtMs != null) {
                PillActionKey(label = "Cancel timer", danger = true, modifier = Modifier.fillMaxWidth(), onClick = { click { vm.cancelSleepTimer() } })
            }
            HorizontalDivider(color = Hairline)
            Text("One-tap macros", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            MacroEngine.builtins.forEach { macro ->
                Surface(
                    onClick = { click { vm.runMacro(macro) } },
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceKey
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(macro.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                        Text(macro.description, fontSize = 12.sp, color = TextSecondary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AlertsToastSheet(
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var toastMsg by remember { mutableStateOf("") }
    var alertTitle by remember { mutableStateOf("OpenTV Deck") }
    var alertMsg by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("On-screen TV toast", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = toastMsg,
                    onValueChange = { toastMsg = it },
                    label = { Text("Toast message") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                PillActionKey(
                    label = "Send",
                    filledAccent = true,
                    onClick = {
                        if (toastMsg.isNotBlank()) {
                            click { vm.sendToast(toastMsg.trim()) }
                            toastMsg = ""
                        }
                    }
                )
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickToastPresets.forEach { preset ->
                    PillActionKey(label = preset, onClick = { click { vm.sendToast(preset) } })
                }
            }
            HorizontalDivider(color = Hairline)
            Text("Interactive TV dialog", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
            OutlinedTextField(
                value = alertTitle,
                onValueChange = { alertTitle = it },
                label = { Text("Dialog title") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = deckTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = alertMsg,
                    onValueChange = { alertMsg = it },
                    label = { Text("Message with OK button on TV") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.weight(1f)
                )
                PillActionKey(
                    label = "Show",
                    filledAccent = true,
                    onClick = {
                        if (alertMsg.isNotBlank()) {
                            click { vm.sendAlert(alertTitle.trim(), alertMsg.trim()) }
                            alertMsg = ""
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TelemetrySystemAppsSheet(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    val filtered = remember(state.systemApps, search) {
        val q = search.trim().lowercase(Locale.US)
        if (q.isBlank()) state.systemApps else state.systemApps.filter { "${it.title} ${it.id}".lowercase(Locale.US).contains(q) }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val isSamsung = state.tvBrand.equals("samsung", ignoreCase = true)
            Text(
                text = if (isSamsung) "TV info & activity" else "Hardware & system apps",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            InfoPair("Model", state.systemInfo.modelName.ifBlank { state.tvModelLabel.ifBlank { "-" } })
            InfoPair("IP address", state.tvIp.ifBlank { "-" })
            InfoPair("Wi-Fi MAC", state.connectionInfo.wifiMac.ifBlank { state.tvMac.ifBlank { "-" } })
            if (isSamsung) {
                InfoPair("Protocol", state.samsungTransportLabel.ifBlank { "-" })
            } else {
                InfoPair("Wired MAC", state.connectionInfo.wiredMac.ifBlank { "-" })
                InfoPair("P2P MAC", state.connectionInfo.p2pMac.ifBlank { "-" })
                InfoPair("Power / Audio", "${state.powerState.ifBlank { "-" }}  ${state.soundOutput.ifBlank { "-" }}")
            }

            if (state.eventFeed.isNotEmpty()) {
                HorizontalDivider(color = Hairline)
                SectionTitle("Recent activity")
                state.eventFeed.take(10).forEach { ev ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(ev.time, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = TextSecondary)
                        SoftBadge(text = ev.kind)
                        Text(ev.text, fontSize = 12.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }

            if (!isSamsung) {
                HorizontalDivider(color = Hairline)
                SectionTitle("System apps (${filtered.size})")
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search hidden/system apps", fontSize = 13.sp, color = TextSecondary) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                filtered.take(30).forEach { app ->
                    PillActionKey(
                        label = "${app.title} (${app.id})",
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { click { vm.launchApp(app.id) } }
                    )
                }
            }
        }
    }
}

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BluetoothHidSheet(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val btState by vm.btHidState.collectAsState()
    val btPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) vm.startBluetoothHid()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = SurfaceCard
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Bluetooth HID fallback", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                SoftBadge(
                    text = if (btState.connected) "LINKED" else if (btState.registered) "READY" else "OFF",
                    color = if (btState.connected) AccentGreen else AccentAmber,
                    bgColor = if (btState.connected) AccentGreenSoft else AccentAmberSoft
                )
            }
            Text(btState.status, fontSize = 13.sp, color = TextSecondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!btState.registered) {
                    PillActionKey(
                        label = "Enable Bluetooth HID",
                        icon = Icons.Rounded.Bluetooth,
                        filledAccent = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            click {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !vm.hasBluetoothPermission()) {
                                    btPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                                } else {
                                    vm.startBluetoothHid()
                                }
                            }
                        }
                    )
                } else {
                    PillActionKey(label = "Refresh hosts", icon = Icons.Rounded.Refresh, modifier = Modifier.weight(1f), onClick = { click { vm.refreshBondedBtHosts() } })
                    PillActionKey(label = "Stop HID", danger = true, modifier = Modifier.weight(1f), onClick = { click { vm.stopBluetoothHid() } })
                }
            }
            if (btState.registered && state.bondedBtHosts.isNotEmpty()) {
                state.bondedBtHosts.take(6).forEach { device ->
                    val label = runCatching { device.name }.getOrNull().orEmpty().ifBlank { device.address }
                    PillActionKey(
                        label = label,
                        icon = Icons.Rounded.Bluetooth,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { click { vm.connectBluetoothHost(device) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoPair(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = TextSecondary)
        Text(value, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
