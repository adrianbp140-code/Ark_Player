package com.arkplayer.auth

import retrofit2.Response

class TidalRepository(private val apiService: TidalApiService) {
    suspend fun searchContent(token: String, query: String): Response<TidalSearchResponse> {
        val authHeader = if (token.startsWith("Bearer ")) token else "Bearer $token"
        return apiService.search(authHeader, query)
    }

    suspend fun getTrack(token: String, trackId: Long): Response<TidalTrack> {
        val authHeader = if (token.startsWith("Bearer ")) token else "Bearer $token"
        return apiService.getTrack(authHeader, trackId)
    }

    suspend fun getAlbumTracks(token: String, albumId: Long): Response<TidalItems<TidalTrack>> {
        val authHeader = if (token.startsWith("Bearer ")) token else "Bearer $token"
        return apiService.getAlbumTracks(authHeader, albumId)
    }

    suspend fun getPlaybackInfo(
        token: String,
        trackId: Long,
        quality: String = "HI_RES",
        immersiveAudio: String? = null
    ): Response<TidalPlaybackInfo> {
        val authHeader = if (token.startsWith("Bearer ")) token else "Bearer $token"
        return apiService.getPlaybackInfo(authHeader, trackId, quality, immersiveAudio = immersiveAudio)
    }
}
