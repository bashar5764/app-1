package io.openmoney.app.core.money

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.ArrayDeque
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
    private const val MAX_NUMERIC_INPUT_LENGTH = 32
    private val UNSIGNED_DECIMAL_REGEX = Regex("^(\\d+(\\.\\d*)?|\\.\\d+)$")

    private const val LRI = "\u2066"
    private const val PDI = "\u2069"

    fun safeAdd(a: Long, b: Long): Long = Math.addExact(a, b)

    fun safeSub(a: Long, b: Long): Long = Math.subtractExact(a, b)

    fun safeNegate(value: Long): Long = Math.negateExact(value)

    fun safeMultiply(a: Long, b: Long): Long = Math.multiplyExact(a, b)

    fun safeSum(values: Iterable<Long>): Long {
        var acc = 0L
        for (v in values) {
            acc = Math.addExact(acc, v)
        }
        return acc
    }

    fun normalizeDigits(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder(input.length)
        for (ch in input.trim()) {
            when (ch) {
                '\u00A0', '\u202F', '\u200E', '\u200F',
                '\u2066', '\u2067', '\u2068', '\u2069', '\u061C' -> Unit
                '٫' -> sb.append('.')
                '٬' -> sb.append(',')
                '\u2212' -> sb.append('-')
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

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

    private fun normalizeDecimalNumber(
        raw: String,
        allowNegative: Boolean,
        decimalsForComma: Int?
    ): String? {
        val normalized = normalizeDigits(raw)
        if (normalized.isEmpty() || normalized.length > MAX_NUMERIC_INPUT_LENGTH) return null
        if ('e' in normalized || 'E' in normalized) return null

        val negative = when (normalized.first()) {
            '-' -> {
                if (!allowNegative) return null
                true
            }
            '+' -> {
                if (!allowNegative) return null
                false
            }
            else -> false
        }
        val unsigned = if (normalized.first() == '-' || normalized.first() == '+') {
            normalized.substring(1)
        } else {
            normalized
        }
        if (unsigned.isEmpty()) return null
        if (unsigned.any { it !in '0'..'9' && it != '.' && it != ',' }) return null

        val hasDot = '.' in unsigned
        val hasComma = ',' in unsigned
        val cleanedUnsigned = when {
            hasDot && hasComma -> {
                val lastDot = unsigned.lastIndexOf('.')
                val lastComma = unsigned.lastIndexOf(',')
                if (lastComma > lastDot) {
                    // European: 1.234,50 -> 1234.50
                    if (unsigned.count { it == ',' } != 1) return null
                    val intPart = unsigned.substringBefore(',')
                    val fracPart = unsigned.substringAfter(',')
                    if (fracPart.isEmpty() || fracPart.any { !it.isDigit() }) return null
                    if (!isValidGroupedThousands(intPart, '.')) return null
                    intPart.replace(".", "") + "." + fracPart
                } else {
                    // US/UK: 1,234.50 -> 1234.50
                    if (unsigned.count { it == '.' } != 1) return null
                    val intPart = unsigned.substringBefore('.')
                    val fracPart = unsigned.substringAfter('.')
                    if (fracPart.isEmpty() || fracPart.any { !it.isDigit() }) return null
                    if (!isValidGroupedThousands(intPart, ',')) return null
                    intPart.replace(",", "") + "." + fracPart
                }
            }
            hasComma -> {
                val commaCount = unsigned.count { it == ',' }
                if (commaCount == 1) {
                    val before = unsigned.substringBefore(',')
                    val after = unsigned.substringAfter(',')
                    val isDecimalComma = if (decimalsForComma != null) {
                        after.isNotEmpty() &&
                            after.all { it.isDigit() } &&
                            (after.length != 3 || before == "0" || (decimalsForComma == 3 && before.length <= 3 && !before.startsWith('0')))
                    } else {
                        after.isNotEmpty() &&
                            after.all { it.isDigit() } &&
                            (after.length != 3 || before == "0")
                    }
                    if (isDecimalComma) {
                        unsigned.replace(',', '.')
                    } else {
                        if (!isValidGroupedThousands(unsigned, ',')) return null
                        unsigned.replace(",", "")
                    }
                } else {
                    if (!isValidGroupedThousands(unsigned, ',')) return null
                    unsigned.replace(",", "")
                }
            }
            hasDot -> {
                val dotCount = unsigned.count { it == '.' }
                if (dotCount > 1) {
                    // European thousands without decimal: 12.345.678 -> 12345678
                    if (!isValidGroupedThousands(unsigned, '.')) return null
                    unsigned.replace(".", "")
                } else {
                    unsigned
                }
            }
            else -> unsigned
        }

        if (!UNSIGNED_DECIMAL_REGEX.matches(cleanedUnsigned)) return null
        return if (negative) "-$cleanedUnsigned" else cleanedUnsigned
    }

    private fun isValidGroupedThousands(text: String, separator: Char): Boolean {
        val groups = text.split(separator)
        if (groups.size < 2) return false
        val first = groups.first()
        if (first.isEmpty() || first.length > 3 || first.startsWith('0') || first.any { !it.isDigit() }) {
            return false
        }
        return groups.drop(1).all { it.length == 3 && it.all { ch -> ch.isDigit() } }
    }

    fun parseToMinorUnits(raw: String, decimals: Int): Long? {
        val cleaned = normalizeDecimalNumber(raw, allowNegative = true, decimalsForComma = decimals)
            ?: return null
        return runCatching {
            val bd = BigDecimal(cleaned)
            toMinorUnits(bd, decimals)
        }.getOrNull()
    }

    fun parseExchangeRate(input: String): BigDecimal? {
        val cleaned = normalizeDecimalNumber(input, allowNegative = false, decimalsForComma = null)
            ?: return null
        return runCatching {
            val bd = BigDecimal(cleaned)
            if (bd.signum() > 0) bd.stripTrailingZeros() else null
        }.getOrNull()
    }

    fun convertOrNull(
        minorAmount: Long,
        fromDecimals: Int,
        toDecimals: Int,
        rateToTarget: BigDecimal
    ): Long? {
        if (rateToTarget.signum() <= 0) return null
        if (minorAmount == 0L) return 0L
        return runCatching {
            val majorSource = toMajor(minorAmount, fromDecimals)
            val majorTarget = majorSource.multiply(rateToTarget, MathContext.DECIMAL128)
            toMinorUnitsOrNull(majorTarget, toDecimals)
        }.getOrNull()
    }

    /**
     * Converts [minorAmount] in [fromCurrency] to [toCurrency] using [rateToTarget],
     * where 1 unit of [fromCurrency] = [rateToTarget] units of [toCurrency].
     * Saturates to [Long.MIN_VALUE]..[Long.MAX_VALUE] on overflow; prefer [convertOrNull]
     * or BigInteger accumulation for multi-value aggregations.
     */
    fun convert(
        minorAmount: Long,
        fromDecimals: Int,
        toDecimals: Int,
        rateToTarget: BigDecimal
    ): Long {
        if (minorAmount == 0L || rateToTarget.signum() <= 0) return 0L
        val majorSource = toMajor(minorAmount, fromDecimals)
        val majorTarget = majorSource.multiply(rateToTarget, MathContext.DECIMAL128)
        return toMinorUnitsOrNull(majorTarget, toDecimals)
            ?: if (majorTarget.signum() < 0) Long.MIN_VALUE else Long.MAX_VALUE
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
        val from = fromCode.trim().uppercase(Locale.ROOT)
        val to = toCode.trim().uppercase(Locale.ROOT)
        if (from.isEmpty() || to.isEmpty()) return null
        if (from == to) return BigDecimal.ONE

        val normalizedRates = LinkedHashMap<Pair<String, String>, BigDecimal>(rates.size)
        for ((pair, rate) in rates) {
            if (rate.signum() <= 0) continue
            val src = pair.first.trim().uppercase(Locale.ROOT)
            val dst = pair.second.trim().uppercase(Locale.ROOT)
            if (src.isNotEmpty() && dst.isNotEmpty() && src != dst) {
                normalizedRates[src to dst] = rate
            }
        }

        directOrInverse(from, to, normalizedRates)?.let { return it }

        // Fast 1-hop pivot through baseCurrency (e.g., EUR -> USD -> SYP)
        val pivot = baseCurrency.trim().uppercase(Locale.ROOT)
        if (pivot.isNotEmpty() && from != pivot && to != pivot) {
            val fromToPivot = directOrInverse(from, pivot, normalizedRates)
            val pivotToTarget = directOrInverse(pivot, to, normalizedRates)
            if (fromToPivot != null && pivotToTarget != null) {
                val combined = fromToPivot.multiply(pivotToTarget, MathContext.DECIMAL128)
                if (combined.signum() > 0) return combined
            }
        }

        // Cycle-safe BFS for multi-hop paths (preferring direct edges over inverse edges)
        val adjacency = HashMap<String, MutableList<Pair<String, BigDecimal>>>()
        for ((pair, rate) in normalizedRates) {
            adjacency.getOrPut(pair.first) { mutableListOf() }.add(pair.second to rate)
        }
        for ((pair, rate) in normalizedRates) {
            if ((pair.second to pair.first) !in normalizedRates) {
                val inverse = runCatching {
                    BigDecimal.ONE.divide(rate, MathContext.DECIMAL128)
                }.getOrNull()?.takeIf { it.signum() > 0 } ?: continue
                adjacency.getOrPut(pair.second) { mutableListOf() }.add(pair.first to inverse)
            }
        }

        val queue = ArrayDeque<Pair<String, BigDecimal>>()
        val visited = HashSet<String>()
        queue.add(from to BigDecimal.ONE)
        visited.add(from)

        while (queue.isNotEmpty()) {
            val (curr, accRate) = queue.removeFirst()
            for ((next, edgeRate) in adjacency[curr].orEmpty()) {
                if (next in visited) continue
                val nextRate = accRate.multiply(edgeRate, MathContext.DECIMAL128)
                if (nextRate.signum() <= 0) continue
                if (next == to) return nextRate
                visited.add(next)
                queue.add(next to nextRate)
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
        rates[from to to]?.let { if (it.signum() > 0) return it }
        rates[to to from]?.let {
            if (it.signum() > 0) {
                return runCatching {
                    BigDecimal.ONE.divide(it, MathContext.DECIMAL128)
                }.getOrNull()?.takeIf { inv -> inv.signum() > 0 }
            }
        }
        return null
    }

    fun format(
        minorUnits: Long,
        currency: CurrencyInfo,
        showSign: Boolean = false,
        privacyHidden: Boolean = false,
        locale: Locale = Locale.getDefault(),
        isolateBidi: Boolean = false
    ): String {
        if (privacyHidden) return "••••"
        val isMinValue = minorUnits == Long.MIN_VALUE
        val major = if (isMinValue) {
            BigDecimal.valueOf(minorUnits).negate().movePointLeft(currency.decimals.coerceIn(0, 8))
        } else {
            toMajor(abs(minorUnits), currency.decimals)
        }
        val symbols = DecimalFormatSymbols.getInstance(locale)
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
        val result = if (prefixSymbol) {
            "$sign$sym$formattedNumber"
        } else {
            "$sign$formattedNumber $sym"
        }
        return if (isolateBidi) "$LRI$result$PDI" else result
    }

    fun formatBidi(
        minorUnits: Long,
        currency: CurrencyInfo,
        showSign: Boolean = false,
        privacyHidden: Boolean = false,
        locale: Locale = Locale.getDefault()
    ): String = format(
        minorUnits = minorUnits,
        currency = currency,
        showSign = showSign,
        privacyHidden = privacyHidden,
        locale = locale,
        isolateBidi = true
    )

    fun formatPlainMajor(minorUnits: Long, decimals: Int): String {
        val major = toMajor(minorUnits, decimals)
        return if (major.compareTo(BigDecimal.ZERO) == 0) "0" else major.stripTrailingZeros().toPlainString()
    }
}
