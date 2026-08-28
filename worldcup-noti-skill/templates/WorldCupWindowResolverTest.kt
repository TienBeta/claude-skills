package __PKG__.worldcup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorldCupWindowResolverTest {

    // 11:00, 14:00, 17:00, 20:00 -> 660, 840, 1020, 1200 minutes
    private val windows = listOf("11:00", "14:00", "17:00", "20:00")
    private val grace = 60

    private fun resolve(now: Int, fired: Set<Int> = emptySet()) =
        WorldCupWindowResolver.resolve(windows, grace, now, fired)

    @Test
    fun `null before the first window`() {
        assertNull(resolve(659))
    }

    @Test
    fun `fires exactly at window start`() {
        assertEquals(0, resolve(660))
    }

    @Test
    fun `fires at the grace boundary (inclusive)`() {
        assertEquals(0, resolve(720))
    }

    @Test
    fun `null one minute past the grace window`() {
        assertNull(resolve(721))
    }

    @Test
    fun `resolves the matching later window`() {
        assertEquals(1, resolve(840))
        assertEquals(3, resolve(1200))
    }

    @Test
    fun `null in the dead zone between windows`() {
        assertNull(resolve(950))
    }

    @Test
    fun `skips a window already fired today`() {
        assertNull(resolve(660, fired = setOf(0)))
    }

    @Test
    fun `fired earlier window does not block a due later window`() {
        assertEquals(1, resolve(840, fired = setOf(0)))
    }

    @Test
    fun `empty windows resolve to null`() {
        assertNull(WorldCupWindowResolver.resolve(emptyList(), grace, 660, emptySet()))
    }

    @Test
    fun `malformed entries are skipped, valid indices preserved`() {
        val mixed = listOf("bad", "14:00", "25:00", "10:99")
        assertEquals(1, WorldCupWindowResolver.resolve(mixed, grace, 840, emptySet()))
        assertNull(WorldCupWindowResolver.resolve(listOf("99:99", ":", "", "1030"), grace, 840, emptySet()))
    }
}
