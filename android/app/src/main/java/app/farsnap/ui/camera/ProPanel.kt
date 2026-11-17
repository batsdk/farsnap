package app.farsnap.ui.camera

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WbCloudy
import androidx.compose.material.icons.rounded.WbIncandescent
import androidx.compose.material.icons.rounded.WbIridescent
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.farsnap.camera.CameraFormat
import app.farsnap.camera.WhiteBalanceMath
import app.farsnap.link.CameraState
import app.farsnap.link.SetSettings
import app.farsnap.link.WhiteBalance
import kotlin.math.roundToInt

/**
 * Pro controls (Camera2 interop): manual exposure (ISO + shutter), white balance (presets, and Kelvin +
 * tint where the lens allows), manual focus. Each section has an Auto | Manual segmented button so both
 * choices are visible; its controls open below when it's manual.
 */
@Composable
fun ProPanel(state: CameraState, onSet: (SetSettings) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        // Scrolls rather than covering the whole frame when every section is open.
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            Section("Exposure", auto = !state.manualExposure, onAuto = { onSet(SetSettings(manualExposure = !it)) }) {
                ProSlider("ISO", state.iso.toString(), state.iso.toFloat(), state.isoMin.toFloat()..state.isoMax.toFloat()) {
                    onSet(SetSettings(iso = it.roundToInt()))
                }
                ProSlider(
                    "Shutter",
                    CameraFormat.shutter(state.shutterNs),
                    CameraFormat.shutterToSlider(state.shutterNs, state.shutterMinNs, state.shutterMaxNs),
                ) { onSet(SetSettings(shutterNs = CameraFormat.sliderToShutter(it, state.shutterMinNs, state.shutterMaxNs))) }
            }

            if (state.wbModes.size > 1) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                WhiteBalanceSection(state, onSet)
            }

            if (state.focusMax > 0f) {
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                Section("Focus", auto = !state.manualFocus, onAuto = { onSet(SetSettings(manualFocus = !it)) }) {
                    ProSlider("Distance", CameraFormat.focus(state.focusDistance), state.focusDistance, 0f..state.focusMax) {
                        onSet(SetSettings(focusDistance = it))
                    }
                }
            }
        }
    }
}

@Composable
private fun WhiteBalanceSection(state: CameraState, onSet: (SetSettings) -> Unit) {
    val presets = state.wbModes.filter { it != WhiteBalance.AUTO && it != WhiteBalance.CUSTOM }
    val custom = WhiteBalance.CUSTOM in state.wbModes
    Section(
        "White balance",
        auto = state.wb == WhiteBalance.AUTO,
        onAuto = { auto ->
            onSet(SetSettings(wb = if (auto) WhiteBalance.AUTO else if (custom) WhiteBalance.CUSTOM else presets.first()))
        },
    ) {
        if (presets.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                presets.forEach { wb ->
                    FilterChip(
                        selected = wb == state.wb,
                        onClick = { onSet(SetSettings(wb = wb, wbKelvin = WhiteBalance.presetKelvin(wb))) },
                        label = { Text(wbLabel(wb)) },
                        leadingIcon = { Icon(wbIcon(wb), contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
                    )
                }
            }
        }
        if (custom) {
            // Mireds, not Kelvin, so equal slider travel is an equal colour shift.
            val miredMin = 1e6f / WhiteBalanceMath.KELVIN_MAX
            val miredMax = 1e6f / WhiteBalanceMath.KELVIN_MIN
            ProSlider("Temp", "${state.wbKelvin} K", miredMax + miredMin - 1e6f / state.wbKelvin, miredMin..miredMax) {
                val kelvin = (1e6f / (miredMax + miredMin - it) / 50).roundToInt() * 50
                onSet(SetSettings(wb = WhiteBalance.CUSTOM, wbKelvin = kelvin))
            }
            ProSlider(
                "Tint",
                if (state.wbTint > 0) "+${state.wbTint}" else state.wbTint.toString(),
                state.wbTint.toFloat(),
                -WhiteBalanceMath.TINT_RANGE.toFloat()..WhiteBalanceMath.TINT_RANGE.toFloat(),
            ) { onSet(SetSettings(wb = WhiteBalance.CUSTOM, wbTint = it.roundToInt())) }
        }
    }
}

@Composable
private fun Section(title: String, auto: Boolean, onAuto: (Boolean) -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            SingleChoiceSegmentedButtonRow {
                listOf(true, false).forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = auto == option,
                        onClick = { if (auto != option) onAuto(option) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) { Text(if (option) "Auto" else "Manual") }
                }
            }
        }
        AnimatedVisibility(visible = !auto, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(top = 8.dp)) { content() }
        }
    }
}

@Composable
private fun ProSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onChange: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(64.dp),
        )
        Slider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
        // Wide enough for "1/40000" / "10000 K" at large font sizes without wrapping.
        Text(
            valueText,
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(68.dp),
        )
    }
}

private fun wbIcon(wb: String) = when (wb) {
    WhiteBalance.CLOUDY -> Icons.Rounded.WbCloudy
    WhiteBalance.INCANDESCENT -> Icons.Rounded.WbIncandescent
    WhiteBalance.FLUORESCENT -> Icons.Rounded.WbIridescent
    else -> Icons.Rounded.WbSunny
}

private fun wbLabel(wb: String) = when (wb) {
    WhiteBalance.DAYLIGHT -> "Daylight"
    WhiteBalance.CLOUDY -> "Cloudy"
    WhiteBalance.INCANDESCENT -> "Tungsten"
    WhiteBalance.FLUORESCENT -> "Fluorescent"
    else -> wb
}
