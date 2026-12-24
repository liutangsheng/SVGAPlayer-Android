package com.example.ponycui_home.svgaplayer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.opensource.svgaplayer.compose.audio.SVGASoundManager
import com.opensource.svgaplayer.compose.dynamic.rememberSVGADynamicState
import com.opensource.svgaplayer.compose.model.SVGACompositionResult
import com.opensource.svgaplayer.compose.model.SVGACompositionSpec
import com.opensource.svgaplayer.compose.state.rememberSVGAPlayerState
import com.opensource.svgaplayer.compose.ui.SVGAPlayer
import com.opensource.svgaplayer.compose.ui.rememberSVGAComposition
import com.opensource.svgaplayer.compose.utils.log.SVGALogger

class ComposeSVGAPlaygroundActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SVGALogger.setLogEnabled(true)
        SVGASoundManager.init()
        setContent {
            MaterialTheme {
                ComposeSVGAPlaygroundScreen()
            }
        }
    }
}

private val DEMO_SAMPLES = listOf(
    "MerryChristmas.svga",
    "matteBitmap.svga",
    "Goddess.svga",
    "angel.svga",
    "gradientBorder.svga",
    "alarm.svga",
)

private enum class ScaleOption(val label: String, val scale: ContentScale) {
    Fit("Fit", ContentScale.Fit),
    Crop("Crop", ContentScale.Crop),
    Fill("Fill", ContentScale.FillBounds),
    Inside("Inside", ContentScale.Inside),
}

@Composable
private fun ComposeSVGAPlaygroundScreen() {
    var selectedSample by remember { mutableStateOf(DEMO_SAMPLES.first()) }
    var selectedScale by remember { mutableStateOf(ScaleOption.Fit) }
    var reverseMode by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var showDynamicOverlay by remember { mutableStateOf(false) }
    var lastClickKey by remember { mutableStateOf("Tap a dynamic area when enabled") }
    var scrubProgress by remember { mutableFloatStateOf(0f) }

    val spec = remember(selectedSample) { SVGACompositionSpec.Asset(selectedSample) }
    val compositionResult = rememberSVGAComposition(spec)
    val playerState = rememberSVGAPlayerState(autoPlay = true)

    val dynamicState = rememberSVGADynamicState(showDynamicOverlay, selectedSample) {
        if (showDynamicOverlay) {
            setDynamicText(
                text = "Compose",
                style = TextStyle(
                    color = Color.Yellow,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                ),
                forKey = "99",
            )
            setDynamicDrawer("dengziqi") { frameIndex, size ->
                drawCircle(
                    color = Color.Cyan.copy(alpha = 0.25f),
                    radius = (minOf(size.width, size.height) / 3f) + (frameIndex % 10),
                    center = Offset(size.width / 2f, size.height / 2f),
                )
            }
            setClickArea(listOf("99", "dengziqi"))
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                when (compositionResult) {
                    is SVGACompositionResult.Loading -> CircularProgressIndicator(color = Color.White)
                    is SVGACompositionResult.Error -> Text(
                        text = "Load error: ${compositionResult.throwable.message}",
                        color = Color.Red,
                        modifier = Modifier.padding(16.dp),
                    )
                    is SVGACompositionResult.Success -> {
                        SVGAPlayer(
                            composition = compositionResult.composition,
                            modifier = Modifier.fillMaxSize(),
                            state = playerState,
                            dynamicState = dynamicState,
                            contentScale = selectedScale.scale,
                            muted = muted,
                            onClickArea = { key -> lastClickKey = "Clicked key: $key" },
                            onStep = { _, pct -> scrubProgress = pct.toFloat() },
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DEMO_SAMPLES.forEach { sample ->
                        FilterChip(
                            selected = selectedSample == sample,
                            onClick = { selectedSample = sample },
                            label = { Text(sample.removeSuffix(".svga")) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ScaleOption.entries.forEach { option ->
                        FilterChip(
                            selected = selectedScale == option,
                            onClick = { selectedScale = option },
                            label = { Text(option.label) },
                        )
                    }
                }

                Slider(
                    value = scrubProgress.coerceIn(0f, 1f),
                    onValueChange = { value ->
                        scrubProgress = value
                        playerState.stepToPercentage(value, andPlay = false)
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            if (playerState.isPlaying) {
                                playerState.pause()
                            } else {
                                playerState.play(reverse = reverseMode)
                            }
                        },
                    ) {
                        Text(if (playerState.isPlaying) "Pause" else "Play")
                    }
                    OutlinedButton(onClick = { playerState.restart() }) {
                        Text("Restart")
                    }
                    OutlinedButton(
                        onClick = {
                            reverseMode = !reverseMode
                            playerState.play(reverse = reverseMode)
                        },
                    ) {
                        Text(if (reverseMode) "Reverse" else "Forward")
                    }
                    OutlinedButton(onClick = { muted = !muted }) {
                        Text(if (muted) "Muted" else "Sound")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(lastClickKey, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dynamic", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = showDynamicOverlay,
                            onCheckedChange = { showDynamicOverlay = it },
                        )
                    }
                }
            }
        }
    }
}
