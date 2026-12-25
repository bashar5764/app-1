---
name: android-qa-verify
description: >-
  Runs OpenMoney's full Android QA, strict lint, Compose E2E/stress test,
  Room schema invariance, offline permission audit, and release APK verification
  workflow. Use this skill before cutting a release or after bug-fix batches.
---

# OpenMoney Android QA & Release Verification

Follow these steps in order from the repository root to validate a build or prepare a release tag.

## 1. Verify EN/AR String & 6-Form Plural Parity
```bash
python3 -c '
import xml.etree.ElementTree as ET
en = ET.parse("app/src/main/res/values/strings.xml")
ar = ET.parse("app/src/main/res/values-ar/strings.xml")
en_s = {e.attrib["name"] for e in en.findall("string")}
ar_s = {e.attrib["name"] for e in ar.findall("string")}
en_p = {e.attrib["name"] for e in en.findall("plurals")}
ar_p = {e.attrib["name"] for e in ar.findall("plurals")}
assert en_s == ar_s, f"string diff: {en_s ^ ar_s}"
assert en_p == ar_p, f"plural diff: {en_p ^ ar_p}"
for p in ar.findall("plurals"):
    qs = sorted(i.attrib["quantity"] for i in p.findall("item"))
    nm = p.attrib["name"]
    assert qs == ["few", "many", "one", "other", "two", "zero"], f"AR {nm}: {qs}"
print(f"Parity OK: {len(en_s)} strings, {len(en_p)} plurals")
'
```

## 2. Run Full Gradle Verification Gate
```bash
./gradlew testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon --console=plain
```
Confirm:
- All JUnit XML reports under `app/build/test-results/testDebugUnitTest/TEST-*.xml` show `0` failures, `0` errors, and `0` skipped.
- `lintDebug` passes with `0` errors and `0` warnings (`warningsAsErrors = true`).
- `minifyReleaseWithR8`, `lintVitalRelease`, `assembleDebug`, and `assembleRelease` succeed.

## 3. Audit Room Schema Invariance & Offline Permissions
```bash
SCHEMA_DIFF=$(git diff v1.0.0 -- app/schemas/ app/src/main/java/io/openmoney/app/data/local/OpenMoneyDatabase.kt app/src/main/java/io/openmoney/app/data/local/Entities.kt)
test -z "$SCHEMA_DIFF" && echo "Schema v1 unchanged"

AAPT2=$(find /opt/android-sdk/build-tools -name aapt2 -type f | sort -V | tail -n 1)
PERMS=$("$AAPT2" dump permissions app/build/outputs/apk/release/app-release.apk)
echo "$PERMS"
! echo "$PERMS" | grep -qE "android\.permission\.(INTERNET|ACCESS_NETWORK_STATE)" && echo "Zero network permissions verified"
```

## 4. Release Tag & Post-Publish Asset Verification
1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` and add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
2. Re-run Step 2 at the bumped version.
3. Verify `git status` is clean of scratch/temp artifacts, commit on `main`, push `origin main`, tag `v<versionName>`, and push `origin v<versionName>`.
4. Watch GitHub Actions: `gh run watch <run-id> --exit-status`.
5. Download `OpenMoney-v<versionName>.apk` and `SHA256SUMS.txt` into a temporary scratch directory and verify:
   - `sha256sum -c SHA256SUMS.txt`
   - `"$AAPT2" dump permissions OpenMoney-v<versionName>.apk` (no `INTERNET` or `ACCESS_NETWORK_STATE`)
   - `$(find /opt/android-sdk/build-tools -name apksigner -type f | sort -V | tail -n 1) verify --print-certs OpenMoney-v<versionName>.apk`
6. Note in release notes whether CI uses an ephemeral debug keystore (users upgrading need backup/uninstall-once on signature mismatch) until persistent keystore secrets are configured.
7. Delete the downloaded scratch APK after verification.
