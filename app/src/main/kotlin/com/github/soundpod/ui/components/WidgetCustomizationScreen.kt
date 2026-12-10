package com.github.soundpod.ui.components

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import com.github.soundpod.R
import com.github.soundpod.service.PlayerService
import com.github.soundpod.service.WidgetUpdater
import com.github.soundpod.utils.preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WidgetCustomizationScreen(
    onNavigateBack: () -> Unit,
    onSaved: () -> Unit = onNavigateBack
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sharedPrefs = remember { context.preferences }

    var isWhiteSelected by remember {
        mutableStateOf(sharedPrefs.getBoolean(WIDGET_BG_IS_WHITE_PREF, false))
    }
    var opacity by remember {
        mutableFloatStateOf(sharedPrefs.getFloat(WIDGET_BG_OPACITY_PREF, 0.5f).coerceIn(0f, 1f))
    }
    var matchDarkMode by remember {
        mutableStateOf(sharedPrefs.getBoolean(WIDGET_MATCH_DARK_PREF, true))
    }

    val isSystemDark = isSystemInDarkTheme()
    val useDarkCard = if (isSystemDark) {
        matchDarkMode || !isWhiteSelected
    } else {
        !isWhiteSelected
    }
    val previewBaseBg = if (useDarkCard) Color(0xFF121212) else Color.White
    val previewFg = if (useDarkCard) Color.White else Color(0xFF141414)
    val previewSecondaryFg = previewFg.copy(alpha = 0.72f)
    val previewInactiveFg = previewFg.copy(alpha = 0.44f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xFF2C313A)),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(previewBaseBg.copy(alpha = opacity))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(previewFg.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.music_icon),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(previewSecondaryFg),
                        modifier = Modifier.size(36.dp)
                    )
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.track_title),
                        color = previewFg,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.app_name),
                        color = previewSecondaryFg,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.shuffle),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(previewInactiveFg),
                            modifier = Modifier.size(18.dp)
                        )
                        Image(
                            painter = painterResource(R.drawable.skip_previous),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(previewFg),
                            modifier = Modifier.size(22.dp)
                        )
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(previewFg.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.play),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(previewFg),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Image(
                            painter = painterResource(R.drawable.skip_next),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(previewFg),
                            modifier = Modifier.size(22.dp)
                        )
                        Image(
                            painter = painterResource(R.drawable.repeat_off),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(previewInactiveFg),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
        Text(
            stringResource(R.string.background_color),
            color = Color.Gray,
            style = MaterialTheme.typography.labelMedium
        )
        Spacer(modifier = Modifier.height(8.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = isWhiteSelected,
                        onClick = { isWhiteSelected = true },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = Color(0xFFAECBFA),
                            unselectedColor = Color.Gray
                        )
                    )
                    Text(stringResource(R.string.white), color = Color.White)
                }

                HorizontalDivider(color = Color.DarkGray, modifier = Modifier.padding(vertical = 8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = !isWhiteSelected,
                        onClick = { isWhiteSelected = false },
                        colors = RadioButtonDefaults.colors(
                            selectedColor = Color(0xFFAECBFA),
                            unselectedColor = Color.Gray
                        )
                    )
                    Text(stringResource(R.string.black), color = Color.White)
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val sliderState = rememberSliderState(
                        value = opacity,
                        trackRange = 0f..1f
                    )
                    sliderState.value = opacity
                    Text("${(opacity * 100).toInt()}%", color = Color.White, modifier = Modifier.width(48.dp))
                    Slider(
                        state = sliderState,
                        onValueChange = { opacity = it },
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFAECBFA),
                            activeTrackColor = Color.Gray,
                            inactiveTrackColor = Color.DarkGray
                        )
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E1E)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.match_dark_mode), color = Color.White)
                Switch(
                    checked = matchDarkMode,
                    onCheckedChange = { matchDarkMode = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFFAECBFA),
                        checkedTrackColor = Color(0xFF3F4E6D)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            TextButton(onClick = { onNavigateBack() }) {
                Text(stringResource(R.string.cancel), color = Color.White, fontWeight = FontWeight.Bold)
            }
            TextButton(
                onClick = {
                    coroutineScope.launch {
                        withContext(Dispatchers.IO) {
                            sharedPrefs.edit(commit = true) {
                                putBoolean(WIDGET_BG_IS_WHITE_PREF, isWhiteSelected)
                                putFloat(WIDGET_BG_OPACITY_PREF, opacity)
                                putBoolean(WIDGET_MATCH_DARK_PREF, matchDarkMode)
                            }
                            WidgetUpdater.syncFromPreferences(context)
                        }
                        if (PlayerService.isRunning) {
                            val syncIntent = Intent(PlayerService.ACTION_SYNC_WIDGET).apply {
                                setPackage(context.packageName)
                            }
                            context.sendBroadcast(syncIntent)
                        }
                        onSaved()
                    }
                }
            ) {
                Text(stringResource(R.string.save), color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
}
