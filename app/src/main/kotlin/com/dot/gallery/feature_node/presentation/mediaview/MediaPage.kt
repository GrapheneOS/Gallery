package com.dot.gallery.feature_node.presentation.mediaview

import android.os.Parcelable
import com.dot.gallery.feature_node.data.model.Media
import kotlinx.parcelize.Parcelize

/** A photo that gets another [definedTimestamp] can move in the list and to another group. */
@Parcelize
internal data class ShownMedia(
    val id: Long,
    val definedTimestamp: Long,
) : Parcelable

/**
 * The page of the viewer that shows a photo. [selectedMemberId] is null when the page shows the
 * photo without a selection.
 */
internal data class MediaPage(
    val index: Int,
    val selectedMemberId: Long?,
)

/** Returns null when [shownMedia] still has the same date in the new list or is missing there. */
internal fun findMovedMediaPage(
    shownMedia: ShownMedia,
    pagerItems: List<Media>,
    groups: Map<Long, List<Media>>,
): MediaPage? {
    val index = pagerItems.indexOfFirst { item ->
        item.id == shownMedia.id ||
                groups[item.id].orEmpty().any { member -> member.id == shownMedia.id }
    }
    val pagerItem = pagerItems.getOrNull(index) ?: return null
    val members = groups[pagerItem.id] ?: listOf(pagerItem)
    val media = members.find { member -> member.id == shownMedia.id } ?: pagerItem
    if (media.definedTimestamp == shownMedia.definedTimestamp) return null

    return MediaPage(
        index = index,
        // A page without a selection shows the first member of its group.
        selectedMemberId = media.id.takeIf { id -> id != members.firstOrNull()?.id },
    )
}
