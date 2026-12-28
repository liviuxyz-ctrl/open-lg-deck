package dev.openlg.deck.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun YouTubeLiveTab(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit
) {
    val yt by vm.ytState.collectAsState()
    var tvCode by remember { mutableStateOf("") }
    var showAddSheet by remember { mutableStateOf(false) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var draggingSlider by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(yt.linked, yt.connected) {
        if (yt.linked && !yt.connected && !state.ytBusy) {
            vm.ensureYouTubeConnected()
        }
    }

    LaunchedEffect(yt.connected, yt.playerState) {
        while (yt.connected && yt.playerState == 1) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
        nowMs = System.currentTimeMillis()
    }

    // Clean centered onboarding when not connected
    if (!yt.connected) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(AccentAmberSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.CastConnected,
                    contentDescription = null,
                    tint = AccentAmber,
                    modifier = Modifier.size(34.dp)
                )
            }
            Text(
                text = if (yt.linked) "Reconnect YouTube TV" else "Link YouTube on TV",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary
            )
            Text(
                text = if (yt.linked) {
                    "Saved for ${yt.screenName.ifBlank { "this TV" }}. Open YouTube on TV and tap Reconnect."
                } else {
                    "On your TV, open YouTube, go to Settings, then Link with TV code, and enter the 12-digit code below."
                },
                fontSize = 13.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )

            if (yt.linked) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PillActionKey(
                        label = if (state.ytBusy) "Connecting..." else "Reconnect",
                        icon = Icons.Rounded.Refresh,
                        filledAccent = true,
                        modifier = Modifier.weight(1f),
                        onClick = { click { vm.reconnectYouTube() } }
                    )
                    PillActionKey(
                        label = "Unlink",
                        icon = Icons.Rounded.LinkOff,
                        danger = true,
                        onClick = { click { vm.unlinkYouTube() } }
                    )
                }
            }

            SoftPanel {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = tvCode,
                        onValueChange = { tvCode = it },
                        label = { Text("12-digit TV link code") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = deckTextFieldColors(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PillActionKey(
                            label = "Open TV app",
                            icon = Icons.Rounded.Tv,
                            modifier = Modifier.weight(1f),
                            onClick = { click { vm.openYouTubeOnTv() } }
                        )
                        PillActionKey(
                            label = if (state.ytBusy) "Linking..." else "Link TV",
                            icon = Icons.Rounded.CastConnected,
                            filledAccent = true,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                if (tvCode.isNotBlank()) {
                                    click { vm.pairYouTubeCode(tvCode) }
                                    tvCode = ""
                                }
                            }
                        )
                    }
                }
            }
        }
        return
    }

    val liveTimeSec = yt.liveCurrentTime(nowMs)
    val durationSec = yt.duration.coerceAtLeast(0.0)
    val sliderMax = durationSec.toFloat().coerceAtLeast(1f)
    val sliderVal = if (draggingSlider) dragPos else liveTimeSec.toFloat().coerceIn(0f, sliderMax)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Hero 16:9 Media Player Artwork
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(18.dp))
                .background(SurfaceCard)
        ) {
            RemoteThumbnail(
                url = yt.thumbnail,
                contentDescription = yt.title,
                modifier = Modifier.fillMaxSize()
            )
            // Top-left live state pill
            Box(modifier = Modifier.padding(12.dp).align(Alignment.TopStart)) {
                SoftBadge(
                    text = yt.stateLabel,
                    color = if (yt.adPlaying) AccentRed else AccentGreen,
                    bgColor = SurfaceDeep.copy(alpha = 0.85f)
                )
            }
            // Top-right unlink icon
            Surface(
                onClick = { click { vm.unlinkYouTube() } },
                modifier = Modifier.padding(10.dp).align(Alignment.TopEnd).size(32.dp),
                shape = CircleShape,
                color = SurfaceDeep.copy(alpha = 0.78f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.LinkOff,
                        contentDescription = "Unlink YouTube",
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Title, Channel & Live Scrubber
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = yt.title.ifBlank { if (yt.videoId.isNotBlank()) yt.videoId else "Ready on ${yt.screenName}" },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = yt.author.ifBlank { yt.screenName.ifBlank { "YouTube on TV" } },
                fontSize = 13.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(Modifier.height(4.dp))
            Slider(
                value = sliderVal,
                onValueChange = {
                    draggingSlider = true
                    dragPos = it
                },
                onValueChangeFinished = {
                    draggingSlider = false
                    vm.ytControl("seek", seconds = dragPos.toDouble())
                },
                valueRange = 0f..sliderMax,
                enabled = durationSec > 0.0,
                colors = SliderDefaults.colors(
                    thumbColor = TextPrimary,
                    activeTrackColor = if (yt.adPlaying) AccentRed else AccentAmber,
                    inactiveTrackColor = SurfaceKey
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = formatDurationSec(sliderVal.toDouble()),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
                Text(
                    text = formatDurationSec(durationSec),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextSecondary
                )
            }
        }

        // Centered Media Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleIconKey(
                icon = Icons.Rounded.SkipPrevious,
                contentDescription = "Previous",
                size = 44.dp,
                onClick = { click { vm.ytControl("previous") } }
            )
            CircleIconKey(
                icon = Icons.Rounded.Replay10,
                contentDescription = "Back 15s",
                size = 46.dp,
                onClick = { click { vm.ytControl("seekRel", seconds = -15.0) } }
            )
            CircleIconKey(
                icon = if (yt.playerState == 1) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (yt.playerState == 1) "Pause" else "Play",
                size = 62.dp,
                iconSize = 30.dp,
                filledAccent = true,
                onClick = { click { vm.ytControl(if (yt.playerState == 1) "pause" else "play") } }
            )
            CircleIconKey(
                icon = Icons.Rounded.Forward10,
                contentDescription = "Forward 15s",
                size = 46.dp,
                onClick = { click { vm.ytControl("seekRel", seconds = 15.0) } }
            )
            CircleIconKey(
                icon = Icons.Rounded.SkipNext,
                contentDescription = "Next",
                size = 44.dp,
                onClick = { click { vm.ytControl("next") } }
            )
        }

        // Skip Ad + Add to Queue quick row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            PillActionKey(
                label = "Skip ad",
                icon = Icons.Rounded.FastForward,
                accent = yt.adPlaying,
                filledAccent = yt.adPlaying,
                modifier = Modifier.weight(1f),
                onClick = { click { vm.ytControl("skipAd") } }
            )
            PillActionKey(
                label = "Add video",
                icon = Icons.Rounded.Add,
                modifier = Modifier.weight(1f),
                onClick = { click { showAddSheet = true } }
            )
        }

        // Ad Guard Settings Panel
        SoftPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Shield, contentDescription = null, tint = AccentAmber, modifier = Modifier.size(16.dp))
                    Text("Ad Guard", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeOff, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Auto-mute ads", fontSize = 13.sp, color = TextPrimary)
                            Text("Restores volume when video returns", fontSize = 11.sp, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = state.adGuardAutoMute,
                        onCheckedChange = { click { vm.updateAdGuard(it, state.adGuardAutoSkip) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = SurfaceDeep,
                            checkedTrackColor = AccentAmber,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = SurfaceKey
                        )
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.FastForward, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Auto-skip skippable ads", fontSize = 13.sp, color = TextPrimary)
                            Text("Triggers skip after 5 seconds", fontSize = 11.sp, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = state.adGuardAutoSkip,
                        onCheckedChange = { click { vm.updateAdGuard(state.adGuardAutoMute, it) } },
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

        // Up Next & TV Queue
        SoftPanel {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionTitle(
                    title = "Up next",
                    trailing = {
                        SoftBadge(
                            text = "${yt.queue.size}",
                            color = TextSecondary,
                            bgColor = SurfaceKey
                        )
                    }
                )

                if (yt.queue.isEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                        Text("No videos queued yet. Tap Add video above.", fontSize = 12.sp, color = TextSecondary)
                    }
                } else {
                    yt.queue.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (item.isCurrent) AccentAmberSoft else SurfaceDeep.copy(alpha = 0.55f))
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RemoteThumbnail(
                                url = item.thumbnail,
                                contentDescription = item.title,
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    fontSize = 13.sp,
                                    fontWeight = if (item.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (item.isCurrent) AccentAmber else TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = item.author.ifBlank { item.videoId },
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    maxLines = 1
                                )
                            }
                            if (!item.isCurrent) {
                                IconButton(
                                    onClick = { click { vm.ytControl("playVideo", queryOrId = item.videoId) } },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = TextPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                            IconButton(
                                onClick = { click { vm.ytControl("removeVideo", queryOrId = item.videoId) } },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showAddSheet) {
        var input by remember { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { showAddSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = SurfaceCard
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Play or queue YouTube video", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("YouTube URL or 11-character video ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = deckTextFieldColors(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillActionKey(
                        label = "Play now",
                        icon = Icons.Rounded.PlayArrow,
                        filledAccent = true,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (input.isNotBlank()) {
                                click { vm.ytControl("playVideo", queryOrId = input.trim()) }
                                showAddSheet = false
                            }
                        }
                    )
                    PillActionKey(
                        label = "Add to queue",
                        icon = Icons.Rounded.Add,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (input.isNotBlank()) {
                                click { vm.ytControl("queueVideo", queryOrId = input.trim()) }
                                showAddSheet = false
                            }
                        }
                    )
                }
            }
        }
    }
}
