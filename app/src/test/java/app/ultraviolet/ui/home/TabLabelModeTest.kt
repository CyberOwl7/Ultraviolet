package app.ultraviolet.ui.home

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TabLabelModeTest {
    // Following / Browse / Moderation at a normal font size, roughly.
    private val labels = listOf(64.dp, 52.dp, 84.dp)

    @Test
    fun `all labels on a wide screen`() = assertEquals(TabLabels.All, tabLabelMode(400.dp, labels))

    @Test
    fun `only the selected label when all don't fit on one line`() =
        assertEquals(TabLabels.SelectedOnly, tabLabelMode(300.dp, labels))

    @Test
    fun `icons only when not even one label fits`() = assertEquals(TabLabels.IconsOnly, tabLabelMode(200.dp, labels))

    @Test
    fun `two tabs need less room`() = assertEquals(TabLabels.All, tabLabelMode(260.dp, labels.take(2)))
}
