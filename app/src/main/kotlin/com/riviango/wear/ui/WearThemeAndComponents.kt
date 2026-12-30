package com.riviango.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.Typography
import com.riviango.wear.improvements.device.WearDeviceCapabilities

object RivianColors {
    val Background = Color(0xFF0B0F12)
    val Surface = Color(0xFF172027)
    val SurfaceElevated = Color(0xFF212E38)
    val CompassYellow = Color(0xFFF2B705)
    val ForestGreen = Color(0xFF2E7D5B)
    val AlertCoral = Color(0xFFE05A47)
    val TextPrimary = Color(0xFFF5F7F9)
    val TextSecondary = Color(0xFFA7B4BE)
}

private val RivianWearColorPalette = Colors(
    primary = RivianColors.CompassYellow,
    primaryVariant = Color(0xFFC99700),
    secondary = RivianColors.ForestGreen,
    secondaryVariant = Color(0xFF1F5B42),
    background = RivianColors.Background,
    surface = RivianColors.Surface,
    error = RivianColors.AlertCoral,
    onPrimary = RivianColors.Background,
    onSecondary = RivianColors.TextPrimary,
    onBackground = RivianColors.TextPrimary,
    onSurface = RivianColors.TextPrimary,
    onSurfaceVariant = RivianColors.TextSecondary,
    onError = RivianColors.TextPrimary,
)

/**
 * Accessible Wear OS typography enforcing >= 12.sp minimum readable text across
 * 40mm Galaxy Watch and 41mm Pixel Watch round displays.
 */
private val RivianWearTypography = Typography(
    display1 = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, color = RivianColors.TextPrimary),
    title1 = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = RivianColors.TextPrimary),
    title2 = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = RivianColors.TextPrimary),
    title3 = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = RivianColors.TextPrimary),
    body1 = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Normal, color = RivianColors.TextPrimary),
    body2 = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal, color = RivianColors.TextSecondary),
    button = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
    caption1 = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = RivianColors.TextSecondary),
    caption2 = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = RivianColors.TextSecondary),
    caption3 = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Normal, color = RivianColors.TextSecondary),
)

@Composable
fun RivianWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colors = RivianWearColorPalette,
        typography = RivianWearTypography,
        content = content,
    )
}

/**
 * Modifier wiring hardware-scaled rotary input (Galaxy Watch bezel, Pixel Watch crown,
 * OnePlus Watch 3/4 crown, TicWatch Pro 5 crown) to discrete +1 / -1 step callbacks.
 */
fun Modifier.onAdaptiveRotarySteps(
    stepThresholdPx: Float,
    onStep: (Int) -> Unit,
): Modifier = composed {
    val focusRequester = remember { FocusRequester() }
    val accumulator = remember(stepThresholdPx) {
        WearDeviceCapabilities.DiscreteRotaryAccumulator(stepThresholdPx)
    }
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    this
        .onRotaryScrollEvent { event ->
            val steps = accumulator.onRotaryDelta(event.verticalScrollPixels)
            if (steps != 0) onStep(steps)
            true
        }
        .focusRequester(focusRequester)
        .focusable()
}

@Composable
fun WatchTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isPassword: Boolean = false,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(RivianColors.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, RivianColors.SurfaceElevated, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (value.isEmpty()) {
            Text(
                text = placeholder,
                style = MaterialTheme.typography.body2,
                color = RivianColors.TextSecondary,
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = RivianColors.TextPrimary, fontSize = 14.sp),
            cursorBrush = SolidColor(RivianColors.CompassYellow),
            visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun StatusBanner(message: String?) {
    if (message.isNullOrBlank()) return
    Text(
        text = message,
        style = MaterialTheme.typography.caption1,
        color = RivianColors.CompassYellow,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}
