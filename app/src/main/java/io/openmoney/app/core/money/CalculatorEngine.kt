package io.openmoney.app.core.money

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/**
 * Pure, deterministic calculator engine backing OpenMoney's 1Money-style 1-tap numpad.
 * Supports +, -, ×, ÷, %, decimals, backspace, and exact BigDecimal evaluation.
 */
object CalculatorEngine {
    const val MAX_EXPRESSION_LENGTH = 64
    private const val MAX_EVAL_LENGTH = 128
    private val operators = setOf('+', '-', '\u2212', '×', '÷', '*', '/')

    fun appendDigit(expr: String, digit: Char): String {
        if (digit !in '0'..'9') return expr
        if (expr.length >= MAX_EXPRESSION_LENGTH) return expr
        if (expr == "0") return digit.toString()
        val lastToken = currentNumberToken(expr)
        if (lastToken == "0") {
            return expr.dropLast(1) + digit
        }
        return expr + digit
    }

    fun appendDecimal(expr: String): String {
        if (expr.isEmpty()) return "0."
        val lastChar = expr.last()
        if (lastChar in operators) {
            return if (expr.length + 2 > MAX_EXPRESSION_LENGTH) expr else expr + "0."
        }
        val lastToken = currentNumberToken(expr)
        if ('.' in lastToken) return expr
        if (expr.length >= MAX_EXPRESSION_LENGTH) return expr
        return "$expr."
    }

    fun appendOperator(expr: String, op: Char): String {
        val normalizedOp = when (op) {
            '*' -> '×'
            '/' -> '÷'
            '\u2212' -> '-'
            else -> op
        }
        if (normalizedOp !in setOf('+', '-', '×', '÷')) return expr
        if (expr.isEmpty()) return if (normalizedOp == '-') "-" else ""
        val lastChar = expr.last()
        if (lastChar in operators || lastChar == '.') {
            val withoutDot = if (lastChar == '.') expr.dropLast(1) else expr
            if (withoutDot.isEmpty()) return if (normalizedOp == '-') "-" else ""
            if (withoutDot.last() in operators) {
                if (withoutDot.length == 1 && (withoutDot[0] == '-' || withoutDot[0] == '\u2212')) {
                    return withoutDot
                }
                val base = withoutDot.dropLastWhile { it in operators }
                if (base.isEmpty()) return if (normalizedOp == '-') "-" else ""
                return base + normalizedOp
            }
            return withoutDot + normalizedOp
        }
        if (expr.length >= MAX_EXPRESSION_LENGTH) return expr
        return expr + normalizedOp
    }

    fun backspace(expr: String): String = if (expr.isEmpty()) "" else expr.dropLast(1)

    fun applyPercent(expr: String, decimals: Int = 2): String {
        if (expr.isEmpty()) return expr
        if (expr.last() in operators || expr.last() == '.') return expr
        val safeDecimals = decimals.coerceIn(0, 8)
        var lastOpIdx = -1
        for (idx in expr.lastIndex downTo 1) {
            val ch = expr[idx]
            if (ch in operators) {
                val isUnaryMinus = (ch == '-' || ch == '\u2212') && expr[idx - 1] in operators
                if (!isUnaryMinus) {
                    lastOpIdx = idx
                    break
                }
            }
        }
        if (lastOpIdx > 0 && lastOpIdx < expr.lastIndex) {
            val op = expr[lastOpIdx]
            val leftExpr = expr.substring(0, lastOpIdx)
            val rightStr = expr.substring(lastOpIdx + 1).replace('\u2212', '-')
            val leftVal = evaluate(leftExpr) ?: return expr
            val rightVal = runCatching { BigDecimal(rightStr) }.getOrNull() ?: return expr
            val pctVal = runCatching {
                when (op) {
                    '+', '-', '\u2212' -> leftVal.multiply(rightVal, MathContext.DECIMAL128)
                        .divide(BigDecimal(100), MathContext.DECIMAL128)
                    else -> rightVal.divide(BigDecimal(100), MathContext.DECIMAL128)
                }.setScale(safeDecimals, RoundingMode.HALF_UP).stripTrailingZeros()
            }.getOrNull() ?: return expr
            val formattedRight = if (pctVal.compareTo(BigDecimal.ZERO) == 0) "0" else pctVal.toPlainString()
            val candidate = "$leftExpr$op$formattedRight"
            return if (candidate.length <= MAX_EVAL_LENGTH) candidate else expr
        }
        val value = evaluate(expr) ?: return expr
        val result = runCatching {
            value.divide(BigDecimal(100), MathContext.DECIMAL128)
                .setScale(safeDecimals, RoundingMode.HALF_UP)
                .stripTrailingZeros()
        }.getOrNull() ?: return expr
        return if (result.compareTo(BigDecimal.ZERO) == 0) "0" else result.toPlainString()
    }

    fun hasOperator(expr: String): Boolean {
        val trimmed = expr.trimStart('-', '\u2212')
        return trimmed.any { it in operators }
    }

    fun hasTrailingOperator(expr: String): Boolean {
        val trimmed = expr.trimEnd()
        return trimmed.isNotEmpty() && trimmed.last() in operators
    }

    /**
     * Evaluates an arithmetic expression with standard precedence (×, ÷ before +, -).
     * Returns null for invalid expressions, trailing/standalone operators, excessive length,
     * or division by zero.
     */
    fun evaluate(rawExpr: String): BigDecimal? {
        val expr = rawExpr
            .replace(" ", "")
            .replace('\u2212', '-')
            .replace('×', '*')
            .replace('÷', '/')
        if (expr.isEmpty()) return BigDecimal.ZERO
        if (expr.length > MAX_EVAL_LENGTH) return null
        if (expr.last() in setOf('+', '-', '*', '/')) return null
        val cleaned = expr.trimEnd('.')
        if (cleaned.isEmpty() || cleaned == "-" || cleaned == "+") return null

        val tokens = tokenize(cleaned) ?: return null
        if (tokens.isEmpty()) return null

        return runCatching {
            // Pass 1: evaluate * and /
            val additiveTokens = mutableListOf<Any>()
            var i = 0
            while (i < tokens.size) {
                val token = tokens[i]
                if (token is Char && (token == '*' || token == '/')) {
                    val left = additiveTokens.removeAt(additiveTokens.lastIndex) as? BigDecimal ?: return null
                    val right = tokens.getOrNull(i + 1) as? BigDecimal ?: return null
                    val computed = if (token == '*') {
                        left.multiply(right, MathContext.DECIMAL128)
                    } else {
                        if (right.compareTo(BigDecimal.ZERO) == 0) return null
                        left.divide(right, MathContext.DECIMAL128)
                    }
                    additiveTokens.add(computed)
                    i += 2
                } else {
                    additiveTokens.add(token)
                    i++
                }
            }

            // Pass 2: evaluate + and -
            var acc = additiveTokens.firstOrNull() as? BigDecimal ?: return null
            var idx = 1
            while (idx < additiveTokens.size) {
                val op = additiveTokens[idx] as? Char ?: return null
                val right = additiveTokens.getOrNull(idx + 1) as? BigDecimal ?: return null
                acc = when (op) {
                    '+' -> acc.add(right, MathContext.DECIMAL128)
                    '-' -> acc.subtract(right, MathContext.DECIMAL128)
                    else -> return null
                }
                idx += 2
            }
            val stripped = acc.stripTrailingZeros()
            if (stripped.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else stripped
        }.getOrNull()
    }

    fun isDivisionByZero(rawExpr: String): Boolean {
        val expr = rawExpr
            .replace(" ", "")
            .replace('\u2212', '-')
            .replace('×', '*')
            .replace('÷', '/')
        if (expr.isEmpty() || expr.length > MAX_EVAL_LENGTH || expr.last() in setOf('+', '-', '*', '/')) {
            return false
        }
        val tokens = tokenize(expr.trimEnd('.')) ?: return false
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (token is Char && token == '/') {
                val right = tokens.getOrNull(i + 1) as? BigDecimal ?: return false
                if (right.compareTo(BigDecimal.ZERO) == 0) return true
            }
            i++
        }
        return false
    }

    fun evaluateToDisplayOrNull(expr: String, decimals: Int): String? {
        val result = evaluate(expr) ?: return null
        return runCatching {
            val scaled = result.setScale(decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
                .stripTrailingZeros()
            if (scaled.compareTo(BigDecimal.ZERO) == 0) "0" else scaled.toPlainString()
        }.getOrNull()
    }

    fun evaluateToDisplay(expr: String, decimals: Int): String =
        evaluateToDisplayOrNull(expr, decimals) ?: expr

    private fun currentNumberToken(expr: String): String {
        val idx = expr.indexOfLast { it in operators }
        return if (idx == -1) expr else expr.substring(idx + 1)
    }

    private fun tokenize(expr: String): List<Any>? {
        val result = mutableListOf<Any>()
        val numBuf = StringBuilder()
        var idx = 0
        while (idx < expr.length) {
            val c = expr[idx]
            val isUnaryMinus = c == '-' && (idx == 0 || expr[idx - 1] in setOf('+', '-', '*', '/'))
            if (c in '0'..'9' || c == '.' || isUnaryMinus) {
                numBuf.append(c)
            } else if (c in setOf('+', '-', '*', '/')) {
                if (numBuf.isEmpty()) return null
                val rawNum = numBuf.toString()
                if (rawNum == "-" || rawNum == "." || rawNum == "-.") return null
                val bd = runCatching { BigDecimal(rawNum) }.getOrNull() ?: return null
                result.add(bd)
                numBuf.clear()
                result.add(c)
            } else {
                return null
            }
            idx++
        }
        if (numBuf.isNotEmpty()) {
            val rawNum = numBuf.toString()
            if (rawNum == "-" || rawNum == "." || rawNum == "-.") return null
            val bd = runCatching { BigDecimal(rawNum) }.getOrNull() ?: return null
            result.add(bd)
        }
        return result
    }
}
