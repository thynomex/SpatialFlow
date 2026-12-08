package com.codetrio.spatialflow.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.R
import com.codetrio.spatialflow.data.personalization.ContentFilterStore
import com.codetrio.spatialflow.data.personalization.normalizeArtist

@Composable
internal fun OnboardingGenres(offset: () -> Float) {
    val context = LocalContext.current
    val store = remember(context) { ContentFilterStore.getInstance(context) }
    val state by store.state.collectAsStateWithLifecycle()
    ImmersivePageLayout(offset, R.drawable.ic_equalizer) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Choose your genres", style = MaterialTheme.typography.headlineMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (genre in listOf("Lo-Fi", "Hip-Hop", "Pop", "Rock", "Electronic", "Bollywood",
                    "Indie", "Chill", "R&B", "Jazz", "Classical", "Metal")) {
                    FilterChip(selected = normalizeArtist(genre) in state.preferredGenres,
                        onClick = { store.togglePreferredGenre(genre) }, label = { Text(genre) })
                }
            }
        }
    }
}
