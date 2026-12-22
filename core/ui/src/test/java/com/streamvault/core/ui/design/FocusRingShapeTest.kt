package com.streamvault.core.ui.design

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** A ring drawn outside an item must have the item's corner radius plus the distance, or the two corners do not match. */
class FocusRingShapeTest {
    private val density = Density(2f)
    private val inset = with(density) { BrowseFocusSpec.SelectableRingInset.toPx() }

    @Test
    fun `ring corners are the item corners plus the distance to the ring`() {
        listOf(6, 8, 10, 12, 16, 24).forEach { radius ->
            val ring = ringAround(RoundedCornerShape(radius.dp), Size(400f, 200f))

            assertThat(ring.topLeftCornerRadius.x).isWithin(0.01f).of(radius * 2f + inset)
            assertThat(ring.bottomRightCornerRadius.y).isWithin(0.01f).of(radius * 2f + inset)
        }
    }

    @Test
    fun `a pill keeps a full pill ring`() {
        listOf(CircleShape, RoundedCornerShape(999.dp)).forEach { pill ->
            val ring = ringAround(pill, Size(300f, 80f))

            assertThat(ring.topLeftCornerRadius.y).isWithin(0.01f).of(ring.height / 2f)
        }
    }

    @Test
    fun `a square item keeps a square ring`() {
        assertThat(focusRingShape(RectangleShape).createOutline(Size(10f, 10f), LayoutDirection.Ltr, density))
            .isInstanceOf(Outline.Rectangle::class.java)
    }

    private fun ringAround(item: Shape, itemSize: Size) =
        (focusRingShape(item).createOutline(
            Size(itemSize.width + inset * 2f, itemSize.height + inset * 2f), LayoutDirection.Ltr, density
        ) as Outline.Rounded).roundRect
}
