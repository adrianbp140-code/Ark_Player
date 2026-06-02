@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.arkplayer.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import android.view.WindowManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.getValue
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.compose.animation.*
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import com.arkplayer.ui.components.BottomNavigationBar
import com.arkplayer.ui.screens.CloudScreen
import com.arkplayer.ui.screens.LocalScreen
import com.arkplayer.ui.screens.TidalScreen
import com.arkplayer.ui.screens.OneDriveExplorerScreen
import androidx.lifecycle.viewmodel.compose.viewModel
import com.arkplayer.ui.viewmodels.LocalViewModel




class MainActivity : ComponentActivity() {

    private val viewModel: PlayerViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)


        viewModel.connectToService(this)


        enableEdgeToEdge()


        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let { controller ->
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContent {
            ArkPlayerApp(viewModel)
        }
    }




    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device: UsbDevice? = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)

        }
    }

}

@Composable
fun ArkPlayerApp(viewModel: PlayerViewModel) {
    val navController = rememberNavController()

    val localViewModel: LocalViewModel = viewModel()
    val tidalViewModel: com.arkplayer.ui.viewmodels.TidalViewModel = viewModel()

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF121212),
            surface = Color(0xFF1E1E1E),
            primary = Color.Cyan
        )
    ) {
        Surface(color = Color.Black) {
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route

            Scaffold(
                containerColor = Color.Black,
                bottomBar = {
                    if (currentRoute != "player") {
                        Column {
                            com.arkplayer.ui.components.MiniPlayer(viewModel, navController)
                            BottomNavigationBar(navController)
                        }
                    }
                }
            ) { innerPadding ->



                Box(modifier = Modifier.fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = "cloud",
                        modifier = Modifier.fillMaxSize()
                    ) {
                        composable(
                            "cloud",
                            exitTransition = {
                                slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Up, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            },
                            popEnterTransition = {
                                slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Down, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            }
                        ) { CloudScreen(navController = navController) }

                        composable(
                            "local",
                            exitTransition = {
                                slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Up, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            },
                            popEnterTransition = {
                                slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Down, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            }
                        ) { LocalScreen(navController, viewModel, localViewModel) }

                        composable(
                            "tidal",
                            exitTransition = {
                                slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Up, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            },
                            popEnterTransition = {
                                slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Down, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            }
                        ) { TidalScreen(playerViewModel = viewModel, viewModel = tidalViewModel) }

                        composable(
                            route = "player",
                            enterTransition = {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                                    animationSpec = tween(400, easing = LinearOutSlowInEasing)
                                )
                            },
                            exitTransition = {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = tween(400, easing = LinearOutSlowInEasing)
                                )
                            },
                            popEnterTransition = {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Up,
                                    animationSpec = tween(400, easing = LinearOutSlowInEasing)
                                )
                            },
                            popExitTransition = {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Down,
                                    animationSpec = tween(400, easing = LinearOutSlowInEasing)
                                )
                            }
                        ) {
                            ArkPlayerScreen(
                                viewModel = viewModel,
                                onNavigateBack = { navController.popBackStack() },
                                onNavigateToArtist = { artistName ->
                                    localViewModel.navigateToArtistByName(artistName)
                                    navController.navigate("local")
                                },
                                onNavigateToTidalArtist = { id, name, pictureUrl ->
                                    tidalViewModel.navigateToArtist(id, name, pictureUrl)
                                    navController.navigate("tidal")
                                }
                            )
                        }

                        composable(
                            "onedrive_explorer",
                            exitTransition = {
                                slideOutOfContainer(towards = AnimatedContentTransitionScope.SlideDirection.Up, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            },
                            popEnterTransition = {
                                slideIntoContainer(towards = AnimatedContentTransitionScope.SlideDirection.Down, animationSpec = tween(400, easing = LinearOutSlowInEasing))
                            }
                        ) { OneDriveExplorerScreen(navController, viewModel) }
                    }
                }
            }
        }
    }
}
