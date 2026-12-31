# TabletQC USP/IP (Offline Android App)

A 100% offline Android application for pharmaceutical tablet quality control based on **USP \<2091\> / IP 2026 (Ch. 2.5.3)** (Weight Variation) and **USP \<1216\> / IP 2026** (Friability).

## Download APK
**[Download TabletQC-USP-offline.apk (v1.3.0, 47.3 MB)](https://github.com/harsh2032002matvahe-alt/tabletqc-usp-offline/raw/releases/TabletQC-USP-offline.apk)**

Tap the link above on your Android phone (Android 7.0+ / `minSdk 24`, `targetSdk 35`) and open the downloaded APK to install. (You may need to allow "Install unknown apps" for your browser.)

## Features
- **100% Offline** — Zero `INTERNET` or `ACCESS_NETWORK_STATE` permissions; bundled ML Kit Text Recognition (`com.google.mlkit:text-recognition:16.0.1`) runs entirely on-device.
- **Indent / BMR / Label Photo Scanner (Offline)** — Auto-extract **Product Name, Batch No., Batch Size, MFG Date, and EXP Date** from a gallery photo or camera scan of an Indent, BMR header, or Product/Carton/Drum Label (supports Indian comma grouping like `1,00,000 Tablets`, stacked BMR table cells, automatic **Month/Year (`MM/YYYY`)** date picker & normalization, and selective checkbox review before applying).
- **Weight Variation from Photo (USP/IP 2026)** — Select a photo or take a photo of a tablet weight log sheet/table:
  - Spatial multi-column row reconstruction & OCR cleanup (normalizes common misreads like `5O0.5` → `500.5`, `50l.7` → `501.7`, decimal commas `502,1` → `502.1`)
  - Filters out serial numbers (`1–30`), dates, times, percentages, and summary/header rows
  - Auto-detects `mg` vs `g` and unchecks outlier values
  - Editable verification table with live per-tablet `%` deviation pills, Average Weight, Min/Max, SD, `%RSD`, USP/IP Limit (`≤130 mg`: ±10%, `>130–324 mg`: ±7.5%, `>324 mg`: ±5%), and PASS/FAIL evaluation (`≤2` tablets `>±1×limit` and `0` tablets `>±2×limit`)
  - Optional metadata hint extraction (`Apply Sheet Info`) for Product Name, Batch No., Batch Size, MFG/EXP Date, W1/W2, DT, Hardness, Thickness
- **Tablet Friability (USP/IP 2026)** — `((W1 − W2) / W1) × 100` in `g` or `mg`, NMT `1.0%` limit, visual defect checkbox, test condition field (`100 rev @ 25 rpm`), and automatic sample size recommendation.
- **Batch Record Logging (Offline SQLite)** — Saves Product Name, Batch No., Batch Size, MFG Date, EXP Date, DT, Hardness (`H`), Thickness (`T`), individual tablet weights, linked sheet photo, calculated metrics, and remarks.
- **History, Search, Filter & Export** — Filter by `PASS` / `FAIL`, search by product/batch, view full reports with zoomable photos, edit/delete records, and share/export Excel-ready **CSV** (UTF-8 BOM) or formatted text reports.
- **USP/IP Reference Tab** — Offline quick reference for USP/IP limits, formulas, hardness unit conversions, and sheet photography tips.

## Building from Source
Requires JDK 17+, Android SDK (`compileSdk 35`), and Gradle 8.8+:

```bash
gradle testDebugUnitTest assembleDebug --no-daemon
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`
