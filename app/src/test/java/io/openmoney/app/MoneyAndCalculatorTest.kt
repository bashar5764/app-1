package io.openmoney.app

import io.openmoney.app.core.money.CalculatorEngine
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.MoneyMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class MoneyAndCalculatorTest {

    @Test
    fun exactMinorUnitConversionsAcrossDecimals() {
        assertEquals(1250L, MoneyMath.toMinorUnits(BigDecimal("12.50"), 2))
        assertEquals(15000L, MoneyMath.toMinorUnits(BigDecimal("15000"), 0))
        assertEquals(1250L, MoneyMath.toMinorUnits(BigDecimal("1.250"), 3))
        assertEquals(BigDecimal("12.50"), MoneyMath.toMajor(1250L, 2))
    }

    @Test
    fun parsesStandardAndArabicIndicNumbers() {
        assertEquals(12345L, MoneyMath.parseToMinorUnits("123.45", 2))
        assertEquals(12345L, MoneyMath.parseToMinorUnits("1,234.50", 2)?.div(10))
        assertEquals(12550L, MoneyMath.parseToMinorUnits("١٢٥٫٥٠", 2))
        assertNull(MoneyMath.parseToMinorUnits("", 2))
    }

    @Test
    fun resolvesDirectInverseAndPivotExchangeRates() {
        val rates = mapOf(
            ("USD" to "SYP") to BigDecimal("13000"),
            ("EUR" to "USD") to BigDecimal("1.10")
        )
        // Direct
        val usdToSyp = MoneyMath.resolveRate("USD", "SYP", rates, "USD")
        assertEquals(0, usdToSyp.compareTo(BigDecimal("13000")))

        // Inverse
        val sypToUsd = MoneyMath.resolveRate("SYP", "USD", rates, "USD")
        val convertedUsd = MoneyMath.convert(13000L, 0, 2, sypToUsd)
        assertEquals(100L, convertedUsd) // 13,000 SYP -> $1.00

        // Pivot: EUR -> USD -> SYP = 1.10 * 13000 = 14300
        val eurToSyp = MoneyMath.resolveRate("EUR", "SYP", rates, "USD")
        val convertedSyp = MoneyMath.convert(1000L, 2, 0, eurToSyp) // €10 -> 143,000 SYP
        assertEquals(143000L, convertedSyp)
    }

    @Test
    fun formattingRespectsPrivacyModeAndCurrencySymbols() {
        val usd = CurrencyCatalog.find("USD")
        val syp = CurrencyCatalog.find("SYP")
        assertEquals("$12.50", MoneyMath.format(1250L, usd))
        assertEquals("+$12.50", MoneyMath.format(1250L, usd, showSign = true))
        assertEquals("-$12.50", MoneyMath.format(-1250L, usd))
        assertEquals("••••", MoneyMath.format(1250L, usd, privacyHidden = true))
        assertTrue(MoneyMath.format(15000L, syp).contains("15,000"))
    }

    @Test
    fun currencyCatalogContainsOver150Currencies() {
        assertTrue(CurrencyCatalog.defaultCurrencies.size >= 150)
    }

    @Test
    fun calculatorEnginePrecedenceAndOperations() {
        assertEquals(0, CalculatorEngine.evaluate("10+5×2")!!.compareTo(BigDecimal("20")))
        assertEquals(0, CalculatorEngine.evaluate("100÷4-5")!!.compareTo(BigDecimal("20")))
        assertEquals(0, CalculatorEngine.evaluate("12.50+7.50")!!.compareTo(BigDecimal("20")))
        assertNull(CalculatorEngine.evaluate("10÷0"))

        var expr = ""
        expr = CalculatorEngine.appendDigit(expr, '1')
        expr = CalculatorEngine.appendDigit(expr, '5')
        expr = CalculatorEngine.appendOperator(expr, '+')
        expr = CalculatorEngine.appendDigit(expr, '5')
        assertEquals("20", CalculatorEngine.evaluateToDisplay(expr, 2))
        assertEquals("0.2", CalculatorEngine.applyPercent("20"))
    }
}
