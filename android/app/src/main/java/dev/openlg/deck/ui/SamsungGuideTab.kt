package dev.openlg.deck.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SettingsInputHdmi
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Dedicated Samsung TV Guide, Direct Channel Tuner & Apps Tab.
 *
 * Samsung TVs do not expose a live DVB channel list API over LAN like LG webOS,
 * so this tab gives instant 1-tap access to everything Samsung TVs natively support:
 * direct channel numbers, Guide, Channel List, Previous Channel, Source, Smart Hub,
 * Color Keys, and 2016+ Tizen App Launching.
 */
@Composable
internal fun SamsungGuideTab(
    state: RemoteUiState,
    vm: RemoteViewModel,
    click: (() -> Unit) -> Unit,
    onOpenConnect: () -> Unit
) {
    if (!state.connected) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(40.dp))
                Text("Connect your Samsung TV", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                Text(
                    text = "Direct channel tuner, TV Guide, and Samsung apps will appear here once connected.",
                    fontSize = 13.sp,
                    color = TextSecondary
                )
                PillActionKey(
                    label = "Choose a TV",
                    filledAccent = true,
                    onClick = { click { onOpenConnect() } }
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Quick TV Guide & Source Actions
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("TV guide & inputs")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillActionKey(
                        label = "Guide",
                        icon = Icons.Rounded.Tv,
                        accent = true,
                        modifier = Modifier.weight(1f).height(46.dp),
                        onClick = { click { vm.sendButton("GUIDE") } }
                    )
                    PillActionKey(
                        label = "Ch List",
                        icon = Icons.AutoMirrored.Rounded.List,
                        modifier = Modifier.weight(1f).height(46.dp),
                        onClick = { click { vm.sendButton("CHLIST") } }
                    )
                    PillActionKey(
                        label = "Source",
                        icon = Icons.Rounded.SettingsInputHdmi,
                        modifier = Modifier.weight(1f).height(46.dp),
                        onClick = { click { vm.sendButton("SOURCE") } }
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillActionKey(
                        label = "Smart Hub",
                        icon = Icons.Rounded.Home,
                        modifier = Modifier.weight(1f).height(44.dp),
                        onClick = { click { vm.sendButton(if (state.samsungLegacyMode) "CONTENTS" else "HOME") } }
                    )
                    PillActionKey(
                        label = "Info",
                        icon = Icons.Rounded.Info,
                        modifier = Modifier.weight(1f).height(44.dp),
                        onClick = { click { vm.sendButton("INFO") } }
                    )
                    PillActionKey(
                        label = "Exit",
                        icon = Icons.Rounded.Close,
                        modifier = Modifier.weight(1f).height(44.dp),
                        onClick = { click { vm.sendButton("EXIT") } }
                    )
                }
            }
        }

        // Direct Channel Numpad (works on BOTH Tizen & Legacy SHP :55000!)
        item {
            SoftPanel(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SectionTitle(
                        title = "Channel tuner",
                        trailing = {
                            Text(
                                text = "Tap digits to tune directly",
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                    )
                    listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9)).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { d ->
                                PillActionKey(
                                    label = d.toString(),
                                    modifier = Modifier.weight(1f).height(46.dp),
                                    onClick = { click { vm.sendNumber(d) } }
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillActionKey(
                            label = "Prev Ch",
                            icon = Icons.Rounded.History,
                            modifier = Modifier.weight(1f).height(46.dp),
                            onClick = { click { vm.sendButton("PRECH") } }
                        )
                        PillActionKey(
                            label = "0",
                            modifier = Modifier.weight(1f).height(46.dp),
                            onClick = { click { vm.sendNumber(0) } }
                        )
                        PillActionKey(
                            label = "Enter",
                            icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
                            accent = true,
                            modifier = Modifier.weight(1f).height(46.dp),
                            onClick = { click { vm.sendButton("ENTER") } }
                        )
                    }
                }
            }
        }

        // Samsung Color Keys (Red / Green / Yellow / Blue)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("Color keys")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        Triple("RED", "Red", Color(0xFFEF4444)),
                        Triple("GREEN", "Green", Color(0xFF22C55E)),
                        Triple("YELLOW", "Yellow", Color(0xFFEAB308)),
                        Triple("BLUE", "Blue", Color(0xFF3B82F6))
                    ).forEach { (key, label, dotColor) ->
                        Surface(
                            onClick = { click { vm.sendButton(key) } },
                            modifier = Modifier.weight(1f).height(40.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = SurfaceKey,
                            border = BorderStroke(1.dp, dotColor.copy(alpha = 0.45f))
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                modifier = Modifier.padding(horizontal = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(dotColor)
                                )
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Quick Apps (2016+ Tizen) or clean Smart Hub note on Legacy :55000
        item {
            SectionTitle("Apps")
        }

        if (state.samsungLegacyMode) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = SurfaceCard,
                    border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
                ) {
                    Text(
                        text = "This Samsung TV uses the legacy remote protocol (:55000). Use Smart Hub above to open apps on your TV.",
                        fontSize = 12.sp,
                        color = TextSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(state.apps.chunked(2)) { pair ->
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

        item { Spacer(Modifier.height(10.dp)) }
    }
}
