package io.openmoney.app.data.backup

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.local.TransactionType
import io.openmoney.app.data.repository.CategoryBreakdownItem
import io.openmoney.app.data.repository.TransactionWithDetails
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

data class PdfLabels(
    val title: String = "OpenMoney — Financial Report",
    val periodLabel: String = "Period",
    val generatedLabel: String = "Generated",
    val summaryHeading: String = "Summary",
    val netWorthLabel: String = "Total Net Worth",
    val incomeLabel: String = "Period Income",
    val expenseLabel: String = "Period Expense",
    val netCashFlowLabel: String = "Net Cash Flow",
    val accountsHeading: String = "Accounts",
    val spendingByCategoryHeading: String = "Spending by Category",
    val transactionsHeading: String = "Transactions",
    val splitLabel: String = "Split",
    val truncatedTemplate: String = "... report truncated at %d transactions"
)

/**
 * 100% offline PDF Financial Report generator using native Android [PdfDocument]
 * (with full Unicode/RTL Canvas rendering on Android devices, and a standards-compliant
 * pure-Kotlin PDF 1.4 fallback for headless JVM/test runtimes where native Skia PDF is unavailable).
 */
object PdfReportGenerator {
    private const val PAGE_WIDTH = 595 // A4 at 72 DPI
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 40f
    private const val LINES_PER_PAGE = 48
    private const val MAX_PDF_LINE_CHARS = 86
    const val MAX_REPORT_TRANSACTIONS = 5_000

    fun generateReport(
        output: OutputStream,
        period: DatePeriod,
        baseCurrency: CurrencyInfo,
        customCurrencies: List<CurrencyInfo>,
        netWorthBaseMinor: Long,
        totalIncomeMinor: Long,
        totalExpenseMinor: Long,
        accounts: List<AccountEntity>,
        expenseBreakdown: List<CategoryBreakdownItem>,
        transactions: List<TransactionWithDetails>,
        labels: PdfLabels = PdfLabels(),
        locale: Locale = Locale.getDefault()
    ) {
        // Buffer native PDF output completely before writing to [output] so a platform
        // failure never leaves partial bytes followed by a second %PDF-1.4 header.
        val nativeBuffer = ByteArrayOutputStream()
        val nativeResult = runCatching {
            generateWithAndroidPdfDocument(
                output = nativeBuffer,
                period = period,
                baseCurrency = baseCurrency,
                customCurrencies = customCurrencies,
                netWorthBaseMinor = netWorthBaseMinor,
                totalIncomeMinor = totalIncomeMinor,
                totalExpenseMinor = totalExpenseMinor,
                accounts = accounts,
                expenseBreakdown = expenseBreakdown,
                transactions = transactions,
                labels = labels,
                locale = locale
            )
        }
        if (nativeResult.isSuccess && nativeBuffer.size() > 0) {
            nativeBuffer.writeTo(output)
            output.flush()
            return
        }
        val err = nativeResult.exceptionOrNull()
        if (err is IOException) throw err

        val lines = buildPlainReportLines(
            period = period,
            baseCurrency = baseCurrency,
            customCurrencies = customCurrencies,
            netWorthBaseMinor = netWorthBaseMinor,
            totalIncomeMinor = totalIncomeMinor,
            totalExpenseMinor = totalExpenseMinor,
            accounts = accounts,
            expenseBreakdown = expenseBreakdown,
            transactions = transactions,
            labels = PdfLabels(),
            locale = Locale.US
        )
        writePurePdf14(lines, output)
    }

    private fun safeNetFlowMinor(income: Long, expense: Long): Long =
        BigInteger.valueOf(income)
            .subtract(BigInteger.valueOf(expense))
            .coerceIn(BigInteger.valueOf(Long.MIN_VALUE), BigInteger.valueOf(Long.MAX_VALUE))
            .toLong()

    private fun txSignPrefix(type: TransactionType): String = when (type) {
        TransactionType.INCOME, TransactionType.DEBT_IN -> "+"
        TransactionType.EXPENSE, TransactionType.DEBT_OUT -> "-"
        TransactionType.TRANSFER -> "⇄"
        TransactionType.ADJUSTMENT -> ""
    }

    private fun generateWithAndroidPdfDocument(
        output: OutputStream,
        period: DatePeriod,
        baseCurrency: CurrencyInfo,
        customCurrencies: List<CurrencyInfo>,
        netWorthBaseMinor: Long,
        totalIncomeMinor: Long,
        totalExpenseMinor: Long,
        accounts: List<AccountEntity>,
        expenseBreakdown: List<CategoryBreakdownItem>,
        transactions: List<TransactionWithDetails>,
        labels: PdfLabels,
        locale: Locale
    ) {
        val doc = PdfDocument()
        var activePage: PdfDocument.Page? = null
        try {
            val isRtl = TextUtils.getLayoutDirectionFromLocale(locale) == View.LAYOUT_DIRECTION_RTL
            val contentWidth = PAGE_WIDTH - MARGIN * 2f
            val startX = if (isRtl) PAGE_WIDTH - MARGIN else MARGIN
            val endX = if (isRtl) MARGIN else PAGE_WIDTH - MARGIN
            val labelAlign = if (isRtl) Paint.Align.RIGHT else Paint.Align.LEFT
            val amountAlign = if (isRtl) Paint.Align.LEFT else Paint.Align.RIGHT

            var pageNumber = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            activePage = page
            var canvas = page.canvas
            var y = MARGIN

            val titlePaint = TextPaint().apply {
                color = Color.parseColor("#0E6B58")
                textSize = 19f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
                textAlign = labelAlign
            }
            val headingPaint = TextPaint().apply {
                color = Color.parseColor("#171D1B")
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
                textAlign = labelAlign
            }
            val bodyPaint = TextPaint().apply {
                color = Color.parseColor("#222222")
                textSize = 10.2f
                isAntiAlias = true
                textAlign = labelAlign
            }
            val amountPaint = TextPaint().apply {
                color = Color.parseColor("#222222")
                textSize = 10.2f
                isAntiAlias = true
                textAlign = amountAlign
            }
            val mutedPaint = TextPaint().apply {
                color = Color.parseColor("#666666")
                textSize = 9.5f
                isAntiAlias = true
                textAlign = labelAlign
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#DDDDDD")
                strokeWidth = 1f
            }

            fun ellipsize(text: String, paint: TextPaint, maxWidth: Float): String =
                TextUtils.ellipsize(text, paint, maxWidth.coerceAtLeast(10f), TextUtils.TruncateAt.END).toString()

            fun drawRow(leftText: String, rightText: String, yPos: Float) {
                val measuredRight = amountPaint.measureText(rightText).coerceAtMost(contentWidth * 0.42f)
                val safeRight = ellipsize(rightText, amountPaint, contentWidth * 0.42f)
                val maxLeftWidth = contentWidth - measuredRight - 14f
                val safeLeft = ellipsize(leftText, bodyPaint, maxLeftWidth)
                canvas.drawText(safeLeft, startX, yPos, bodyPaint)
                canvas.drawText(safeRight, endX, yPos, amountPaint)
            }

            fun ensureSpace(needed: Float) {
                if (y + needed > PAGE_HEIGHT - MARGIN) {
                    doc.finishPage(page)
                    activePage = null
                    pageNumber++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                    activePage = page
                    canvas = page.canvas
                    y = MARGIN
                }
            }

            canvas.drawText(ellipsize(labels.title, titlePaint, contentWidth), startX, y + 18f, titlePaint)
            y += 28f
            val subtitle = "${labels.periodLabel}: ${period.formatLabel(locale)}   •   ${labels.generatedLabel}: ${LocalDate.now()}"
            canvas.drawText(ellipsize(subtitle, mutedPaint, contentWidth), startX, y + 10f, mutedPaint)
            y += 22f
            canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, linePaint)
            y += 18f

            canvas.drawText(ellipsize("${labels.summaryHeading} (${baseCurrency.code})", headingPaint, contentWidth), startX, y, headingPaint)
            y += 18f
            val netFlow = safeNetFlowMinor(totalIncomeMinor, totalExpenseMinor)
            drawRow(labels.netWorthLabel, MoneyMath.formatBidi(netWorthBaseMinor, baseCurrency, locale = locale), y)
            y += 15f
            drawRow(labels.incomeLabel, MoneyMath.formatBidi(totalIncomeMinor, baseCurrency, locale = locale), y)
            y += 15f
            drawRow(labels.expenseLabel, MoneyMath.formatBidi(totalExpenseMinor, baseCurrency, locale = locale), y)
            y += 15f
            drawRow(labels.netCashFlowLabel, MoneyMath.formatBidi(netFlow, baseCurrency, showSign = true, locale = locale), y)
            y += 22f

            val activeAccounts = accounts.filter { !it.isArchived }
            if (activeAccounts.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText(ellipsize(labels.accountsHeading, headingPaint, contentWidth), startX, y, headingPaint)
                y += 16f
                for (acc in activeAccounts) {
                    ensureSpace(18f)
                    val curr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                    drawRow(
                        "${acc.name} (${acc.type.name})",
                        MoneyMath.formatBidi(acc.currentBalanceMinor, curr, locale = locale),
                        y
                    )
                    y += 15f
                }
                y += 12f
            }

            if (expenseBreakdown.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText(ellipsize(labels.spendingByCategoryHeading, headingPaint, contentWidth), startX, y, headingPaint)
                y += 16f
                for (item in expenseBreakdown) {
                    ensureSpace(18f)
                    val pct = "${(item.shareFraction.toDouble() * 100.0).roundToInt()}%"
                    drawRow(
                        "${item.category.name} ($pct)",
                        MoneyMath.formatBidi(item.amountBaseMinor, baseCurrency, locale = locale),
                        y
                    )
                    y += 15f
                }
                y += 12f
            }

            val periodStart = period.startEpochMillis()
            val periodEnd = period.endEpochMillisExclusive()
            val allPeriodTxs = transactions.filter { it.transaction.timestamp in periodStart until periodEnd }
            val truncated = allPeriodTxs.size > MAX_REPORT_TRANSACTIONS
            val periodTxs = if (truncated) allPeriodTxs.take(MAX_REPORT_TRANSACTIONS) else allPeriodTxs
            if (periodTxs.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText(ellipsize("${labels.transactionsHeading} (${allPeriodTxs.size})", headingPaint, contentWidth), startX, y, headingPaint)
                y += 16f
                val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
                for (item in periodTxs) {
                    ensureSpace(16f)
                    val tx = item.transaction
                    val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
                    val d = Instant.ofEpochMilli(tx.timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                    val catOrType = if (tx.isSplit && item.splitItems.isNotEmpty()) {
                        "${labels.splitLabel} (${item.splitItems.size})"
                    } else {
                        item.category?.name ?: tx.type.name
                    }
                    val desc = listOf(d, catOrType, tx.note.trim()).filter { it.isNotEmpty() }.joinToString("  ")
                    val amountText = if (tx.type == TransactionType.ADJUSTMENT) {
                        MoneyMath.formatBidi(tx.amountMinor, curr, showSign = true, locale = locale)
                    } else {
                        "${txSignPrefix(tx.type)} ${MoneyMath.formatBidi(tx.amountMinor, curr, locale = locale)}"
                    }
                    drawRow(desc, amountText, y)
                    y += 14f
                }
                if (truncated) {
                    ensureSpace(16f)
                    canvas.drawText(
                        ellipsize(String.format(locale, labels.truncatedTemplate, MAX_REPORT_TRANSACTIONS), mutedPaint, contentWidth),
                        startX,
                        y,
                        mutedPaint
                    )
                }
            }

            doc.finishPage(page)
            activePage = null
            doc.writeTo(output)
            output.flush()
        } finally {
            activePage?.let { runCatching { doc.finishPage(it) } }
            runCatching { doc.close() }
        }
    }

    internal fun buildPlainReportLines(
        period: DatePeriod,
        baseCurrency: CurrencyInfo,
        customCurrencies: List<CurrencyInfo>,
        netWorthBaseMinor: Long,
        totalIncomeMinor: Long,
        totalExpenseMinor: Long,
        accounts: List<AccountEntity>,
        expenseBreakdown: List<CategoryBreakdownItem>,
        transactions: List<TransactionWithDetails>,
        labels: PdfLabels = PdfLabels(),
        locale: Locale = Locale.US
    ): List<String> {
        val lines = mutableListOf<String>()
        val netFlow = safeNetFlowMinor(totalIncomeMinor, totalExpenseMinor)
        lines += labels.title
        lines += "${labels.periodLabel}: ${period.formatLabel(locale)} | ${labels.generatedLabel}: ${LocalDate.now()}"
        lines += "${labels.netWorthLabel}: ${MoneyMath.format(netWorthBaseMinor, baseCurrency, locale = locale)}"
        lines += "${labels.incomeLabel}: ${MoneyMath.format(totalIncomeMinor, baseCurrency, locale = locale)}"
        lines += "${labels.expenseLabel}: ${MoneyMath.format(totalExpenseMinor, baseCurrency, locale = locale)}"
        lines += "${labels.netCashFlowLabel}: ${MoneyMath.format(netFlow, baseCurrency, showSign = true, locale = locale)}"

        val activeAccounts = accounts.filter { !it.isArchived }
        if (activeAccounts.isNotEmpty()) {
            lines += "--- ${labels.accountsHeading} ---"
            activeAccounts.forEach { acc ->
                val curr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                lines += "${acc.name}: ${MoneyMath.format(acc.currentBalanceMinor, curr, locale = locale)}"
            }
        }
        if (expenseBreakdown.isNotEmpty()) {
            lines += "--- ${labels.spendingByCategoryHeading} ---"
            expenseBreakdown.forEach { item ->
                val pct = (item.shareFraction.toDouble() * 100.0).roundToInt()
                lines += "${item.category.name} ($pct%): ${MoneyMath.format(item.amountBaseMinor, baseCurrency, locale = locale)}"
            }
        }
        val periodStart = period.startEpochMillis()
        val periodEnd = period.endEpochMillisExclusive()
        val allPeriodTxs = transactions.filter { it.transaction.timestamp in periodStart until periodEnd }
        val truncated = allPeriodTxs.size > MAX_REPORT_TRANSACTIONS
        val periodTxs = if (truncated) allPeriodTxs.take(MAX_REPORT_TRANSACTIONS) else allPeriodTxs
        if (periodTxs.isNotEmpty()) {
            lines += "--- ${labels.transactionsHeading} (${allPeriodTxs.size}) ---"
            val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
            periodTxs.forEach { item ->
                val tx = item.transaction
                val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
                val d = Instant.ofEpochMilli(tx.timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                val catOrType = if (tx.isSplit && item.splitItems.isNotEmpty()) {
                    "${labels.splitLabel} (${item.splitItems.size})"
                } else {
                    item.category?.name ?: tx.type.name
                }
                val formattedAmt = if (tx.type == TransactionType.ADJUSTMENT) {
                    MoneyMath.format(tx.amountMinor, curr, showSign = true, locale = locale)
                } else {
                    "${txSignPrefix(tx.type)}${MoneyMath.format(tx.amountMinor, curr, locale = locale)}"
                }
                lines += "$d | $catOrType | $formattedAmt | ${tx.note}"
            }
            if (truncated) {
                lines += String.format(locale, labels.truncatedTemplate, MAX_REPORT_TRANSACTIONS)
            }
        }
        return lines
    }

    private fun writePurePdf14(lines: List<String>, output: OutputStream) {
        val wrappedLines = lines.flatMap { wrapLine(sanitizeTextForPdf(it), MAX_PDF_LINE_CHARS) }
        val pages = wrappedLines.chunked(LINES_PER_PAGE).ifEmpty { listOf(emptyList()) }
        val counting = CountingOutputStream(output)
        val offsets = mutableListOf<Long>()
        fun writeAscii(s: String) = counting.write(s.toByteArray(Charsets.US_ASCII))

        val pageObjIds = pages.indices.map { 4 + it * 2 }

        writeAscii("%PDF-1.4\n")
        offsets += counting.bytesWritten
        writeAscii("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        offsets += counting.bytesWritten
        val kidsStr = pageObjIds.joinToString(" ") { "$it 0 R" }
        writeAscii("2 0 obj << /Type /Pages /Kids [$kidsStr] /Count ${pages.size} >> endobj\n")
        offsets += counting.bytesWritten
        writeAscii("3 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n")

        pages.forEachIndexed { idx, pageLines ->
            val pageObj = 4 + idx * 2
            val contentObj = 5 + idx * 2
            val contentStream = buildString {
                appendLine("BT")
                appendLine("/F1 10 Tf")
                appendLine("40 800 Td")
                appendLine("15 TL")
                pageLines.forEach { safeLine ->
                    appendLine("(${escapePdfLiteral(safeLine)}) Tj T*")
                }
                appendLine("ET")
            }.toByteArray(Charsets.US_ASCII)

            offsets += counting.bytesWritten
            writeAscii("$pageObj 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents $contentObj 0 R >> endobj\n")
            offsets += counting.bytesWritten
            writeAscii("$contentObj 0 obj << /Length ${contentStream.size} >> stream\n")
            counting.write(contentStream)
            writeAscii("endstream endobj\n")
        }

        val xrefOffset = counting.bytesWritten
        writeAscii("xref\n0 ${offsets.size + 1}\n")
        writeAscii("0000000000 65535 f \n")
        offsets.forEach { off ->
            writeAscii(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        writeAscii("trailer << /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        counting.flush()
    }

    internal fun sanitizeTextForPdf(raw: String): String {
        val normalized = raw
            .replace("\u2066", "")
            .replace("\u2067", "")
            .replace("\u2068", "")
            .replace("\u2069", "")
            .replace("\u200E", "")
            .replace("\u200F", "")
            .replace("\u061C", "")
            .replace("\uFEFF", "")
            .replace("\u202A", "")
            .replace("\u202B", "")
            .replace("\u202C", "")
            .replace("\u202D", "")
            .replace("\u202E", "")
            .replace("\u00A0", " ")
            .replace("\u202F", " ")
            .replace("ل.س", "SYP")
            .replace("د.ك", "KWD")
            .replace("ر.س", "SAR")
            .replace("د.إ", "AED")
            .replace("ج.م", "EGP")
            .replace("د.أ", "JOD")
            .replace("ر.ق", "QAR")
            .replace("د.ب", "BHD")
            .replace("ر.ع", "OMR")
            .replace("د.ع", "IQD")
            .replace("ل.ل", "LBP")
            .replace("د.م", "MAD")
            .replace("د.ج", "DZD")
            .replace("د.ت", "TND")
            .replace("د.ل", "LYD")
            .replace("ج.س", "SDG")
            .replace("ر.ي", "YER")
            .replace("€", "EUR ")
            .replace("£", "GBP ")
            .replace("¥", "JPY ")
            .replace("₹", "INR ")
            .replace("₽", "RUB ")
            .replace("₺", "TRY ")
            .replace("₩", "KRW ")
            .replace("₴", "UAH ")
            .replace("₸", "KZT ")
            .replace("₾", "GEL ")
            .replace("֏", "AMD ")
            .replace("₼", "AZN ")
            .replace("฿", "THB ")
            .replace("₱", "PHP ")
            .replace("₫", "VND ")
            .replace("₨", "Rs ")
            .replace("৳", "BDT ")
            .replace("₪", "ILS ")
            .replace("₦", "NGN ")
            .replace("₵", "GHS ")
            .replace("₲", "PYG ")
            .replace("₡", "CRC ")
            .replace("₭", "LAK ")
            .replace("៛", "KHR ")
            .replace("₮", "USDT ")
            .replace("₿", "BTC ")
            .replace("Ξ", "ETH ")
            .replace("zł", "PLN")
            .replace("Kč", "CZK")
            .replace("лв", "BGN")
            .replace("дин", "RSD")
            .replace("ден", "MKD")
            .replace("с", "som")
            .replace("ƒ", "fl")
            .replace("₣", "XPF")
            .replace("؋", "AFN")
            .replace("﷼", "IRR")
            .replace("–", "-")
            .replace("—", "-")
            .replace("\u2212", "-")
            .replace("‘", "'")
            .replace("’", "'")
            .replace("“", "\"")
            .replace("”", "\"")
            .replace("±", "+/-")
            .replace("⇄", "<->")
            .replace("→", "->")
            .replace("←", "<-")
            .replace("•", "*")
            .replace("…", "...")
            .replace("٫", ".")
            .replace("٬", ",")
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\t", " ")
        return buildString(normalized.length) {
            for (ch in normalized) {
                when {
                    ch in '٠'..'٩' -> append(('0'.code + (ch.code - '٠'.code)).toChar())
                    ch in '۰'..'۹' -> append(('0'.code + (ch.code - '۰'.code)).toChar())
                    ch.code in 32..126 -> append(ch)
                    else -> append('?')
                }
            }
        }
    }

    private fun escapePdfLiteral(safeAscii: String): String =
        safeAscii
            .replace("\\", "\\\\")
            .replace("(", "\\(")
            .replace(")", "\\)")

    internal fun wrapLine(text: String, maxChars: Int): List<String> {
        if (text.length <= maxChars) return listOf(text)
        val result = mutableListOf<String>()
        var remaining = text
        while (remaining.length > maxChars) {
            val breakAt = remaining.lastIndexOf(' ', startIndex = maxChars)
            if (breakAt > 0) {
                result += remaining.substring(0, breakAt)
                remaining = remaining.substring(breakAt + 1)
            } else {
                result += remaining.substring(0, maxChars)
                remaining = remaining.substring(maxChars)
            }
        }
        if (remaining.isNotEmpty()) result += remaining
        return result
    }

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() {
            delegate.flush()
        }
    }
}
