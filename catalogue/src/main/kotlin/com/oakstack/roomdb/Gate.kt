package com.oakstack.roomdb

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Many may be [inside], or one has it [alone]. Whoever wants to be alone waits only for those who are
 * already inside, because later ones queue up behind.
 */
internal class Gate {
    private val permits = Semaphore(PLACES)
    private val oneAtATime = Semaphore(1)

    suspend fun <R> inside(block: suspend () -> R): R {
        // Somebody inside who comes in again must not queue behind the one who waits for him to leave.
        if (currentCoroutineContext()[Entered]?.gate === this) return block()
        return permits.withPermit { withContext(Entered(this)) { block() } }
    }

    suspend fun <R> alone(block: suspend () -> R): R {
        check(currentCoroutineContext()[Entered]?.gate !== this) { "This would wait for itself" }
        return oneAtATime.withPermit {
            var held = 0
            try {
                repeat(PLACES) {
                    permits.acquire()
                    held++
                }
                block()
            } finally {
                repeat(held) { permits.release() }
            }
        }
    }

    private class Entered(val gate: Gate) : AbstractCoroutineContextElement(Entered) {
        companion object Key : CoroutineContext.Key<Entered>
    }

    private companion object {
        /** More than Room has connections, so the gate slows nothing down. */
        const val PLACES = 32
    }
}
