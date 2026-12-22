package com.dot.gallery.feature_node.presentation.exif

import android.provider.MediaStore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dot.gallery.R
import com.dot.gallery.core.Constants
import com.dot.gallery.core.Constants.albumCellsList
import com.dot.gallery.core.Settings.Album.rememberAlbumGridSize
import com.dot.gallery.core.presentation.components.DragHandle
import com.dot.gallery.core.presentation.components.SecurityInfoSheet
import com.dot.gallery.feature_node.data.model.Album
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.data.util.AlbumDestinationPolicy
import com.dot.gallery.feature_node.domain.model.AlbumGroupWithAlbums
import com.dot.gallery.feature_node.domain.model.AlbumState
import com.dot.gallery.feature_node.presentation.albums.components.AlbumComponent
import com.dot.gallery.feature_node.presentation.albums.components.AlbumGroupComponent
import com.dot.gallery.feature_node.presentation.security.rememberBiometricState
import com.dot.gallery.feature_node.presentation.util.AppBottomSheetState
import com.dot.gallery.feature_node.presentation.util.launchWriteRequest
import com.dot.gallery.feature_node.presentation.util.printWarning
import com.dot.gallery.feature_node.presentation.util.rememberActivityResult
import com.dot.gallery.feature_node.presentation.util.rememberAppBottomSheetState
import com.dot.gallery.feature_node.presentation.util.rememberInitialSelection
import com.dot.gallery.feature_node.presentation.util.toastError
import com.dot.gallery.feature_node.presentation.util.writeRequest
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T: Media> MoveMediaSheet(
    sheetState: AppBottomSheetState,
    mediaList: List<T>,
    albumState: State<AlbumState>,
    onFinish: () -> Unit,
) {
    val viewModel: MoveMediaViewModel = hiltViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isSelecting = uiState is MoveMediaUiState.Selecting
    val context = LocalContext.current
    val toastError = toastError()

    val scope = rememberCoroutineScope()
    val selectedMedia = mediaList.rememberInitialSelection(isSheetVisible = sheetState.isVisible)
    val destinationPolicy = remember(selectedMedia) {
        AlbumDestinationPolicy(mediaList = selectedMedia)
    }

    val newAlbumSheetState = rememberAppBottomSheetState()
    val securitySheetState = rememberAppBottomSheetState()
    var pendingLockedAlbumPath by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val request = rememberActivityResult(
        onResultCanceled = viewModel::onMoveCancelled,
        onResultOk = viewModel::onWriteAccessGranted,
    )

    fun startMove(albumPath: String) {
        scope.launch(Dispatchers.Main) {
            if (selectedMedia.isEmpty()) {
                toastError.show()
                return@launch
            }

            val writeRequest = try {
                selectedMedia.writeRequest(contentResolver = context.contentResolver)
            } catch (exception: IllegalArgumentException) {
                printWarning("Unable to request write access: ${exception.message}")
                toastError.show()
                return@launch
            }

            viewModel.onWriteAccessRequested(
                mediaList = selectedMedia,
                destinationPath = albumPath,
            )
            request.launchWriteRequest(
                request = writeRequest,
                onGranted = viewModel::onWriteAccessGranted,
            )
        }
    }

    val biometricState = rememberBiometricState(
        title = stringResource(R.string.biometric_authentication),
        subtitle = stringResource(R.string.unlock_album_biometric_subtitle),
        onSuccess = {
            pendingLockedAlbumPath?.let { path ->
                startMove(path)
            }
            pendingLockedAlbumPath = null
        },
        onFailed = {
            pendingLockedAlbumPath = null
        }
    )

    LaunchedEffect(uiState::class) {
        when (uiState) {
            is MoveMediaUiState.Moving -> {
                sheetState.show()
            }

            MoveMediaUiState.Succeeded -> {
                context.contentResolver.notifyChange(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
                    null,
                )
                sheetState.dismiss()
                viewModel.onResultHandled()
                onFinish()
            }

            MoveMediaUiState.Failed -> {
                toastError.show()
                delay(1.seconds)
                sheetState.dismiss()
                viewModel.onResultHandled()
            }

            MoveMediaUiState.Selecting -> Unit
        }
    }

    if (sheetState.isVisible) {
        ModalBottomSheet(
            sheetState = sheetState.sheetState,
            onDismissRequest = {
                scope.launch {
                    when (uiState) {
                        // The move can start while the sheet is already sliding away.
                        // AppBottomSheetState still counts it as visible then, and its show() does
                        // nothing.
                        is MoveMediaUiState.Moving -> {
                            sheetState.sheetState.show()
                        }

                        MoveMediaUiState.Failed,
                        MoveMediaUiState.Selecting,
                        MoveMediaUiState.Succeeded,
                        -> {
                            viewModel.onMoveCancelled()
                            sheetState.hide()
                        }
                    }
                }
            },
            sheetGesturesEnabled = isSelecting,
            properties = ModalBottomSheetProperties(
                shouldDismissOnBackPress = isSelecting,
                shouldDismissOnClickOutside = isSelecting,
            ),
            // A tap on the handle closes the sheet even when its gestures are disabled.
            dragHandle = when {
                isSelecting -> {
                    { DragHandle() }
                }

                else -> null
            },
        ) {
            Column(
                modifier = Modifier
                    .wrapContentHeight()
                    .imePadding()
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.move_to_another_album),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .padding(24.dp)
                        .fillMaxWidth()
                )

                AnimatedVisibility(
                    visible = isSelecting,
                    enter = Constants.Animation.enterAnimation,
                    exit = Constants.Animation.exitAnimation
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        placeholder = { Text(stringResource(R.string.search_albums)) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = stringResource(R.string.search)
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = null
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp)
                    )
                }

                AnimatedVisibility(
                    visible = !isSelecting,
                    modifier = Modifier
                        .padding(32.dp)
                        .padding(bottom = 64.dp)
                        .navigationBarsPadding()
                        .size(128.dp)
                        .align(Alignment.CenterHorizontally),
                    enter = Constants.Animation.enterAnimation,
                    exit = Constants.Animation.exitAnimation
                ) {
                    CircularProgressIndicator(
                        progress = {
                            when (val state = uiState) {
                                is MoveMediaUiState.Moving -> state.progress
                                MoveMediaUiState.Succeeded -> 1f
                                MoveMediaUiState.Failed,
                                MoveMediaUiState.Selecting,
                                -> 0f
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                val albumSize by rememberAlbumGridSize()
                AnimatedVisibility(
                    visible = isSelecting,
                    enter = Constants.Animation.enterAnimation,
                    exit = Constants.Animation.exitAnimation
                ) {
                    val allGroups = albumState.value.albumGroups
                    val groupedAlbumIds = remember(allGroups) {
                        allGroups.flatMap { g -> g.albums.map { it.id } }.toSet()
                    }
                    val allUngroupedAlbums = remember(albumState.value.albums, groupedAlbumIds) {
                        albumState.value.albums.filter { it.id !in groupedAlbumIds }
                    }
                    var selectedGroup by remember { mutableStateOf<AlbumGroupWithAlbums?>(null) }
                    // Keep selectedGroup in sync with latest data
                    val liveSelectedGroup = selectedGroup?.let { sel ->
                        allGroups.find { it.group.id == sel.group.id }
                    }

                    val query = searchQuery.trim()
                    val filteredGroups = remember(allGroups, query) {
                        if (query.isEmpty()) allGroups
                        else allGroups.mapNotNull { g ->
                            val matched = g.albums.filter {
                                it.label.contains(other = query, ignoreCase = true)
                            }
                            if (matched.isNotEmpty()) g.copy(albums = matched)
                            else if (g.group.label.contains(other = query, ignoreCase = true)) g
                            else null
                        }
                    }
                    val filteredUngroupedAlbums = remember(allUngroupedAlbums, query) {
                        if (query.isEmpty()) allUngroupedAlbums
                        else allUngroupedAlbums.filter {
                            it.label.contains(other = query, ignoreCase = true)
                        }
                    }
                    val filteredGroupAlbums = remember(liveSelectedGroup, query) {
                        val albums = liveSelectedGroup?.albums ?: emptyList()
                        if (query.isEmpty()) albums
                        else albums.filter { it.label.contains(other = query, ignoreCase = true) }
                    }

                    LazyVerticalGrid(
                        state = rememberLazyGridState(),
                        modifier = Modifier.padding(horizontal = 8.dp),
                        columns = albumCellsList[albumSize],
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(
                            bottom = WindowInsets.navigationBars.getBottom(
                                LocalDensity.current
                            ).dp
                        )
                    ) {
                        if (liveSelectedGroup != null) {
                            // Group detail view
                            item(
                                span = { GridItemSpan(maxLineSpan) },
                                key = "group_back_header"
                            ) {
                                PickerGroupBackHeader(
                                    group = liveSelectedGroup,
                                    onBack = {
                                        selectedGroup = null
                                        searchQuery = ""
                                    }
                                )
                            }
                            items(
                                items = filteredGroupAlbums,
                                key = { item -> "group_album_${item.id}" }
                            ) { item ->
                                AlbumComponent(
                                    modifier = Modifier.animateItem(),
                                    album = item,
                                    isEnabled = destinationPolicy.canMoveTo(album = item),
                                    onItemClick = { album ->
                                        if (album.isLocked) {
                                            if (!biometricState.isSupported) {
                                                scope.launch { securitySheetState.show() }
                                            } else {
                                                pendingLockedAlbumPath = album.absolutePath
                                                biometricState.authenticate()
                                            }
                                        } else {
                                            startMove(album.absolutePath)
                                        }
                                    }
                                )
                            }
                        } else {
                            // Main view: New Album + groups + ungrouped albums
                            if (query.isEmpty()) {
                                item {
                                    AlbumComponent(
                                        album = Album.NewAlbum,
                                        isEnabled = destinationPolicy.canMoveToNewAlbum,
                                        onItemClick = {
                                            scope.launch(Dispatchers.Main) {
                                                newAlbumSheetState.show()
                                            }
                                        }
                                    )
                                }
                            }

                            items(
                                items = filteredGroups,
                                key = { group -> "group_${group.group.id}" }
                            ) { group ->
                                AlbumGroupComponent(
                                    modifier = Modifier.animateItem(),
                                    groupWithAlbums = group,
                                    onGroupClick = { selectedGroup = it }
                                )
                            }

                            items(
                                items = filteredUngroupedAlbums,
                                key = { item -> item.toString() }
                            ) { item ->
                                AlbumComponent(
                                    album = item,
                                    isEnabled = destinationPolicy.canMoveTo(album = item),
                                    onItemClick = { album ->
                                        if (album.isLocked) {
                                            if (!biometricState.isSupported) {
                                                scope.launch { securitySheetState.show() }
                                            } else {
                                                pendingLockedAlbumPath = album.absolutePath
                                                biometricState.authenticate()
                                            }
                                        } else {
                                            startMove(album.absolutePath)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    SecurityInfoSheet(sheetState = securitySheetState)

    AddAlbumSheet(
        sheetState = newAlbumSheetState,
        onFinish = { albumPath -> startMove(albumPath = albumPath) },
        onCancel = {
            if (newAlbumSheetState.isVisible) {
                scope.launch(Dispatchers.Main) {
                    newAlbumSheetState.hide()
                }
            }
        }
    )
}
