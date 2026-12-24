package io.openmoney.app.core.money

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/**
 * Exact monetary arithmetic utilities.
 * All persisted balances and transaction amounts are stored as exact Long minor units
 * (e.g., 1250 for $12.50 when decimals = 2; 15000 for 15,000 SYP when decimals = 0)
 * so floating-point precision drift is impossible.
 */
object MoneyMath {
    private val TEN = BigDecimal.TEN

    fun pow10(decimals: Int): BigDecimal {
        val safe = decimals.coerceIn(0, 8)
        return TEN.pow(safe)
    }

    fun toMinorUnits(major: BigDecimal, decimals: Int): Long {
        val safe = decimals.coerceIn(0, 8)
        return major
            .multiply(pow10(safe))
            .setScale(0, RoundingMode.HALF_UP)
            .longValueExact()
    }

    fun toMinorUnitsOrNull(major: BigDecimal, decimals: Int): Long? =
        runCatching { toMinorUnits(major, decimals) }.getOrNull()

    fun toMajor(minorUnits: Long, decimals: Int): BigDecimal {
        val safe = decimals.coerceIn(0, 8)
        return BigDecimal.valueOf(minorUnits).movePointLeft(safe)
    }

    fun parseToMinorUnits(raw: String, decimals: Int): Long? {
        val normalized = raw
            .trim()
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace("٫", ".")
            .replace("٬", ",")
            .map { ch ->
                when (ch) {
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    else -> ch
                }
            }
            .joinToString("")
        if (normalized.isEmpty()) return null

        val hasDot = '.' in normalized
        val hasComma = ',' in normalized
        val cleaned = when {
            hasDot && hasComma -> {
                if (normalized.lastIndexOf(',') > normalized.lastIndexOf('.')) {
                    // European: 1.234,50 -> 1234.50
                    normalized.replace(".", "").replace(",", ".")
                } else {
                    // US/UK: 1,234.50 -> 1234.50
                    normalized.replace(",", "")
                }
            }
            hasComma -> {
                val commaCount = normalized.count { it == ',' }
                val afterLastComma = normalized.substringAfterLast(',')
                // Single comma with 1-2 trailing digits (or exact currency decimals when != 3) is a decimal separator (e.g. "12,50" -> "12.50")
                val isDecimalComma = commaCount == 1 &&
                    afterLastComma.isNotEmpty() &&
                    afterLastComma.all { it.isDigit() } &&
                    (afterLastComma.length != 3 || (decimals == 3 && normalized.substringBefore(',').trimStart('-').length <= 3))
                if (isDecimalComma) normalized.replace(',', '.') else normalized.replace(",", "")
            }
            else -> normalized
        }

        if (cleaned.isEmpty() || cleaned == "-" || cleaned == ".") return null
        return runCatching {
            val bd = BigDecimal(cleaned)
            toMinorUnits(bd, decimals)
        }.getOrNull()
    }

    /**
     * Converts [minorAmount] in [fromCurrency] to [toCurrency] using [rateToTarget],
     * where 1 unit of [fromCurrency] = [rateToTarget] units of [toCurrency].
     */
    fun convert(
        minorAmount: Long,
        fromDecimals: Int,
        toDecimals: Int,
        rateToTarget: BigDecimal
    ): Long {
        if (minorAmount == 0L) return 0L
        val majorSource = toMajor(minorAmount, fromDecimals)
        val majorTarget = majorSource.multiply(rateToTarget)
        return toMinorUnitsOrNull(majorTarget, toDecimals)
            ?: if (majorTarget.signum() < 0) Long.MIN_VALUE / 2 else Long.MAX_VALUE / 2
    }

    /**
     * Resolves an exchange rate from [fromCode] to [toCode] given a map of manual rates
     * stored as (fromCode -> toCode) -> BigDecimal rate, returning null when no path exists.
     */
    fun resolveRateOrNull(
        fromCode: String,
        toCode: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        baseCurrency: String = "USD"
    ): BigDecimal? {
        val from = fromCode.uppercase()
        val to = toCode.uppercase()
        if (from == to) return BigDecimal.ONE

        directOrInverse(from, to, rates)?.let { return it }

        // Pivot through baseCurrency (e.g., EUR -> USD -> SYP)
        val pivot = baseCurrency.uppercase()
        if (from != pivot && to != pivot) {
            val fromToPivot = directOrInverse(from, pivot, rates)
            val pivotToTarget = directOrInverse(pivot, to, rates)
            if (fromToPivot != null && pivotToTarget != null) {
                return fromToPivot.multiply(pivotToTarget)
            }
        }
        return null
    }

    /**
     * Resolves an exchange rate from [fromCode] to [toCode], falling back to 1:1 if unavailable.
     * Prefer [resolveRateOrNull] for multi-currency totals so missing rates are surfaced explicitly.
     */
    fun resolveRate(
        fromCode: String,
        toCode: String,
        rates: Map<Pair<String, String>, BigDecimal>,
        baseCurrency: String = "USD"
    ): BigDecimal = resolveRateOrNull(fromCode, toCode, rates, baseCurrency) ?: BigDecimal.ONE

    private fun directOrInverse(
        from: String,
        to: String,
        rates: Map<Pair<String, String>, BigDecimal>
    ): BigDecimal? {
        rates[from to to]?.let { if (it > BigDecimal.ZERO) return it }
        rates[to to from]?.let {
            if (it > BigDecimal.ZERO) {
                return BigDecimal.ONE.divide(it, 10, RoundingMode.HALF_UP)
            }
        }
        return null
    }

    fun format(
        minorUnits: Long,
        currency: CurrencyInfo,
        showSign: Boolean = false,
        privacyHidden: Boolean = false,
        locale: Locale = Locale.getDefault()
    ): String {
        if (privacyHidden) return "••••"
        val safeAbs = if (minorUnits == Long.MIN_VALUE) Long.MAX_VALUE else abs(minorUnits)
        val major = toMajor(safeAbs, currency.decimals)
        val symbols = DecimalFormatSymbols(Locale.US)
        val decs = currency.decimals.coerceIn(0, 8)
        val pattern = buildString {
            append("#,##0")
            if (decs > 0) {
                append(".")
                repeat(decs) { append("0") }
            }
        }
        val formattedNumber = DecimalFormat(pattern, symbols).format(major)
        val sign = when {
            minorUnits < 0L -> "-"
            showSign && minorUnits > 0L -> "+"
            else -> ""
        }
        val sym = currency.symbol
        val prefixSymbol = sym.length <= 2 && sym.none { it.isLetter() }
        return if (prefixSymbol) {
            "$sign$sym$formattedNumber"
        } else {
            "$sign$formattedNumber $sym"
        }
    }

    fun formatPlainMajor(minorUnits: Long, decimals: Int): String {
        val major = toMajor(minorUnits, decimals)
        return major.stripTrailingZeros().toPlainString()
    }
}
