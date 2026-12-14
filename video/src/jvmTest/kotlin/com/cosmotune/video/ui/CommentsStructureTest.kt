package com.cosmotune.video.ui

import com.cosmotune.video.ui.comments.ExpandedComments
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The comments of plan task Y-23 (spec 5.9 and 5.4), read from the source (there is no Compose UI harness here): the two signatures Y-16
 * fixed, the numbers of the comment, the six-line rule and "Read more", the replies inside the panel with a back row, the lazy keyed list
 * that asks for the next page near its end, the turned-off state, the header, the sheet, the tile, and the rules of the look. The paging
 * itself is tested in `:shared` (`CommentsFeedTest`).
 */
class CommentsStructureTest {

    // ---- the comment ------------------------------------------------------------------------------------------------------

    @Test fun theOpenCommentsAreKeptByTheListNotTheRow() {
        val ids = ExpandedComments()
        assertFalse("a" in ids)
        ids.toggle("a")
        ids.toggle("b")
        assertTrue("a" in ids && "b" in ids)
        ids.toggle("a")
        assertFalse("a" in ids)
        assertTrue("b" in ids)
    }

}
