package studio.camlink.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import studio.camlink.CamLinkApplication
import studio.camlink.data.GalleryPhoto

class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as CamLinkApplication).container

    private val _photos = MutableStateFlow<List<GalleryPhoto>>(emptyList())
    val photos = _photos.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    fun refresh() {
        if (_loading.value) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            runCatching { container.galleryRepository.recentPhotos() }
                .onSuccess { _photos.value = it }
                .onFailure { _error.value = it.message ?: "Could not read the gallery" }
            _loading.value = false
        }
    }

    fun delete(photo: GalleryPhoto) {
        viewModelScope.launch {
            val deleted = container.galleryRepository.delete(photo)
            if (deleted) {
                _photos.value = _photos.value.filterNot { it.id == photo.id }
            } else {
                _error.value = "The photo could not be deleted."
            }
        }
    }
}
