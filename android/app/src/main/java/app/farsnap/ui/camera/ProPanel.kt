package app.farsnap.ui.camera

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.farsnap.camera.CameraFormat
import app.farsnap.link.CameraState
import app.farsnap.link.SetSettings
import app.farsnap.link.WhiteBalance
import app.farsnap.ui.common.GlassColor
import kotlin.math.roundToInt

/**
 * Pro controls (Camera2 interop): manual exposure (ISO + shutter), white balance presets, manual
 * focus. Each row has an Auto chip; sliders appear only when that row is manual.
 */
@Composable
fun ProPanel(state: CameraState, onSet: (SetSettings) -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(24.dp), color = GlassColor, contentColor = Color.White, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            ProRow("Exposure", auto = !state.manualExposure, onAuto = { onSet(SetSettings(manualExposure = !it)) })
            if (state.manualExposure) {
                LabeledSlider("ISO ${state.iso}", state.iso.toFloat(), state.isoMin.toFloat()..state.isoMax.toFloat()) {
                    onSet(SetSettings(iso = it.roundToInt()))
                }
                LabeledSlider(
                    CameraFormat.shutter(state.shutterNs),
                    CameraFormat.shutterToSlider(state.shutterNs, state.shutterMinNs, state.shutterMaxNs),
                    0f..1f,
                ) { onSet(SetSettings(shutterNs = CameraFormat.sliderToShutter(it, state.shutterMinNs, state.shutterMaxNs))) }
            }

            if (state.wbModes.size > 1) {
                Text("White balance", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.wbModes.forEach { wb ->
                        FilterChip(
                            selected = wb == state.wb,
                            onClick = { onSet(SetSettings(wb = wb)) },
                            label = { Text(wbLabel(wb)) },
                            colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
                        )
                    }
                }
            }

            if (state.focusMax > 0f) {
                ProRow("Focus", auto = !state.manualFocus, onAuto = { onSet(SetSettings(manualFocus = !it)) })
                if (state.manualFocus) {
                    LabeledSlider(CameraFormat.focus(state.focusDistance), state.focusDistance, 0f..state.focusMax) {
                        onSet(SetSettings(focusDistance = it))
                    }
                }
            }
        }
    }
}

@Composable
private fun ProRow(title: String, auto: Boolean, onAuto: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        FilterChip(
            selected = auto,
            onClick = { onAuto(!auto) },
            label = { Text(if (auto) "Auto" else "Manual") },
            colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
        )
    }
}

@Composable
private fun LabeledSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Wide enough for "ISO 3200" / "1/40000" at large font sizes without wrapping.
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(88.dp),
        )
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
        )
    }
}

private fun wbLabel(wb: String) = when (wb) {
    WhiteBalance.AUTO -> "Auto"
    WhiteBalance.DAYLIGHT -> "Daylight"
    WhiteBalance.CLOUDY -> "Cloudy"
    WhiteBalance.INCANDESCENT -> "Tungsten"
    WhiteBalance.FLUORESCENT -> "Fluorescent"
    else -> wb
}
