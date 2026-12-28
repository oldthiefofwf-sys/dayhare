package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The low-RAM switches default from the phone's `totalMem` ([Prefs.lowRamDefault]).
 * The numbers are what phones actually REPORT, not what is printed on the box:
 * a 12 GB phone shows ~10.9–11.4 GiB and a 16 GB one ~14.5–15 GiB.
 */
class LowRamDefaultTest {
    /** ⚠ A big phone is no roomy phone: Anima whole from 7 GB free ended the app (Xiaomi 15, 16 GB, 2026-12-26). */
    @Test
    fun animaGoesByWhatIsFreeUntilThePersonSaysOtherwise() {
        assertTrue(Prefs.animaLowRam(null, gib(14.7), gib(7.0)))
        assertFalse(Prefs.animaLowRam(null, gib(14.7), gib(9.0)))
        assertFalse("free RAM unknown", Prefs.animaLowRam(null, gib(14.7), 0L))
        assertTrue("a 12 GB phone, as before", Prefs.animaLowRam(null, gib(10.9), gib(9.0)))
        assertFalse(Prefs.animaLowRam(false, gib(14.7), gib(7.0)))
        assertTrue(Prefs.animaLowRam(true, gib(22.0), gib(18.0)))
    }

    private fun gib(x: Double) = (x * (1L shl 30)).toLong()

    @Test fun aTwelveGbPhoneIsLowRam() {
        assertTrue(Prefs.lowRamDefault(gib(10.9)))  // this dev phone, S25 Ultra 12 GB
        assertTrue(Prefs.lowRamDefault(gib(11.4)))
        assertTrue(Prefs.lowRamDefault(gib(7.3)))   // an 8 GB phone
    }

    @Test fun aSixteenGbPhoneIsNot() {
        assertFalse(Prefs.lowRamDefault(gib(14.5)))
        assertFalse(Prefs.lowRamDefault(gib(15.0)))
        assertFalse(Prefs.lowRamDefault(gib(22.0))) // 24 GB
    }

    /** ⚠ Unreadable RAM takes the SAFE side: slow, never killed. */
    @Test fun unknownRamIsLowRam() {
        assertTrue(Prefs.lowRamDefault(0L))
        assertTrue(Prefs.lowRamDefault(-1L))
    }
}
