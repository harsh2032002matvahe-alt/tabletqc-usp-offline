# TabletQC USP/IP (Offline Android App)

A 100% offline Android application for pharmaceutical tablet quality control based on **USP \<2091\> / IP 2026 (Ch. 2.5.3)** (Weight Variation) and **USP \<1216\> / IP 2026** (Friability).

## Download APK
**[Download TabletQC-USP-offline.apk (v1.4.0, ~47 MB)](https://github.com/harsh2032002matvahe-alt/tabletqc-usp-offline/raw/releases/TabletQC-USP-offline.apk)**

Tap the link above on your Android phone (Android 7.0+ / `minSdk 24`, `targetSdk 35`) and open the downloaded APK to install. (You may need to allow "Install unknown apps" for your browser.)

## Features
- **100% Offline** — Zero `INTERNET` or `ACCESS_NETWORK_STATE` permissions; bundled ML Kit Text Recognition (`com.google.mlkit:text-recognition:16.0.1`) runs entirely on-device with uncompressed model assets.
- **Indent / BMR / Label Photo Scanner (Offline)** — Auto-extract **Product Name, Batch No., Batch Size, MFG Date, EXP Date, and Avg. Weight (mg)** from a gallery photo or camera scan of an Indent, BMR header, or Product/Carton/Drum Label (supports Indian comma grouping like `1,00,000 Tablets`, stacked BMR table cells, automatic **Month/Year (`MM/YYYY`)** date picker & normalization, **Rotate 90° & rescan**, and selective checkbox review before applying).
- **Multiple Weight Variation Checks per Batch (USP/IP 2026)** — Add unlimited weight checks per batch (e.g., `Check 1 (Start)`, `Check 2 (Middle)`, `Check 3 (End)`), each with its own label, photo, unit (`mg`/`g`), editable table, **Total Weight**, Average Weight (vs BMR/Label target), Min/Max, SD, `%RSD`, USP/IP Limit (`≤130 mg`: ±10%, `>130–324 mg`: ±7.5%, `>324 mg`: ±5%), and PASS/FAIL evaluation — plus a combined batch summary bar!
- **Resilient Multi-Pass OCR Engine** — Single-pass background decoding into software `ARGB_8888` bitmaps (with `ImageDecoder` and `InputImage.fromFilePath` fallbacks), automatic **high-contrast grayscale retry** for faint ink/shadows/block handwriting, automatic `90°`/`270°` rotation fallback, handwritten digit cleanup (`O/0`, `l/I/1`, `S/5`, `Z/2`, `B/8`), and clear error diagnostics.
- **Tablet Friability (USP/IP 2026)** — `((W1 − W2) / W1) × 100` in `g` or `mg`, NMT `1.0%` limit, visual defect checkbox, test condition field (`100 rev @ 25 rpm`), and automatic sample size recommendation.
- **Batch Record Logging (Offline SQLite)** — Saves Product Name, Batch No., Batch Size, MFG/EXP Date, BMR/Label Avg. Weight, DT, Hardness (`H`), Thickness (`T`), all Weight Variation checks, Total Weight, linked sheet photos, remarks, and timestamps.
- **History, Search, Filter & Export** — Filter by `PASS` / `FAIL`, search by product/batch, view full multi-check reports with zoomable photos, edit/delete records, and share/export Excel-ready **CSV** (UTF-8 BOM) or formatted text reports.
- **USP/IP Reference Tab** — Offline quick reference for USP/IP limits, formulas, hardness unit conversions, and sheet photography tips.

## Building from Source
Requires JDK 17+, Android SDK (`compileSdk 35`), and Gradle 8.8+:

```bash
gradle testDebugUnitTest assembleDebug --no-daemon
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`
