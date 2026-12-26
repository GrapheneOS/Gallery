/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature_node.presentation.mediaview.components.media

import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi as ExperimentalGlideImageComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.UnitTransformation
import com.bumptech.glide.load.resource.gif.GifDrawable
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.dot.gallery.R
import com.dot.gallery.core.Constants.DEFAULT_TOP_BAR_ANIMATION_DURATION
import com.dot.gallery.core.Settings
import com.dot.gallery.core.decoder.glide.galleryMediaSubsamplingImageGenerators
import com.dot.gallery.core.presentation.components.util.LocalBatteryStatus
import com.dot.gallery.core.presentation.components.util.ProvideBatteryStatus
import com.dot.gallery.core.presentation.components.util.swipe
import com.dot.gallery.feature_node.data.model.Media
import com.dot.gallery.feature_node.presentation.util.GlideInvalidation
import com.dot.gallery.feature_node.presentation.util.rememberFeedbackManager
import com.dot.gallery.feature_node.presentation.util.toGlideModel
import com.github.panpf.zoomimage.GlideZoomAsyncImage
import com.github.panpf.zoomimage.compose.glide.ExperimentalGlideComposeApi
import com.github.panpf.zoomimage.rememberGlideZoomState
import kotlinx.coroutines.delay

@OptIn(ExperimentalGlideImageComposeApi::class)
@Composable
fun <T: Media> BlurredMediaBackground(
    media: T,
    uiEnabled: Boolean,
) {
    ProvideBatteryStatus {
        val allowBlur by Settings.Misc.rememberAllowBlur()
        val isPowerSavingMode = LocalBatteryStatus.current.isPowerSavingMode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && allowBlur && !isPowerSavingMode) {
            val blurAlpha by animateFloatAsState(
                animationSpec = tween(DEFAULT_TOP_BAR_ANIMATION_DURATION),
                targetValue = if (uiEnabled) 0.7f else 0f,
                label = "blurAlpha"
            )
            GlideImage(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(blurAlpha)
                    .blur(100.dp),
                model = media.toGlideModel(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                requestBuilderTransform = {
                    it.dontTransform().override(600)
                        .signature(GlideInvalidation.signature(media))
                        .thumbnail(it.clone().dontTransform().sizeMultiplier(0.1f))
                }
            )
        }
    }
}

@OptIn(
    ExperimentalGlideComposeApi::class,
    ExperimentalGlideImageComposeApi::class,
)
/**
 * @param rotation the angle to display, in degrees.
 * @param onImageRotated called with the next angle on long press. The caller must feed it back
 *   through [rotation]; dropping it leaves the spin animation running.
 */
@Stable
@Composable
fun <T: Media> ZoomablePagerImage(
    modifier: Modifier = Modifier,
    media: T,
    uiEnabled: Boolean,
    rotationDisabled: Boolean,
    rotation: Int,
    onImageRotated: (newRotation: Int) -> Unit,
    onItemClick: () -> Unit,
    onSwipeDown: () -> Unit
) {
    val feedbackManager = rememberFeedbackManager()
    // Deliberately not saveable: a restored `true` would never be cleared and freeze the spin.
    var isRotating by remember(media) { mutableStateOf(false) }
    var loadFailed by rememberSaveable(media) { mutableStateOf(false) }
    var retryAttempt by rememberSaveable(media) { mutableIntStateOf(0) }
    val rotationAnimation by animateFloatAsState(
        targetValue = if (isRotating) 90f else 0f,
        label = "rotationAnimation"
    )
    val subsamplingImageGenerators = remember {
        galleryMediaSubsamplingImageGenerators()
    }
    val zoomState = rememberGlideZoomState(subsamplingImageGenerators = subsamplingImageGenerators)
    // The zoom state is not keyed by media, so grouped members share it. Drive it from [rotation]
    // on every change instead, otherwise one member keeps the angle of the one shown before it.
    LaunchedEffect(media, rotation) {
        if (isRotating) delay(350)
        zoomState.zoomable.rotate(rotation)
        isRotating = false
    }
    val requestListener = remember(media) {
        object : RequestListener<Drawable> {
            override fun onLoadFailed(
                exception: GlideException?,
                model: Any?,
                target: Target<Drawable>,
                isFirstResource: Boolean,
            ): Boolean {
                loadFailed = true
                return false
            }

            override fun onResourceReady(
                resource: Drawable,
                model: Any,
                target: Target<Drawable>?,
                dataSource: DataSource,
                isFirstResource: Boolean,
            ): Boolean {
                loadFailed = false
                return false
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        GlideZoomAsyncImage(
            zoomState = zoomState,
            model = media.toGlideModel(),
            modifier = Modifier
                .fillMaxSize()
                .swipe(
                    onSwipeDown = onSwipeDown
                )
                .graphicsLayer {
                    rotationZ = if (isRotating) rotationAnimation else 0f
                }
                .then(modifier),
            onTap = { onItemClick() },
            onLongPress = {
                if (!rotationDisabled) {
                    isRotating = true
                    feedbackManager.vibrate()
                    onImageRotated(rotation + 90)
                }
            },
            alignment = Alignment.Center,
            contentDescription = media.label,
            requestBuilderTransform = {
                // ZoomImage adds centerInside after this callback. Native animations need
                // an exact-class transformation so that bitmap conversion is never attempted.
                var builder = it
                    .transform(AnimatedImageDrawable::class.java, UnitTransformation.get())
                    .signature(GlideInvalidation.signature(obj = media, variant = retryAttempt))
                    .thumbnail(it.clone().dontTransform().sizeMultiplier(0.1f))
                    .addListener(requestListener)

                if (media.label.contains(".gif", ignoreCase = true)) {
                    builder = builder.decode(GifDrawable::class.java)
                }

                builder
            },
            scrollBar = null
        )

        if (loadFailed) {
            ImageLoadFailure(
                modifier = Modifier.align(Alignment.Center),
                onRetry = {
                    loadFailed = false
                    retryAttempt += 1
                },
            )
        }
    }
}

@Composable
internal fun ImageLoadFailure(
    modifier: Modifier = Modifier,
    message: String = stringResource(R.string.image_load_failed),
    messageColor: Color = MaterialTheme.colorScheme.onSurface,
    onRetry: () -> Unit,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = messageColor,
        )
        Button(onClick = onRetry) {
            Text(text = stringResource(R.string.retry))
        }
    }
}
