package com.streamvault.core.ui.components.reorder

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ReorderableListTest {

    private val abcde = listOf("a", "b", "c", "d", "e")

    @Test
    fun `moved forward puts the item at the target index`() {
        assertThat(abcde.moved(1, 3)).containsExactly("a", "c", "d", "b", "e").inOrder()
    }

    @Test
    fun `moved backward puts the item at the target index`() {
        assertThat(abcde.moved(3, 1)).containsExactly("a", "d", "b", "c", "e").inOrder()
    }

    @Test
    fun `moved to the same index changes nothing`() {
        assertThat(abcde.moved(2, 2)).isEqualTo(abcde)
    }

    @Test
    fun `moved with an out of range index is rejected and returns the list unchanged`() {
        assertThat(abcde.moved(-1, 2)).isEqualTo(abcde)
        assertThat(abcde.moved(5, 2)).isEqualTo(abcde)
        assertThat(abcde.moved(2, 5)).isEqualTo(abcde)
        assertThat(abcde.moved(2, -1)).isEqualTo(abcde)
    }

    @Test
    fun `moved does not modify the receiver`() {
        val original = abcde.toList()
        abcde.moved(0, 4)
        assertThat(abcde).isEqualTo(original)
    }

    // Five rows of height 100: bounds 0..100, 100..200, ..., centres 50, 150, 250, 350, 450.
    private val equal = List(5) { (it * 100f)..((it + 1) * 100f) }

    @Test
    fun `centre inside own row does not move`() {
        assertThat(reorderTargetIndex(1, 150f, equal)).isEqualTo(1)
        assertThat(reorderTargetIndex(1, 199f, equal)).isEqualTo(1)
    }

    @Test
    fun `moving down past one neighbour`() {
        // Row 2's centre is 250: the dragged centre has to pass it, not merely leave its own row.
        assertThat(reorderTargetIndex(1, 250f, equal)).isEqualTo(1)
        assertThat(reorderTargetIndex(1, 251f, equal)).isEqualTo(2)
    }

    @Test
    fun `moving down past several neighbours`() {
        assertThat(reorderTargetIndex(0, 360f, equal)).isEqualTo(3)
    }

    @Test
    fun `moving up past one neighbour`() {
        assertThat(reorderTargetIndex(3, 249f, equal)).isEqualTo(2)
    }

    @Test
    fun `moving up past several neighbours`() {
        assertThat(reorderTargetIndex(4, 40f, equal)).isEqualTo(0)
    }

    @Test
    fun `centre exactly on a neighbour centre does not move`() {
        assertThat(reorderTargetIndex(1, 250f, equal)).isEqualTo(1)
        assertThat(reorderTargetIndex(1, 50f, equal)).isEqualTo(1)
    }

    @Test
    fun `no oscillation with mixed heights after a swap`() {
        // Tall item (100) above a short one (40): bounds 0..100, 100..140.
        val before = listOf(0f..100f, 100f..140f)
        // Dragged centre just past the short item's centre (120) moves it down.
        assertThat(reorderTargetIndex(0, 121f, before)).isEqualTo(1)
        // After the swap the short item is first (0..40) and the tall one second (40..140). The centre is unchanged.
        val after = listOf(0f..40f, 40f..140f)
        assertThat(reorderTargetIndex(1, 121f, after)).isEqualTo(1)
    }

    @Test
    fun `mixed heights decide by centre of each neighbour`() {
        // Heights 50, 200, 50: centres 25, 150, 275.
        val bounds = listOf(0f..50f, 50f..250f, 250f..300f)
        assertThat(reorderTargetIndex(0, 149f, bounds)).isEqualTo(0)
        assertThat(reorderTargetIndex(0, 151f, bounds)).isEqualTo(1)
        assertThat(reorderTargetIndex(0, 276f, bounds)).isEqualTo(2)
        assertThat(reorderTargetIndex(2, 149f, bounds)).isEqualTo(1)
    }

    @Test
    fun `single item never moves`() {
        assertThat(reorderTargetIndex(0, -500f, listOf(0f..100f))).isEqualTo(0)
        assertThat(reorderTargetIndex(0, 500f, listOf(0f..100f))).isEqualTo(0)
    }

    @Test
    fun `first index shifts the bounds window`() {
        // Visible window starts at list index 10.
        assertThat(reorderTargetIndex(11, 351f, equal, firstIndex = 10)).isEqualTo(13)
        assertThat(reorderTargetIndex(13, 49f, equal, firstIndex = 10)).isEqualTo(10)
    }

    @Test
    fun `dragged index outside the window stays put`() {
        assertThat(reorderTargetIndex(0, 250f, equal, firstIndex = 3)).isEqualTo(0)
    }

    @Test
    fun `auto scroll is zero in the middle`() {
        assertThat(autoScrollSpeed(500f, 0f, 1000f, 100f, 50f)).isEqualTo(0f)
        assertThat(autoScrollSpeed(100f, 0f, 1000f, 100f, 50f)).isEqualTo(0f)
        assertThat(autoScrollSpeed(900f, 0f, 1000f, 100f, 50f)).isEqualTo(0f)
    }

    @Test
    fun `auto scroll is negative near the top and proportional to depth`() {
        assertThat(autoScrollSpeed(50f, 0f, 1000f, 100f, 50f)).isWithin(1e-4f).of(-25f)
        assertThat(autoScrollSpeed(25f, 0f, 1000f, 100f, 50f)).isWithin(1e-4f).of(-37.5f)
    }

    @Test
    fun `auto scroll is positive near the bottom and proportional to depth`() {
        assertThat(autoScrollSpeed(950f, 0f, 1000f, 100f, 50f)).isWithin(1e-4f).of(25f)
        assertThat(autoScrollSpeed(975f, 0f, 1000f, 100f, 50f)).isWithin(1e-4f).of(37.5f)
    }

    @Test
    fun `auto scroll is clamped at max speed beyond the edges`() {
        assertThat(autoScrollSpeed(-300f, 0f, 1000f, 100f, 50f)).isEqualTo(-50f)
        assertThat(autoScrollSpeed(1300f, 0f, 1000f, 100f, 50f)).isEqualTo(50f)
    }

    @Test
    fun `auto scroll uses the viewport offsets`() {
        assertThat(autoScrollSpeed(260f, 200f, 800f, 100f, 50f)).isWithin(1e-4f).of(-20f)
    }

    @Test
    fun `auto scroll with a degenerate zone is zero`() {
        assertThat(autoScrollSpeed(0f, 0f, 1000f, 0f, 50f)).isEqualTo(0f)
    }
}
