package io.openmoney.app.core.money

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure, deterministic calculator engine backing OpenMoney's 1Money-style 1-tap numpad.
 * Supports +, -, ×, ÷, %, decimals, backspace, and exact BigDecimal evaluation.
 */
object CalculatorEngine {
    private val operators = setOf('+', '-', '×', '÷', '*', '/')

    fun appendDigit(expr: String, digit: Char): String {
        if (digit !in '0'..'9') return expr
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
        if (lastChar in operators) return expr + "0."
        val lastToken = currentNumberToken(expr)
        if ('.' in lastToken) return expr
        return "$expr."
    }

    fun appendOperator(expr: String, op: Char): String {
        val normalizedOp = when (op) {
            '*' -> '×'
            '/' -> '÷'
            else -> op
        }
        if (normalizedOp !in setOf('+', '-', '×', '÷')) return expr
        if (expr.isEmpty()) return if (normalizedOp == '-') "-" else ""
        val lastChar = expr.last()
        if (lastChar in operators) {
            return if (expr.length == 1 && lastChar == '-') expr else expr.dropLast(1) + normalizedOp
        }
        if (lastChar == '.') return expr.dropLast(1) + normalizedOp
        return expr + normalizedOp
    }

    fun backspace(expr: String): String = if (expr.isEmpty()) "" else expr.dropLast(1)

    fun applyPercent(expr: String, decimals: Int = 2): String {
        if (expr.isEmpty()) return expr
        val lastOpIdx = expr.indexOfLast { it in operators }
        if (lastOpIdx > 0 && lastOpIdx < expr.lastIndex) {
            val op = expr[lastOpIdx]
            val leftExpr = expr.substring(0, lastOpIdx)
            val rightStr = expr.substring(lastOpIdx + 1)
            val leftVal = evaluate(leftExpr)
            val rightVal = runCatching { BigDecimal(rightStr) }.getOrNull()
            if (leftVal != null && rightVal != null) {
                val pctVal = when (op) {
                    '+', '-' -> leftVal.multiply(rightVal).divide(BigDecimal(100), 8, RoundingMode.HALF_UP)
                    else -> rightVal.divide(BigDecimal(100), 8, RoundingMode.HALF_UP)
                }.setScale(decimals.coerceIn(0, 8), RoundingMode.HALF_UP).stripTrailingZeros()
                val formattedRight = if (pctVal.compareTo(BigDecimal.ZERO) == 0) "0" else pctVal.toPlainString()
                return "$leftExpr$op$formattedRight"
            }
        }
        val value = evaluate(expr) ?: return expr
        val result = value.divide(BigDecimal(100), 8, RoundingMode.HALF_UP)
            .setScale(decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
            .stripTrailingZeros()
        return if (result.compareTo(BigDecimal.ZERO) == 0) "0" else result.toPlainString()
    }

    fun hasOperator(expr: String): Boolean {
        val trimmed = expr.trimStart('-')
        return trimmed.any { it in operators }
    }

    /**
     * Evaluates an arithmetic expression with standard precedence (×, ÷ before +, -).
     * Returns null for invalid expressions or division by zero.
     */
    fun evaluate(rawExpr: String): BigDecimal? {
        val expr = rawExpr
            .replace(" ", "")
            .replace('×', '*')
            .replace('÷', '/')
            .trimEnd('+', '-', '*', '/', '.')
        if (expr.isEmpty()) return BigDecimal.ZERO

        val tokens = tokenize(expr) ?: return null
        if (tokens.isEmpty()) return BigDecimal.ZERO

        // Pass 1: evaluate * and /
        val additiveTokens = mutableListOf<Any>()
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            if (token is Char && (token == '*' || token == '/')) {
                val left = additiveTokens.removeAt(additiveTokens.lastIndex) as? BigDecimal ?: return null
                val right = tokens.getOrNull(i + 1) as? BigDecimal ?: return null
                val computed = if (token == '*') {
                    left.multiply(right)
                } else {
                    if (right.compareTo(BigDecimal.ZERO) == 0) return null
                    left.divide(right, 10, RoundingMode.HALF_UP)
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
                '+' -> acc.add(right)
                '-' -> acc.subtract(right)
                else -> return null
            }
            idx += 2
        }
        return acc.stripTrailingZeros().let {
            if (it.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else it
        }
    }

    fun evaluateToDisplayOrNull(expr: String, decimals: Int): String? {
        val result = evaluate(expr) ?: return null
        val scaled = result.setScale(decimals.coerceIn(0, 8), RoundingMode.HALF_UP)
            .stripTrailingZeros()
        return if (scaled.compareTo(BigDecimal.ZERO) == 0) "0" else scaled.toPlainString()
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
                val bd = runCatching { BigDecimal(numBuf.toString()) }.getOrNull() ?: return null
                result.add(bd)
                numBuf.clear()
                result.add(c)
            } else {
                return null
            }
            idx++
        }
        if (numBuf.isNotEmpty()) {
            val bd = runCatching { BigDecimal(numBuf.toString()) }.getOrNull() ?: return null
            result.add(bd)
        }
        return result
    }
}
