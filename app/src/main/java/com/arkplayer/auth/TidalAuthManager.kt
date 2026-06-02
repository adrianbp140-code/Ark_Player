package com.arkplayer.auth

import com.arkplayer.BuildConfig
import android.content.Context
import android.util.Base64
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import retrofit2.http.*
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TidalUser(
    @SerializedName("userId", alternate = ["id"]) val userId: Long,
    val username: String,
    val firstName: String?,
    val lastName: String?,
    val email: String?,
    val countryCode: String?
)

data class DeviceCodeResponse(
    @SerializedName("deviceCode") val deviceCode: String? = null,
    @SerializedName("userCode") val userCode: String? = null,
    @SerializedName("verificationUri") val verificationUri: String? = null,
    @SerializedName("verificationUriComplete") val verificationUriComplete: String? = null,
    @SerializedName("expiresIn") val expiresIn: Int? = null,
    @SerializedName("interval") val interval: Int? = null
)



data class TokenResponse(
    val access_token: String,
    val refresh_token: String?,
    val expires_in: Int,
    val token_type: String,
    @SerializedName("user_id") val user_id: Long,
    val user: TokenUser?
)

data class TokenUser(
    val userId: Long,
    val countryCode: String
)


data class TidalTrack(
    val id: Long,
    val title: String,
    val album: TidalAlbum?,
    val artists: List<TidalArtist>?,
    val duration: Int? = null,
    val audioQuality: String? = null,
    val audioModes: List<String>? = null,
    val mediaMetadata: TidalMediaMetadata? = null
)

data class TidalAlbum(
    @SerializedName("id", alternate = ["uuid"]) val id: Long,
    val title: String,
    val cover: String?,
    val artist: TidalArtist? = null,
    val audioQuality: String? = null,
    val audioModes: List<String>? = null,
    val mediaMetadata: TidalMediaMetadata? = null
)

data class TidalMediaMetadata(
    val tags: List<String>? = null
)

data class TidalArtist(
    val id: Long,
    val name: String,
    val picture: String?
)

data class TidalItemsV2<T>(
    val content: List<TidalV2ContentItem<T>>
)

data class TidalV2ContentItem<T>(
    val item: T
)

data class TidalItems<T>(
    val limit: Int,
    val offset: Int,
    val totalNumberOfItems: Int,
    val items: List<T>
)


data class TidalPlaylist(
    @SerializedName("uuid", alternate = ["id"]) val uuid: String? = null,
    val title: String? = null,
    val numberOfTracks: Int? = null,
    val description: String? = null,
    @SerializedName("image") val cover: String? = null,
    val squareImage: String? = null,
    val imageUuid: String? = null
)

data class TidalV2Playlist(
    @SerializedName("uuid", alternate = ["id"]) val uuid: String,
    val title: String? = null,
    val image: String? = null,
    val imageUuid: String? = null,
    val numberOfTracks: Int? = null,
    val creator: TidalCreator? = null,
    val type: String? = null,
    val description: String? = null,
    val images: List<TidalV2Image>? = null
)

data class TidalV2Image(
    val url: String? = null,
    val width: Int? = null,
    val height: Int? = null
)

data class TidalCreator(
    val id: Long,
    val name: String
)

data class TidalFolder(
    @SerializedName("uuid", alternate = ["id"]) val uuid: String,
    @SerializedName("name", alternate = ["title"]) val name: String,
    val numberOfItems: Int = 0
)

data class TidalFolderItem(
    @SerializedName("type", alternate = ["itemType"]) val type: String? = null,
    @SerializedName("data") val data: com.google.gson.JsonElement? = null
) {
    val folder: TidalFolder?
        get() = try {
            com.google.gson.Gson().fromJson(data, TidalFolder::class.java)
        } catch (e: Exception) { null }

    val playlist: TidalV2Playlist?
        get() = try {
            com.google.gson.Gson().fromJson(data, TidalV2Playlist::class.java)
        } catch (e: Exception) { null }
}

data class PlaylistResponse(
    val items: List<TidalPlaylist>
)



data class TidalSearchResponse(
    val tracks: TidalItems<TidalTrack>?,
    val albums: TidalItems<TidalAlbum>?,
    val playlists: TidalItems<TidalPlaylist>?,
    val artists: TidalItems<TidalArtist>?
)

data class SessionResponse(
    val userId: Long,
    val countryCode: String?
)


fun String.toTidalImageUrl(size: Int = 640): String {
    if (this.isEmpty() || this.contains("http")) return this
    val cleanUuid = this.substringBefore(".")
    val path = cleanUuid.replace("-", "/")
    return "https://resources.tidal.com/images/$path/${size}x${size}.jpg"
}


fun TidalPlaylist.toV2(): TidalV2Playlist = TidalV2Playlist(
    uuid = this.uuid ?: "",
    title = this.title ?: "Sem Título",
    image = this.imageUuid ?: this.squareImage ?: this.cover,
    imageUuid = this.imageUuid,
    numberOfTracks = this.numberOfTracks,
    creator = null,
    type = "UNKNOWN"
)

fun TidalV2Playlist.toV1(): TidalPlaylist = TidalPlaylist(
    uuid = this.uuid,
    title = this.title,
    numberOfTracks = this.numberOfTracks,
    squareImage = this.image,
    cover = this.image
)

interface TidalApiService {
    @GET("search")
    suspend fun search(
        @Header("Authorization") token: String,
        @Query("query") query: String,
        @Query("types") types: String = "TRACKS,ALBUMS,PLAYLISTS,ARTISTS",
        @Query("limit") limit: Int = 25,
        @Query("countryCode") countryCode: String = "BR"
    ): Response<TidalSearchResponse>

    @GET("tracks/{trackId}")
    suspend fun getTrack(
        @Header("Authorization") token: String,
        @Path("trackId") trackId: Long,
        @Query("countryCode") countryCode: String = "BR"
    ): Response<TidalTrack>

    @GET("albums/{albumId}/items")
    suspend fun getAlbumTracks(
        @Header("Authorization") token: String,
        @Path("albumId") albumId: Long,
        @Query("countryCode") countryCode: String = "BR"
    ): Response<TidalItems<TidalTrack>>

    @GET("me/playlists")
    suspend fun getMyPlaylists(
        @Header("Authorization") token: String,
        @Query("countryCode") countryCode: String = "BR",
        @Query("limit") limit: Int = 50
    ): Response<PlaylistResponse>

    @GET("me/favorites/albums")
    suspend fun getFavoriteAlbums(
        @Header("Authorization") token: String,
        @Query("countryCode") countryCode: String = "BR",
        @Query("limit") limit: Int = 100
    ): Response<TidalItems<TidalAlbum>>

    @GET("artists/{artistId}")
    suspend fun getArtist(
        @Header("Authorization") token: String,
        @Path("artistId") artistId: Long,
        @Query("countryCode") countryCode: String = "BR"
    ): Response<TidalArtist>

    @GET("artists/{artistId}/albums")
    suspend fun getArtistAlbums(
        @Header("Authorization") token: String,
        @Path("artistId") artistId: Long,
        @Query("filter") filter: String? = null,
        @Query("countryCode") countryCode: String = "BR",
        @Query("limit") limit: Int = 50
    ): Response<TidalItems<TidalAlbum>>

    @GET("artists/{artistId}/playlists")
    suspend fun getArtistPlaylists(
        @Header("Authorization") token: String,
        @Path("artistId") artistId: Long,
        @Query("countryCode") countryCode: String = "BR",
        @Query("limit") limit: Int = 50
    ): Response<TidalItems<TidalPlaylist>>

    @GET("playlists/{playlistId}/items")
    suspend fun getPlaylistItems(
        @Header("Authorization") token: String,
        @Path("playlistId") playlistId: String,
        @Query("countryCode") countryCode: String = "BR",
        @Query("limit") limit: Int = 100
    ): Response<TidalItems<TidalTrack>>

    @DELETE("playlists/{playlistId}/items/{index}")
    suspend fun removePlaylistItem(
        @Header("Authorization") token: String,
        @Header("If-None-Match") etag: String,
        @Path("playlistId") playlistId: String,
        @Path("index") itemIndex: Int,
        @Query("countryCode") countryCode: String = "BR"
    ): Response<Void>

    @GET("tracks/{trackId}/playbackinfo")
    suspend fun getPlaybackInfo(
        @Header("Authorization") token: String,
        @Path("trackId") trackId: Long,
        @Query("audioquality") quality: String = "HI_RES",
        @Query("playbackmode") mode: String = "STREAM",
        @Query("assetpresentation") presentation: String = "FULL",
        @Query("countryCode") countryCode: String = "BR",
        @Query("immersiveAudio") immersiveAudio: String? = null
    ): Response<TidalPlaybackInfo>
}


fun logTidalManifest(manifest: TidalManifest?) {
    if (manifest != null) {
    }
}

data class TidalPlaybackInfo(
    val trackId: Long,
    val assetPresentation: String?,
    val audioQuality: String?,
    val manifest: String?,
    val manifestMimeType: String?,
    val url: String?
)

data class TidalManifest(
    val mimeType: String?,
    val codec: String?,
    val encryptionType: String?,
    val sampleRate: Int?,
    val urls: List<String>?
)




class TidalAuthManager(private val context: Context) {
    private val client = OkHttpClient.Builder()
        .addInterceptor { chain ->

            val request = chain.request().newBuilder()
                .header("Cache-Control", "no-cache, no-store")
                .build()
            chain.proceed(request)
        }
        .build()
    private val gson = Gson()

    fun decodeManifest(manifestBase64: String?): TidalManifest? {
        if (manifestBase64 == null) return null
        return try {
            val decodedBytes = android.util.Base64.decode(manifestBase64, android.util.Base64.DEFAULT)
            val jsonString = String(decodedBytes, Charsets.UTF_8)


            val manifest = if (jsonString.trim().startsWith("{")) {
                gson.fromJson(jsonString, TidalManifest::class.java)
            } else {
                TidalManifest(mimeType = null, codec = null, encryptionType = null, sampleRate = null, urls = listOf(jsonString.trim()))
            }
            logTidalManifest(manifest)
            manifest
        } catch (e: Exception) {
            Log.e("TidalAuth", "Erro ao decodificar manifesto: ${e.message}")
            null
        }
    }

    private fun getEncryptedPrefs(): android.content.SharedPreferences? {
        val fileName = "tidal_auth_prefs"
        return try {
            val masterKey = androidx.security.crypto.MasterKey.Builder(context)
                .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                .build()

            androidx.security.crypto.EncryptedSharedPreferences.create(
                context,
                fileName,
                masterKey,
                androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Log.e("TidalAuth", "Erro crítico no Keystore: ${e.message}. Tentando auto-recuperação...")
            try {
                context.deleteSharedPreferences(fileName)
                val masterKey = androidx.security.crypto.MasterKey.Builder(context)
                    .setKeyScheme(androidx.security.crypto.MasterKey.KeyScheme.AES256_GCM)
                    .build()
                androidx.security.crypto.EncryptedSharedPreferences.create(
                    context,
                    fileName,
                    masterKey,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    androidx.security.crypto.EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            } catch (e2: Exception) {
                Log.e("TidalAuth", "Falha total na auto-recuperação do Tidal Keystore: ${e2.message}")
                null
            }
        }
    }

    private val prefs = getEncryptedPrefs() ?: context.getSharedPreferences("tidal_auth_fallback", Context.MODE_PRIVATE)

    private val retrofit = retrofit2.Retrofit.Builder()
        .baseUrl("https://api.tidal.com/v1/")
        .client(client)
        .addConverterFactory(retrofit2.converter.gson.GsonConverterFactory.create(gson))
        .build()

    val apiService: TidalApiService = retrofit.create(TidalApiService::class.java)
    val repository: TidalRepository = TidalRepository(apiService)

    companion object {
        val CLIENT_ID = BuildConfig.TIDAL_CLIENT_ID
        val CLIENT_SECRET = BuildConfig.TIDAL_CLIENT_SECRET
        private const val TAG = "TidalAuth"
    }

    fun getDeviceCode(onResult: (DeviceCodeResponse?) -> Unit) {
        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("scope", "r_usr w_usr w_sub user_library user_playlists")
            .build()

        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/device_authorization")
            .post(formBody)
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Device Code Network Failure: ${e.message}", e)
                onResult(null)
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {
                        val parsed = gson.fromJson(body, DeviceCodeResponse::class.java) as DeviceCodeResponse
                        onResult(parsed)
                    } catch (e: Exception) {
                        Log.e(TAG, "Gson Parsing Error: ${e.message}", e)
                        onResult(null)
                    }
                } else {
                    Log.e(TAG, "Device Code API Error: ${response.code} - Body: $body")
                    onResult(null)
                }
            }
        })
    }

    suspend fun getDeviceCodeSuspend(): DeviceCodeResponse? = withContext(Dispatchers.IO) {
        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("scope", "r_usr w_usr w_sub user_library user_playlists")
            .build()

        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/device_authorization")
            .post(formBody)
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .build()

        try {
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (response.isSuccessful && body != null) {
                gson.fromJson(body, DeviceCodeResponse::class.java)
            } else {
                Log.e(TAG, "Device Code API Error: ${response.code} - Body: $body")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Device Code Error: ${e.message}", e)
            null
        }
    }

    suspend fun checkAuthorizationSuspend(deviceCode: String): Pair<TokenResponse?, String?> = withContext(Dispatchers.IO) {
        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("client_secret", CLIENT_SECRET)
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .add("scope", "r_usr w_usr w_sub user_library user_playlists")
            .build()

        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/token")
            .post(formBody)
            .build()

        try {
            val response = client.newCall(request).execute()
            val body = response.body?.string()

            if (response.isSuccessful && body != null) {
                val tokenData = gson.fromJson(body, TokenResponse::class.java)
                saveTokens(tokenData)
                Pair(tokenData, null)
            } else if (response.code == 400 && body?.contains("authorization_pending") == true) {
                Pair(null, "pending")
            } else if (response.code == 400 && body?.contains("slow_down") == true) {
                Pair(null, "slow_down")
            } else if (response.code == 401 && body?.contains("expired_token") == true) {
                Pair(null, "expired")
            } else {
                Log.e(TAG, "Token Error Response: ${response.code} - $body")
                Pair(null, "failed")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Token Network Failure: ${e.message}", e)
            Pair(null, "network_error")
        }
    }

    fun checkAuthorization(deviceCode: String, onResult: (TokenResponse?, String?) -> Unit) {
        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("client_secret", CLIENT_SECRET)
            .add("device_code", deviceCode)
            .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
            .add("scope", "r_usr w_usr w_sub user_library user_playlists")
            .build()

        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/token")
            .post(formBody)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Token Network Failure: ${e.message}", e)
                onResult(null, "network_error")
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()

                if (response.isSuccessful && body != null) {
                    val tokenData = gson.fromJson(body, TokenResponse::class.java) as TokenResponse
                    saveTokens(tokenData)
                    onResult(tokenData, null)
                } else if (response.code == 400 && body?.contains("authorization_pending") == true) {
                    onResult(null, "pending")
                } else {
                    Log.e(TAG, "Token Error Response: ${response.code} - $body")
                    onResult(null, "failed")
                }
            }
        })
    }

    fun refreshAccessToken(onResult: (String?) -> Unit) {
        val refreshToken = prefs.getString("refresh_token", null) ?: return onResult(null)

        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .add("scope", "r_usr w_usr w_sub user_library user_playlists")
            .build()

        val credentials = Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)

        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/token")
            .post(formBody)
            .addHeader("Authorization", "Basic $credentials")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onResult(null)
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    val tokenData = gson.fromJson(body, TokenResponse::class.java) as TokenResponse
                    saveTokens(tokenData)
                    onResult(tokenData.access_token)
                } else {
                    onResult(null)
                }
            }
        })
    }

    fun fetchSession(onResult: (SessionResponse?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val request = Request.Builder()
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .addHeader("User-Agent", "TIDAL/2.111.0 (Android; FireTV)")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Fetch Session Failure", e)
                onResult(null)
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {
                        val session = gson.fromJson(body, SessionResponse::class.java) as SessionResponse
                        if (session.userId != 0L) {
                            prefs.edit()
                                .putLong("user_id", session.userId)
                                .putString("country_code", session.countryCode ?: "BR")
                                .apply()
                            onResult(session)
                        } else onResult(null)
                    } catch (e: Exception) {
                        Log.e(TAG, "Parsing Session Error", e)
                        onResult(null)
                    }
                } else onResult(null)
            }
        })
    }

    private fun saveTokens(tokenData: TokenResponse) {
        val expirationTime = System.currentTimeMillis() + (tokenData.expires_in * 1000)
        val userId = tokenData.user_id
        val countryCode = tokenData.user?.countryCode ?: "BR"


        prefs.edit()
            .putString("access_token", tokenData.access_token)
            .putString("refresh_token", tokenData.refresh_token ?: prefs.getString("refresh_token", null))
            .putLong("expires_at", expirationTime)
            .putLong("user_id", userId)
            .putString("country_code", countryCode)
            .commit()
    }

    fun getAccessToken(): String? {
        val token = prefs.getString("access_token", null)
        val expiresAt = prefs.getLong("expires_at", 0)


        if (token != null && System.currentTimeMillis() < (expiresAt - 300000)) {
            return token
        }

        return null
    }




    suspend fun getValidAccessToken(): String? = withContext(Dispatchers.IO) {
        val currentToken = getAccessToken()
        if (currentToken != null) return@withContext currentToken

        val refreshToken = prefs.getString("refresh_token", null)
        if (refreshToken == null) {
            Log.w(TAG, "Refresh Token ausente. Necessário novo login.")
            return@withContext null
        }

        val formBody = FormBody.Builder()
            .add("client_id", CLIENT_ID)
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .build()

        val credentials = Base64.encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray(), Base64.NO_WRAP)
        val request = Request.Builder()
            .url("https://auth.tidal.com/v1/oauth2/token")
            .post(formBody)
            .addHeader("Authorization", "Basic $credentials")
            .build()

        try {
            val response = client.newCall(request).execute()
            val body = response.body?.string()
            if (response.isSuccessful && body != null) {
                val tokenData = gson.fromJson(body, TokenResponse::class.java)
                saveTokens(tokenData)
                tokenData.access_token
            } else {
                Log.e(TAG, "Falha ao renovar token: ${response.code} - $body")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Erro de rede na renovação: ${e.message}")
            null
        }
    }

    fun logout() {
        prefs.edit().clear().apply()
    }

    fun isLoggedIn(): Boolean {
        return getAccessToken() != null || prefs.getString("refresh_token", null) != null
    }

    fun fetchUserData(onResult: (TidalUser?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val userId = prefs.getLong("user_id", 0)
        val countryCode = prefs.getString("country_code", "BR")

        if (userId == 0L) {
            fetchSession { session ->
                if (session != null) fetchUserData(onResult)
                else onResult(null)
            }
            return
        }

        val url = "https://api.tidal.com/v1/users/$userId?countryCode=$countryCode"
        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .addHeader("User-Agent", "TIDAL/2.111.0 (Android; FireTV)")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Fetch User Error", e)
                onResult(null)
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()

                if (response.isSuccessful && body != null) {
                    try {
                        val user = gson.fromJson(body, TidalUser::class.java) as TidalUser
                        if (user.userId != 0L) {
                            prefs.edit()
                                .putLong("user_id", user.userId)
                                .putString("country_code", user.countryCode ?: countryCode)
                                .apply()
                        }
                        onResult(user)
                    } catch (e: Exception) {
                        Log.e(TAG, "Parsing User Error", e)
                        onResult(null)
                    }
                } else if (response.code == 401) {
                    refreshAccessToken { newToken ->
                        if (newToken != null) fetchUserData(onResult)
                        else onResult(null)
                    }
                } else {
                    onResult(null)
                }
            }
        })
    }

    fun fetchUserPlaylists(onResult: (List<TidalPlaylist>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val userId = prefs.getLong("user_id", 0)
        val countryCode = prefs.getString("country_code", "BR")

        val playlists = mutableListOf<TidalPlaylist>()
        val endpoints = mutableListOf<String>()

        if (userId != 0L) {
            endpoints.add("https://api.tidal.com/v1/users/$userId/playlists?countryCode=$countryCode&limit=100")
            endpoints.add("https://api.tidal.com/v1/users/$userId/favorites/playlists?countryCode=$countryCode&limit=100")
        }
        endpoints.add("https://api.tidal.com/v1/me/playlists?countryCode=$countryCode&limit=100")

        var pendingRequests = endpoints.size

        val handleCallback = { list: List<TidalPlaylist>? ->
            synchronized(playlists) {
                if (list != null) playlists.addAll(list)
                pendingRequests--
                if (pendingRequests <= 0) {

                    onResult(playlists.distinctBy { it.uuid ?: it.title })
                }
            }
        }

        endpoints.forEach { url ->
            val request = Request.Builder().url(url)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Tidal-Token", CLIENT_ID)
                .build()

            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = handleCallback(null)
                override fun onResponse(call: Call, response: okhttp3.Response) {
                    val body = response.body?.string()
                    if (response.isSuccessful && body != null) {
                        try {
                            val res = gson.fromJson(body, PlaylistResponse::class.java) as PlaylistResponse
                            handleCallback(res.items)
                        } catch (e: Exception) { handleCallback(null) }
                    } else handleCallback(null)
                }
            })
        }
    }

    fun fetchFavoriteAlbums(onResult: (List<TidalAlbum>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val userId = prefs.getLong("user_id", 0)
        val countryCode = prefs.getString("country_code", "BR")


        val url = if (userId != 0L) {
            "https://api.tidal.com/v1/users/$userId/favorites/albums?countryCode=$countryCode&limit=100"
        } else {
            "https://api.tidal.com/v1/me/favorites/albums?countryCode=$countryCode&limit=100"
        }


        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e("TidalAuth", "Erro na rede para álbuns favoritos", e)
                onResult(null)
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {

                        val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalFavoriteAlbumEnvelop>>() {}.type
                        val res = gson.fromJson(body, type) as TidalItems<TidalFavoriteAlbumEnvelop>
                        onResult(res.items.map { it.item })
                    } catch (e: Exception) {
                        try {

                            val alternateType = object : com.google.gson.reflect.TypeToken<TidalItems<TidalAlbum>>() {}.type
                            val res = gson.fromJson(body, alternateType) as TidalItems<TidalAlbum>
                            onResult(res.items)
                        } catch (e2: Exception) {
                            Log.e("TidalAuth", "Erro parsing álbuns favoritos: ${e2.message}")
                            onResult(null)
                        }
                    }
                } else {
                    Log.e("TidalAuth", "Tidal API Error (Fav Albums): ${response.code} - $body")
                    onResult(null)
                }
            }
        })
    }

    fun fetchCollectionItems(folderId: String = "root", onResult: (List<TidalFolderItem>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR")


        val url = "https://api.tidal.com/v2/my-collection/playlists?folderId=$folderId&countryCode=$countryCode&limit=50"


        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .addHeader("User-Agent", "TIDAL/2.111.0 (Android; FireTV)")
            .addHeader("x-tidal-device-type", "TV")
            .addHeader("Accept", "application/vnd.tidal.v1+json")
            .addHeader("Content-Type", "application/vnd.tidal.v1+json")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e("TidalAuth", "Erro na rede para coleção v2", e)
                onResult(null)
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {

                        val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalFolderItem>>() {}.type
                        val res = gson.fromJson(body, type) as TidalItems<TidalFolderItem>
                        onResult(res.items)
                    } catch (e: Exception) {
                        Log.e("TidalAuth", "Erro parsing coleção v2: ${e.message}")


                        try {
                            val listType = object : com.google.gson.reflect.TypeToken<List<TidalFolderItem>>() {}.type
                            val list = gson.fromJson(body, listType) as List<TidalFolderItem>
                            onResult(list)
                        } catch (e2: Exception) {
                            onResult(null)
                        }
                    }
                } else {
                    Log.e("TidalAuth", "Tidal v2 API Error: ${response.code} - $body")
                    onResult(null)
                }
            }
        })
    }

    fun fetchMyCollectionPlaylists(onResult: (List<TidalV2Playlist>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR")


        val url = "https://api.tidal.com/v2/my-collection/playlists?countryCode=$countryCode&limit=50"


        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .addHeader("User-Agent", "TIDAL/2.111.0 (Android; FireTV)")
            .addHeader("x-tidal-device-type", "TV")
            .addHeader("Accept", "application/vnd.tidal.v1+json")
            .addHeader("Content-Type", "application/vnd.tidal.v1+json")
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e("TidalAuth", "Erro na rede para coleção de playlists v2", e)
                onResult(null)
            }
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {

                        val itemsType = object : com.google.gson.reflect.TypeToken<TidalItems<TidalFolderItem>>() {}.type
                        val resItems = gson.fromJson(body, itemsType) as TidalItems<TidalFolderItem>
                        val playlistList = resItems.items.mapNotNull {
                            if (it.type == "PLAYLIST") it.playlist else null
                        }

                        if (playlistList.isNotEmpty()) {
                             onResult(playlistList)
                             return
                        }


                        val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalV2Playlist>>() {}.type
                        val res = gson.fromJson(body, type) as TidalItems<TidalV2Playlist>
                        onResult(res.items)
                    } catch (e: Exception) {
                        Log.e("TidalAuth", "Erro parsing playlists v2: ${e.message}")
                        onResult(null)
                    }
                } else {
                    Log.e("TidalAuth", "Tidal v2 Playlist API Error: ${response.code} - $body")
                    onResult(null)
                }
            }
        })
    }

    fun fetchMyPlaylistsV1(onResult: (List<TidalV2Playlist>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val userId = prefs.getLong("user_id", 0)
        val countryCode = prefs.getString("country_code", "BR")

        if (userId == 0L) return onResult(null)

        val createdUrl = "https://api.tidal.com/v1/users/$userId/playlists?countryCode=$countryCode&limit=100"
        val favoritesUrl = "https://api.tidal.com/v1/users/$userId/favorites/playlists?countryCode=$countryCode&limit=100"

        fun fetchUrl(url: String, callback: (List<TidalPlaylist>?) -> Unit) {
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Tidal-Token", CLIENT_ID)
                .addHeader("User-Agent", "TIDAL/2.111.0 (Android; FireTV)")
                .build()

            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = callback(null)
                override fun onResponse(call: Call, response: okhttp3.Response) {
                    val body = response.body?.string()
                    if (response.isSuccessful && body != null) {
                        try {
                            if (body.contains("\"item\":{")) {
                                val favType = object : com.google.gson.reflect.TypeToken<TidalItems<TidalFavoritePlaylistEnvelop>>() {}.type
                                val favRes = gson.fromJson(body, favType) as TidalItems<TidalFavoritePlaylistEnvelop>
                                callback(favRes.items.map { it.item })
                            } else {
                                val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalPlaylist>>() {}.type
                                val res = gson.fromJson(body, type) as TidalItems<TidalPlaylist>
                                callback(res.items)
                            }
                        } catch (e: Exception) {
                            Log.e("TidalAuth", "Erro parsing playlists v1: ${e.message}")
                            callback(null)
                        }
                    } else {
                        Log.e("TidalAuth", "v1 Playlist Error: ${response.code} - $body")
                        callback(null)
                    }
                }
            })
        }

        fetchUrl(createdUrl) { created ->
            fetchUrl(favoritesUrl) { favorited ->
                val all = mutableListOf<TidalPlaylist>()
                created?.let { all.addAll(it) }
                favorited?.let { all.addAll(it) }

                if (all.isEmpty()) onResult(null)
                else onResult(all.distinctBy { it.uuid }.map { it.toV2() })
            }
        }
    }


    fun fetchArtistAlbums(artistId: Long, filter: String? = null, onResult: (List<TidalAlbum>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR") ?: "BR"

        val url = if (filter != null) {
            "https://api.tidal.com/v1/artists/$artistId/albums?filter=$filter&countryCode=$countryCode&limit=50"
        } else {
            "https://api.tidal.com/v1/artists/$artistId/albums?countryCode=$countryCode&limit=50"
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .addHeader("X-Tidal-Token", CLIENT_ID)
            .build()

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = onResult(null)
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {
                        val res = gson.fromJson(body, TidalItems::class.java) as TidalItems<TidalAlbum>


                        val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalAlbum>>() {}.type
                        val fixedRes = gson.fromJson(body, type) as TidalItems<TidalAlbum>
                        onResult(fixedRes.items)
                    } catch (e: Exception) { onResult(null) }
                } else onResult(null)
            }
        })
    }

    fun fetchArtistPlaylists(artistId: Long, onResult: (List<TidalPlaylist>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR") ?: "BR"
        val url = "https://api.tidal.com/v1/artists/$artistId/playlists?countryCode=$countryCode&limit=50"

        val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = onResult(null)
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalPlaylist>>() {}.type
                    val res = gson.fromJson(body, type) as TidalItems<TidalPlaylist>
                    onResult(res.items)
                } else onResult(null)
            }
        })
    }

    fun fetchAlbumTracks(albumId: Long, onResult: (List<TidalTrack>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR") ?: "BR"
        val url = "https://api.tidal.com/v1/albums/$albumId/items?countryCode=$countryCode&limit=100"

        val request = Request.Builder().url(url).addHeader("Authorization", "Bearer $token").build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = onResult(null)
            override fun onResponse(call: Call, response: okhttp3.Response) {
                val body = response.body?.string()
                if (response.isSuccessful && body != null) {
                    try {
                        val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalTrackEnvelop>>() {}.type
                        val res = gson.fromJson(body, type) as TidalItems<TidalTrackEnvelop>
                        onResult(res.items.map { it.item })
                    } catch (e: Exception) {
                        try {
                            val altType = object : com.google.gson.reflect.TypeToken<TidalItems<TidalTrack>>() {}.type
                            val altRes = gson.fromJson(body, altType) as TidalItems<TidalTrack>
                            onResult(altRes.items)
                        } catch (e2: Exception) { onResult(null) }
                    }
                } else onResult(null)
            }
        })
    }

    fun fetchPlaylistTracks(playlistId: String, onResult: (List<TidalTrack>?) -> Unit) {
        val token = getAccessToken() ?: return onResult(null)
        val countryCode = prefs.getString("country_code", "BR") ?: "BR"


        Thread {
            try {

                val req1 = Request.Builder()
                    .url("https://api.tidal.com/v2/playlists/$playlistId?countryCode=$countryCode&locale=pt_BR")
                    .addHeader("Authorization", "Bearer $token")
                    .build()
                val res1 = client.newCall(req1).execute()
            } catch (e: Exception) {
                android.util.Log.e("TidalDiag", "Erro na investigação: ${e.message}")
            }
        }.start()



        val allTracks = mutableListOf<TidalTrack>()
        var offset = 0
        val limit = 100

        fun fetchPage() {

            val locale = "pt_BR"
            val url = "https://api.tidal.com/v2/playlists/$playlistId/items?countryCode=$countryCode&locale=$locale&limit=$limit&offset=$offset&_=${System.currentTimeMillis()}"
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer $token")
                .addHeader("Cache-Control", "no-cache")
                .addHeader("Pragma", "no-cache")
                .build()
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    android.util.Log.e("TidalDiag", "fetchPage falhou: ${e.message}")
                    onResult(if (allTracks.isEmpty()) null else allTracks)
                }
                override fun onResponse(call: Call, response: okhttp3.Response) {
                    val body = response.body?.string()
                    if (!response.isSuccessful || body == null) {
                        return onResult(if (allTracks.isEmpty()) null else allTracks)
                    }
                    try {
                        val tracks: List<TidalTrack> = try {

                            val typeV2 = object : com.google.gson.reflect.TypeToken<TidalItemsV2<TidalTrack>>() {}.type
                            val resV2 = gson.fromJson(body, typeV2) as TidalItemsV2<TidalTrack>
                            resV2.content.map { it.item }
                        } catch (e: Exception) {
                            try {

                                val type = object : com.google.gson.reflect.TypeToken<TidalItems<TidalTrackEnvelop>>() {}.type
                                val res = gson.fromJson(body, type) as TidalItems<TidalTrackEnvelop>
                                res.items.map { it.item }
                            } catch (e2: Exception) {

                                val altType = object : com.google.gson.reflect.TypeToken<TidalItems<TidalTrack>>() {}.type
                                (gson.fromJson(body, altType) as TidalItems<TidalTrack>).items
                            }
                        }

                        allTracks.addAll(tracks)


                        if (tracks.size == limit && offset < 500) {
                            offset += limit
                            fetchPage()
                        } else {
                            onResult(allTracks)
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("TidalDiag", "fetchPage Parse Error: ${e.message}")
                        onResult(if (allTracks.isEmpty()) null else allTracks)
                    }
                }
            })
        }

        fetchPage()
    }

    fun removeTrackFromPlaylist(playlistId: String, trackIndex: Int, onResult: (Boolean) -> Unit) {
        val token = getAccessToken() ?: return onResult(false)
        val countryCode = prefs.getString("country_code", "BR") ?: "BR"


        val etagUrl = "https://api.tidal.com/v1/playlists/$playlistId?countryCode=$countryCode"
        val etagRequest = Request.Builder().url(etagUrl).addHeader("Authorization", "Bearer $token").build()

        client.newCall(etagRequest).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e("TidalDiag", "Erro ao buscar ETag da playlist: ${e.message}")
                onResult(false)
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                val etag = response.header("etag") ?: response.header("Etag")
                if (!response.isSuccessful || etag == null) {
                    Log.e("TidalDiag", "Falha ao obter ETag da playlist $playlistId: HTTP ${response.code}")
                    onResult(false)
                    return
                }



                val deleteUrl = "https://api.tidal.com/v1/playlists/$playlistId/items/$trackIndex"
                val deleteRequest = Request.Builder()
                    .url(deleteUrl)
                    .delete()
                    .addHeader("Authorization", "Bearer $token")
                    .addHeader("If-None-Match", etag)
                    .build()

                client.newCall(deleteRequest).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        Log.e("TidalDiag", "Erro de rede ao deletar faixa: ${e.message}")
                        onResult(false)
                    }

                    override fun onResponse(delCall: Call, delResponse: okhttp3.Response) {
                        if (delResponse.isSuccessful) {
                            onResult(true)
                        } else {
                            val errorBody = delResponse.body?.string()
                            Log.e("TidalDiag", "Falha ao deletar faixa: HTTP ${delResponse.code}. Body: $errorBody")
                            onResult(false)
                        }
                    }
                })
            }
        })
    }
}

data class TidalFavoriteAlbumEnvelop(
    val item: TidalAlbum
)

data class TidalFavoritePlaylistEnvelop(
    val item: TidalPlaylist
)

data class TidalTrackEnvelop(
    val item: TidalTrack
)
