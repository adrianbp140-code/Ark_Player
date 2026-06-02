package com.arkplayer.auth

import com.arkplayer.BuildConfig
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import net.openid.appauth.*
import org.json.JSONException
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine


data class OneDriveDriveItem(
    val id: String,
    val name: String,
    val folder: com.google.gson.JsonElement? = null,
    val file: com.google.gson.JsonElement? = null,
    val audio: OneDriveAudio? = null,
    val thumbnails: List<OneDriveThumbnailSet>? = null,
    val lastModifiedDateTime: String? = null,
    val size: Long? = null,
    @com.google.gson.annotations.SerializedName("@microsoft.graph.downloadUrl") val downloadUrl: String? = null
)

data class OneDriveThumbnailSet(
    val id: String? = null,
    val large: OneDriveThumbnail? = null,
    val medium: OneDriveThumbnail? = null,
    val small: OneDriveThumbnail? = null
)

data class OneDriveThumbnail(
    val url: String? = null,
    val width: Int? = null,
    val height: Int? = null
)

data class OneDriveAudio(
    val album: String? = null,
    val artist: String? = null,
    val title: String? = null,
    val duration: Long? = null,
    val track: Int? = null,
    val year: Int? = null
)

data class OneDriveItemsResponse(
    val value: List<OneDriveDriveItem>,
    @com.google.gson.annotations.SerializedName("@odata.nextLink") val nextLink: String? = null
)

interface GraphApiService {
    @retrofit2.http.GET("me/drive/root/children")
    suspend fun getRootItems(
        @Header("Authorization") token: String,
        @Query("\$top") top: Int = 1000,
        @Query("\$expand") expand: String = "thumbnails"
    ): Response<OneDriveItemsResponse>

    @retrofit2.http.GET("me/drive/items/{itemId}/children")
    suspend fun getFolderItems(
        @Header("Authorization") token: String,
        @Path("itemId") itemId: String,
        @Query("\$top") top: Int = 1000,
        @Query("\$expand") expand: String = "thumbnails"
    ): Response<OneDriveItemsResponse>

    @retrofit2.http.GET("me/drive/items/{itemId}")
    suspend fun getDriveItem(
        @Header("Authorization") token: String,
        @Path("itemId") itemId: String
    ): Response<OneDriveDriveItem>

    @retrofit2.http.GET
    suspend fun getNextPage(
        @retrofit2.http.Url url: String,
        @Header("Authorization") token: String
    ): Response<OneDriveItemsResponse>

    @retrofit2.http.GET("me/drive/root/search(q='{extension}')")
    suspend fun searchFiles(
        @Header("Authorization") token: String,
        @Path("extension") extension: String,
        @Query("\$expand") expand: String = "thumbnails"
    ): Response<OneDriveItemsResponse>
}





class OneDriveAuthManager(private val context: Context) {

    private val authService = AuthorizationService(context)
    private var authState: AuthState = loadAuthState()

    private val gson = com.google.gson.Gson()


    private val throttlingInterceptor = okhttp3.Interceptor { chain ->
        var request = chain.request()
        var response = chain.proceed(request)
        var retryCount = 0

        while (response.code == 429 && retryCount < 3) {
            val retryAfter = response.header("Retry-After")?.toLongOrNull() ?: (2L shl retryCount)
            Log.w("ArkAuth", "Throttling detectado (429). Aguardando ${retryAfter}s antes de tentar novamente ($retryCount)...")
            Thread.sleep(retryAfter * 1000)
            response.close()
            response = chain.proceed(request)
            retryCount++
        }
        response
    }

    private val client = okhttp3.OkHttpClient.Builder()
        .addInterceptor(throttlingInterceptor)
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val retrofit = retrofit2.Retrofit.Builder()
        .baseUrl("https://graph.microsoft.com/v1.0/")
        .client(client)
        .addConverterFactory(retrofit2.converter.gson.GsonConverterFactory.create(gson))
        .build()

    val graphApi: GraphApiService = retrofit.create(GraphApiService::class.java)

    companion object {
        val CLIENT_ID = BuildConfig.ONEDRIVE_CLIENT_ID
        const val REDIRECT_URI = "arkplayer://oauth/microsoft"

        private val serviceConfig = AuthorizationServiceConfiguration(
            Uri.parse("https://login.microsoftonline.com/common/oauth2/v2.0/authorize"),
            Uri.parse("https://login.microsoftonline.com/common/oauth2/v2.0/token")
        )

        private val authRequest = AuthorizationRequest.Builder(
            serviceConfig,
            CLIENT_ID,
            ResponseTypeValues.CODE,
            Uri.parse(REDIRECT_URI)
        ).setScopes("Files.Read.All", "Files.ReadWrite.All", "User.Read", "offline_access").build()
    }




    fun getAuthIntent(): android.content.Intent {
        return authService.getAuthorizationRequestIntent(authRequest)
    }




    fun handleAuthResponse(data: android.content.Intent, onResult: (Boolean, String?) -> Unit) {
        val response = AuthorizationResponse.fromIntent(data)
        val ex = AuthorizationException.fromIntent(data)

        if (response != null) {
            authState = AuthState(response, ex)
            saveAuthState()

            authService.performTokenRequest(response.createTokenExchangeRequest()) { tokenResponse, exception ->
                if (tokenResponse != null) {
                    updateAuthState(tokenResponse, exception)
                    onResult(true, tokenResponse.accessToken)
                } else {
                    Log.e("ArkAuth", "Erro na troca de token: ${exception?.message}")
                    onResult(false, exception?.message)
                }
            }
        } else if (ex != null) {
            Log.e("ArkAuth", "Erro na autorização: ${ex.message}")
            onResult(false, ex.message)
        } else {
            onResult(false, "Login cancelado ou falhou sem exceção.")
        }
    }




    fun isConnected(): Boolean {
        return authState.isAuthorized
    }




    fun logout() {
        try {
            authState = AuthState()
            saveAuthState()

            context.getSharedPreferences("onedrive_auth_prefs_fallback", Context.MODE_PRIVATE).edit().clear().apply()
        } catch (e: Exception) {
            Log.e("ArkAuth", "Erro crítico ao realizar logout: ${e.message}")
        }
    }




    fun getAccessToken(onResult: (String?) -> Unit) {

        authState = loadAuthState()

        if (!authState.isAuthorized) {
            Log.w("ArkAuth", "getAccessToken: Não autorizado após recarga.")
            onResult(null)
            return
        }

        authState.performActionWithFreshTokens(authService) { accessToken, _, ex ->
            if (ex == null && accessToken != null) {


                saveAuthState()
                onResult(accessToken)
            } else {
                Log.e("ArkAuth", "Erro ao obter token renovado ou token nulo. Erro: ${ex?.message}")

                onResult(null)
            }
        }
    }




    suspend fun getFreshDownloadUrl(itemId: String): String? = withContext(Dispatchers.IO) {
        val token = awaitAccessToken() ?: return@withContext null

        try {
            val response = graphApi.getDriveItem("Bearer $token", itemId)
            if (!response.isSuccessful) {
                Log.w(
                    "ArkAuth",
                    "Falha ao renovar downloadUrl OneDrive (${response.code()}) para item $itemId"
                )
                return@withContext null
            }

            response.body()?.downloadUrl
        } catch (e: Exception) {
            Log.e("ArkAuth", "Erro ao renovar downloadUrl OneDrive: ${e.message}", e)
            null
        }
    }

    private suspend fun awaitAccessToken(): String? =
        suspendCoroutine { continuation ->
            getAccessToken { token ->
                continuation.resume(token)
            }
        }

    fun fetchDriveItems(itemId: String? = null, onResult: (List<OneDriveDriveItem>?, Int) -> Unit) {
        getAccessToken { token ->
            if (token == null) return@getAccessToken onResult(null, 401)

            GlobalScope.launch(Dispatchers.IO) {
                try {
                    val allItems = mutableListOf<OneDriveDriveItem>()

                    var response = if (itemId == null) {
                        graphApi.getRootItems("Bearer $token")
                    } else {
                        graphApi.getFolderItems("Bearer $token", itemId)
                    }

                    if (!response.isSuccessful) {
                        val errorBody = response.errorBody()?.string()
                        Log.e("ArkAuth", "Erro Graph API: ${response.code()} - $errorBody")
                        onResult(null, response.code())
                        return@launch
                    }

                    response.body()?.let { page ->
                        allItems.addAll(page.value)
                        var nextLink = page.nextLink

                        while (!nextLink.isNullOrEmpty()) {

                            kotlinx.coroutines.delay(300)
                            val nextResponse = graphApi.getNextPage(nextLink, "Bearer $token")
                            if (!nextResponse.isSuccessful) break
                            nextResponse.body()?.let { nextPage ->
                                allItems.addAll(nextPage.value)
                                nextLink = nextPage.nextLink
                            } ?: break
                        }
                    }

                    onResult(allItems, 200)
                } catch (e: Exception) {
                    Log.e("ArkAuth", "Falha na chamada Graph: ${e.message}")
                    onResult(null, 0)
                }
            }
        }
    }




    fun fetchAllAudioFiles(onResult: (List<OneDriveDriveItem>?) -> Unit) {
        getAccessToken { token ->
            if (token == null) return@getAccessToken onResult(null)

            GlobalScope.launch(Dispatchers.IO) {
                val allAudio = mutableListOf<OneDriveDriveItem>()
                val extensions = listOf("mp3", "m4a", "wav", "flac", "aac", "mp4", "eac3", "ac4")
                var pending = extensions.size

                extensions.forEach { ext ->
                    try {
                        val response = graphApi.searchFiles("Bearer $token", ext)
                        if (response.isSuccessful) {
                            response.body()?.value?.let { items ->
                                synchronized(allAudio) { allAudio.addAll(items) }
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("ArkAuth", "Erro na busca de $ext: ${e.message}")
                    } finally {
                        pending--
                        if (pending == 0) {

                            val filtered = allAudio.distinctBy { it.id }
                                .filter { it.audio != null || extensions.any { ext -> it.name.endsWith(".$ext", true) } }
                            onResult(filtered)
                        }
                    }
                }
            }
        }
    }

    private fun updateAuthState(tokenResponse: net.openid.appauth.TokenResponse?, exception: AuthorizationException?) {
        authState.update(tokenResponse, exception)
        saveAuthState()
    }

    private fun getEncryptedPrefs(): android.content.SharedPreferences? {
        val fileName = "onedrive_auth_prefs"
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e("ArkAuth", "Erro crítico no Keystore: ${e.message}. Tentando auto-recuperação...")
            try {

                context.deleteSharedPreferences(fileName)
                val masterKey = MasterKey.Builder(context)
                    .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                    .build()
                EncryptedSharedPreferences.create(
                    context,
                    fileName,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e2: Exception) {
                Log.e("ArkAuth", "Falha total na auto-recuperação do Keystore: ${e2.message}")
                null
            }
        }
    }

    private fun saveAuthState() {
        val json = authState.jsonSerializeString()
        val encryptedPrefs = getEncryptedPrefs()

        if (encryptedPrefs != null) {
            try {
                encryptedPrefs.edit().putString("state_json", json).commit()
                return
            } catch (e: Exception) {
                Log.e("ArkAuth", "Erro ao gravar no SharedPreferences criptografado: ${e.message}")
            }
        }


        Log.w("ArkAuth", "Usando Fallback para persistência.")
        context.getSharedPreferences("onedrive_auth_prefs_fallback", Context.MODE_PRIVATE)
            .edit()
            .putString("state_json", json)
            .commit()
    }

    private fun loadAuthState(): AuthState {
        val encryptedPrefs = getEncryptedPrefs()
        if (encryptedPrefs != null) {
            try {
                val json = encryptedPrefs.getString("state_json", null)
                if (json != null) {
                    return AuthState.jsonDeserialize(json)
                }
            } catch (e: Exception) {
                Log.e("ArkAuth", "Erro ao ler SharedPreferences criptografado: ${e.message}")
            }
        }


        try {
            val fbPrefs = context.getSharedPreferences("onedrive_auth_prefs_fallback", Context.MODE_PRIVATE)
            val fbJson = fbPrefs.getString("state_json", null)
            if (fbJson != null) {
                return AuthState.jsonDeserialize(fbJson)
            }
        } catch (e: Exception) {
            Log.e("ArkAuth", "Erro fatal no carregamento: ${e.message}")
        }

        return AuthState()
    }
}
