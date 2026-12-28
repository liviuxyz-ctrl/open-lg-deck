package dev.openlg.deck.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

// Refined OLED Obsidian + Signal Amber palette
internal val SurfaceDeep = Color(0xFF0C0D10)
internal val SurfaceCard = Color(0xFF15171D)
internal val SurfaceKey = Color(0xFF1E212A)
internal val SurfaceKeyHover = Color(0xFF282C38)
internal val Hairline = Color(0xFF262A35)
internal val TextPrimary = Color(0xFFF3F4F6)
internal val TextSecondary = Color(0xFF8B91A0)
internal val AccentAmber = Color(0xFFF59E0B)
internal val AccentAmberSoft = Color(0x29F59E0B)
internal val AccentRed = Color(0xFFEF4444)
internal val AccentRedSoft = Color(0x26EF4444)
internal val AccentGreen = Color(0xFF22C55E)
internal val AccentGreenSoft = Color(0x2422C55E)

internal val OpenLgColorScheme = darkColorScheme(
    primary = AccentAmber,
    onPrimary = SurfaceDeep,
    primaryContainer = AccentAmberSoft,
    onPrimaryContainer = AccentAmber,
    secondary = SurfaceKey,
    onSecondary = TextPrimary,
    background = SurfaceDeep,
    onBackground = TextPrimary,
    surface = SurfaceCard,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceKey,
    onSurfaceVariant = TextSecondary,
    outline = Hairline,
    error = AccentRed,
    onError = TextPrimary
)

private val thumbHttp = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(6, TimeUnit.SECONDS)
    .build()

private val thumbCache = ConcurrentHashMap<String, ImageBitmap>()

@Composable
internal fun RemoteThumbnail(
    url: String,
    contentDescription: String,
    modifier: Modifier = Modifier
) {
    val bmp = produceState<ImageBitmap?>(initialValue = thumbCache[url], key1 = url) {
        if (url.isBlank()) {
            value = null
            return@produceState
        }
        thumbCache[url]?.let {
            value = it
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(url).header("User-Agent", "OpenLGDeck/0.2").build()
                thumbHttp.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@use null
                    val bytes = res.body?.bytes() ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }
            }.getOrNull()?.also { img ->
                if (thumbCache.size > 40) thumbCache.clear()
                thumbCache[url] = img
            }
        }
    }.value

    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(SurfaceKey),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

internal fun formatDurationSec(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0L)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

@Composable
internal fun SoftPanel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = SurfaceCard,
        border = BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
    ) {
        Column(content = content)
    }
}

@Composable
internal fun SectionTitle(
    title: String,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextSecondary
        )
        trailing?.invoke()
    }
}

@Composable
internal fun SoftBadge(
    text: String,
    color: Color = AccentAmber,
    bgColor: Color = AccentAmberSoft
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bgColor
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
internal fun CircleIconKey(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 46.dp,
    iconSize: Dp = 21.dp,
    accent: Boolean = false,
    danger: Boolean = false,
    filledAccent: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        filledAccent -> AccentAmber
        danger -> AccentRedSoft
        accent -> AccentAmberSoft
        else -> SurfaceKey
    }
    val fg = when {
        filledAccent -> SurfaceDeep
        danger -> AccentRed
        accent -> AccentAmber
        else -> TextPrimary
    }
    val border = when {
        filledAccent -> null
        danger -> BorderStroke(1.dp, AccentRed.copy(alpha = 0.4f))
        accent -> BorderStroke(1.dp, AccentAmber.copy(alpha = 0.45f))
        else -> BorderStroke(1.dp, Hairline.copy(alpha = 0.8f))
    }
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = CircleShape,
        color = bg,
        border = border
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = fg,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}

@Composable
internal fun PillActionKey(
    label: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Boolean = false,
    danger: Boolean = false,
    filledAccent: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        filledAccent -> AccentAmber
        danger -> AccentRedSoft
        accent -> AccentAmberSoft
        else -> SurfaceKey
    }
    val fg = when {
        filledAccent -> SurfaceDeep
        danger -> AccentRed
        accent -> AccentAmber
        else -> TextPrimary
    }
    val border = when {
        filledAccent -> null
        danger -> BorderStroke(1.dp, AccentRed.copy(alpha = 0.35f))
        accent -> BorderStroke(1.dp, AccentAmber.copy(alpha = 0.45f))
        else -> BorderStroke(1.dp, Hairline.copy(alpha = 0.7f))
    }
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = border
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(17.dp)
                )
                if (label.isNotBlank()) Spacer(Modifier.width(6.dp))
            }
            if (label.isNotBlank()) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (filledAccent || accent) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
internal fun DeckListRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badge: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(SurfaceKey),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = AccentAmber,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!badge.isNullOrBlank()) {
            SoftBadge(text = badge)
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = TextSecondary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun deckTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AccentAmber,
    unfocusedBorderColor = Hairline,
    focusedLabelColor = AccentAmber,
    unfocusedLabelColor = TextSecondary,
    cursorColor = AccentAmber,
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedContainerColor = SurfaceDeep,
    unfocusedContainerColor = SurfaceDeep
)
