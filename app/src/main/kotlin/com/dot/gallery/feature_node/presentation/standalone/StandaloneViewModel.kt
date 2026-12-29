/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature_node.presentation.standalone

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dot.gallery.core.MediaDistributor
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.repository.MediaRepository
import com.dot.gallery.feature_node.data.repository.MediaStoreUriRepository
import com.dot.gallery.feature_node.domain.model.AlbumState
import com.dot.gallery.feature_node.domain.model.MediaMetadataState
import com.dot.gallery.feature_node.domain.model.MediaState
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@HiltViewModel(assistedFactory = StandaloneViewModel.Factory::class)
class StandaloneViewModel @AssistedInject internal constructor(
    @param:ApplicationContext
    private val applicationContext: Context,
    private val repository: MediaRepository,
    private val mediaStoreUriRepository: MediaStoreUriRepository,
    distributor: MediaDistributor,
    @Assisted("reviewMode") private val reviewMode: Boolean,
    @Assisted("secureReviewMode") private val secureReviewMode: Boolean,
    @Assisted private val dataList: List<Uri>,
) : ViewModel() {

    @AssistedFactory
    interface Factory {
        fun create(
            @Assisted("reviewMode")
            reviewMode: Boolean,
            @Assisted("secureReviewMode")
            secureReviewMode: Boolean,
            dataList: List<Uri>,
        ): StandaloneViewModel
    }

    private val _mediaId = MutableStateFlow(-1L)
    val mediaId: StateFlow<Long> = _mediaId.asStateFlow()

    var mediaState = flow {
        val uris = mediaStoreUriRepository.replaceFileUris(uris = dataList)
        emitAll(getMediaState(uris = uris))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MediaState())

    val albumsState = distributor.albumsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AlbumState())

    val metadataState = distributor.metadataFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, MediaMetadataState())

    private fun getMediaState(uris: List<Uri>): Flow<MediaState<Media.UriMedia>> {
        val targetId = uris.firstOrNull()?.let { uri ->
            try { ContentUris.parseId(uri) } catch (_: NumberFormatException) { null }
        } ?: -1L

        return repository.getMediaListByUris(
            listOfUris = uris,
            reviewMode = reviewMode,
            onlyMatching = secureReviewMode,
        ).map {
            val data = it.data
            if (data != null) {
                _mediaId.value = if (targetId != -1L && data.any { m -> m.id == targetId }) {
                    targetId
                } else {
                    data.first().id
                }
                MediaState(media = data, isLoading = false)
            } else {
                mediaFromUris(uris = uris)
            }
        }
    }

    private fun mediaFromUris(uris: List<Uri>): MediaState<Media.UriMedia> {
        val mediaList = uris.mapNotNull { uri ->
            Media.createFromUri(applicationContext, uri)
        }
        return MediaState(media = mediaList, isLoading = false)
    }

}
