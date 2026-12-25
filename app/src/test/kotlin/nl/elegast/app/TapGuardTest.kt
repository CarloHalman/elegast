package nl.elegast.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TapGuardTest {
    @Test
    fun theSecondTapOfADoubleTapDoesNothing() {
        val guard = TapGuard()

        assertTrue(guard.accept(1_000))
        assertFalse(guard.accept(1_250))
    }

    @Test
    fun aTapAfterTheWindowActsAgain() {
        val guard = TapGuard()

        assertTrue(guard.accept(1_000))
        assertTrue(guard.accept(1_000 + TapGuard.WINDOW_MS))
    }

    @Test
    fun aRefusedTapDoesNotMoveTheWindow() {
        val guard = TapGuard()

        assertTrue(guard.accept(1_000))
        assertFalse(guard.accept(1_500))
        assertTrue(guard.accept(1_650))
    }
}
