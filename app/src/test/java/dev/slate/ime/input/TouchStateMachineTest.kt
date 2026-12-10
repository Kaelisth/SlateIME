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
        assertFalse(machine.move(140f, 30f))
        assertEquals(Result.NONE, machine.release(50f, 30f))
    }

    @Test fun actionKeyAllowsThirtyFivePercentEdgeSlop() {
        machine.press(98f, 50f, key, glide = false)
        assertEquals(Result.TAP, machine.release(132f, 50f))
    }

    @Test fun verticalFlickWinsInsideTheFirstLetter() {
        machine.press(52f, 65f, key, secondary = true)
        assertFalse(machine.move(54f, 22f))
        assertEquals(State.FLICK, machine.state)
        assertEquals(Result.SECONDARY, machine.release(53f, 16f))
    }

    @Test fun crossingAnotherLetterConvertsEvenAnArmedFlickToGlide() {
        machine.press(52f, 65f, key, secondary = true)
        machine.move(50f, 24f)
        assertTrue(machine.move(48f, -12f, otherLetter = true))
        assertEquals(State.SWIPING, machine.state)
        assertEquals(Result.NONE, machine.hold())
        assertEquals(Result.SWIPE, machine.release(51f, 55f))
    }

    @Test fun holdingAlternateEmitsOnceAndSuppressesTap() {
        machine.press(30f, 50f, key, secondary = true)
        assertEquals(Result.SECONDARY, machine.hold())
        assertEquals(Result.NONE, machine.hold())
        assertEquals(Result.NONE, machine.release(30f, 50f))
    }

    @Test fun onlyBackspaceRepeatsAndLiftingDoesNotDeleteAgain() {
        machine.press(50f, 30f, key, glide = false, delete = true)
        repeat(4) { assertEquals(Result.DELETE, machine.hold()) }
        assertEquals(Result.NONE, machine.release(51f, 31f))
        assertEquals(Result.NONE, machine.hold())
        machine.press(50f, 30f, key, glide = false, delete = true)
        machine.hold()
        machine.move(150f, 40f)
        assertEquals(Result.NONE, machine.hold())
    }

    @Test fun spaceDragCountsWholeStepsAndCanReverse() {
        machine.press(35f, 35f, key, glide = false, space = true)
        machine.move(50f, 35f)
        assertEquals(0, machine.cursorSteps(50f))
        machine.move(110f, 36f)
        assertEquals(2, machine.cursorSteps(110f))
        assertEquals(0, machine.cursorSteps(112f))
        assertEquals(-1, machine.cursorSteps(68f))
        assertEquals(Result.NONE, machine.release(68f, 35f))
        machine.press(35f, 35f, key, glide = false, space = true)
        assertEquals(Result.TAP, machine.release(52f, 38f))
    }

    @Test fun overlappingThumbsResolveInDownOrderWithoutStealingASwipe() {
        machine.press(20f, 30f, key, id = 4, secondary = true)
        assertFalse(machine.canRollTo(4))
        assertTrue(machine.canRollTo(5))
        assertEquals(Result.TAP, machine.release(22f, 29f))
        machine.press(61f, 30f, key, id = 5, secondary = true)
        assertEquals(5, machine.pointer)
        machine.move(115f, 48f, otherLetter = true)
        assertFalse(machine.canRollTo(4))
        assertEquals(Result.SWIPE, machine.release(116f, 48f))
        assertEquals(-1, machine.pointer)
    }
}
