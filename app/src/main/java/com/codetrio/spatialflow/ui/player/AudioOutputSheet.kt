package com.codetrio.spatialflow.ui.player

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codetrio.spatialflow.service.automix.AutoMixPerformanceMode
import com.codetrio.spatialflow.service.automix.AutoMixUiState
import com.codetrio.spatialflow.service.dac.DacSettings
import com.codetrio.spatialflow.service.dac.NativeOboeEngine
import com.codetrio.spatialflow.service.dac.UsbDacManager

@Composable
internal fun PlaybackEngineSettings(
    crossfadeEnabled: Boolean,
    automaticCrossfade: Boolean,
    onAutomaticCrossfadeChange: (Boolean) -> Unit,
    autoMixEnabled: Boolean,
    onAutoMixChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val dac = remember(revision) { DacSettings.read(prefs) }
    val analysis = remember(revision) { prefs.getString("automix_performance_mode", "BALANCED") }
    val pauseOnDisconnect = remember(revision) { prefs.getString("disconnect_action", "pause") != "none" }
    val spatial = remember(revision) { prefs.getBoolean("dolby_atmos_enabled", true) }
    val capabilities by com.codetrio.spatialflow.audio.dolby.SpatialAudioRouting.diagnostics.collectAsStateWithLifecycle()
    var showRoute by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (crossfadeEnabled) SettingSwitch(
            "Intelligent crossfade", "Overlap tracks for up to four seconds.", automaticCrossfade, onAutomaticCrossfadeChange
        )
        SettingSwitch("Pause on disconnect", "Pause when headphones or Bluetooth audio disconnect.", pauseOnDisconnect) {
            prefs.edit().putString("disconnect_action", if (it) "pause" else "none").apply()
        }
        SettingSwitch(androidx.compose.ui.res.stringResource(com.codetrio.spatialflow.R.string.setting_automix),
            androidx.compose.ui.res.stringResource(com.codetrio.spatialflow.R.string.setting_automix_desc), autoMixEnabled, onAutoMixChange)
        if (autoMixEnabled) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                AutoMixPerformanceMode.entries.forEach { mode ->
                    FilterChip(selected = analysis.equals(mode.name, true),
                        onClick = { prefs.edit().putString("automix_performance_mode", mode.name).apply() },
                        label = { Text(mode.name.lowercase().replaceFirstChar(Char::uppercaseChar)) })
                }
            }
        }
        Text("USB DAC & bit-perfect audio", style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 16.dp))
        TextButton(onClick = { showRoute = true }) { Text("Inspect audio output") }
        SettingSwitch("Direct USB routing", "Use the connected USB audio device for playback.", dac.direct) {
            prefs.edit().putBoolean("dac_direct_mode", it).apply()
        }
        SettingSwitch("Exclusive USB output", "Request an exclusive Oboe stream in bit-perfect mode.", dac.exclusive) {
            prefs.edit().putBoolean("usb_exclusive_mode", it).apply()
        }
        SettingSwitch("Bit-perfect playback", "Bypass DSP, loudness normalization and speed changes on USB.", dac.bitPerfect) {
            prefs.edit().putBoolean("dac_bit_perfect", it).putBoolean("native_dsp_mode", !it)
                .putString("playback_mode", if (it) "BIT_PERFECT" else "DSP").apply()
        }
        SettingSwitch("Native sample rate", "Request a matching mixer format for each track on Android 14 and later.", dac.nativeRate) {
            prefs.edit().putBoolean("native_sample_rate", it).apply()
        }
        SettingSwitch("Fixed line-out volume", "Use full media volume on the DAC. Adjust loudness on the external amplifier.", dac.fixedVolume) {
            prefs.edit().putBoolean("dac_fixed_volume", it).apply()
        }
        SettingSwitch("DAC connection banner", "Show the device name when a USB DAC connects.", dac.banner) {
            prefs.edit().putBoolean("dac_connection_banner", it).apply()
        }
        SettingSwitch("Dolby Atmos & spatial audio",
            "Allow Android to spatialize supported audio on this route. " + capabilities.capability.name.lowercase().replace('_', ' '),
            spatial) { prefs.edit().putBoolean("dolby_atmos_enabled", it).apply() }
    }
    if (showRoute) AudioOutputSheet { showRoute = false }
}

@Composable
internal fun AudioHapticSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("AppSettings", Context.MODE_PRIVATE) }
    var ticks by remember { mutableStateOf(prefs.getBoolean("haptic_slider_ticks", true)) }
    var mode by remember { mutableStateOf(prefs.getString("haptic_audio_mode", "full")) }
    val hardware = remember(context) {
        val vibrator = context.getSystemService(android.os.Vibrator::class.java)
        when {
            vibrator?.hasVibrator() != true -> "No vibrator detected"
            android.os.Build.VERSION.SDK_INT >= 30 && vibrator.areAllPrimitivesSupported(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK) -> "Composition primitives supported"
            android.os.Build.VERSION.SDK_INT >= 26 && vibrator.hasAmplitudeControl() -> "Variable amplitude supported"
            else -> "Fixed-amplitude vibration"
        }
    }
    Text(hardware, style = MaterialTheme.typography.bodySmall)
    SettingSwitch("Slider ticks", "Vibrate while scrubbing through a track.", ticks) {
        ticks = it
        prefs.edit().putBoolean("haptic_slider_ticks", it).apply()
    }
    Text("Music haptics", style = MaterialTheme.typography.titleSmall)
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf("full" to "Full mix", "beats" to "Beats", "subbass" to "Sub-bass").forEach { (key, name) ->
            FilterChip(selected = mode == key, onClick = {
                mode = key
                prefs.edit().putString("haptic_audio_mode", key).apply()
            }, label = { Text(name) })
        }
    }
}

@Composable
internal fun SettingSwitch(label: String, detail: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change)
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun AudioOutputButton() {
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) {
        Icon(if (route.usb) Icons.Rounded.Usb else Icons.Rounded.Speaker, contentDescription = "Audio output")
    }
    if (expanded) AudioOutputSheet { expanded = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioOutputSheet(onDismiss: () -> Unit) {
    val route by UsbDacManager.state.collectAsStateWithLifecycle()
    val activeMix by AutoMixUiState.enabled.collectAsStateWithLifecycle()
    val spatial by com.codetrio.spatialflow.audio.dolby.SpatialAudioRouting.diagnostics.collectAsStateWithLifecycle()
    val analysis by AutoMixUiState.analysis.collectAsStateWithLifecycle()
    val mixing by AutoMixUiState.mixing.collectAsStateWithLifecycle()
    var diagnostics by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.statusBarsPadding()) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(route.device, style = MaterialTheme.typography.headlineSmall)
            Text(route.output)
            if (route.outputs.size > 1 || route.preferredId != null) {
                Text("Playback device", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { UsbDacManager.selectOutput(null) }, enabled = route.preferredId != null) { Text("Automatic") }
                route.outputs.forEach { output ->
                    TextButton(onClick = { UsbDacManager.selectOutput(output.id) }, enabled = route.preferredId != output.id) {
                        Text(output.label)
                    }
                }
            }
            route.track?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            route.provider?.let { Text("Audio source · $it") }
            route.source?.let { Text("Format · $it") }
            route.decoded?.let { Text("Decoded PCM · $it") }
            Text("Spatial audio · " + spatial.currentMode.name.lowercase().replace('_', ' '))
            route.usbHardware?.let { Text("USB hardware ID · $it") }
            if (route.rates.isNotEmpty()) Text("Supported rates · " + route.rates.joinToString() + " Hz")
            if (route.encodings.isNotEmpty()) Text("Supported encodings · " + route.encodings.joinToString())
            if (activeMix) Text(if (mixing) "AutoMix · Transition in progress" else
                "AutoMix · Current track ${analysis.current.name.lowercase()}, next track ${analysis.next.name.lowercase()}")
            TextButton(onClick = { diagnostics = !diagnostics }) { Text(if (diagnostics) "Hide diagnostics" else "Run bit-perfect diagnostics") }
            if (diagnostics) {
                val native = NativeOboeEngine
                val decoders = listOfNotNull("E-AC-3".takeIf { spatial.hasEac3Decoder },
                    "E-AC-3 JOC".takeIf { spatial.hasEac3JocDecoder }, "AC-4".takeIf { spatial.hasAc4Decoder })
                Text("Dolby decoders · " + decoders.joinToString().ifEmpty { "None detected" })
                Text("Android spatializer · " + when {
                    spatial.isSpatializerEnabled -> "Enabled"
                    spatial.isSpatializerAvailable -> "Available"
                    else -> "Unavailable"
                })
                Text(if (!native.isStreamOpen) "Native output is idle" else
                    "${native.audioApi} · ${native.sharingMode} · ${native.actualSampleRate} Hz\n" +
                    "${native.bufferSizeInFrames} frames · ${native.framesPerBurst} frames/burst · ${native.underflowCount} underruns")
            }
        }
    }
}
