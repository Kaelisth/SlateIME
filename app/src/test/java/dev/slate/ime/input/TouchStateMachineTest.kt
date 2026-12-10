package dev.slate.ime.input

import dev.slate.ime.input.TouchStateMachine.Result
import dev.slate.ime.input.TouchStateMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchStateMachineTest {
    private val machine = TouchStateMachine()
    private val key = TouchBounds(0f, 0f, 100f, 110f)

    @Test fun shortTapStaysPressedUntilRelease() {
        machine.press(48f, 60f, key)
        assertFalse(machine.move(52f, 62f))
        assertEquals(State.PRESSED, machine.state)
        assertEquals(Result.TAP, machine.release(51f, 65f))
        assertEquals(State.IDLE, machine.state)
    }

    @Test fun thresholdCrossingInsideOneKeyStartsExactlyOnce() {
        machine.press(10f, 40f, key)
        assertFalse(machine.move(64f, 40f))
        assertTrue(machine.move(66f, 40f))
        assertFalse(machine.move(69f, 40f))
        assertEquals(State.SWIPING, machine.state)
        assertEquals(Result.SWIPE, machine.release(67f, 41f))
    }

    @Test fun crossingAnEdgeWinsEvenWithSmallDisplacement() {
        machine.press(98f, 40f, key)
        assertTrue(machine.move(101f, 42f))
        assertEquals(Result.SWIPE, machine.release(20f, 42f))
    }

    @Test fun alternatingTapsAndSwipesDoNotShareState() {
        machine.press(48f, 45f, key)
        assertEquals(Result.TAP, machine.release(48f, 45f))
        machine.press(2f, 34f, key)
        assertEquals(Result.SWIPE, machine.release(70f, 35f))
        machine.press(75f, 35f, key)
        assertEquals(Result.TAP, machine.release(75f, 33f))
        assertEquals(Result.NONE, machine.release(75f, 33f))
    }

    @Test fun aCancelledSwipeCannotCommit() {
        machine.press(50f, 50f, key)
        machine.move(150f, 50f)
        machine.cancel()
        assertEquals(Result.NONE, machine.release(60f, 50f))
    }

    @Test fun draggingOffAnActionKeyCancelsThatAction() {
        machine.press(99f, 30f, key, glide = false)
        assertFalse(machine.move(102f, 30f))
        assertEquals(Result.NONE, machine.release(50f, 30f))
    }
}
