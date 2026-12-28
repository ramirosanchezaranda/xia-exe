package com.controlxia.windows

import com.controlxia.windows.actions.CursorAnimator
import com.controlxia.windows.actions.CursorPath
import com.controlxia.windows.actions.MouseSpeed
import kotlinx.coroutines.test.runTest
import java.awt.Point
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CursorTest {
    @Test fun `instant is a single point at the target`() {
        assertEquals(listOf(Point(50, 60)), CursorPath.points(Point(0, 0), Point(50, 60), 0))
    }
    @Test fun `natural path eases and ends exactly at target`() {
        val p = CursorPath.points(Point(0, 0), Point(100, 0), 350)
        assertEquals(43, p.size); assertEquals(Point(100, 0), p.last())
        assertTrue(p.first().x < 10); assertTrue(p.zipWithNext().all { (a, b) -> b.x >= a.x })
    }
    @Test fun `animator always lands on the target`() = runTest {
        var pos = Point(0, 0); val moves = mutableListOf<Point>()
        CursorAnimator({ pos = it; moves += it }, { pos }, { MouseSpeed.FAST }).moveTo(Point(30, 40))
        assertEquals(Point(30, 40), moves.last()); assertEquals(15, moves.size)
    }
}
