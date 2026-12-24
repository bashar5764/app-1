package io.openmoney.app

import io.openmoney.app.core.period.PeriodCalculator
import io.openmoney.app.core.period.PeriodType
import io.openmoney.app.core.security.CryptoBackup
import io.openmoney.app.core.security.PinHasher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class PeriodAndSecurityTest {

    @Test
    fun customPaydayMonthCycleCalculatesExactBounds() {
        // Payday = 25th; on Oct 10 we are in Sep 25 .. Oct 24
        val p1 = PeriodCalculator.currentPeriod(PeriodType.MONTH, LocalDate.of(2026, 10, 10), monthStartDay = 25)
        assertEquals(LocalDate.of(2026, 9, 25), p1.startDate)
        assertEquals(LocalDate.of(2026, 10, 24), p1.endDate)

        // On Oct 26 we are in Oct 25 .. Nov 24
        val p2 = PeriodCalculator.currentPeriod(PeriodType.MONTH, LocalDate.of(2026, 10, 26), monthStartDay = 25)
        assertEquals(LocalDate.of(2026, 10, 25), p2.startDate)
        assertEquals(LocalDate.of(2026, 11, 24), p2.endDate)

        val prev = PeriodCalculator.shift(p2, -1L, monthStartDay = 25)
        assertEquals(LocalDate.of(2026, 9, 25), prev.startDate)
        assertEquals(LocalDate.of(2026, 10, 24), prev.endDate)
    }

    @Test
    fun safeToSpendDividesRemainingAcrossRemainingDays() {
        val period = PeriodCalculator.currentPeriod(PeriodType.MONTH, LocalDate.of(2026, 11, 21), monthStartDay = 1)
        // Nov 21 .. Nov 30 inclusive = 10 days remaining
        assertEquals(10L, period.remainingDaysInclusive(LocalDate.of(2026, 11, 21)))
        // Limit $500, spent $200 -> $300 left / 10 days = $30/day
        assertEquals(3000L, PeriodCalculator.safeToSpendPerDayMinor(50_000L, 20_000L, period, LocalDate.of(2026, 11, 21)))
        // Overspent -> 0
        assertEquals(0L, PeriodCalculator.safeToSpendPerDayMinor(50_000L, 60_000L, period, LocalDate.of(2026, 11, 21)))
    }

    @Test
    fun pinHasherUsesUniqueSaltAndVerifiesCorrectly() {
        val rec1 = PinHasher.hashPin("2580")
        val rec2 = PinHasher.hashPin("2580")
        assertNotEquals(rec1.saltBase64, rec2.saltBase64)
        assertNotEquals(rec1.hashBase64, rec2.hashBase64)
        assertTrue(PinHasher.verifyPin("2580", rec1.hashBase64, rec1.saltBase64))
        assertFalse(PinHasher.verifyPin("0000", rec1.hashBase64, rec1.saltBase64))
    }

    @Test
    fun aes256BackupRoundTripAndTamperDetection() {
        val original = """{"accounts":[{"name":"Cash","balance":50000}]}""".toByteArray(Charsets.UTF_8)
        val encrypted = CryptoBackup.encrypt(original, "SuperSecret#2026")
        assertTrue(CryptoBackup.isEncryptedBackup(encrypted))

        val decrypted = CryptoBackup.decrypt(encrypted, "SuperSecret#2026")
        assertArrayEquals(original, decrypted)

        // Wrong password must fail
        try {
            CryptoBackup.decrypt(encrypted, "WrongPassword")
            fail("Expected decryption failure with wrong password")
        } catch (_: Exception) {
            // Expected AEADBadTagException
        }

        // Tampered ciphertext must fail GCM authentication
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        try {
            CryptoBackup.decrypt(tampered, "SuperSecret#2026")
            fail("Expected GCM tag verification failure on tampered payload")
        } catch (_: Exception) {
            // Expected
        }
    }
}
