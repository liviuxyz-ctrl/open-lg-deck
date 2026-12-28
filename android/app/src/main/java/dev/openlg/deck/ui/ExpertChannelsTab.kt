package dev.openlg.deck.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.openlg.deck.protocol.CHANNEL_CATEGORIES
import dev.openlg.deck.protocol.ChannelEpgHelper
import dev.openlg.deck.protocol.TvEpgProgram

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpertChannelsTab(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit
) {
    var mode by remember { mutableIntStateOf(0) } // 0 = Channels, 1 = Now & EPG

    LaunchedEffect(state.connected) {
        if (state.connected && state.channels.isEmpty() && !state.loadingExpert) {
            vm.loadExpertData()
        }
    }

    if (!state.connected) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(40.dp))
                Text("Connect your LG TV", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text("Channel zapper and live EPG will appear here once connected.", fontSize = 13.sp, color = TextSecondary)
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Clean segmented mode switch + refresh icon
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = SurfaceCard
            ) {
                Row(Modifier.padding(3.dp)) {
                    listOf("Channels", "Now & EPG").forEachIndexed { idx, label ->
                        val sel = mode == idx
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (sel) SurfaceKey else SurfaceCard)
                                .clickable { click { mode = idx } }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 13.sp,
                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (sel) TextPrimary else TextSecondary
                            )
                        }
                    }
                }
            }
            CircleIconKey(
                icon = Icons.Rounded.Refresh,
                contentDescription = "Refresh channels",
                size = 38.dp,
                iconSize = 18.dp,
                accent = state.loadingExpert,
                onClick = { click { vm.loadExpertData() } }
            )
        }

        if (mode == 0) {
            ChannelsListView(state, vm, click)
        } else {
            LiveEpgView(state, vm, click)
        }
    }

    // Movie / IMDb Lookup Modal Bottom Sheet
    if (state.epgLookupLoading || state.epgMovieInfo != null) {
        val ctx = LocalContext.current
        ModalBottomSheet(
            onDismissRequest = { vm.clearEpgMovieInfo() },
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
                if (state.epgLookupLoading) {
                    Text("Looking up IMDb and synopsis...", fontSize = 14.sp, color = AccentAmber)
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                        color = AccentAmber,
                        trackColor = SurfaceKey
                    )
                } else {
                    val info = state.epgMovieInfo!!
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = info.title,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        info.imdbId?.let { SoftBadge(text = it) }
                    }
                    if (info.description.isNotBlank()) {
                        Text(info.description, fontSize = 13.sp, color = AccentAmber)
                    }
                    if (info.extract.isNotBlank()) {
                        Text(
                            text = info.extract.take(420) + if (info.extract.length > 420) "..." else "",
                            fontSize = 13.sp,
                            color = TextSecondary,
                            lineHeight = 19.sp
                        )
                    }
                    if (info.imdbUrl.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PillActionKey(
                                label = "Open IMDb",
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                filledAccent = true,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    click {
                                        runCatching {
                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.imdbUrl)))
                                        }
                                    }
                                }
                            )
                            PillActionKey(
                                label = "Open on TV",
                                icon = Icons.Rounded.Cast,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    click { vm.openUrl(info.imdbUrl) }
                                    vm.clearEpgMovieInfo()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelsListView(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var dedupeHd by remember { mutableStateOf(true) }
    var hideAdult by remember { mutableStateOf(true) }
    var hideRadio by remember { mutableStateOf(true) }
    var category by remember { mutableStateOf("all") }

    val filtered = remember(state.channels, query, dedupeHd, hideAdult, hideRadio, category) {
        ChannelEpgHelper.filterChannels(
            all = state.channels,
            query = query,
            dedupeHd = dedupeHd,
            hideAdult = hideAdult,
            hideRadio = hideRadio,
            category = category
        )
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search ${state.channels.size} channels", fontSize = 13.sp, color = TextSecondary) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp)) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = deckTextFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )

        // Single clean horizontally scrollable filter + category bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(
                selected = dedupeHd,
                onClick = { click { dedupeHd = !dedupeHd } },
                label = { Text("HD dedupe", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = SurfaceCard,
                    labelColor = TextSecondary,
                    selectedContainerColor = AccentGreenSoft,
                    selectedLabelColor = AccentGreen
                ),
                border = null
            )
            FilterChip(
                selected = hideAdult,
                onClick = { click { hideAdult = !hideAdult } },
                label = { Text("Hide 18+", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = SurfaceCard,
                    labelColor = TextSecondary,
                    selectedContainerColor = AccentAmberSoft,
                    selectedLabelColor = AccentAmber
                ),
                border = null
            )
            FilterChip(
                selected = hideRadio,
                onClick = { click { hideRadio = !hideRadio } },
                label = { Text("TV only", fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = SurfaceCard,
                    labelColor = TextSecondary,
                    selectedContainerColor = AccentAmberSoft,
                    selectedLabelColor = AccentAmber
                ),
                border = null
            )
            CHANNEL_CATEGORIES.forEach { opt ->
                val sel = category == opt.id
                FilterChip(
                    selected = sel,
                    onClick = { click { category = opt.id } },
                    label = { Text(opt.label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = SurfaceCard,
                        labelColor = TextPrimary,
                        selectedContainerColor = SurfaceKeyHover,
                        selectedLabelColor = AccentAmber
                    ),
                    border = null
                )
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(filtered.channels, key = { it.id.ifBlank { "${it.number}_${it.name}" } }) { ch ->
                val isCurrent = state.currentChannel.number.isNotBlank() && state.currentChannel.number == ch.number
                val isHd = ChannelEpgHelper.isChannelHd(ch)
                Surface(
                    onClick = { click { vm.zapChannel(ch) } },
                    shape = RoundedCornerShape(14.dp),
                    color = if (isCurrent) AccentAmberSoft else SurfaceCard,
                    border = if (isCurrent) BorderStroke(1.dp, AccentAmber.copy(alpha = 0.5f)) else null
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = ch.number.ifBlank { "-" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = if (isCurrent) AccentAmber else TextSecondary,
                            modifier = Modifier.width(36.dp)
                        )
                        Text(
                            text = ch.name.ifBlank { ch.id },
                            fontSize = 14.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (ch.adult) {
                            SoftBadge(text = "18+", color = AccentRed, bgColor = AccentRedSoft)
                        } else if (isHd) {
                            SoftBadge(text = "HD", color = AccentGreen, bgColor = AccentGreenSoft)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveEpgView(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit
) {
    var showPast by remember { mutableStateOf(false) }
    val ch = state.epg.channel
    val allPrograms = state.epg.programs
    val visible = remember(allPrograms, showPast) {
        val list = if (showPast) allPrograms else allPrograms.filterNot { it.isPast }
        if (list.isNotEmpty()) list else allPrograms
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (ch.number.isNotBlank()) {
            SoftPanel {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "#${ch.number} ${ch.name}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = if (showPast) "Hide past" else "Show past",
                            fontSize = 12.sp,
                            color = AccentAmber,
                            modifier = Modifier.clickable { click { showPast = !showPast } }
                        )
                    }
                    val rfChips = buildList {
                        ch.frequencyMhz?.let { add("$it MHz") }
                        ch.physicalNumber?.let { add("Mux $it") }
                        ch.tsid?.let { add("TSID $it") }
                        ch.svcid?.let { add("SVCID $it") }
                        if (ch.isHevc) add("HEVC")
                    }
                    if (rfChips.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rfChips.forEach { SoftBadge(text = it, color = TextSecondary, bgColor = SurfaceKey) }
                        }
                    }
                }
            }
        }

        if (visible.isEmpty()) {
            SoftPanel {
                Text(
                    text = "Switch to a Live TV channel to view its schedule and IMDb details.",
                    fontSize = 13.sp,
                    color = TextSecondary,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            visible.take(20).forEach { pr ->
                EpgProgramRow(pr = pr, onClick = { click { vm.lookupEpgMovie(pr.title) } })
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun EpgProgramRow(pr: TvEpgProgram, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (pr.isLive) AccentAmberSoft else SurfaceCard,
        border = if (pr.isLive) BorderStroke(1.dp, AccentAmber.copy(alpha = 0.5f)) else null
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pr.isLive) SoftBadge(text = "LIVE", color = SurfaceDeep, bgColor = AccentAmber)
                    Text(
                        text = pr.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val timeStr = listOf(pr.startClock, pr.endClock).filter { it.isNotBlank() }.joinToString("-")
                val remStr = if (pr.isLive && pr.remainingMin != null) "${pr.remainingMin}m left" else pr.durationMin?.let { "${it}m" }.orEmpty()
                Text(
                    text = listOf(timeStr, remStr).filter { it.isNotBlank() }.joinToString("  "),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (pr.isLive) AccentAmber else TextSecondary
                )
            }
            if (pr.isLive) {
                LinearProgressIndicator(
                    progress = { pr.progressPct / 100f },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                    color = AccentAmber,
                    trackColor = SurfaceKey
                )
            }
            Text(
                text = pr.description.ifBlank { "Tap for IMDb details and synopsis" },
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
