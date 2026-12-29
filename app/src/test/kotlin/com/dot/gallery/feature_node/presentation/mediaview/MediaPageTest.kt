package com.dot.gallery.feature_node.presentation.mediaview

import com.dot.gallery.feature_node.data.model.Media
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class MediaPageTest {

    private val single = media(mediaId = 1L)
    private val edited = media(mediaId = 2L)
    private val original = media(mediaId = 3L)
    private val pagerItems = listOf(single, original)
    private val groups = mapOf(3L to listOf(edited, original))

    @Test
    fun findMovedMediaPage_newDateWithoutGroup_returnsPageWithoutSelection() {
        assertEquals(
            MediaPage(index = 0, selectedMemberId = null),
            findPage(mediaId = 1L, timestamp = OLD_TIMESTAMP),
        )
    }

    @Test
    fun findMovedMediaPage_newDateAsFirstMemberOfGroup_returnsPageOfGroupWithoutSelection() {
        assertEquals(
            MediaPage(index = 1, selectedMemberId = null),
            findPage(mediaId = 2L, timestamp = OLD_TIMESTAMP),
        )
    }

    @Test
    fun findMovedMediaPage_newDateAsOtherMemberOfGroup_returnsPageOfGroupAndSelectsIt() {
        assertEquals(
            MediaPage(index = 1, selectedMemberId = 3L),
            findPage(mediaId = 3L, timestamp = OLD_TIMESTAMP),
        )
    }

    // An edited copy has joined the group: the page must go on to show its new first member.
    @Test
    fun findMovedMediaPage_sameDate_returnsNull() {
        assertNull(findPage(mediaId = 3L, timestamp = NEW_TIMESTAMP))
    }

    @Test
    fun findMovedMediaPage_photoNotInList_returnsNull() {
        assertNull(findPage(mediaId = 4L, timestamp = OLD_TIMESTAMP))
    }

    private fun findPage(mediaId: Long, timestamp: Long): MediaPage? {
        return findMovedMediaPage(
            shownMedia = ShownMedia(id = mediaId, definedTimestamp = timestamp),
            pagerItems = pagerItems,
            groups = groups,
        )
    }

    private fun media(mediaId: Long): Media {
        return mockk<Media> {
            every { id } returns mediaId
            every { definedTimestamp } returns NEW_TIMESTAMP
        }
    }

    private companion object {
        const val OLD_TIMESTAMP = 1_000L
        const val NEW_TIMESTAMP = 2_000L
    }
}
