package com.arkplayer.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.Player
import androidx.palette.graphics.Palette
import com.arkplayer.playback.SpectrumPcmTap
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.rememberAsyncImagePainter
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArkPlayerScreen(
    viewModel: PlayerViewModel = viewModel(),
    onNavigateBack: () -> Unit = {},
    onNavigateToArtist: (String) -> Unit = {},
    onNavigateToTidalArtist: (Long, String, String?) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val offsetY = remember { Animatable(0f) }
    val screenHeight = configuration.screenHeightDp.dp
    val screenHeightPx = with(density) { screenHeight.toPx() }

    val dragModifier = Modifier.pointerInput(Unit) {
        val velocityTracker = VelocityTracker()
        detectDragGestures(
            onDragStart = {
                velocityTracker.resetTracking()
            },
            onDrag = { change, dragAmount ->
                change.consume()
                val newOffset = (offsetY.value + dragAmount.y).coerceAtLeast(0f)
                coroutineScope.launch {
                    offsetY.snapTo(newOffset)
                }
                velocityTracker.addPosition(change.uptimeMillis, change.position)
            },
            onDragEnd = {
                val velocity = velocityTracker.calculateVelocity().y
                val currentOffset = offsetY.value
                coroutineScope.launch {
                    if (currentOffset > screenHeightPx * 0.3f || velocity > 1000f) {
                        onNavigateBack()
                        offsetY.animateTo(
                            targetValue = screenHeightPx,
                            animationSpec = tween(durationMillis = 150)
                        )
                    } else {
                        offsetY.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium)
                        )
                    }
                }
            },
            onDragCancel = {
                coroutineScope.launch {
                    offsetY.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium)
                    )
                }
            }
        )
    }

    val isPlaying by viewModel.isPlaying.collectAsState()
    val currentPosition by viewModel.currentPosition.collectAsState()
    val duration by viewModel.duration.collectAsState()
    val metadata by viewModel.mediaMetadata.collectAsState()
    val repeatMode by viewModel.repeatMode.collectAsState()
    val shuffleModeEnabled by viewModel.shuffleModeEnabled.collectAsState()
    val formatInfo by viewModel.audioFormatInfo.collectAsState()
    val playlist by viewModel.currentPlaylist.collectAsState()
    val currentIndex by viewModel.currentMediaIndex.collectAsState()
    val audioOutput by viewModel.audioOutput.collectAsState()
    val usbDacInfo by viewModel.usbDacInfo.collectAsState()
    val playbackError by viewModel.playbackError.collectAsState()
    val spectrumVisualizationMode by viewModel.spectrumVisualizationMode.collectAsState()
    val showFullscreenVisualizer =
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            spectrumVisualizationMode != SpectrumVisualizationMode.Cover

    val currentMediaId = playlist.getOrNull(currentIndex)?.mediaId

    val isOneDrive =
        currentMediaId?.startsWith("onedrive_") == true ||
            metadata.extras?.containsKey("isOneDrive") == true

    val isTidal =
        currentMediaId?.startsWith("tidal_") == true ||
            metadata.extras?.containsKey("isTidal") == true

    var queueVisible by remember { mutableStateOf(false) }
    var audioInfoVisible by remember { mutableStateOf(false) }
    var qualityVisible by remember { mutableStateOf(false) }

    var artworkBitmap by remember { mutableStateOf<Bitmap?>(null) }



    LaunchedEffect(playbackError) {
        playbackError?.let {
            android.widget.Toast
                .makeText(context, it, android.widget.Toast.LENGTH_SHORT)
                .show()

            viewModel.clearPlaybackError()
        }
    }

    val currentArtworkUri =
        metadata.artworkUri?.toString()
            ?: metadata.extras?.getString("onedrive_artwork")

    LaunchedEffect(metadata.artworkData, currentArtworkUri) {
        val data = metadata.artworkData

        artworkBitmap =
            when {
                data != null -> {
                    try {
                        BitmapFactory.decodeByteArray(data, 0, data.size)
                    } catch (_: Exception) {
                        null
                    }
                }

                currentArtworkUri != null -> {
                    try {
                        val request = ImageRequest.Builder(context)
                            .data(currentArtworkUri)
                            .allowHardware(false)
                            .build()

                        val result = context.imageLoader.execute(request)

                        if (result is SuccessResult) {
                            (result.drawable as? BitmapDrawable)?.bitmap
                        } else {
                            null
                        }
                    } catch (_: Exception) {
                        null
                    }
                }

                else -> null
            }
    }

    var vibrantColor by remember { mutableStateOf(Color(0xFF193240)) }
    var dominantColor by remember { mutableStateOf(Color.Black) }
    var actionColor by remember { mutableStateOf(Color.Cyan) }

    val animatedVibrant by animateColorAsState(
        targetValue = vibrantColor,
        animationSpec = tween(1000),
        label = "vibrant"
    )

    val animatedDominant by animateColorAsState(
        targetValue = dominantColor,
        animationSpec = tween(1000),
        label = "dominant"
    )

    val animatedActionColor by animateColorAsState(
        targetValue = actionColor,
        animationSpec = tween(1000),
        label = "actionColor"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "GlobalShimmer")

    val pulseAlphaGlobal by infiniteTransition.animateFloat(
        initialValue = 0.5f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "PulseAlpha"
    )

    LaunchedEffect(artworkBitmap) {
        val bitmap = artworkBitmap

        if (bitmap != null) {
            try {
                val palette = Palette.from(bitmap).generate()

                val pVibrant =
                    palette.getVibrantColor(
                        palette.getLightVibrantColor(android.graphics.Color.CYAN)
                    )

                val pMuted =
                    palette.getDarkMutedColor(android.graphics.Color.BLACK)

                vibrantColor = Color(pVibrant)

                dominantColor =
                    if (pMuted != android.graphics.Color.BLACK) {
                        Color(pMuted)
                    } else {
                        Color.Black
                    }

                val candidateSwatches =
                    palette.swatches.filter { swatch ->
                        val hsl = swatch.hsl
                        hsl[2] > 0.15f && hsl[1] > 0.10f
                    }

                val actionRgb =
                    if (candidateSwatches.isNotEmpty()) {
                        val bestSwatch =
                            candidateSwatches.maxByOrNull { swatch ->
                                swatch.hsl[1] * swatch.population.toFloat()
                            }

                        if (bestSwatch != null) {
                            val hsl = bestSwatch.hsl.clone()
                            hsl[2] = hsl[2].coerceIn(0.45f, 0.75f)
                            androidx.core.graphics.ColorUtils.HSLToColor(hsl)
                        } else {
                            pVibrant
                        }
                    } else {
                        val hsl = FloatArray(3)
                        androidx.core.graphics.ColorUtils.colorToHSL(pVibrant, hsl)
                        hsl[2] = hsl[2].coerceIn(0.45f, 0.75f)
                        androidx.core.graphics.ColorUtils.HSLToColor(hsl)
                    }

                actionColor = Color(actionRgb)
            } catch (_: Exception) {

            }
        } else {
            vibrantColor = Color(0xFF193240)
            dominantColor = Color.Black
            actionColor = Color.Cyan
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .offset { IntOffset(0, offsetY.value.toInt()) }
            .background(Color.Black)
    ) {
        PlayerBackgroundLayer(
            artworkBitmap = artworkBitmap,
            currentArtworkUri = currentArtworkUri
        )

        val overlayGradient = Brush.verticalGradient(
            0.0f to Color.Black,
            0.18f to Color.Black.copy(alpha = 0.55f),
            0.4f to Color.Transparent,
            0.65f to Color.Black.copy(alpha = 0.75f),
            0.85f to Color.Black,
            1.0f to Color.Black
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(overlayGradient)
        )

        if (showFullscreenVisualizer) {
            SpectrumVisualizerPanel(
                mode = spectrumVisualizationMode,
                isPlaying = isPlaying,
                positionUs = viewModel::getCurrentPositionUs,
                modifier = Modifier.fillMaxSize(),
                isBluetooth = audioOutput == "Bluetooth"
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(40.dp).then(dragModifier))

                Box(modifier = Modifier.fillMaxWidth().then(dragModifier)) {
                    PlayerHeader(
                        isOneDrive = isOneDrive,
                        isTidal = isTidal,
                        onNavigateBack = onNavigateBack,
                        onShowQueue = {
                            queueVisible = true
                        }
                    )
                }

                Spacer(modifier = Modifier.weight(1f).then(dragModifier))

                Box(
                    modifier = Modifier.fillMaxWidth().then(dragModifier),
                    contentAlignment = Alignment.Center
                ) {
                    AnimatedContent(
                        targetState = currentIndex,
                        transitionSpec = {
                            if (targetState > initialState) {
                                (
                                    slideInHorizontally(
                                        animationSpec = tween(
                                            500,
                                            easing = FastOutSlowInEasing
                                        )
                                    ) { it } + fadeIn()
                                    ).togetherWith(
                                    slideOutHorizontally(
                                        animationSpec = tween(
                                            500,
                                            easing = FastOutSlowInEasing
                                        )
                                    ) { -it } + fadeOut()
                                )
                            } else {
                                (
                                    slideInHorizontally(
                                        animationSpec = tween(
                                            500,
                                            easing = FastOutSlowInEasing
                                        )
                                    ) { -it } + fadeIn()
                                    ).togetherWith(
                                    slideOutHorizontally(
                                        animationSpec = tween(
                                            500,
                                            easing = FastOutSlowInEasing
                                        )
                                    ) { it } + fadeOut()
                                )
                            }
                        },
                        label = "CoverTransition"
                    ) {
                        AlbumCover(
                            artworkBitmap = artworkBitmap,
                            currentArtworkUri = currentArtworkUri,
                            spectrumMode = spectrumVisualizationMode,
                            isPlaying = isPlaying,
                            positionUs = viewModel::getCurrentPositionUs,
                            isBluetooth = audioOutput == "Bluetooth"
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(1f).then(dragModifier))

                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = cleanDisplayTitle(metadata.title?.toString()),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val artistName = metadata.artist?.toString().orEmpty()
                    val artistId = metadata.extras?.getLong("artist_id", -1L) ?: -1L
                    val pictureUrl = metadata.extras?.getString("artist_picture")

                    val canClickArtist =
                        artistName.isNotEmpty() && !isOneDrive

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = artistName.ifEmpty { "Artista Desconhecido" },
                            fontSize = 18.sp,
                            color = Color.LightGray,
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (canClickArtist) {
                                        Modifier.clickable(
                                            interactionSource = remember {
                                                MutableInteractionSource()
                                            },
                                            indication = null
                                        ) {
                                            if (isTidal && artistId != -1L) {
                                                onNavigateToTidalArtist(
                                                    artistId,
                                                    artistName,
                                                    pictureUrl
                                                )
                                            } else {
                                                onNavigateToArtist(artistName)
                                            }
                                        }
                                    } else {
                                        Modifier
                                    }
                                ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            SpectrumModeButton(
                                mode = spectrumVisualizationMode,
                                animatedActionColor = animatedActionColor
                            ) {
                                viewModel.cycleSpectrumVisualizationMode(context)
                            }

                            InfoButton {
                                viewModel.updateAudioOutput(context)
                                audioInfoVisible = true
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    val displayDuration = if (duration > 0) duration else 0L

                    Slider(
                        value =
                            if (displayDuration > 0) {
                                (currentPosition.toFloat() / displayDuration)
                                    .coerceIn(0f, 1f)
                            } else {
                                0f
                            },
                        onValueChange = {
                            viewModel.seekTo((it * displayDuration).toLong())
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.Transparent,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.2f)
                        ),
                        thumb = {
                            Spacer(modifier = Modifier.size(0.dp))
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = formatTime(currentPosition),
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.6f)
                        )

                        Text(
                            text = formatTime(displayDuration),
                            fontSize = 12.sp,
                            color = Color.White.copy(alpha = 0.6f)
                        )
                    }
                }

                Spacer(modifier = Modifier.weight(0.4f))

                PlayerControls(
                    isPlaying = isPlaying,
                    repeatMode = repeatMode,
                    shuffleModeEnabled = shuffleModeEnabled,
                    animatedActionColor = animatedActionColor,
                    onShuffle = viewModel::toggleShuffleMode,
                    onPrevious = viewModel::skipPrevious,
                    onPlayPause = viewModel::togglePlayPause,
                    onNext = viewModel::skipNext,
                    onRepeat = viewModel::toggleRepeatMode
                )
            }
        }

        QueueOverlay(
            visible = queueVisible,
            playlist = playlist,
            currentIndex = currentIndex,
            isPlayingNow = isPlaying,
            metadata = metadata,
            animatedActionColor = animatedActionColor,
            pulseAlphaGlobal = pulseAlphaGlobal,
            onDismiss = {
                queueVisible = false
            },
            onItemClick = { index ->
                viewModel.seekToMediaItem(index)
            }
        )

        AudioInfoDialog(
            visible = audioInfoVisible,
            audioOutput = audioOutput,
            usbDacInfo = usbDacInfo,
            formatInfo = formatInfo,
            animatedActionColor = animatedActionColor,
            isReplayGainEnabled = viewModel.isReplayGainEnabled.collectAsState().value,
            onToggleReplayGain = {
                viewModel.toggleReplayGain(context)
            },
            onDismiss = {
                audioInfoVisible = false
            }
        )

        QualityDialog(
            visible = qualityVisible,
            animatedVibrant = animatedVibrant,
            onDismiss = {
                qualityVisible = false
            }
        )
    }
}

@Composable
private fun PlayerBackgroundLayer(
    artworkBitmap: Bitmap?,
    currentArtworkUri: String?
) {
    when {
        artworkBitmap != null -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                Image(
                    bitmap = artworkBitmap.asImageBitmap(),
                    contentDescription = "Fundo Desfocado",
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(y = (-150).dp)
                        .blur(radius = 50.dp),
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center
                )
            }
        }

        currentArtworkUri != null -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                AsyncImage(
                    model = currentArtworkUri,
                    contentDescription = "Fundo Desfocado",
                    modifier = Modifier
                        .fillMaxSize()
                        .offset(y = (-150).dp)
                        .blur(radius = 50.dp),
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center
                )
            }
        }

        else -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            )
        }
    }
}

@Composable
private fun PlayerHeader(
    isOneDrive: Boolean,
    isTidal: Boolean,
    onNavigateBack: () -> Unit,
    onShowQueue: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Minimizar",
            tint = Color.White,
            modifier = Modifier
                .size(32.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    onNavigateBack()
                }
        )

        Text(
            text =
                when {
                    isOneDrive -> "OneDrive"
                    isTidal -> "Tidal"
                    else -> "Pasta Local"
                },
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            Icon(
                imageVector = Icons.Rounded.QueueMusic,
                contentDescription = "Fila",
                tint = Color.White,
                modifier = Modifier
                    .size(28.dp)
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) {
                        onShowQueue()
                    }
            )
        }
    }
}

@Composable
private fun AlbumCover(
    artworkBitmap: Bitmap?,
    currentArtworkUri: String?,
    spectrumMode: SpectrumVisualizationMode,
    isPlaying: Boolean,
    positionUs: () -> Long,
    isBluetooth: Boolean = false
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp)),
        color = Color.Black.copy(alpha = 0.2f),
        tonalElevation = 0.dp
    ) {
        if (spectrumMode != SpectrumVisualizationMode.Cover) {
            SpectrumVisualizerPanel(
                mode = spectrumMode,
                isPlaying = isPlaying,
                positionUs = positionUs,
                modifier = Modifier.fillMaxSize(),
                isBluetooth = isBluetooth
            )
        } else {
            when {
                artworkBitmap != null -> {
                    Image(
                        bitmap = artworkBitmap.asImageBitmap(),
                        contentDescription = "Capa do Álbum",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }

                currentArtworkUri != null -> {
                    AsyncImage(
                        model = currentArtworkUri,
                        contentDescription = "Capa do Álbum",
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop
                    )
                }

                else -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("🎵", fontSize = 64.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerControls(
    isPlaying: Boolean,
    repeatMode: Int,
    shuffleModeEnabled: Boolean,
    animatedActionColor: Color,
    onShuffle: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onRepeat: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 32.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        ShuffleButton(
            shuffleModeEnabled = shuffleModeEnabled,
            animatedActionColor = animatedActionColor,
            onClick = onShuffle
        )

        PreviousButton(onClick = onPrevious)

        PlayPauseButton(
            isPlaying = isPlaying,
            onClick = onPlayPause
        )

        NextButton(onClick = onNext)

        RepeatButton(
            repeatMode = repeatMode,
            animatedActionColor = animatedActionColor,
            onClick = onRepeat
        )
    }
}

@Composable
private fun ShuffleButton(
    shuffleModeEnabled: Boolean,
    animatedActionColor: Color,
    onClick: () -> Unit
) {
    val color = if (shuffleModeEnabled) animatedActionColor else Color.Gray

    Box(
        modifier = Modifier
            .size(42.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(25.5.dp)) {
            drawShuffleGlyph(color)
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawShuffleGlyph(color: Color) {
    val strokeWidth = 1.5.dp.toPx()
    val topPath = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.08f, size.height * 0.30f)
        lineTo(size.width * 0.22f, size.height * 0.30f)
        cubicTo(
            size.width * 0.39f,
            size.height * 0.30f,
            size.width * 0.46f,
            size.height * 0.70f,
            size.width * 0.70f,
            size.height * 0.70f
        )
        lineTo(size.width * 0.94f, size.height * 0.70f)
    }
    val bottomPath = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.08f, size.height * 0.70f)
        lineTo(size.width * 0.22f, size.height * 0.70f)
        cubicTo(
            size.width * 0.39f,
            size.height * 0.70f,
            size.width * 0.46f,
            size.height * 0.30f,
            size.width * 0.70f,
            size.height * 0.30f
        )
        lineTo(size.width * 0.94f, size.height * 0.30f)
    }

    drawPath(
        path = topPath,
        color = color,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
    drawPath(
        path = bottomPath,
        color = color,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )

    drawArrowHead(
        color = color,
        tip = Offset(size.width * 0.94f, size.height * 0.30f),
        backTop = Offset(size.width * 0.82f, size.height * 0.18f),
        backBottom = Offset(size.width * 0.82f, size.height * 0.42f)
    )
    drawArrowHead(
        color = color,
        tip = Offset(size.width * 0.94f, size.height * 0.70f),
        backTop = Offset(size.width * 0.82f, size.height * 0.58f),
        backBottom = Offset(size.width * 0.82f, size.height * 0.82f)
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArrowHead(
    color: Color,
    tip: Offset,
    backTop: Offset,
    backBottom: Offset
) {
    val arrow = androidx.compose.ui.graphics.Path().apply {
        moveTo(backTop.x, backTop.y)
        lineTo(tip.x, tip.y)
        lineTo(backBottom.x, backBottom.y)
    }
    drawPath(
        path = arrow,
        color = color,
        style = Stroke(
            width = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
}

@Composable
private fun PreviousButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.72f, size.height * 0.28f)
                lineTo(size.width * 0.38f, size.height * 0.5f)
                lineTo(size.width * 0.72f, size.height * 0.72f)
                close()
            }

            drawPath(
                path = path,
                color = Color.White,
                style = Stroke(
                    width = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.cornerPathEffect(8f)
                )
            )

            drawPath(
                path = path,
                color = Color.White
            )

            drawRoundRect(
                color = Color.White,
                topLeft = Offset(size.width * 0.24f, size.height * 0.3f),
                size = Size(size.width * 0.08f, size.height * 0.4f),
                cornerRadius = CornerRadius(8f, 8f)
            )
        }
    }
}

@Composable
private fun InfoButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(28.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(2.dp)) {
            val strokeWidth = 1.5.dp.toPx()
            val cornerRadius = 2.dp.toPx()


            drawRoundRect(
                color = Color.White,
                topLeft = Offset(size.width * 0.22f, size.height * 0.12f),
                size = Size(size.width * 0.56f, size.height * 0.76f),
                cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                style = Stroke(width = strokeWidth)
            )


            drawCircle(
                color = Color.White,
                radius = size.width * 0.10f,
                center = Offset(size.width / 2, size.height * 0.36f),
                style = Stroke(width = strokeWidth)
            )


            drawCircle(
                color = Color.White,
                radius = size.width * 0.16f,
                center = Offset(size.width / 2, size.height * 0.64f),
                style = Stroke(width = strokeWidth)
            )
        }
    }
}

@Composable
private fun SpectrumModeButton(
    mode: SpectrumVisualizationMode,
    animatedActionColor: Color,
    onClick: () -> Unit
) {
    val tint =
        if (mode == SpectrumVisualizationMode.Cover) {
            Color.White
        } else {
            animatedActionColor
        }

    Box(
        modifier = Modifier
            .size(28.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize().padding(2.dp)) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.08f, size.height * 0.5f)
                lineTo(size.width * 0.25f, size.height * 0.5f)
                lineTo(size.width * 0.38f, size.height * 0.25f)
                lineTo(size.width * 0.55f, size.height * 0.75f)
                lineTo(size.width * 0.70f, size.height * 0.5f)
                lineTo(size.width * 0.92f, size.height * 0.5f)
            }

            drawPath(
                path = path,
                color =
                    tint.copy(
                        alpha =
                            if (mode == SpectrumVisualizationMode.Cover) {
                                0.85f
                            } else {
                                1f
                            }
                    ),
                style = Stroke(
                    width = 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}

@Composable
private fun NextButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(size.width * 0.28f, size.height * 0.28f)
                lineTo(size.width * 0.62f, size.height * 0.5f)
                lineTo(size.width * 0.28f, size.height * 0.72f)
                close()
            }

            drawPath(
                path = path,
                color = Color.White,
                style = Stroke(
                    width = 3.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.cornerPathEffect(8f)
                )
            )

            drawPath(
                path = path,
                color = Color.White
            )

            drawRoundRect(
                color = Color.White,
                topLeft = Offset(size.width * 0.68f, size.height * 0.3f),
                size = Size(size.width * 0.08f, size.height * 0.4f),
                cornerRadius = CornerRadius(8f, 8f)
            )
        }
    }
}

@Composable
private fun PlayPauseButton(
    isPlaying: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(96.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (isPlaying) {
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(size.width * 0.32f, size.height * 0.25f),
                    size = Size(size.width * 0.12f, size.height * 0.5f),
                    cornerRadius = CornerRadius(8f, 8f)
                )

                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(size.width * 0.56f, size.height * 0.25f),
                    size = Size(size.width * 0.12f, size.height * 0.5f),
                    cornerRadius = CornerRadius(8f, 8f)
                )
            } else {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(size.width * 0.35f, size.height * 0.25f)
                    lineTo(size.width * 0.75f, size.height * 0.5f)
                    lineTo(size.width * 0.35f, size.height * 0.75f)
                    close()
                }

                drawPath(
                    path = path,
                    color = Color.White,
                    style = Stroke(
                        width = 4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = PathEffect.cornerPathEffect(8f)
                    )
                )

                drawPath(
                    path = path,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun RepeatButton(
    repeatMode: Int,
    animatedActionColor: Color,
    onClick: () -> Unit
) {
    val repeatColor =
        if (repeatMode == Player.REPEAT_MODE_OFF) {
            Color.Gray
        } else {
            animatedActionColor
        }

    Box(
        modifier = Modifier
            .size(42.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(21.dp)) {
            drawRepeatGlyph(
                color = repeatColor,
                repeatMode = repeatMode
            )
        }

        if (repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) {
            Text(
                text = "1",
                color = repeatColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRepeatGlyph(
    color: Color,
    repeatMode: Int
) {
    val strokeWidth = 1.5.dp.toPx()
    val topPath = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.18f, size.height * 0.54f)
        cubicTo(
            size.width * 0.18f,
            size.height * 0.26f,
            size.width * 0.30f,
            size.height * 0.18f,
            size.width * 0.48f,
            size.height * 0.18f
        )
        lineTo(size.width * 0.94f, size.height * 0.18f)
    }
    val bottomPath = androidx.compose.ui.graphics.Path().apply {
        moveTo(size.width * 0.82f, size.height * 0.46f)
        cubicTo(
            size.width * 0.82f,
            size.height * 0.74f,
            size.width * 0.70f,
            size.height * 0.82f,
            size.width * 0.52f,
            size.height * 0.82f
        )
        lineTo(size.width * 0.06f, size.height * 0.82f)
    }

    drawPath(
        path = topPath,
        color = color,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
    drawPath(
        path = bottomPath,
        color = color,
        style = Stroke(
            width = strokeWidth,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    )
    drawArrowHead(
        color = color,
        tip = Offset(size.width * 0.94f, size.height * 0.18f),
        backTop = Offset(size.width * 0.82f, size.height * 0.06f),
        backBottom = Offset(size.width * 0.82f, size.height * 0.30f)
    )
    drawArrowHead(
        color = color,
        tip = Offset(size.width * 0.06f, size.height * 0.82f),
        backTop = Offset(size.width * 0.18f, size.height * 0.70f),
        backBottom = Offset(size.width * 0.18f, size.height * 0.94f)
    )
}

@Composable
private fun QueueOverlay(
    visible: Boolean,
    playlist: List<androidx.media3.common.MediaItem>,
    currentIndex: Int,
    isPlayingNow: Boolean,
    metadata: androidx.media3.common.MediaMetadata,
    animatedActionColor: Color,
    pulseAlphaGlobal: Float,
    onDismiss: () -> Unit,
    onItemClick: (Int) -> Unit
) {
    val context = LocalContext.current

    if (visible) {
        BackHandler {
            onDismiss()
        }
    }

    val gifLoader =
        remember(context) {
            ImageLoader.Builder(context)
                .components {
                    add(ImageDecoderDecoder.Factory())
                    add(GifDecoder.Factory())
                }
                .build()
        }

    AnimatedVisibility(
        visible = visible,
        modifier = Modifier.fillMaxSize(),
        enter = slideInVertically(
            initialOffsetY = { -it },
            animationSpec = tween(350, easing = LinearOutSlowInEasing)
        ),
        exit = slideOutVertically(
            targetOffsetY = { -it },
            animationSpec = tween(300, easing = FastOutSlowInEasing)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.72f)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.97f),
                            Color.Black.copy(alpha = 0.93f)
                        )
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp)
            ) {
                Spacer(modifier = Modifier.height(56.dp))

                Text(
                    text = "Fila de Reprodução",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(top = 8.dp)
                ) {
                    items(playlist.size) { index ->
                        val item = playlist[index]
                        val isActive = index == currentIndex

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember {
                                        MutableInteractionSource()
                                    },
                                    indication = null
                                ) {
                                    onItemClick(index)
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${index + 1}.",
                                color =
                                    if (isActive) {
                                        animatedActionColor
                                    } else {
                                        Color.Gray
                                    },
                                modifier = Modifier.width(32.dp),
                                fontSize = 13.sp
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                val displayedTitle: String
                                val displayedArtist: String

                                if (isActive) {
                                    displayedTitle =
                                        cleanDisplayTitle(metadata.title?.toString())

                                    displayedArtist =
                                        metadata.artist?.toString()
                                            ?: metadata.extras?.getString("artist_name")
                                            ?: "Artista Desconhecido"
                                } else {
                                    val rawTitle =
                                        item.mediaMetadata.title?.toString()
                                            ?: "Sem Título"

                                    displayedTitle = cleanDisplayTitle(rawTitle)

                                    displayedArtist =
                                        item.mediaMetadata.artist?.toString()
                                            ?: item.mediaMetadata.extras
                                                ?.getString("artist_name")
                                            ?: if (rawTitle.contains(" - ")) {
                                                rawTitle.substringBefore(" -").trim()
                                            } else {
                                                "Desconhecido"
                                            }
                                }

                                Text(
                                    text = displayedTitle,
                                    color =
                                        if (isActive) {
                                            animatedActionColor.copy(
                                                alpha = pulseAlphaGlobal
                                            )
                                        } else {
                                            Color.White
                                        },
                                    fontWeight =
                                        if (isActive) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 14.sp
                                )

                                Text(
                                    text = displayedArtist,
                                    color = Color.Gray,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (isActive && isPlayingNow) {
                                val gifRequest =
                                    remember(context) {
                                        ImageRequest.Builder(context)
                                            .data("file:///android_asset/equalizer.webp")
                                            .allowHardware(false)
                                            .memoryCachePolicy(CachePolicy.ENABLED)
                                            .diskCachePolicy(CachePolicy.DISABLED)
                                            .build()
                                    }

                                Box(
                                    modifier = Modifier
                                        .padding(start = 8.dp)
                                        .size(36.dp)
                                        .background(
                                            Color.Black,
                                            shape = RoundedCornerShape(4.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        painter = rememberAsyncImagePainter(
                                            model = gifRequest,
                                            imageLoader = gifLoader
                                        ),
                                        contentDescription = "Tocando",
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.5.dp)
                                .background(Color.White.copy(alpha = 0.06f))
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "Fechar",
                            color = animatedActionColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioInfoDialog(
    visible: Boolean,
    audioOutput: String,
    usbDacInfo: com.arkplayer.usb.UsbDacInfo,
    formatInfo: AudioFormatInfo,
    animatedActionColor: Color,
    isReplayGainEnabled: Boolean,
    onToggleReplayGain: () -> Unit,
    onDismiss: () -> Unit
) {
    if (!visible) return

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color.Black.copy(alpha = 0.85f),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = "Info. de Saída de Áudio",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                InfoRow(label = "Output", value = audioOutput)

                if (usbDacInfo.isConnected) {
                    InfoRow(
                        label = "Controle de Vol.",
                        value =
                            if (usbDacInfo.hasVolumeButtons) {
                                "✓ Hardware"
                            } else {
                                "✗ Sem Botões"
                            }
                    )
                }

                if (formatInfo.sampleRate.isNotBlank()) {
                    InfoRow(label = "Sample Rate", value = formatInfo.sampleRate)
                }

                if (formatInfo.bitDepth.isNotBlank()) {
                    InfoRow(label = "Bit Depth", value = formatInfo.bitDepth)
                }

                if (formatInfo.codec.isNotBlank()) {
                    InfoRow(label = "Codec", value = formatInfo.codec)
                }

                if (formatInfo.channels.isNotBlank()) {
                    InfoRow(label = "Channels", value = formatInfo.channels)
                }

                if (formatInfo.bitrate.isNotBlank()) {
                    InfoRow(label = "Bitrate", value = formatInfo.bitrate)
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Switch(
                        checked = isReplayGainEnabled,
                        onCheckedChange = {
                            onToggleReplayGain()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = animatedActionColor,
                            checkedTrackColor =
                                animatedActionColor.copy(alpha = 0.4f),
                            uncheckedThumbColor = Color.Gray,
                            uncheckedTrackColor = Color.Gray.copy(alpha = 0.2f),
                            checkedBorderColor = Color.Transparent,
                            uncheckedBorderColor = Color.Transparent
                        ),
                        modifier = Modifier.scale(0.6f)
                    )

                    Text(
                        text = "Gain",
                        color =
                            if (isReplayGainEnabled) {
                                Color.White
                            } else {
                                Color.Gray
                            },
                        fontSize = 9.sp
                    )
                }

                TextButton(onClick = onDismiss) {
                    Text(
                        text = "Fechar",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    )
}

@Composable
private fun InfoRow(
    label: String,
    value: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color.Gray)
        Text(value, color = Color.White)
    }
}

@Composable
private fun QualityDialog(
    visible: Boolean,
    animatedVibrant: Color,
    onDismiss: () -> Unit
) {
    if (!visible) return

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0A2E3F).copy(alpha = 0.85f),
        titleContentColor = Color.White,
        textContentColor = Color.White,
        title = {
            Text(
                text = "Streaming Quality",
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    text = "Selecione a qualidade do Tidal:",
                    color = Color.Gray,
                    fontSize = 14.sp
                )

                Text(
                    text = "Hi-Res (24-bit FLAC)",
                    color = Color.White,
                    modifier = Modifier.clickable { onDismiss() }
                )

                Text(
                    text = "Lossless (16-bit FLAC)",
                    color = Color.Cyan,
                    modifier = Modifier.clickable { onDismiss() }
                )

                Text(
                    text = "High (AAC 320kbps)",
                    color = Color.White,
                    modifier = Modifier.clickable { onDismiss() }
                )

                Text(
                    text = "Low (AAC 96kbps)",
                    color = Color.White,
                    modifier = Modifier.clickable { onDismiss() }
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = "Cancelar",
                    color = animatedVibrant
                )
            }
        }
    )
}




fun formatTime(milliseconds: Long): String {
    if (milliseconds <= 0) return "0:00"

    val seconds = (milliseconds / 1000) % 60
    val minutes = (milliseconds / (1000 * 60)) % 60

    return String.format("%d:%02d", minutes, seconds)
}





fun cleanDisplayTitle(raw: String?): String {
    if (raw.isNullOrBlank()) return "Desconhecido"

    var title = raw.trim()

    val audioExtensions = listOf(
        ".flac",
        ".mp3",
        ".m4a",
        ".mp4",
        ".wav",
        ".wave",
        ".aac",
        ".ogg",
        ".opus",
        ".wma",
        ".alac",
        ".aiff",
        ".aif",
        ".dsf",
        ".dff",
        ".dsd",
        ".mka",
        ".wv",
        ".wavpack"
    )

    for (ext in audioExtensions) {
        if (title.lowercase().endsWith(ext)) {
            title = title.dropLast(ext.length).trim()
            break
        }
    }

    title = title
        .replace(Regex("""^\d{1,3}\s*[\.\-\)]\s*"""), "")
        .replace(Regex("""^\d{1,3}\s+"""), "")
        .trim()

    return title.ifEmpty { raw.trim() }
}

@Composable
fun PlayerQualityBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    isPulsing: Boolean = false,
    pulseAlpha: Float = 1f
) {
    Box(
        modifier = modifier
            .then(
                if (isPulsing) {
                    Modifier.shadow(
                        elevation = 6.dp * pulseAlpha,
                        shape = RoundedCornerShape(8.dp),
                        spotColor = color.copy(alpha = pulseAlpha * 0.6f),
                        ambientColor = color.copy(alpha = pulseAlpha * 0.4f)
                    )
                } else {
                    Modifier
                }
            )
            .background(
                color = color.copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp)
            )
            .border(
                width = if (isPulsing) 1.2.dp else 0.5.dp,
                color =
                    color.copy(
                        alpha =
                            if (isPulsing) {
                                0.3f + pulseAlpha * 0.5f
                            } else {
                                0.4f
                            }
                    ),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color =
                if (isPulsing) {
                    color.copy(alpha = 0.8f + 0.2f * pulseAlpha)
                } else {
                    color
                },
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            style =
                LocalTextStyle.current.copy(
                    shadow =
                        if (isPulsing) {
                            Shadow(
                                color = color.copy(
                                    alpha = 0.5f + 0.5f * pulseAlpha
                                ),
                                blurRadius = 8f * pulseAlpha
                            )
                        } else {
                            null
                        }
                )
        )
    }
}
