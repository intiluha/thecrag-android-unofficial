package xyz.intiluha.thecrag.ui

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.intiluha.thecrag.ui.route.withPartner

/** Picking a "climbed with" suggestion: what the field holds afterwards and where the cursor is. */
class PartnerFieldTest {
    @Test
    fun theTypedNameBecomesTheLoginAndTheCursorGoesToTheEnd() {
        val v = withPartner("jo", "johndoe")
        assertEquals("@johndoe, ", v.text)
        assertEquals(TextRange(v.text.length), v.selection)
    }

    @Test
    fun earlierPartnersStay() {
        val v = withPartner("@anna, Bob,  jo", "johndoe")
        assertEquals("@anna, Bob, @johndoe, ", v.text)
        assertEquals(TextRange(v.text.length), v.selection)
    }
}
