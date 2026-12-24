# OpenMoney

**OpenMoney** (`io.openmoney.app`) is a free, open-source (**GPL-3.0**), **100% offline** personal finance, expense tracker, and budget manager for Android inspired by **1Money** — built natively with **Kotlin, Jetpack Compose, Material 3, and Room SQLite**.

- **Zero `INTERNET` permission** — explicitly stripped in `AndroidManifest.xml` (`tools:node="remove"`). Your financial data never leaves your device.
- **Zero ads, zero trackers, zero proprietary SDKs** — 100% FOSS and F-Droid ready.

## Features

### 1Money-Style 5-Tab Workflow
1. **Accounts** — Regular (Cash / Bank), **Savings Goals** (target amount & progress bar), **Credit Cards** (credit limit & due-day reminders), and a **Per-Person Debt / IOU Ledger** ("Owed to Me" / "I Owe") supporting both real account movements (excluded from spending/income reports) and note-only IOUs.
2. **Categories** — Signature central **Donut Chart** + 4-column category grid, unlimited Expense & Income categories + **Subcategories**, and **1-tap quick logging** with a built-in **calculator numpad**.
3. **Transactions** — Expense, Income, Transfer (same & cross-currency with custom exchange rate/destination amount), Balance Adjustments, **Split Transactions** (one payment split across multiple categories), **Tags**, local **Receipt Photo Attachments**, full search & multi-filter, pending recurring confirmations, and a toggleable **Monthly Calendar Grid**.
4. **Budget** — Overall & per-category budgets, flexible cycles (Daily / Weekly / Biweekly / Monthly), custom start-of-month payday (1–28), optional rollover, 80% / 100% visual alerts, and a **Daily Safe-to-Spend** allowance calculator.
5. **Overview** — Interactive Donut Chart with **Subcategory drill-down**, Cash Flow summary, 6-month **Income vs. Expense** bar chart, **Net Cash Flow** trend line, and **100% offline PDF Financial Report** export using native Android `PdfDocument`.

### Multi-Currency, Automation, Security & Portability
- **Exact Minor-Unit Arithmetic**: Stored as exact `Long` minor units with `BigDecimal` conversions — zero floating-point rounding bugs.
- **Self-Healing Ledger Integrity**: Atomic Room transactions plus one-tap **Verify & Repair Balances** (`recalculateBalances()`).
- **160+ World Currencies + Custom Currencies**: Full manual exchange rate table (direct, inverse, and base-currency pivot resolution).
- **Recurring & Scheduled Rules**: Powered by `WorkManager` with both **Auto-post** and **Remind-to-confirm** modes, plus credit card due-day alerts.
- **Backups & 1Money Migration**:
  - Plain JSON backup & restore
  - **AES-256-GCM + PBKDF2-HMAC-SHA256** password-encrypted backups (`.omenc`)
  - Raw SQLite `.db` export
  - Automatic scheduled local SAF folder backups with configurable retention (keep last *N* copies)
  - RFC-4180 CSV export/import + dedicated **1Money CSV Importer** (parses `Category (Subcategory)`, cross-currency `AMOUNT 2`, tags, and quoted notes)
- **Privacy & Security**: Salted PBKDF2 PIN lock + Android `BiometricPrompt`, Privacy Mode (one-tap hide balances), and `FLAG_SECURE` screenshot/recents protection.
- **Android Integration**: Jetpack Glance Home Screen Widgets (**Balance Summary** + **Quick Add**) and Launcher Shortcuts.
- **Themes & Languages**: Light, Dark, AMOLED Black, Material You Dynamic Colors, and **English + Arabic (full RTL)**.

## Building from Source

Requirements: JDK 21 (or 17) and Android SDK (API 35).

```bash
# Run unit & Robolectric tests
./gradlew testDebugUnitTest

# Run Android Lint
./gradlew lintDebug

# Build debug & release APKs
./gradlew assembleDebug assembleRelease
```

## License

OpenMoney is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE).