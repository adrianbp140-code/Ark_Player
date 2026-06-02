package com.arkplayer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.arkplayer.ui.viewmodels.CloudViewModel
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import com.arkplayer.ui.components.GoogleIcon
import com.arkplayer.ui.components.TidalIcon

import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.util.Log

@Composable
fun CloudScreen(viewModel: CloudViewModel = viewModel(), navController: NavController) {
    val isConnected by viewModel.isOneDriveConnected.collectAsState()
    val context = LocalContext.current


    LaunchedEffect(Unit) {
        viewModel.initAuthManager(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = "Ark Player",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Conecte suas nuvens para ouvir suas músicas.",
            style = MaterialTheme.typography.bodyMedium,
            color = Color.Gray
        )

        Spacer(modifier = Modifier.height(48.dp))


        val authLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            val data = result.data
            if (data != null) {
                viewModel.handleAuthResponse(data) { success, error ->
                    if (!success) {
                        Log.e("ArkCloud", "Erro no login: $error")
                    }
                }
            }
        }

        if (isConnected) {

            Surface(
                modifier = Modifier
                    .fillMaxWidth(0.95f)
                    .border(0.5.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(20.dp)),
                color = Color.White.copy(alpha = 0.03f),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Conectado ao OneDrive.",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Spacer(modifier = Modifier.height(24.dp))


                    Button(
                        onClick = { navController.navigate("onedrive_explorer") },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF0078D4).copy(alpha = 0.2f),
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .border(0.5.dp, Color(0xFF0078D4).copy(alpha = 0.4f), RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Explorar OneDrive", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }

                    Spacer(modifier = Modifier.height(12.dp))


                    OutlinedButton(
                        onClick = { viewModel.logoutOneDrive() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF333333))
                    ) {
                        Text("Sair do OneDrive", color = Color.LightGray, fontSize = 15.sp)
                    }
                }
            }
        }
 else {

            Button(
                onClick = {
                    val intent = viewModel.getAuthIntent()
                    if (intent != null) {
                        authLauncher.launch(intent)
                    } else {
                        Log.e("ArkCloud", "Não foi possível gerar o intent de autenticação.")
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF0078D4).copy(alpha = 0.15f),
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth(0.9f)
                    .height(56.dp)
                    .border(0.5.dp, Color(0xFF0078D4).copy(alpha = 0.3f), RoundedCornerShape(14.dp)),
                shape = RoundedCornerShape(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Cloud,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Entrar com Microsoft",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))


        Button(
            onClick = {  },
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.White.copy(alpha = 0.05f),
                contentColor = Color.White
            ),
            modifier = Modifier
                .fillMaxWidth(0.9f)
                .height(56.dp)
                .border(0.5.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp)),
            shape = RoundedCornerShape(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = GoogleIcon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Entrar com Google Drive",
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

