package com.arkplayer.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.arkplayer.auth.TidalRepository
import com.arkplayer.auth.TidalSearchResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class TidalUiState {
    object Idle : TidalUiState()
    object Loading : TidalUiState()
    data class Success(val data: TidalSearchResponse?) : TidalUiState()
    data class Error(val message: String) : TidalUiState()
}

class TidalSearchViewModel(private val repository: TidalRepository) : ViewModel() {

    private val _uiState = MutableStateFlow<TidalUiState>(TidalUiState.Idle)
    val uiState: StateFlow<TidalUiState> = _uiState.asStateFlow()

    fun performSearch(token: String?, query: String) {
        if (token.isNullOrBlank() || query.isBlank()) return

        viewModelScope.launch {
            _uiState.value = TidalUiState.Loading
            try {
                val response = repository.searchContent(token, query)
                if (response.isSuccessful) {
                    _uiState.value = TidalUiState.Success(response.body())
                } else {
                    _uiState.value = TidalUiState.Error("Erro na API: ${response.code()}")
                }
            } catch (e: Exception) {
                _uiState.value = TidalUiState.Error(e.localizedMessage ?: "Erro desconhecido")
            }
        }
    }

    fun resetSearch() {
        _uiState.value = TidalUiState.Idle
    }
}
