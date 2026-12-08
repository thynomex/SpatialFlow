package com.codetrio.spatialflow.ui.recap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

@Composable
fun RecapStoryCard(slide: RecapStorySlide, modifier: Modifier = Modifier, offline: Boolean = false) {
    Column(modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(slide.period.label.uppercase(), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelLarge)
        when (slide.kind) {
            RecapSlideKind.TOTALS -> {
                Heading("You made time\nfor music.")
                val hours = slide.totalMinutes / 60
                val remMins = slide.totalMinutes % 60
                val timeDisplay = if (hours > 0) "${hours}H ${remMins}M" else "%,d".format(slide.totalMinutes)
                Text(timeDisplay, fontSize = 68.sp, lineHeight = 74.sp, fontWeight = FontWeight.Black, color = Color.White)
                Body(if (hours > 0) "you listened for" else "minutes with your soundtrack")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Surface(
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = Color.White.copy(alpha = 0.2f)
                    ) {
                        Text(
                            "%,d PLAYS".format(slide.tracksPlayed),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    if (slide.listeningStreakDays > 0) {
                        androidx.compose.material3.Surface(
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = Color.White.copy(alpha = 0.14f)
                        ) {
                            Text(
                                "${slide.listeningStreakDays}D STREAK",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Body(if (slide.tracksPlayed == 0) "Your first listen starts the story." else "Some moments deserve their own soundtrack.")
            }
            RecapSlideKind.TOP_TRACK -> {
                Heading("The one\nyou came back to.")
                Artwork(slide.artworkUrl, Modifier.fillMaxWidth(0.75f).aspectRatio(1f), offline)
                val track = slide.topTracks.firstOrNull()
                Heading(track?.title ?: "Your next favorite")
                Body(track?.artist ?: "Start listening to find your top track.")
                if (track != null) Body("${track.plays} plays / ${track.minutes} listening minutes")
            }
            RecapSlideKind.COUNTDOWN -> {
                Heading("Your heavy\nrotation.")
                if (slide.topTracks.isEmpty()) Body("Your top five will appear here after you listen.")
                slide.topTracks.forEachIndexed { index, track ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("${index + 1}".padStart(2, '0'), color = Color.White.copy(alpha = 0.5f), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Artwork(track.artworkUrl, Modifier.size(52.dp), offline)
                        Column(Modifier.weight(1f)) {
                            Text(track.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                            Text("${track.artist} / ${track.plays} plays", color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            RecapSlideKind.ARTISTS -> {
                Heading("The voices\nthat stayed.")
                Artwork(slide.artworkUrl, Modifier.fillMaxWidth(0.6f).aspectRatio(1f), offline, slide.topArtists.firstOrNull()?.artworkUrl)
                Heading(slide.topArtists.firstOrNull()?.name ?: "Your favorite artists")
                slide.topArtists.forEachIndexed { index, artist ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${index + 1}", color = Color.White.copy(alpha = 0.6f))
                        Artwork(artist.portraitUrl ?: artist.artworkUrl, Modifier.size(36.dp), offline, artist.artworkUrl)
                        Text(artist.name, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${artist.plays}", color = Color.White.copy(alpha = 0.7f))
                    }
                }
                if (slide.topArtists.isEmpty()) Body("Every new listen adds to your story.")
            }
            RecapSlideKind.RHYTHM -> {
                Heading(slide.personality.title)
                Body(slide.personality.description)
                Spacer(Modifier.height(20.dp))
                Text(slide.peakHour?.let { "%02d:00".format(it) } ?: "--:--", fontSize = 70.sp, fontWeight = FontWeight.Black, color = Color.White)
                Body("Your peak listening hour")
                Text("${(slide.diversityRatio * 100).toInt()}%", fontSize = 52.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Body("Unique tracks per play")
            }
            RecapSlideKind.SUMMARY -> {
                Heading("This was\nyour soundtrack.")
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    val hours = slide.totalMinutes / 60
                    val remMins = slide.totalMinutes % 60
                    Column {
                        Heading(if (hours > 0) "${hours}h ${remMins}m" else "${slide.totalMinutes}m")
                        Body("stream time")
                    }
                    Column { Heading("${slide.tracksPlayed}"); Body("plays") }
                    if (slide.listeningStreakDays > 0) {
                        Column { Heading("${slide.listeningStreakDays}d"); Body("streak") }
                    }
                }
                Artwork(slide.artworkUrl, Modifier.fillMaxWidth(0.55f).aspectRatio(1f), offline)
                Body("TOP TRACK")
                Text(slide.topTracks.firstOrNull()?.title ?: "Still to be discovered", color = Color.White, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Body("TOP ARTIST")
                Text(slide.topArtists.firstOrNull()?.name ?: "Keep listening", color = Color.White, style = MaterialTheme.typography.titleLarge)
                Body(slide.personality.title)
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = Color.White, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Black)
}

@Composable
private fun Body(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Artwork(url: String?, modifier: Modifier, offline: Boolean, fallback: String? = null) {
    val context = LocalContext.current
    var source by remember(url, fallback, offline) { mutableStateOf(url ?: fallback) }
    Box(modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.1f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.MusicNote, null, tint = Color.White.copy(alpha = 0.5f))
        AsyncImage(model = remember(source, offline) { recapImageRequest(context, source, offline).build() },
            contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
            onError = { if (fallback != null && source != fallback) source = fallback })
    }
}
