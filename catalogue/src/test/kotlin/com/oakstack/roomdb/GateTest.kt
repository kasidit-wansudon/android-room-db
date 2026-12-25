package com.oakstack.roomdb

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GateTest {
    private val gate = Gate()

    @Test fun `alone waits for those inside and lets nobody else in`() = runTest {
        val events = mutableListOf<String>()
        val leave = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        launch { gate.inside { leave.await(); events += "first out" } }
        runCurrent()
        launch { gate.alone { events += "alone"; finish.await(); events += "done" } }
        runCurrent()
        launch { gate.inside { events += "second in" } }
        runCurrent()
        assertEquals(emptyList(), events)
        leave.complete(Unit)
        runCurrent()
        assertEquals(listOf("first out", "alone"), events)
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("first out", "alone", "done", "second in"), events)
    }

    @Test fun `going in twice does not block, although somebody waits to be alone`() = runTest {
        val again = CompletableDeferred<Unit>()
        var reached = false
        launch { gate.inside { again.await(); gate.inside { reached = true } } }
        runCurrent()
        val alone = launch { gate.alone { } }
        runCurrent()
        again.complete(Unit)
        runCurrent()
        assertTrue(reached)
        assertTrue(alone.isCompleted)
    }

    @Test fun `whoever gives up waiting blocks nobody`() = runTest {
        val leave = CompletableDeferred<Unit>()
        launch { gate.inside { leave.await() } }
        runCurrent()
        val impatient = launch { gate.alone { error("not reached") } }
        runCurrent()
        impatient.cancel()
        runCurrent()
        repeat(100) { gate.inside { } }
        val next = launch { gate.alone { } }
        runCurrent()
        assertFalse(next.isCompleted)
        leave.complete(Unit)
        runCurrent()
        assertTrue(next.isCompleted)
    }

    @Test fun `alone from inside is an error instead of an endless wait`() = runTest {
        gate.inside { assertFailsWith<IllegalStateException> { gate.alone { } } }
    }
}
