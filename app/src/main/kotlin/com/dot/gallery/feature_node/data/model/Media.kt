/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.feature_node.data.model

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Parcelable
import android.webkit.MimeTypeMap
import androidx.room.Entity
import com.dot.gallery.core.Constants
import com.dot.gallery.feature_node.data.util.UriSerializer
import com.dot.gallery.feature_node.data.util.getUri
import com.dot.gallery.feature_node.presentation.util.getDate
import java.io.File
import kotlin.random.Random
import kotlinx.parcelize.Parcelize
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Serialized polymorphically wherever a [Media] is persisted or passed between processes, keyed by
 * the serial name of the concrete case. The names are pinned to the package this type used to live
 * in so that payloads written by earlier versions still decode; they are a storage format and must
 * not be updated to follow the class.
 */
@Serializable
@Parcelize
sealed class Media : Parcelable {


    abstract val id: Long
    abstract val label: String
    abstract val path: String
    abstract val relativePath: String
    abstract val albumID: Long
    abstract val albumLabel: String
    abstract val timestamp: Long
    abstract val expiryTimestamp: Long?
    abstract val takenTimestamp: Long?
    abstract val fullDate: String
    abstract val mimeType: String
    abstract val favorite: Int
    abstract val trashed: Int
    abstract val size: Long
    abstract val duration: String?

    val definedTimestamp: Long
        get() = takenTimestamp?.div(1000) ?: timestamp

    val key: String
        get() = "{$id, ${try { getUri() } catch (_: Exception) { path} }, $definedTimestamp}"

    val idLessKey: String
        get() = "{${try { getUri() } catch (_: Exception) { path} }, $definedTimestamp}"

    @Serializable
    @SerialName("com.dot.gallery.feature_node.domain.model.Media.UriMedia")
    @Parcelize
    @Entity(tableName = "media", primaryKeys = ["id"])
    data class UriMedia(
        override val id: Long = 0,
        override val label: String,
        @Serializable(with = UriSerializer::class)
        val uri: Uri,
        override val path: String,
        override val relativePath: String,
        override val albumID: Long,
        override val albumLabel: String,
        override val timestamp: Long,
        override val expiryTimestamp: Long? = null,
        override val takenTimestamp: Long? = null,
        override val fullDate: String,
        override val mimeType: String,
        override val favorite: Int,
        override val trashed: Int,
        override val size: Long,
        override val duration: String? = null
    ) : Media()

    @Serializable
    @SerialName("com.dot.gallery.feature_node.domain.model.Media.ClassifiedMedia")
    @Parcelize
    @Entity(tableName = "classified_media", primaryKeys = ["id"])
    data class ClassifiedMedia(
        override val id: Long = 0,
        override val label: String,
        @Serializable(with = UriSerializer::class)
        val uri: Uri,
        override val path: String,
        override val relativePath: String,
        override val albumID: Long,
        override val albumLabel: String,
        override val timestamp: Long,
        override val expiryTimestamp: Long?,
        override val takenTimestamp: Long?,
        override val fullDate: String,
        override val mimeType: String,
        override val favorite: Int,
        override val trashed: Int,
        override val size: Long,
        override val duration: String?,
        val category: String?,
        val score: Float,
    ): Media()

    companion object {
        fun createFromUri(context: Context?, uri: Uri): UriMedia? {
            if (uri.path == null) return null
            val extension = uri.toString().substringAfterLast(".")
            var mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            var duration: String? = null
            var timestamp = 0L
            uri.path?.let { File(it) }?.let {
                timestamp = try {
                    it.lastModified()
                } catch (_: Exception) {
                    0L
                }
            }
            if (context != null) {
                try {
                    MediaMetadataRetriever().use { retriever ->
                        retriever.setDataSource(context, uri)
                        val hasVideo =
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                        val isVideo = "yes" == hasVideo
                        if (isVideo) {
                            duration =
                                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            if (timestamp == 0L) {
                                timestamp = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                                    ?.toLongOrNull()
                                    ?: 0L
                            }
                        }
                        val originMimeType =
                            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
                        if (mimeType == null) {
                            mimeType = if (isVideo) originMimeType else "image/*"
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            var formattedDate = ""
            if (timestamp != 0L) {
                formattedDate = timestamp.getDate(Constants.EXTENDED_DATE_FORMAT)
            }
            return UriMedia(
                id = Random(System.currentTimeMillis()).nextLong(-1000, 25600000),
                label = uri.toString().substringAfterLast("/"),
                uri = uri,
                path = uri.path.toString(),
                relativePath = uri.path.toString().substringBeforeLast("/"),
                albumID = -99L,
                albumLabel = "",
                timestamp = timestamp,
                fullDate = formattedDate,
                mimeType = mimeType ?: "null",
                duration = duration,
                favorite = 0,
                size = 0,
                trashed = 0
            )
        }
    }

}
