package __PKG__.worldcup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldCupMessagePickerTest {

    private fun msg(id: Int, body: String = "body $id") = WorldCupMessage(id, "title $id", body)

    @Test
    fun `empty pool returns null`() {
        assertNull(WorldCupMessagePicker.pick(emptyList()))
    }

    @Test
    fun `all-blank bodies return null`() {
        assertNull(WorldCupMessagePicker.pick(listOf(msg(1, ""), msg(2, "   "))))
    }

    @Test
    fun `single valid message is returned`() {
        val only = msg(7)
        assertEquals(only, WorldCupMessagePicker.pick(listOf(only)))
    }

    @Test
    fun `always picks from the pool and never a blank-body item`() {
        val pool = listOf(msg(1), msg(2, ""), msg(3), msg(4, "  "), msg(5))
        val valid = pool.filter { it.body.isNotBlank() }.toSet()
        repeat(500) {
            assertTrue(WorldCupMessagePicker.pick(pool) in valid)
        }
    }
}
