package dev.evim.tv.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.evim.tv.data.Forecast
import dev.evim.tv.data.weatherDescription

@Composable
internal fun WeatherWidget(
    city: String,
    forecast: Forecast?,
    onWeatherClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    val focusBorder = Border(BorderStroke(2.dp, Color.White), shape = shape)

    Surface(
        onClick = onWeatherClick,
        modifier = modifier.width(250.dp),
        shape = ClickableSurfaceDefaults.shape(shape),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.02f),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, EvimColors.ChipBorder), shape = shape),
            focusedBorder = focusBorder,
            pressedBorder = focusBorder,
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = EvimColors.ChipSolid,
            contentColor = Color.White,
            focusedContainerColor = EvimColors.ChipSolid,
            focusedContentColor = Color.White,
            pressedContainerColor = EvimColors.ChipSolid,
            pressedContentColor = Color.White,
        ),
    ) {
        ForecastCardContent(city, forecast)
    }
}

@Composable
private fun ForecastCardContent(city: String, forecast: Forecast?) {
    val current = forecast?.current
    val description = current?.let { weatherDescription(it.code) }?.let { stringResource(it) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xFF202D43), EvimColors.Background)))
            .padding(14.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (current != null) {
                Text(
                    "${current.temperature}°",
                    fontSize = 42.sp,
                    lineHeight = 46.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1.5).sp,
                    maxLines = 1,
                )
            }
            WeatherLocation(city, description, Modifier.weight(1f))
            if (current != null) {
                Text(current.symbol, color = EvimColors.Accent.lighter(0.4f), fontSize = 26.sp, lineHeight = 30.sp)
            }
        }

        val nextHours = forecast?.hourly.orEmpty().filterNot { it.isNow }.take(4)
        if (nextHours.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(EvimColors.Chip, RoundedCornerShape(10.dp))
                    .padding(vertical = 6.dp),
            ) {
                nextHours.forEach { hour ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(hour.hour, color = EvimColors.TextDim, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1)
                        Text(hour.symbol, fontSize = 15.sp, lineHeight = 18.sp, maxLines = 1)
                        Text("${hour.temperature}°", fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun WeatherLocation(city: String, description: String?, modifier: Modifier) {
    Column(modifier) {
        Text(city, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (description != null) {
            Text(description, color = EvimColors.TextDim, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
