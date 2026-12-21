package com.streamvault.data.parser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3uGroupTitlesTest {
    @Test
    fun `a single group is returned as is`() {
        assertThat(M3uGroupTitles.split("News")).containsExactly("News")
    }

    @Test
    fun `semicolon separated groups keep their order`() {
        assertThat(M3uGroupTitles.split("Entertainment;HD Channels")).containsExactly("Entertainment", "HD Channels").inOrder()
    }

    @Test
    fun `groups are trimmed and blanks dropped`() {
        assertThat(M3uGroupTitles.split(" A ;; ; B ")).containsExactly("A", "B").inOrder()
    }

    @Test
    fun `duplicates are removed case-insensitively keeping the first spelling`() {
        assertThat(M3uGroupTitles.split("A; B ;a;b")).containsExactly("A", "B").inOrder()
    }

    @Test
    fun `an empty title is Uncategorized`() {
        assertThat(M3uGroupTitles.split(null)).containsExactly("Uncategorized")
        assertThat(M3uGroupTitles.split("")).containsExactly("Uncategorized")
        assertThat(M3uGroupTitles.split(" ; ")).containsExactly("Uncategorized")
    }
}
