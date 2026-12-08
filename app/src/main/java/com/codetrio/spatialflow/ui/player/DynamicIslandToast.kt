package com.codetrio.spatialflow.ui.player

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.ui.SnackbarEvent
import java.util.Locale

private data class EventVisual(
    val iconVector: ImageVector? = null,
    val iconResId: Int? = null,
    val tintColor: Color
)

@Composable
private fun resolveEventVisual(
    event: SnackbarEvent,
    dynamicAccent: Color,
    colorScheme: ColorScheme
): EventVisual {
    val msg = event.message.lowercase(Locale.ROOT)

    // Context-first pattern matching overrides generic caller icons
    when {
        msg.contains("play next") || msg.contains("playing next") -> {
            return EventVisual(
                iconResId = R.drawable.ic_skip_next,
                tintColor = colorScheme.secondary
            )
        }
        msg.contains("queue") || msg.contains("enqueued") -> {
            return EventVisual(
                iconVector = Icons.AutoMirrored.Rounded.QueueMusic,
                tintColor = colorScheme.secondary
            )
        }
        msg.contains("favorite") || msg.contains("liked") || msg.contains("like") || msg.contains("library") || msg.contains("saved") -> {
            val favColor = if (dynamicAccent != Color.Unspecified && dynamicAccent != Color.Transparent) dynamicAccent else colorScheme.primary
            return EventVisual(
                iconVector = Icons.Rounded.Favorite,
                tintColor = favColor
            )
        }
        msg.contains("download") || msg.contains("downloading") || msg.contains("downloaded") || msg.contains("offline") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Download,
                tintColor = colorScheme.tertiary
            )
        }
        msg.contains("playlist") -> {
            return EventVisual(
                iconVector = Icons.AutoMirrored.Rounded.PlaylistAddCheck,
                tintColor = colorScheme.primary
            )
        }
        msg.contains("shuffle") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Shuffle,
                tintColor = colorScheme.primary
            )
        }
        msg.contains("repeat") || msg.contains("loop") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Repeat,
                tintColor = colorScheme.primary
            )
        }
        msg.contains("fail") || msg.contains("error") || msg.contains("cannot") || msg.contains("unable") || msg.contains("invalid") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Error,
                tintColor = colorScheme.error
            )
        }
        msg.contains("copy") || msg.contains("copied") || msg.contains("link") -> {
            return EventVisual(
                iconVector = Icons.Rounded.ContentCopy,
                tintColor = colorScheme.tertiary
            )
        }
        msg.contains("share") || msg.contains("shared") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Share,
                tintColor = colorScheme.tertiary
            )
        }
        msg.contains("remove") || msg.contains("delete") || msg.contains("deleted") || msg.contains("clear") || msg.contains("cleared") -> {
            return EventVisual(
                iconVector = Icons.Rounded.Delete,
                tintColor = colorScheme.error
            )
        }
    }

    // Caller explicit icon overrides (when not matching standard event keywords)
    if (event.iconResId != null) {
        return EventVisual(iconResId = event.iconResId, tintColor = dynamicAccent)
    }
    if (event.iconVector != null) {
        return EventVisual(iconVector = event.iconVector, tintColor = dynamicAccent)
    }

    val fallbackColor = if (dynamicAccent != Color.Unspecified && dynamicAccent != Color.Transparent) dynamicAccent else colorScheme.primary
    return EventVisual(
        iconVector = Icons.Rounded.CheckCircle,
        tintColor = fallbackColor
    )
}

@Composable
internal fun DynamicIslandToastContent(
    event: SnackbarEvent,
    accentColor: Color,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val visual = resolveEventVisual(event, accentColor, colorScheme)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(visual.tintColor.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                when {
                    visual.iconResId != null -> {
                        Icon(
                            painter = painterResource(id = visual.iconResId),
                            contentDescription = "Event icon",
                            tint = visual.tintColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    visual.iconVector != null -> {
                        Icon(
                            imageVector = visual.iconVector,
                            contentDescription = "Event icon",
                            tint = visual.tintColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    else -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Success",
                            tint = visual.tintColor,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }

            Text(
                text = event.message,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val actionText = event.actionLabel
            if (!actionText.isNullOrBlank()) {
                TextButton(
                    onClick = remember(event, onDismiss) {
                        {
                            event.onActionClick?.invoke()
                            onDismiss()
                        }
                    },
                    modifier = Modifier.height(40.dp)
                ) {
                    Text(
                        text = actionText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = visual.tintColor
                    )
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss notification",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
