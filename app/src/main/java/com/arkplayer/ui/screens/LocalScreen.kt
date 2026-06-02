package com.arkplayer.ui.screens

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.arkplayer.ui.viewmodels.LocalAlbum
import com.arkplayer.ui.viewmodels.LocalFileItem
import com.arkplayer.ui.viewmodels.LocalTab
import com.arkplayer.ui.viewmodels.LocalViewModel

import com.arkplayer.ui.viewmodels.LocalArtist

import androidx.navigation.NavController
import com.arkplayer.ui.PlayerViewModel
import coil.ImageLoader
import coil.compose.rememberAsyncImagePainter
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.CachePolicy
import coil.request.ImageRequest

@Composable
fun LocalScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: LocalViewModel = viewModel()
) {
    val context = LocalContext.current
    val currentFolderUri by viewModel.currentFolderUri.collectAsState()
    val items by viewModel.items.collectAsState()
    val albums by viewModel.albums.collectAsState()
    val artists by viewModel.artists.collectAsState()
    val currentTab by viewModel.currentTab.collectAsState()
    val selectedAlbum by viewModel.selectedAlbum.collectAsState()
    val selectedArtist by viewModel.selectedArtist.collectAsState()


    LaunchedEffect(Unit) {
        viewModel.restoreBaseFolderIfNeeded(context)
    }

    DisposableEffect(currentFolderUri) {
        val uri = currentFolderUri ?: return@DisposableEffect onDispose {}
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                super.onChange(selfChange)
                viewModel.reloadCurrentFolder(context)
            }
        }
        try {
            context.contentResolver.registerContentObserver(uri, true, observer)
        } catch (e: Exception) {
            android.util.Log.e("LocalScreen", "Erro ao registrar ContentObserver", e)
        }
        onDispose {
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let {
            context.contentResolver.takePersistableUriPermission(
                it,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            viewModel.setBaseFolder(it, context)
        }
    }

    BackHandler(enabled = currentFolderUri != null || selectedAlbum != null || selectedArtist != null) {
        viewModel.goBack(context)
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {

        Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Spacer(modifier = Modifier.height(32.dp))


        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp, start = 16.dp, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassTabItem("Álbuns", selected = currentTab == LocalTab.ALBUNS) { viewModel.setTab(LocalTab.ALBUNS) }
            GlassTabItem("Artistas", selected = currentTab == LocalTab.ARTISTAS) { viewModel.setTab(LocalTab.ARTISTAS) }
            GlassTabItem("Pastas", selected = currentTab == LocalTab.PASTAS) { viewModel.setTab(LocalTab.PASTAS) }
        }

        if (currentFolderUri == null) {
            InitialSelectView { launcher.launch(null) }
        } else {
            val allSongs by viewModel.allAudioFiles.collectAsState()
            val isPlaying by playerViewModel.isPlaying.collectAsState()
            val activeMediaId = playerViewModel.currentPlaylist.collectAsState().value.getOrNull(playerViewModel.currentMediaIndex.collectAsState().value)?.mediaId

            when (currentTab) {
                LocalTab.PASTAS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp)
                    ) {
                        items(items) { item ->
                            FileItemRow(
                                item = item,
                                isActive = item.uri.toString() == activeMediaId,
                                isPlaying = isPlaying
                            ) {
                                if (item.isDirectory) {
                                    viewModel.openFolder(item, context)
                                } else {
                                    val playList = items.filter { !it.isDirectory }
                                    var idx = playList.indexOf(item)
                                    if (idx < 0) idx = 0
                                    playerViewModel.playMediaList(playList, idx)
                                    navController.navigate("player")
                                }
                            }
                        }
                    }
                }
                LocalTab.ALBUNS -> {
                    val album = selectedAlbum
                    if (album == null) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 160.dp),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(albums) { item ->
                                AlbumGridItem(item) { viewModel.selectAlbum(item) }
                            }
                        }
                    } else {
                        DetailListView(album.name, album.coverArt, "💿") {
                            val filtered = allSongs.filter { it.album == album.name }
                            items(filtered) { song ->
                                FileItemRow(
                                    item = song,
                                    isActive = song.uri.toString() == activeMediaId,
                                    isPlaying = isPlaying
                                ) {
                                    var idx = filtered.indexOf(song)
                                    if (idx < 0) idx = 0
                                    playerViewModel.playMediaList(filtered, idx)
                                    navController.navigate("player")
                                }
                            }
                        }
                    }
                }
                LocalTab.ARTISTAS -> {
                    val artist = selectedArtist
                    val albumInArtist by viewModel.selectedAlbumInArtist.collectAsState()

                    if (artist == null) {

                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 160.dp),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(artists) { item ->
                                ArtistGridItem(item) { viewModel.selectArtist(item) }
                            }
                        }
                    } else {

                        val artistSongs = allSongs.filter { it.artist == artist.name }

                        val artistAlbums = artistSongs
                            .mapNotNull { it.album }
                            .distinct()
                            .map { albumName ->
                                val cover = artistSongs.firstOrNull { it.album == albumName }?.coverArt
                                LocalAlbum(name = albumName, artist = artist.name, coverArt = cover)
                            }

                        if (albumInArtist != null) {

                            val albumSongs = artistSongs.filter { it.album == albumInArtist!!.name }
                            DetailListView(
                                title = albumInArtist!!.name,
                                coverArt = albumInArtist!!.coverArt,
                                fallbackIcon = "💿",
                                onBack = { viewModel.selectAlbumInArtist(null) }
                            ) {
                                items(albumSongs) { song ->
                                    FileItemRow(
                                        item = song,
                                        isActive = song.uri.toString() == activeMediaId,
                                        isPlaying = isPlaying
                                    ) {
                                        var idx = albumSongs.indexOf(song)
                                        if (idx < 0) idx = 0
                                        playerViewModel.playMediaList(albumSongs, idx)
                                        navController.navigate("player")
                                    }
                                }
                            }
                        } else if (artistAlbums.size > 1) {

                            DetailListView(
                                title = artist.name,
                                coverArt = artist.coverArt,
                                fallbackIcon = "👤",
                                onBack = { viewModel.selectArtist(null) }
                            ) {
                                item {
                                    LazyVerticalGrid(
                                        columns = GridCells.Adaptive(minSize = 140.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 2000.dp),
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        userScrollEnabled = false
                                    ) {
                                        items(artistAlbums) { album ->
                                            AlbumGridItem(album) {
                                                viewModel.selectAlbumInArtist(album)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {

                            DetailListView(artist.name, artist.coverArt, "👤") {
                                items(artistSongs) { song ->
                                    FileItemRow(
                                        item = song,
                                        isActive = song.uri.toString() == activeMediaId,
                                        isPlaying = isPlaying
                                    ) {
                                        var idx = artistSongs.indexOf(song)
                                        if (idx < 0) idx = 0
                                        playerViewModel.playMediaList(artistSongs, idx)
                                        navController.navigate("player")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InitialSelectView(onSelect: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("Explore Pastas", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = Color.White)
        Spacer(modifier = Modifier.height(8.dp))
        Text("O Ark Player precisa de acesso a uma pasta para\ntocar suas músicas nela contidas.", textAlign = TextAlign.Center, color = Color.Gray)
        Spacer(modifier = Modifier.height(32.dp))
        Button(
            onClick = onSelect,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF007AFF).copy(alpha = 0.2f),
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .height(56.dp)
                .border(0.5.dp, Color(0xFF007AFF).copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(
                text = "Selecionar Pasta Base",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun DetailListView(
    title: String,
    coverArt: ByteArray? = null,
    fallbackIcon: String? = null,
    onBack: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit
) {
    val bitmap = remember(coverArt) {
        coverArt?.let {
            try { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } catch (e: Exception) { null }
        }
    }


    if (onBack != null) {
        BackHandler(onBack = onBack)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 24.dp)
            ) {

                if (onBack != null) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "Voltar",
                        tint = Color.White,
                        modifier = Modifier
                            .size(32.dp)
                            .clickable(onClick = onBack)
                            .padding(end = 4.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                if (bitmap != null || fallbackIcon != null) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF212121)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (bitmap != null) {
                            Image(bitmap = bitmap, contentDescription = title, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else if (fallbackIcon != null) {
                            Text(text = fallbackIcon, fontSize = 32.sp)
                        }
                    }
                    Spacer(modifier = Modifier.width(16.dp))
                }
                Text(text = title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        content()
    }
}

@Composable
fun AlbumGridItem(album: LocalAlbum, onClick: () -> Unit) {
    GenericGridItem(name = album.name, subtext = album.artist ?: "Desconhecido", coverArt = album.coverArt, fallbackIcon = "💿", onClick = onClick)
}

@Composable
fun ArtistGridItem(artist: LocalArtist, onClick: () -> Unit) {
    GenericGridItem(name = artist.name, subtext = "Artista", coverArt = artist.coverArt, fallbackIcon = "👤", onClick = onClick)
}

@Composable
fun GenericGridItem(name: String, subtext: String, coverArt: ByteArray?, fallbackIcon: String, onClick: () -> Unit) {
    val bitmap = remember(coverArt) {
        coverArt?.let {
            try { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } catch (e: Exception) { null }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF212121)),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) {
                Image(bitmap = bitmap, contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Text(fallbackIcon, fontSize = 48.sp)
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(text = subtext, color = Color.Gray, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
fun GlassTabItem(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) Color.Cyan.copy(alpha = 0.15f) else Color.Transparent)
            .border(
                width = if (selected) 0.5.dp else 0.dp,
                color = if (selected) Color.Cyan.copy(alpha = 0.5f) else Color.Transparent,
                shape = RoundedCornerShape(20.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.Cyan else Color.Gray,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
fun MetadataRow(icon: String, name: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = icon, fontSize = 24.sp, modifier = Modifier.padding(end = 16.dp))
        Text(text = name, color = Color.White, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun FileItemRow(
    item: LocalFileItem,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current

    val gifLoader = remember(context) {
        ImageLoader.Builder(context)
            .components {
                add(ImageDecoderDecoder.Factory())
                add(GifDecoder.Factory())
            }
            .build()
    }
    val gifRequest = remember(context) {
        ImageRequest.Builder(context)
            .data("file:///android_asset/equalizer.webp")
            .allowHardware(false)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .build()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF212121)),
            contentAlignment = Alignment.Center
        ) {
            if (item.coverArt != null) {
                val bitmap = remember(item.coverArt) {
                    try { BitmapFactory.decodeByteArray(item.coverArt, 0, item.coverArt.size)?.asImageBitmap() } catch (e: Exception) { null }
                }
                if (bitmap != null) {
                    Image(bitmap = bitmap, contentDescription = item.name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Text(text = if (item.isDirectory) "📁" else "🎵", fontSize = 20.sp)
                }
            } else {
                Text(text = if (item.isDirectory) "📁" else "🎵", fontSize = 20.sp)
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                color = Color.White,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!item.isDirectory) {
                Text(
                    text = item.artist ?: "Artista Desconhecido",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }


        if (isActive && isPlaying && !item.isDirectory) {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(34.dp)
                    .background(Color.Black, shape = RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = rememberAsyncImagePainter(
                        model = gifRequest,
                        imageLoader = gifLoader
                    ),
                    contentDescription = "Tocando",
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}
