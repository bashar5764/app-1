package io.openmoney.app.data.backup

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import io.openmoney.app.core.money.CurrencyCatalog
import io.openmoney.app.core.money.CurrencyInfo
import io.openmoney.app.core.money.MoneyMath
import io.openmoney.app.core.period.DatePeriod
import io.openmoney.app.data.local.AccountEntity
import io.openmoney.app.data.repository.CategoryBreakdownItem
import io.openmoney.app.data.repository.TransactionWithDetails
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 100% offline PDF Financial Report generator using native Android [PdfDocument]
 * (with full Unicode/RTL Canvas rendering on Android devices, and a standards-compliant
 * pure-Kotlin PDF 1.4 fallback for headless JVM/test runtimes where native Skia PDF is unavailable).
 */
object PdfReportGenerator {
    private const val PAGE_WIDTH = 595 // A4 at 72 DPI
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 40f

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
        transactions: List<TransactionWithDetails>
    ) {
        val nativeResult = runCatching {
            generateWithAndroidPdfDocument(
                output = output,
                period = period,
                baseCurrency = baseCurrency,
                customCurrencies = customCurrencies,
                netWorthBaseMinor = netWorthBaseMinor,
                totalIncomeMinor = totalIncomeMinor,
                totalExpenseMinor = totalExpenseMinor,
                accounts = accounts,
                expenseBreakdown = expenseBreakdown,
                transactions = transactions
            )
        }
        if (nativeResult.isFailure) {
            val lines = buildPlainReportLines(
                period = period,
                baseCurrency = baseCurrency,
                customCurrencies = customCurrencies,
                netWorthBaseMinor = netWorthBaseMinor,
                totalIncomeMinor = totalIncomeMinor,
                totalExpenseMinor = totalExpenseMinor,
                accounts = accounts,
                expenseBreakdown = expenseBreakdown,
                transactions = transactions
            )
            writePurePdf14(lines, output)
        }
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
        transactions: List<TransactionWithDetails>
    ) {
        val doc = PdfDocument()
        try {
            var pageNumber = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
            var canvas = page.canvas
            var y = MARGIN

            val titlePaint = Paint().apply {
                color = Color.parseColor("#0E6B58")
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }
            val headingPaint = Paint().apply {
                color = Color.parseColor("#171D1B")
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }
            val bodyPaint = Paint().apply {
                color = Color.parseColor("#222222")
                textSize = 10.5f
                isAntiAlias = true
            }
            val mutedPaint = Paint().apply {
                color = Color.parseColor("#666666")
                textSize = 9.5f
                isAntiAlias = true
            }
            val linePaint = Paint().apply {
                color = Color.parseColor("#DDDDDD")
                strokeWidth = 1f
            }

            fun ensureSpace(needed: Float) {
                if (y + needed > PAGE_HEIGHT - MARGIN) {
                    doc.finishPage(page)
                    pageNumber++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create())
                    canvas = page.canvas
                    y = MARGIN
                }
            }

            canvas.drawText("OpenMoney — Financial Report", MARGIN, y + 18f, titlePaint)
            y += 28f
            canvas.drawText(
                "Period: ${period.formatLabel()}   •   Generated: ${LocalDate.now()}",
                MARGIN, y + 10f, mutedPaint
            )
            y += 22f
            canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, linePaint)
            y += 18f

            canvas.drawText("Summary (${baseCurrency.code})", MARGIN, y, headingPaint)
            y += 18f
            val netFlow = totalIncomeMinor - totalExpenseMinor
            canvas.drawText("Total Net Worth: ${MoneyMath.format(netWorthBaseMinor, baseCurrency)}", MARGIN, y, bodyPaint)
            y += 15f
            canvas.drawText("Period Income: ${MoneyMath.format(totalIncomeMinor, baseCurrency)}", MARGIN, y, bodyPaint)
            y += 15f
            canvas.drawText("Period Expense: ${MoneyMath.format(totalExpenseMinor, baseCurrency)}", MARGIN, y, bodyPaint)
            y += 15f
            canvas.drawText("Net Cash Flow: ${MoneyMath.format(netFlow, baseCurrency, showSign = true)}", MARGIN, y, bodyPaint)
            y += 22f

            if (accounts.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText("Accounts", MARGIN, y, headingPaint)
                y += 16f
                for (acc in accounts.filter { !it.isArchived }) {
                    ensureSpace(18f)
                    val curr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                    canvas.drawText("${acc.name} (${acc.type.name})", MARGIN, y, bodyPaint)
                    canvas.drawText(MoneyMath.format(acc.currentBalanceMinor, curr), PAGE_WIDTH - MARGIN - 120f, y, bodyPaint)
                    y += 15f
                }
                y += 12f
            }

            if (expenseBreakdown.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText("Spending by Category", MARGIN, y, headingPaint)
                y += 16f
                for (item in expenseBreakdown) {
                    ensureSpace(18f)
                    val pct = "${(item.shareFraction * 100).toInt()}%"
                    canvas.drawText("${item.category.name} ($pct)", MARGIN, y, bodyPaint)
                    canvas.drawText(MoneyMath.format(item.amountBaseMinor, baseCurrency), PAGE_WIDTH - MARGIN - 120f, y, bodyPaint)
                    y += 15f
                }
                y += 12f
            }

            val periodStart = period.startEpochMillis()
            val periodEnd = period.endEpochMillisExclusive()
            val periodTxs = transactions.filter { it.transaction.timestamp in periodStart until periodEnd }
            if (periodTxs.isNotEmpty()) {
                ensureSpace(40f)
                canvas.drawText("Transactions (${periodTxs.size})", MARGIN, y, headingPaint)
                y += 16f
                val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
                for (item in periodTxs) {
                    ensureSpace(16f)
                    val tx = item.transaction
                    val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
                    val d = Instant.ofEpochMilli(tx.timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                    val label = (item.category?.name ?: tx.type.name).take(22)
                    val note = tx.note.take(26)
                    canvas.drawText("$d  $label  $note", MARGIN, y, bodyPaint)
                    canvas.drawText(MoneyMath.format(tx.amountMinor, curr), PAGE_WIDTH - MARGIN - 110f, y, bodyPaint)
                    y += 14f
                }
            }

            doc.finishPage(page)
            doc.writeTo(output)
            output.flush()
        } finally {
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
        transactions: List<TransactionWithDetails>
    ): List<String> {
        val lines = mutableListOf<String>()
        val netFlow = totalIncomeMinor - totalExpenseMinor
        lines += "OpenMoney Financial Report"
        lines += "Period: ${period.formatLabel()} | Generated: ${LocalDate.now()}"
        lines += "Total Net Worth: ${MoneyMath.format(netWorthBaseMinor, baseCurrency)}"
        lines += "Period Income: ${MoneyMath.format(totalIncomeMinor, baseCurrency)}"
        lines += "Period Expense: ${MoneyMath.format(totalExpenseMinor, baseCurrency)}"
        lines += "Net Cash Flow: ${MoneyMath.format(netFlow, baseCurrency, showSign = true)}"
        if (accounts.isNotEmpty()) {
            lines += "--- Accounts ---"
            accounts.filter { !it.isArchived }.forEach { acc ->
                val curr = CurrencyCatalog.find(acc.currencyCode, customCurrencies)
                lines += "${acc.name}: ${MoneyMath.format(acc.currentBalanceMinor, curr)}"
            }
        }
        if (expenseBreakdown.isNotEmpty()) {
            lines += "--- Spending by Category ---"
            expenseBreakdown.forEach { item ->
                lines += "${item.category.name} (${(item.shareFraction * 100).toInt()}%): ${MoneyMath.format(item.amountBaseMinor, baseCurrency)}"
            }
        }
        val periodStart = period.startEpochMillis()
        val periodEnd = period.endEpochMillisExclusive()
        val periodTxs = transactions.filter { it.transaction.timestamp in periodStart until periodEnd }
        if (periodTxs.isNotEmpty()) {
            lines += "--- Transactions (${periodTxs.size}) ---"
            val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
            periodTxs.forEach { item ->
                val tx = item.transaction
                val curr = CurrencyCatalog.find(tx.currencyCode, customCurrencies)
                val d = Instant.ofEpochMilli(tx.timestamp).atZone(ZoneId.systemDefault()).toLocalDate().format(dateFmt)
                lines += "$d | ${item.category?.name ?: tx.type.name} | ${MoneyMath.format(tx.amountMinor, curr)} | ${tx.note}"
            }
        }
        return lines
    }

    private fun writePurePdf14(lines: List<String>, output: OutputStream) {
        val pages = lines.chunked(48).ifEmpty { listOf(emptyList()) }
        val buf = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        fun writeAscii(s: String) = buf.write(s.toByteArray(Charsets.US_ASCII))

        fun sanitizeForAsciiPdf(raw: String): String {
            val normalized = raw
                .replace("ل.س", "SYP")
                .replace("د.ك", "KWD")
                .replace("ر.س", "SAR")
                .replace("د.إ", "AED")
                .replace("€", "EUR ")
                .replace("£", "GBP ")
                .replace("¥", "JPY ")
                .replace("₹", "INR ")
                .replace("₽", "RUB ")
                .replace("₿", "BTC ")
                .replace("Ξ", "ETH ")
                .replace("–", "-")
                .replace("—", "-")
                .replace("•", "*")
            return normalized
                .map { ch -> if (ch.code in 32..126) ch else '?' }
                .joinToString("")
                .replace("\\", "\\\\")
                .replace("(", "\\(")
                .replace(")", "\\)")
        }

        val pageObjIds = pages.indices.map { 4 + it * 2 }

        writeAscii("%PDF-1.4\n")
        offsets += buf.size()
        writeAscii("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        offsets += buf.size()
        val kidsStr = pageObjIds.joinToString(" ") { "$it 0 R" }
        writeAscii("2 0 obj << /Type /Pages /Kids [$kidsStr] /Count ${pages.size} >> endobj\n")
        offsets += buf.size()
        writeAscii("3 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n")

        pages.forEachIndexed { idx, pageLines ->
            val pageObj = 4 + idx * 2
            val contentObj = 5 + idx * 2
            val contentStream = buildString {
                appendLine("BT")
                appendLine("/F1 11 Tf")
                appendLine("40 800 Td")
                appendLine("15 TL")
                pageLines.forEach { raw ->
                    appendLine("(${sanitizeForAsciiPdf(raw)}) Tj T*")
                }
                appendLine("ET")
            }.toByteArray(Charsets.US_ASCII)

            offsets += buf.size()
            writeAscii("$pageObj 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> /Contents $contentObj 0 R >> endobj\n")
            offsets += buf.size()
            writeAscii("$contentObj 0 obj << /Length ${contentStream.size} >> stream\n")
            buf.write(contentStream)
            writeAscii("endstream endobj\n")
        }

        val xrefOffset = buf.size()
        writeAscii("xref\n0 ${offsets.size + 1}\n")
        writeAscii("0000000000 65535 f \n")
        offsets.forEach { off ->
            writeAscii(String.format(java.util.Locale.US, "%010d 00000 n \n", off))
        }
        writeAscii("trailer << /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")

        output.write(buf.toByteArray())
        output.flush()
    }
}
