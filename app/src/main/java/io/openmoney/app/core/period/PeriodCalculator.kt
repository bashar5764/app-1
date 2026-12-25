package io.openmoney.app.core.period

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

enum class PeriodType {
    DAY, WEEK, BIWEEK, MONTH, YEAR, ALL, CUSTOM
}

data class DatePeriod(
    val type: PeriodType,
    val startDate: LocalDate,
    val endDate: LocalDate // inclusive
) {
    fun startEpochMillis(zoneId: ZoneId = ZoneId.systemDefault()): Long =
        startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()

    fun endEpochMillisExclusive(zoneId: ZoneId = ZoneId.systemDefault()): Long =
        endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

    fun totalDays(): Long = ChronoUnit.DAYS.between(startDate, endDate) + 1

    fun remainingDaysInclusive(today: LocalDate = LocalDate.now()): Long {
        if (today.isAfter(endDate)) return 0L
        val effectiveStart = if (today.isBefore(startDate)) startDate else today
        return ChronoUnit.DAYS.between(effectiveStart, endDate) + 1
    }

    fun formatLabel(locale: Locale = Locale.getDefault()): String {
        val monthYearFmt = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
        val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        val shortDayFmt = DateTimeFormatter.ofPattern("d MMM", locale)
        return when (type) {
            PeriodType.DAY -> startDate.format(dayFmt)
            PeriodType.WEEK, PeriodType.BIWEEK, PeriodType.CUSTOM ->
                "${startDate.format(shortDayFmt)} – ${endDate.format(dayFmt)}"
            PeriodType.MONTH -> {
                if (startDate.dayOfMonth == 1 && endDate == startDate.withDayOfMonth(startDate.lengthOfMonth())) {
                    startDate.format(monthYearFmt)
                } else if (startDate.year == endDate.year) {
                    "${startDate.format(shortDayFmt)} – ${endDate.format(dayFmt)}"
                } else {
                    "${startDate.format(dayFmt)} – ${endDate.format(dayFmt)}"
                }
            }
            PeriodType.YEAR -> startDate.year.toString()
            PeriodType.ALL -> if (locale.language == "ar") "كل الوقت" else "All Time"
        }
    }
}

object PeriodCalculator {
    private val biweekEpoch = LocalDate.of(1970, 1, 5) // Monday
    private val allTimeStart = LocalDate.of(1900, 1, 1)
    private val allTimeEnd = LocalDate.of(2999, 12, 31)

    fun currentPeriod(
        type: PeriodType,
        anchor: LocalDate = LocalDate.now(),
        monthStartDay: Int = 1,
        firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY
    ): DatePeriod {
        val safeStartDay = monthStartDay.coerceIn(1, 28)
        return when (type) {
            PeriodType.DAY -> DatePeriod(type, anchor, anchor)
            PeriodType.WEEK -> {
                val start = anchor.with(TemporalAdjusters.previousOrSame(firstDayOfWeek))
                DatePeriod(type, start, start.plusDays(6))
            }
            PeriodType.BIWEEK -> {
                val epochStart = biweekEpoch.with(TemporalAdjusters.nextOrSame(firstDayOfWeek))
                val daysSince = ChronoUnit.DAYS.between(epochStart, anchor)
                val bucketIndex = Math.floorDiv(daysSince, 14L)
                val start = epochStart.plusDays(bucketIndex * 14L)
                DatePeriod(type, start, start.plusDays(13))
            }
            PeriodType.MONTH -> {
                val start = if (anchor.dayOfMonth >= safeStartDay) {
                    anchor.withDayOfMonth(safeStartDay)
                } else {
                    anchor.minusMonths(1).withDayOfMonth(safeStartDay)
                }
                val end = start.plusMonths(1).minusDays(1)
                DatePeriod(type, start, end)
            }
            PeriodType.YEAR -> {
                val start = LocalDate.of(anchor.year, 1, 1)
                val end = LocalDate.of(anchor.year, 12, 31)
                DatePeriod(type, start, end)
            }
            PeriodType.ALL -> {
                DatePeriod(type, allTimeStart, allTimeEnd)
            }
            PeriodType.CUSTOM -> {
                DatePeriod(type, anchor.withDayOfMonth(1), anchor)
            }
        }
    }

    fun shift(period: DatePeriod, delta: Long, monthStartDay: Int = 1): DatePeriod {
        if (delta == 0L || period.type == PeriodType.ALL) return period
        return when (period.type) {
            PeriodType.DAY -> {
                val safeDelta = delta.coerceIn(-MAX_SHIFT_DAYS, MAX_SHIFT_DAYS)
                val d = period.startDate.plusDays(safeDelta)
                DatePeriod(PeriodType.DAY, d, d)
            }
            PeriodType.WEEK -> {
                val safeDelta = delta.coerceIn(-MAX_SHIFT_WEEKS, MAX_SHIFT_WEEKS)
                val s = period.startDate.plusWeeks(safeDelta)
                DatePeriod(PeriodType.WEEK, s, s.plusDays(6))
            }
            PeriodType.BIWEEK -> {
                val safeDelta = delta.coerceIn(-MAX_SHIFT_BIWEEKS, MAX_SHIFT_BIWEEKS)
                val s = period.startDate.plusWeeks(Math.multiplyExact(safeDelta, 2L))
                DatePeriod(PeriodType.BIWEEK, s, s.plusDays(13))
            }
            PeriodType.MONTH -> {
                val safeDelta = delta.coerceIn(-MAX_SHIFT_MONTHS, MAX_SHIFT_MONTHS)
                val safe = monthStartDay.coerceIn(1, 28)
                val s = period.startDate.plusMonths(safeDelta).withDayOfMonth(safe)
                DatePeriod(PeriodType.MONTH, s, s.plusMonths(1).minusDays(1))
            }
            PeriodType.YEAR -> {
                val safeDelta = delta.coerceIn(-MAX_SHIFT_YEARS, MAX_SHIFT_YEARS)
                val s = period.startDate.plusYears(safeDelta).withMonth(1).withDayOfMonth(1)
                DatePeriod(PeriodType.YEAR, s, s.withMonth(12).withDayOfMonth(31))
            }
            PeriodType.CUSTOM -> {
                val span = period.totalDays().coerceAtLeast(1L)
                val maxSteps = (MAX_SHIFT_DAYS / span).coerceAtLeast(1L)
                val safeDelta = delta.coerceIn(-maxSteps, maxSteps)
                val s = period.startDate.plusDays(Math.multiplyExact(span, safeDelta))
                DatePeriod(PeriodType.CUSTOM, s, s.plusDays(span - 1))
            }
            PeriodType.ALL -> period
        }
    }

    private const val MAX_SHIFT_YEARS = 10_000L
    private const val MAX_SHIFT_MONTHS = 120_000L
    private const val MAX_SHIFT_BIWEEKS = 260_000L
    private const val MAX_SHIFT_WEEKS = 520_000L
    private const val MAX_SHIFT_DAYS = 3_650_000L

    /**
     * Minus-inspired Safe-to-Spend daily allowance:
     * remainingBudgetMinor / remainingDaysInclusive (floored to 0 if overspent or period ended).
     */
    fun safeToSpendPerDayMinor(
        limitMinor: Long,
        spentMinor: Long,
        period: DatePeriod,
        today: LocalDate = LocalDate.now()
    ): Long {
        val remaining = java.math.BigInteger.valueOf(limitMinor)
            .subtract(java.math.BigInteger.valueOf(spentMinor))
        if (remaining <= java.math.BigInteger.ZERO) return 0L
        val daysLeft = period.remainingDaysInclusive(today)
        if (daysLeft <= 0L) return 0L
        return remaining.divide(java.math.BigInteger.valueOf(daysLeft))
            .coerceAtMost(java.math.BigInteger.valueOf(Long.MAX_VALUE))
            .toLong()
    }

    fun epochMillisToLocalDate(millis: Long, zoneId: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zoneId).toLocalDate()

    /**
     * Material 3 DatePicker emits UTC midnight for the selected calendar date.
     * Convert that calendar date to local midday so western timezones never shift back a day.
     */
    fun utcDateMillisToLocalMillis(
        utcDateMillis: Long,
        existingLocalMillis: Long? = null,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val selectedDate = Instant.ofEpochMilli(utcDateMillis).atZone(ZoneOffset.UTC).toLocalDate()
        val time = existingLocalMillis?.let {
            Instant.ofEpochMilli(it).atZone(zoneId).toLocalTime()
        } ?: LocalTime.NOON
        return selectedDate.atTime(time).atZone(zoneId).toInstant().toEpochMilli()
    }

    fun localMillisToUtcMidnightMillis(
        localMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        val localDate = epochMillisToLocalDate(localMillis, zoneId)
        return localDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }
}
