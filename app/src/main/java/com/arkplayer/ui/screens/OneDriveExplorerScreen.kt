package com.arkplayer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.arkplayer.auth.OneDriveDriveItem
import com.arkplayer.ui.viewmodels.OneDriveTab
import com.arkplayer.ui.viewmodels.OneDriveViewModel
import com.arkplayer.ui.viewmodels.OneDriveAlbum
import com.arkplayer.ui.viewmodels.OneDriveArtist
import com.arkplayer.ui.PlayerViewModel
import coil.compose.AsyncImage
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.ui.draw.clip




@Composable
fun OneDriveExplorerScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    viewModel: OneDriveViewModel = viewModel()
) {
    val context = LocalContext.current
    val isLoading by viewModel.isLoading.collectAsState()
    val items by viewModel.items.collectAsState()
    val currentPath by viewModel.currentPath.collectAsState()
    val isPlaying by playerViewModel.isPlaying.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.init(context)
    }

    BackHandler {
        if (!viewModel.goBack()) {
            navController.popBackStack()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {

        Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Spacer(modifier = Modifier.height(32.dp))


        Divider(color = Color(0xFF222222), thickness = 0.5.dp)

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.Cyan)
            }
        } else if (errorMessage != null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color.Red.copy(alpha = 0.8f), modifier = Modifier.size(64.dp))
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(errorMessage!!, color = Color.White, textAlign = TextAlign.Center, fontSize = 16.sp)
                    Spacer(modifier = Modifier.height(32.dp))

                    if (errorMessage!!.contains("401")) {
                        Button(
                            onClick = { navController.navigate("cloud") },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0078D4)),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Fazer Login no OneDrive", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Button(
                            onClick = { viewModel.loadItems() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.Cyan),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Tentar Novamente", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else if (items.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, tint = Color.Gray.copy(alpha = 0.5f), modifier = Modifier.size(64.dp))
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Esta pasta está vazia.", color = Color.Gray)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Nenhum arquivo de música suportado encontrado.", color = Color.DarkGray, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(onClick = { viewModel.loadItems() }, colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.1f))) {
                        Text("Atualizar", color = Color.White)
                    }
                }
            }
        } else {

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (currentPath.size > 1) {
                    IconButton(onClick = { viewModel.goBack() }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Voltar", tint = Color.White)
                    }
                }

                Text(
                    text = currentPath.joinToString(" / ") { it.first },
                    color = Color.Gray,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
            }

            Divider(color = Color(0xFF1A1A1A), thickness = 0.5.dp)

            val currentPlaylist by playerViewModel.currentPlaylist.collectAsState()
            val currentMediaIndex by playerViewModel.currentMediaIndex.collectAsState()
            val activeMediaId = currentPlaylist.getOrNull(currentMediaIndex)?.mediaId

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 160.dp)
            ) {
                items(items) { item ->
                    val displayTitle = item.audio?.title ?: viewModel.cleanFileName(item.name)
                    OneDriveFileRow(
                        item = item,
                        titleOverride = displayTitle,
                        isActive = "onedrive_${item.id}" == activeMediaId,
                        isPlaying = isPlaying
                    ) {
                        val isFolder = item.folder != null || (item.file == null && item.audio == null)
                        if (isFolder) viewModel.openFolder(item)
                        else {
                            val playList = items.filter { it.folder == null && (it.file != null || it.audio != null) }
                            val idx = playList.indexOf(item).coerceAtLeast(0)
                            playerViewModel.playOneDriveList(playList, idx)
                            navController.navigate("player")
                        }
                    }
                }
            }
        }
    }
}


@Composable
fun OneDriveDetailListView(
    title: String,
    fallbackIcon: String,
    onBack: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 24.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Voltar",
                    tint = Color.White,
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(onClick = onBack)
                        .padding(end = 4.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF212121)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = fallbackIcon, fontSize = 32.sp)
                }
                Spacer(modifier = Modifier.width(16.dp))
                Text(text = title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
        content()
    }
}

@Composable
fun CloudTabItem(text: String, selected: Boolean, onClick: () -> Unit) {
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
            text = text,
            color = if (selected) Color.Cyan else Color.Gray,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
        )
    }
}

@Composable
fun OneDriveFileRow(
    item: OneDriveDriveItem,
    titleOverride: String? = null,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val gifLoader = remember(context) {
        coil.ImageLoader.Builder(context)
            .components {
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    add(coil.decode.ImageDecoderDecoder.Factory())
                } else {
                    add(coil.decode.GifDecoder.Factory())
                }
            }
            .build()
    }
    val gifRequest = remember(context) {
        coil.request.ImageRequest.Builder(context)
            .data("file:///android_asset/equalizer.webp")
            .allowHardware(false)
            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
            .diskCachePolicy(coil.request.CachePolicy.DISABLED)
            .build()
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Box(
            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF1A1A1A)),
            contentAlignment = Alignment.Center
        ) {
            val thumbnail = item.thumbnails?.firstOrNull()?.medium?.url ?: item.thumbnails?.firstOrNull()?.large?.url

            if (item.folder != null) {
                Icon(Icons.Default.Folder, contentDescription = null, tint = Color(0xFFFFA000), modifier = Modifier.size(24.dp))
            } else if (thumbnail != null) {
                coil.compose.AsyncImage(
                    model = thumbnail,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop
                )
            } else {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.Cyan, modifier = Modifier.size(24.dp))
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column(modifier = Modifier.weight(1f)) {
            val title = titleOverride ?: item.audio?.title ?: item.name
            Text(title, color = if (isActive) Color.Cyan else Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)

        }

        if (isActive && isPlaying) {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp)
                    .size(34.dp)
                    .background(Color.Black, shape = RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.Image(
                    painter = coil.compose.rememberAsyncImagePainter(
                        model = gifRequest,
                        imageLoader = gifLoader
                    ),
                    contentDescription = "Tocando",
                    modifier = Modifier.size(28.dp)
                )
            }
        }
    }
    Divider(modifier = Modifier.padding(start = 80.dp), color = Color(0xFF111111), thickness = 0.5.dp)
}

