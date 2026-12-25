---
description: OpenMoney architecture invariants, offline privacy constraints, localization rules, and Robolectric Compose testing conventions.
---

# OpenMoney Engineering Rules

These rules apply to all code, resource, test, and CI changes in this repository (`io.openmoney.app`).

## Hard Invariants
1. **Strictly Offline (Zero Network Permissions)**: Never add `android.permission.INTERNET`, `android.permission.ACCESS_NETWORK_STATE`, analytics, crash reporting, or remote SDKs. Always verify the **built release APK** via `aapt2 dump permissions app/build/outputs/apk/release/app-release.apk`.
2. **Room Schema v1 Freeze**: Keep `app/schemas/.../1.json`, `OpenMoneyDatabase.kt`, and `Entities.kt` upgrade-safe and unchanged (`identityHash = ac12cbcea36c877e973f0172ff4bff65`) unless the user explicitly approves a versioned Room migration with tests. Keep JSON and AES-256-GCM backups 100% backward compatible.
3. **Stable Toolchain & SDK Bounds**: Preserve `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`, and existing dependency versions in `gradle/libs.versions.toml` unless explicitly asked to upgrade.
4. **Repository Hygiene**: Never commit private keystores, tokens, scratch APKs, or `.agents/teamwork/` metadata.

## Money, Data & Concurrency Safety
- Store and compute monetary amounts in minor-unit integers (`Long`) / `BigDecimal` / `BigInteger` — never `Float` or `Double` for ledger balances.
- **API 26 Compatibility**: Never call `BigInteger.longValueExact()`, `intValueExact()`, or other API 31+ methods (always check bounds against `BigInteger.valueOf(Long.MIN_VALUE..Long.MAX_VALUE)` before `.toLong()`). `BigDecimal.longValueExact()` is safe on API 26.
- Always rethrow `CancellationException` inside coroutine `try/catch` blocks; avoid swallowing cancellation with `runCatching`.
- Guard destructive actions (account, category, person, entry, budget, rate, currency, recurring rule, PIN removal, backup restore) with confirmation `AlertDialog`s showing real impact counts.
- Delete replaced receipt files only **post-commit** inside `LedgerRepository.saveTransaction(...)`, never before the database transaction succeeds.
- Keep `OpenMoneySessionViewModel` unlock state strictly in process memory (do not put `unlocked` in `SavedStateHandle` or `rememberSaveable`).
- Suppress false background PIN re-locks via `onSuppressNextBackgroundLock()` before launching SAF pickers, receipt pickers, biometric prompts, notification permission dialogs, or share intents.
- Always check `contentResolver.openOutputStream(uri) ?: return@withContext false` before reporting backup/CSV export success.

## Localization & Strict Lint
- Keep `app/src/main/res/values/strings.xml` and `app/src/main/res/values-ar/strings.xml` 100% key-matched.
- Every `<plurals>` entry in `values-ar/strings.xml` **must** define all 6 CLDR Arabic forms: `zero`, `one`, `two`, `few`, `many`, and `other`.
- Mark strings containing literal `%` signs (such as `"80%/100%"`) with `formatted="false"` in both EN and AR files.
- Keep `lint { abortOnError = true; warningsAsErrors = true; checkReleaseBuilds = true }` clean with **0 errors and 0 warnings** — prefer real fixes (e.g., proper `<plurals>`, `remember` + `LaunchedEffect` when Compose lint flags `produceState`) over `tools:ignore` suppressions.
- Use `MoneyMath.formatBidi(...)` for currency displays and mirror directional glyphs (e.g., transfer arrow `←` in RTL vs `→` in LTR).

## Robolectric & Compose UI Testing Gotchas
- Keep the Google Maven Central mirror configured in `app/build.gradle.kts` (`robolectric.dependency.repo.url=https://maven-central.storage-download.googleapis.com/maven2`) so CI does not hit Maven Central rate limits.
- **Avoid `@Config(qualifiers = "w411dp-h915dp-*")`** on Robolectric 4.13 + Compose 1.7 tests containing `AlertDialog`: it triggers an infinite `DialogLayout` re-measure loop (`AppNotIdleException` → `ShadowLineBreaker` `NativeObjRegistry` OOM). Use default qualifiers with `.performScrollTo()`.
- Do not wrap `composeRule.setContent` inside `runTest`; run DataStore/DB setup in `runBlocking` beforehand, then call `composeRule.waitForIdle()`.
- For interactive click tests inside `TransactionEntrySheet`, pass `embedInModalSheet = false` (bypassing Robolectric's `ModalBottomSheet` popup touch-routing offset) while keeping at least one test mounted with the default `embedInModalSheet = true`.
- When asserting on Compose `AlertDialog` buttons stacked above another dialog or `ModalBottomSheet`, disambiguate duplicate labels with `onAllNodesWithText(...).onLast()`, `onFirst()`, or `hasClickAction()`.
