package com.arkplayer.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import coil.request.ImageRequest
import android.util.Log
import com.arkplayer.auth.toTidalImageUrl
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.arkplayer.ui.viewmodels.*
import com.arkplayer.auth.*
import com.arkplayer.ui.PlayerViewModel
import com.arkplayer.ui.components.TidalIcon
import androidx.navigation.NavController
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.layout.statusBars

@Composable
fun TidalScreen(
    playerViewModel: PlayerViewModel,
    viewModel: TidalViewModel = viewModel(),
    navController: NavController? = null
) {
    val context = LocalContext.current
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val isLoggedIn by viewModel.isLoggedIn.collectAsStateWithLifecycle()


    val authManager = remember { (context.applicationContext as com.arkplayer.ArkPlayerApplication).tidalAuthManager }
    val searchViewModel: TidalSearchViewModel = viewModel(factory = object : androidx.lifecycle.ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
            return TidalSearchViewModel(authManager.repository) as T
        }
    })

    LaunchedEffect(Unit) {
        viewModel.init(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (isLoggedIn) {
            TidalProfileView(viewModel, searchViewModel, authManager, playerViewModel, navController)
        } else {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {



                Box(
                    modifier = Modifier
                        .size(160.dp)
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    GlassTidalLogo(modifier = Modifier.size(100.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "TIDAL",
                    color = Color.White,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp
                )

                Spacer(modifier = Modifier.height(48.dp))

                AnimatedContent(targetState = authState, label = "AuthFlow") { state ->
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                        when (state) {
                            is TidalAuthState.Idle -> {
                                Button(
                                    onClick = { viewModel.generateDeviceCode() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.Cyan.copy(alpha = 0.15f),
                                        contentColor = Color.Cyan
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth(0.9f)
                                        .height(56.dp)
                                        .border(0.5.dp, Color.Cyan.copy(alpha = 0.4f), RoundedCornerShape(14.dp)),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("Gerar Código", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                }
                            }
                            is TidalAuthState.ShowingCode -> {
                                CodeDisplay(state.userCode ?: "---", state.verificationUrl ?: "auth.tidal.com")
                            }
                            is TidalAuthState.Success -> {
                                TidalProfileView(viewModel, searchViewModel, authManager, playerViewModel, navController)
                            }
                            is TidalAuthState.Error -> {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(state.message ?: "Erro desconhecido", color = Color.Red, textAlign = TextAlign.Center)
                                    Spacer(modifier = Modifier.height(16.dp))
                                    Button(onClick = { viewModel.generateDeviceCode() }) {
                                        Text("Tentar Novamente")
                                    }
                                }
                            }
                            else -> {
                                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun TidalProfileView(
    viewModel: TidalViewModel,
    searchViewModel: TidalSearchViewModel,
    authManager: com.arkplayer.auth.TidalAuthManager,
    playerViewModel: PlayerViewModel,
    navController: NavController? = null
) {
    val user by viewModel.user.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val favoriteAlbums by viewModel.favoriteAlbums.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingData.collectAsStateWithLifecycle()


    val currentFolderItems by viewModel.currentFolderItems.collectAsStateWithLifecycle()
    val folderStack by viewModel.folderStack.collectAsStateWithLifecycle()
    val currentFolderName by viewModel.currentFolderName.collectAsStateWithLifecycle()
    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Playlists", "Álbuns")
    val navStack by viewModel.navigationStack.collectAsStateWithLifecycle()
    val currentScreen = navStack.last()
    val isHome = currentScreen is TidalNavScreen.Home
    var searchQuery by remember { mutableStateOf("") }
    val isSearching = searchQuery.length > 2
    val accessToken = remember { authManager.getAccessToken() }

    Box(modifier = Modifier.fillMaxSize()) {

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            Spacer(modifier = Modifier.height(32.dp))


            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(TidalIcon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                }

                Spacer(modifier = Modifier.width(8.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = {
                        searchQuery = it
                        if (it.length > 2) searchViewModel.performSearch(accessToken, it)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    placeholder = {
                        Box(modifier = Modifier.fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                            Text("Buscar no Tidal...", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)
                    ),
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp).padding(top = 1.dp))
                    },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        cursorColor = MaterialTheme.colorScheme.primary
                    ),
                    singleLine = true,
                    shape = CircleShape
                )

                Spacer(modifier = Modifier.width(8.dp))

                IconButton(onClick = { viewModel.logout() }) {
                    Icon(Icons.Default.ExitToApp, contentDescription = "Sair", tint = Color.Gray)
                }
            }

            val currentTabs = if (isSearching) listOf("Artistas", "Álbuns") else listOf("Playlists", "Álbuns")

            LaunchedEffect(isSearching) {
                if (selectedTab >= currentTabs.size) selectedTab = 0
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
            ) {
                currentTabs.forEachIndexed { index, title ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (selectedTab == index) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent)
                            .border(
                                width = if (selectedTab == index) 0.5.dp else 0.dp,
                                color = if (selectedTab == index) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else Color.Transparent,
                                shape = RoundedCornerShape(20.dp)
                            )
                            .clickable { selectedTab = index }
                            .padding(horizontal = 24.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = title,
                            color = if (selectedTab == index) MaterialTheme.colorScheme.primary else Color.Gray,
                            fontSize = 14.sp,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))


            BackHandler(enabled = navStack.size > 1 || folderStack.size > 1 || isSearching) {
                if (navStack.size > 1) {
                    viewModel.navigateBack()
                } else if (isSearching) {
                    searchQuery = ""
                    searchViewModel.resetSearch()
                } else if (folderStack.size > 1) {
                    viewModel.navigateBack()
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (isLoading && isHome) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            } else if (isSearching) {
                TidalSearchResultsView(searchViewModel, accessToken, selectedTab, viewModel)
            } else if (isHome) {
                when (selectedTab) {
                    0 -> TidalPlaylistAndFoldersView(viewModel, folderStack, currentFolderItems, isLoading, playerViewModel, navController)
                    1 -> TidalAlbumsView(viewModel, favoriteAlbums)
                }
            }
        }


        if (!isHome) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                when (currentScreen) {
                    is TidalNavScreen.Artist -> TidalArtistDetailView(currentScreen.id, currentScreen.name, currentScreen.pictureUrl, viewModel, playerViewModel)
                    is TidalNavScreen.Album -> TidalAlbumDetailView(currentScreen.id, currentScreen.name, viewModel, playerViewModel)
                    is TidalNavScreen.Playlist -> TidalPlaylistDetailView(currentScreen.id, currentScreen.name, currentScreen.isOwner, viewModel, playerViewModel)
                    else -> {}
                }
            }
        }
    }
}

@Composable
fun PlaylistItemV2(playlist: com.arkplayer.auth.TidalV2Playlist, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp)
    ) {
        val imageUrl = playlist.images?.firstOrNull()?.url
                       ?: playlist.image?.toTidalImageUrl(160)
                       ?: playlist.imageUuid?.toTidalImageUrl(160)
                       ?: ""

        AsyncImage(
            model = imageUrl,
            contentDescription = null,
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(4.dp)),
            contentScale = ContentScale.Crop
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title ?: "Sem título",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${playlist.numberOfTracks ?: 0} faixas",
                color = Color.Gray,
                fontSize = 13.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
fun TidalAlbumGridItem(album: com.arkplayer.auth.TidalAlbum, modifier: Modifier = Modifier.fillMaxWidth(), onClick: () -> Unit) {
    Column(
        modifier = modifier.clickable { onClick() },
        horizontalAlignment = Alignment.Start
    ) {
        Box(
            modifier = Modifier
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.03f))
                .border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(16.dp)),
            contentAlignment = Alignment.Center
        ) {
            AsyncImage(
                model = album.cover?.toTidalImageUrl() ?: "",
                contentDescription = album.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(text = album.title, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start, fontSize = 14.sp)
        Text(text = album.artist?.name ?: "Artista", color = Color.Gray, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start)
    }
}

@Composable
fun TidalSearchResultsView(viewModel: TidalSearchViewModel, accessToken: String?, selectedSearchTab: Int, mainViewModel: TidalViewModel? = null) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        Spacer(modifier = Modifier.height(8.dp))

        when (state) {
            is TidalUiState.Loading -> {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
            is TidalUiState.Success -> {
                val results = (state as TidalUiState.Success).data
                when (selectedSearchTab) {
                    0 -> {
                        val artists = results?.artists?.items ?: emptyList<com.arkplayer.auth.TidalArtist>()
                        if (artists.isEmpty()) {
                            EmptySearchState("Nenhum artista encontrado")
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 160.dp)
                            ) {
                                items(items = artists) { artist ->
                                    ArtistRow(artist) {
                                        mainViewModel?.navigateToArtist(artist.id, artist.name, artist.picture)
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                    1 -> {
                        val albums = results?.albums?.items ?: emptyList<com.arkplayer.auth.TidalAlbum>()
                        if (albums.isEmpty()) {
                            EmptySearchState("Nenhum álbum encontrado")
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 160.dp)
                            ) {
                                items(items = albums) { album ->
                                    AlbumRow(album) {
                                        mainViewModel?.navigateToAlbum(album.id, album.title)
                                    }
                                    Spacer(modifier = Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }
            }
            is TidalUiState.Error -> {
                Text("Erro: ${(state as TidalUiState.Error).message}", color = Color.Red, modifier = Modifier.padding(16.dp))
            }
            else -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Resultados aparecerão aqui", color = Color.Gray)
                }
            }
        }
    }
}

@Composable
fun TidalPlaylistAndFoldersView(
    viewModel: TidalViewModel,
    folderStack: List<String>,
    currentItems: List<com.arkplayer.auth.TidalFolderItem>,
    isLoading: Boolean,
    playerViewModel: PlayerViewModel,
    navController: NavController? = null
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (folderStack.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clickable { viewModel.navigateBack() },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Voltar", tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Voltar para ${if (folderStack.size == 2) "Playlists" else "..."}",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (!isLoading && currentItems.isEmpty()) {
            EmptyStateView()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, top = 0.dp, end = 16.dp, bottom = 160.dp)
            ) {
                items(currentItems) { item ->
                    when (item.type) {
                        "FOLDER" -> item.folder?.let { FolderRow(it) { viewModel.enterFolder(it) } }
                        "PLAYLIST" -> item.playlist?.let {
                            PlaylistItemV2(it) {
                                val isBuiltInOwner = viewModel.user.value?.userId != null && viewModel.user.value?.userId == it.creator?.id
                                val isOwner = isBuiltInOwner || it.type == "USER_CREATED"
                                viewModel.navigateToPlaylist(it.uuid, it.title ?: "Sem título", isOwner)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
fun TidalAlbumsView(viewModel: TidalViewModel, albums: List<com.arkplayer.auth.TidalAlbum>) {
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 160.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 160.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(albums) { album ->
            TidalAlbumGridItem(album) { viewModel.navigateToAlbum(album.id, album.title) }
        }
    }
}

@Composable
fun EmptyStateView() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Info, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(48.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text("Nenhuma playlist ou pasta encontrada", color = Color.Gray)
        }
    }
}

@Composable
fun EmptySearchState(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Default.Search, contentDescription = null, tint = Color.DarkGray, modifier = Modifier.size(48.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(message, color = Color.Gray)
        }
    }
}

@Composable
fun ArtistRow(artist: com.arkplayer.auth.TidalArtist, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(CircleShape)
                .background(Color.DarkGray)
        ) {
            val imageUrl = artist.picture?.toTidalImageUrl(160) ?: ""
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            if (imageUrl.isEmpty()) {
                Icon(Icons.Default.Person, contentDescription = null, tint = Color.Gray.copy(alpha = 0.5f), modifier = Modifier.align(Alignment.Center))
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(artist.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.primary,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(vertical = 12.dp)
    )
}

@Composable
fun TrackRow(track: TidalTrack) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Box(Modifier.size(50.dp).clip(RoundedCornerShape(4.dp)).background(Color.DarkGray)) {
            val imageUrl = track.album?.cover?.toTidalImageUrl(160) ?: ""
            AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(track.title, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artists?.firstOrNull()?.name ?: "Artista Desconhecido", color = Color.Gray, fontSize = 14.sp)
        }
    }
}

@Composable
fun AlbumRow(album: TidalAlbum, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp)
    ) {
        Box(Modifier.size(50.dp).clip(RoundedCornerShape(4.dp)).background(Color.DarkGray)) {
            val imageUrl = album.cover?.toTidalImageUrl(160) ?: ""
            AsyncImage(model = imageUrl, contentDescription = null, contentScale = ContentScale.Crop)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(album.title, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun FolderRow(folder: com.arkplayer.auth.TidalFolder, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                .border(0.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.DateRange,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folder.name,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${folder.numberOfItems} itens",
                color = Color.Gray,
                fontSize = 12.sp,
                maxLines = 1
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        Icon(Icons.Default.KeyboardArrowRight, contentDescription = null, tint = Color.DarkGray)
    }
}

@Composable
fun TidalArtistDetailView(
    artistId: Long,
    name: String,
    pictureUrl: String?,
    viewModel: TidalViewModel,
    playerViewModel: PlayerViewModel
) {
    val albums by viewModel.artistAlbums.collectAsStateWithLifecycle()
    val eps by viewModel.artistEPs.collectAsStateWithLifecycle()
    val compilations by viewModel.artistCompilations.collectAsStateWithLifecycle()
    val playlists by viewModel.artistPlaylists.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingData.collectAsStateWithLifecycle()

    val actualCompilations = remember(compilations, name) {
        compilations.filter { it.artist?.name.equals(name, ignoreCase = true) }
    }
    val appearsOn = remember(compilations, name) {
        compilations.filter { !it.artist?.name.equals(name, ignoreCase = true) }
    }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp)
            ) {

                val imageUrl = pictureUrl?.toTidalImageUrl(750) ?: ""
                AsyncImage(
                    model = imageUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )


                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.5f),
                                    Color(0xFF000000)
                                ),
                                startY = 200f
                            )
                        )
                )


                IconButton(
                    onClick = { viewModel.navigateBack() },
                    modifier = Modifier
                        .padding(top = 16.dp, start = 8.dp)
                        .align(Alignment.TopStart)
                ) {
                    Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Voltar", tint = Color.White, modifier = Modifier.size(32.dp))
                }


                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 16.dp, vertical = 24.dp)
                ) {
                    Text(
                        text = name,
                        color = Color.White,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        lineHeight = 44.sp,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (isLoading) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            }
        } else {
            item { Spacer(modifier = Modifier.height(8.dp)) }
            item { SectionRow("Álbuns", albums) { viewModel.navigateToAlbum(it.id, it.title) } }
            item { SectionRow("EPs & Singles", eps) { viewModel.navigateToAlbum(it.id, it.title) } }
            item { SectionRow("Compilações", actualCompilations) { viewModel.navigateToAlbum(it.id, it.title) } }
            item { SectionRow("Aparece Em", appearsOn) { viewModel.navigateToAlbum(it.id, it.title) } }
            item {
                ArtistPlaylistsSection("Playlists do Artista", playlists) {
                    viewModel.navigateToPlaylist(it.uuid ?: "", it.title ?: "Sem título", false)
                }
            }
        }

    }
}

@Composable
fun SectionRow(title: String, items: List<com.arkplayer.auth.TidalAlbum>, onItemClick: (com.arkplayer.auth.TidalAlbum) -> Unit) {
    if (items.isEmpty()) return
    Column(modifier = Modifier.padding(vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Icon(
                Icons.Default.KeyboardArrowRight,
                contentDescription = null,
                tint = Color.Cyan,
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.1f))
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(items) { album ->
                TidalAlbumGridItem(album, modifier = Modifier.width(150.dp)) { onItemClick(album) }
            }
        }
    }
}

@Composable
fun TidalQualityBadge(audioQuality: String?, audioModes: List<String>?, mediaMetadata: com.arkplayer.auth.TidalMediaMetadata? = null) {
    val isAtmos = audioModes?.contains("DOLBY_ATMOS") == true
    val hasMaxTag = mediaMetadata?.tags?.any { it == "HIRES_LOSSLESS" || it == "MQA" } == true
    val isMax = audioQuality == "HI_RES" || audioQuality == "HI_RES_LOSSLESS" || hasMaxTag
    val isLossless = audioQuality == "LOSSLESS" && !isMax

    val text = when {
        isAtmos -> "Dolby Atmos"
        isMax -> "Max"
        isLossless -> "Lossless"
        else -> return
    }

    val textColor = when {
        isMax -> Color(0xFFFFD700)
        isAtmos -> Color.Cyan
        else -> Color.LightGray
    }

    Box(
        modifier = Modifier
            .background(textColor.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
            .border(0.5.dp, textColor.copy(alpha = 0.4f), RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = textColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun TidalTrackRow(
    track: com.arkplayer.auth.TidalTrack,
    index: Int,
    onPlay: () -> Unit,
    isActive: Boolean = false,
    isPlaying: Boolean = false,
    onGoToAlbum: (() -> Unit)? = null,
    onGoToArtist: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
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

    var menuExpanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlay() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isActive && isPlaying) {
            Box(
                modifier = Modifier
                    .width(32.dp)
                    .padding(end = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.Image(
                    painter = coil.compose.rememberAsyncImagePainter(
                        model = gifRequest,
                        imageLoader = gifLoader
                    ),
                    contentDescription = "Tocando",
                    modifier = Modifier.size(24.dp)
                )
            }
        } else {
            Text(
                text = (index + 1).toString(),
                color = if (isActive) Color.Cyan else Color.Gray,
                fontSize = 14.sp,
                modifier = Modifier.width(32.dp).padding(end = 8.dp),
                textAlign = TextAlign.Center
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = if (isActive) Color.Cyan else Color.White,
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val artistNames = track.artists?.joinToString(", ") { it.name } ?: track.album?.artist?.name ?: "Artista"

            Row(verticalAlignment = Alignment.CenterVertically) {
                TidalQualityBadge(track.audioQuality, track.audioModes, track.mediaMetadata)
                if (track.audioQuality != null || !track.audioModes.isNullOrEmpty() || track.mediaMetadata != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = artistNames,
                    color = Color.Gray,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        val durationFormatted = track.duration?.let {
            val mins = it / 60
            val secs = it % 60
            String.format("%d:%02d", mins, secs)
        } ?: ""

        Text(text = durationFormatted, color = Color.Gray, fontSize = 12.sp)

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = "Mais", tint = Color.Gray)
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(Color(0xFF222222))
            ) {
                if (onGoToAlbum != null) {
                    DropdownMenuItem(
                        text = { Text("Ir para Álbum", color = Color.White) },
                        onClick = { menuExpanded = false; onGoToAlbum() }
                    )
                }
                if (onGoToArtist != null) {
                    DropdownMenuItem(
                        text = { Text("Ir para Artista", color = Color.White) },
                        onClick = { menuExpanded = false; onGoToArtist() }
                    )
                }
                if (onRemoveFromPlaylist != null) {
                    DropdownMenuItem(
                        text = { Text("Remover da Playlist", color = Color.Red) },
                        onClick = { menuExpanded = false; onRemoveFromPlaylist() }
                    )
                }
            }
        }
    }
}

@Composable
fun TidalAlbumDetailView(
    albumId: Long,
    name: String,
    viewModel: TidalViewModel,
    playerViewModel: PlayerViewModel
) {
    val tracks by viewModel.albumTracks.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingData.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { viewModel.navigateBack() }) {
                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Voltar", tint = Color.Cyan)
            }
            Text("Álbum", color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.width(48.dp))
        }

        Text(
            text = name,
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )

        if (isLoading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.Cyan)
            }
        } else {
            val currentMediaItem by playerViewModel.mediaMetadata.collectAsStateWithLifecycle()
            val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
            val activeMediaId = playerViewModel.currentPlaylist.collectAsStateWithLifecycle().value.getOrNull(playerViewModel.currentMediaIndex.collectAsStateWithLifecycle().value)?.mediaId

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 160.dp)
            ) {
                itemsIndexed(items = tracks) { index, track ->
                    val trackContext = androidx.compose.ui.platform.LocalContext.current
                    val isCurrentTrack = activeMediaId == "tidal_${track.id}"

                    TidalTrackRow(
                        track = track,
                        index = index,
                        onPlay = { playerViewModel.playTidalList(trackContext, tracks, index) },
                        isActive = isCurrentTrack,
                        isPlaying = isPlaying,
                        onGoToAlbum = if (track.album != null) { { viewModel.navigateToAlbum(track.album.id, track.album.title) } } else null,
                        onGoToArtist = if (!track.artists.isNullOrEmpty()) { { viewModel.navigateToArtist(track.artists.first().id, track.artists.first().name, track.artists.first().picture) } } else null
                    )
                }
            }
        }
    }
}

@Composable
fun TidalPlaylistDetailView(
    playlistId: String,
    name: String,
    isOwner: Boolean,
    viewModel: TidalViewModel,
    playerViewModel: PlayerViewModel
) {
    val tracks by viewModel.playlistTracks.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoadingData.collectAsStateWithLifecycle()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { viewModel.navigateBack() }) {
                Icon(Icons.Default.KeyboardArrowLeft, contentDescription = "Voltar", tint = Color.Cyan)
            }
            Text("Playlist", color = Color.Gray, fontSize = 14.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            Spacer(modifier = Modifier.width(48.dp))
        }

        Text(
            text = name,
            color = Color.White,
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
        )

        if (isLoading) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.Cyan)
            }
        } else {
            val currentMediaItem by playerViewModel.mediaMetadata.collectAsStateWithLifecycle()
            val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
            val activeMediaId = playerViewModel.currentPlaylist.collectAsStateWithLifecycle().value.getOrNull(playerViewModel.currentMediaIndex.collectAsStateWithLifecycle().value)?.mediaId

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 160.dp)
            ) {
                itemsIndexed(items = tracks) { index, track ->
                    val trackContext = androidx.compose.ui.platform.LocalContext.current
                    val isCurrentTrack = activeMediaId == "tidal_${track.id}"

                    TidalTrackRow(
                        track = track,
                        index = index,
                        onPlay = { playerViewModel.playTidalList(trackContext, tracks, index) },
                        isActive = isCurrentTrack,
                        isPlaying = isPlaying,
                        onGoToAlbum = if (track.album != null) { { viewModel.navigateToAlbum(track.album.id, track.album.title) } } else null,
                        onGoToArtist = if (!track.artists.isNullOrEmpty()) { { viewModel.navigateToArtist(track.artists.first().id, track.artists.first().name, track.artists.first().picture) } } else null,
                        onRemoveFromPlaylist = if (isOwner) { { viewModel.removeTrackFromPlaylist(playlistId, index) } } else null
                    )
                }
            }
        }
    }
}

@Composable
fun ArtistPlaylistsSection(title: String, items: List<com.arkplayer.auth.TidalPlaylist>, onItemClick: (com.arkplayer.auth.TidalPlaylist) -> Unit) {
    if (items.isEmpty()) return
    Column(modifier = Modifier.padding(vertical = 12.dp)) {
        Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp))
        Spacer(modifier = Modifier.height(12.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(items) { playlist ->
                Column(modifier = Modifier.width(160.dp).clickable { onItemClick(playlist) }) {
                    val imageUrl = (playlist.imageUuid ?: playlist.squareImage ?: playlist.cover ?: "")
                                   .toTidalImageUrl(480)
                    AsyncImage(
                        model = imageUrl,
                        contentDescription = null,
                        modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(16.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(playlist.title ?: "Playlist", color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}



@Composable
fun PlaylistItem(playlist: TidalPlaylist) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF222222)),
            contentAlignment = Alignment.Center
        ) {
            val imageUrl = remember(playlist.squareImage, playlist.cover) {

                val rawUuid = playlist.squareImage ?: playlist.cover
                val url = rawUuid?.let { it.toTidalImageUrl(640) } ?: ""
                url
            }

            AsyncImage(
                model = ImageRequest.Builder(LocalContext.current)
                    .data(imageUrl)
                    .crossfade(true)
                    .listener(
                        onError = { _, result ->
                            if (imageUrl.isNotEmpty()) {
                                Log.e("TidalUI", "Error loading image: $imageUrl", result.throwable)
                            }
                        }
                    )
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                error = null
            )

            if (imageUrl.isEmpty()) {
                Icon(TidalIcon, contentDescription = null, tint = Color.Gray.copy(alpha = 0.5f), modifier = Modifier.size(30.dp))
            }
        }

        Spacer(modifier = Modifier.width(16.dp))

        Column {
            Text(
                text = playlist.title ?: "Sem título",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Playlist",
                color = Color.Gray,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
fun CodeDisplay(code: String, url: String) {
    val uriHandler = LocalUriHandler.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Acesse o link abaixo no seu navegador:", color = Color.Gray, fontSize = 14.sp)
        TextButton(onClick = { uriHandler.openUri("https://$url") }) {
            Text(url, color = Color.Cyan, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }

        Spacer(modifier = Modifier.height(24.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF111111))
                .padding(horizontal = 32.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = code,
                color = Color.White,
                fontSize = 42.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 8.sp
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            "Digite o código acima para autorizar\no Ark Player no seu Tidal.",
            textAlign = TextAlign.Center,
            color = Color.Gray,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(32.dp))
        CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color.Cyan, strokeWidth = 2.dp)
        Text("Aguardando autorização...", color = Color.Cyan, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun LoggedInView(onLogout: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color.Cyan, Color.Blue))),
            contentAlignment = Alignment.Center
        ) {
            Text("✔", color = Color.Black, fontSize = 40.sp)
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text("Conexão Estabelecida!", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Sua conta Tidal está vinculada.", color = Color.Gray, fontSize = 14.sp)

        Spacer(modifier = Modifier.height(48.dp))

        TextButton(onClick = onLogout) {
            Text("Sair da Conta Tidal", color = Color.Red)
        }
    }
}
@Composable
fun GlassTidalLogo(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.aspectRatio(1f)) {
        val vUnit = size.width / 24f

        val u4 = vUnit * 4f
        val u10 = vUnit * 10f
        val u12 = vUnit * 12f
        val u18 = vUnit * 18f
        val u20 = vUnit * 20f
        val strokeW = vUnit * 0.8f


        drawGlassDiamond(u4, u10, u4, strokeW)
        drawGlassDiamond(u12, u10, u4, strokeW)
        drawGlassDiamond(u20, u10, u4, strokeW)
        drawGlassDiamond(u12, u18, u4, strokeW)
    }
}

private fun DrawScope.drawGlassDiamond(centerX: Float, centerY: Float, diamondSize: Float, strokeWidth: Float) {
    val path = Path().apply {
        moveTo(centerX, centerY - diamondSize)
        lineTo(centerX + diamondSize, centerY)
        lineTo(centerX, centerY + diamondSize)
        lineTo(centerX - diamondSize, centerY)
        close()
    }


    drawPath(
        path = path,
        color = Color.White.copy(alpha = 0.15f),
        style = Fill
    )


    drawPath(
        path = path,
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.6f),
                Color.White.copy(alpha = 0.1f)
            )
        ),
        style = Stroke(width = strokeWidth)
    )
}
