package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Whose turn it is: a workflow that waits goes before the API's next call, never before the person at the phone. */
class RunLockTest {
    @After
    fun free() { RunLock.next = null; listOf("api", "comfy", "canvas", "agent").forEach { RunLock.release(it) } }

    @Test
    fun aWorkflowThatWaitsGoesBeforeTheNextCall() {
        assertTrue(RunLock.tryAcquire("api"))
        RunLock.next = "comfy"
        RunLock.release("api")
        assertFalse(RunLock.tryAcquire("api"))
        assertTrue(RunLock.tryAcquire("comfy"))
        assertEquals("comfy", RunLock.heldBy)
        RunLock.release("comfy")
        RunLock.next = null
        assertTrue(RunLock.tryAcquire("api"))
    }

    @Test
    fun thePersonGoesFirst() {
        RunLock.next = "comfy"
        for (who in listOf("canvas", "agent")) { assertTrue(who, RunLock.tryAcquire(who)); RunLock.release(who) }
        assertTrue(RunLock.tryAcquire("canvas"))
        assertTrue(RunLock.tryAcquire("canvas", reentrant = true))
    }
}
