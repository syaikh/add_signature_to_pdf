# Plan: Offline Android PDF Signer

> Status: M0–M6 complete; offline Android releases v0.1.0–v0.1.4 shipped (latest **v0.1.4**, Dec 2026, versionCode 5). Release signing and R8/resource shrinking are configured; CI remains optional. Created after requirement assessment.

## Decisions

| Question | Decision |
|---|---|
| Target platform | **Android only** (no iOS) |
| Processing | **Fully offline** — engine runs on-device, no server |
| UI stack | **Native Kotlin + Jetpack Compose** |
| PDF engine | **Apache PDFBox** (Apache-2.0) |
| License constraint | **Permissive only — no AGPL anywhere in the APK** |

Rationale: the current engine wraps PyMuPDF (AGPL), which is fine server-side but
becomes an obligation once shipped inside an APK. PDFBox is Apache-2.0 and has
built-in text-position extraction. **M1 finding: PDFBox has no redaction API in
any version**, so `src/pdf/writer.py`'s redaction step is ported as
content-stream surgery (`ContentSurgery.kt`) — see M1 findings below.

## Architecture

Self-contained Android project under `mobile/` in this repo. The Python
backend (`web/`), CLI (`cli/`), and deploy config are **untouched** — the mobile
app shares no runtime code with them, only the algorithm.

```
mobile/
├── settings.gradle.kts / gradle wrapper / libs.versions.toml
├── engine/                     # plain Kotlin/JVM module (PDFBox), JVM-testable
│   ├── src/main/kotlin/…       # port of src/ + src/pdf/
│   └── src/test/kotlin/…       # parity tests vs test_main.py
├── awt-stubs/                  # java.awt/javax.imageio replacement classes (M1)
│   └── src/main/java/java/…    # only consumed by :app; JVM tests use real AWT
└── app/                        # Jetpack Compose UI
    └── src/main/kotlin/…       # screens, SAF picking, PdfRenderer preview
```

`engine/` stays Android-free so unit tests run fast on the JVM; only `app/`
touches Android APIs.

## Engine port map (Python → Kotlin/PDFBox)

| Current code | Port target | Difficulty |
|---|---|---|
| `src/core/models.py` constants/dataclasses | Kotlin constants + data classes | trivial |
| `src/core/layout.py` `PageLayout` (blocks/lines, alignment) | `PDFTextStripper` subclass capturing `TextPosition` boxes → line rects; block-clustering heuristic | **medium — main parity risk** |
| `src/pdf/space_finder.py` (4 functions) | direct port — pure rect math (`fitz.Rect` → own rect type) | trivial |
| `src/core/dimensions.py`, `src/core/position.py` | direct port — pure math | trivial |
| `src/pdf/writer.py` redact + insert image | **content-stream surgery** (`ContentSurgery.kt`): tokenize the page content stream, decode string operands via font `ToUnicode`, byte-patch `{{SIGNATURE}}` out of `Tj`/`TJ`/`'`/`"` ops; then white-fill rect + `PDImageXObject` overlay. (PDFBox has no redaction API.) **done + parity-verified at M1** | easy (was medium) |
| `src/core/transparency.py` (NumPy white→alpha) | `Bitmap.getPixels`/`setPixels` loop — same threshold/softness algorithm | easy |
| `src/processing/pipeline.py` `process_pdf(bytes→bytes)` | same flow over `PDDocument.load(bytes)` | easy |
| `src/processing/batch.py` (folder-based) | replaced by in-app multi-file flow + ZIP via `java.util.zip` | n/a |
| Preview API (`web/routers/preview.py`) | engine exposes `Pipeline.analyzePdf()` (dry-run decision chain, no mutation); pages rendered with built-in `android.graphics.pdf.PdfRenderer` (zero extra deps) | easy |

Unused on mobile: `cli/`, `web/` (auth, ratelimit, session), `deploy/`.

## App flow (MVP)

1. Pick PDF(s) via SAF (`ACTION_OPEN_DOCUMENT`, multi-select)
2. Pick/capture signature image (camera or gallery) with transparency preview
3. Enter signer name
4. **Preview step**: render pages via `PdfRenderer`, overlay detected
   `{{SIGNATURE}}` rects
5. Sign in a background coroutine with progress
6. Save via SAF (`ACTION_CREATE_DOCUMENT`) or share
7. Batch mode: N files → progress list → save-all / ZIP export
8. Persist signature encrypted on-device (M5: Android Keystore AES-256-GCM + private prefs) for reuse, removable from the Signature step

## Milestones (~2–3 weeks)

| # | Work | Est. |
|---|---|---|
| **M0** ✅ | Toolchain: Android SDK, Gradle, empty Compose app running on emulator/device | 0.5–1 day |
| **M1** ✅ | **PDFBox-on-Android spike (de-risk gate)** — see M1 findings below. | 1–2 days |
| **M2** ✅ | Engine port + parity unit tests mirroring `test_main.py`, fixtures from `input/` — see M2 findings below | 2–3 days |
| **M3** ✅ | Compose UI: pick → signature → name → sign → save/share — see M3 findings below | 3–5 days |
| **M4** ✅ | Preview overlays + multi-file batch with progress and ZIP export — see M4 findings below | 2–3 days |
| **M5** ✅ | Polish: stored signature, error states, icon/splash, OSS-license notice, README section — see M5 findings below | 1–2 days |
| **M6** ✅ | Hardening, bugfixes, performance pass: sanitizer/engine fail-closed fixes, app concurrency/robustness, share/security polish, preview caching, tests — see M6 findings below | 1–2 days |

## M1 findings (Dec 2026) — spike PASSED on device

Gate result: `SPIKE PASS` on API 36 emulator (`-gpu guest`; the default GPU
SIGSEGVs on this host). Sample PDF **and** the Majeeda fixture from `input/`
loaded → placeholder rect found → content-stream surgery → white fill +
signature XObject → saved → verified, all on-device.

**Engine choice:** PDFBox **3.0.8** (Apache-2.0, latest). `pdfbox-io` uses
`MethodHandle.invoke`, which D8 only dexes for **API 26+ → minSdk = 26**
(was 24; no PDFBox version fixes this).

**Redaction → content-stream surgery.** PDFBox has no redaction API in any
version. `engine/.../ContentSurgery.kt` tokenizes the page content stream,
tracks `Tf` fonts, decodes hex/literal string operands through the font's
`ToUnicode` (2-byte codes for `PDType0Font`), and byte-patches `{{SIGNATURE}}`
out of `Tj`/`TJ`/`'`/`"` operators (bracket arrays need a `closeToArr` map —
`[` is its own token, `]` closes it). JVM tests: 4/4 pass; placeholder no
longer extractable from any output.

**`java.awt` on Android — solved with `awt-stubs/`.**
- Android runtime has **zero** `java.awt.geom`/`java.awt.image`/
  `javax.imageio` classes (checked `core-oj.jar`, `core-libart.jar`);
  `android.jar` only has `java.awt.font.{NumericShaper,TextAttribute}`.
- First on-device run crashed at `PDDocument.<clinit>` (its AWT "voodoo probe"
  catches `IOException`/`UnsatisfiedLinkError` but not `NoClassDefFoundError`).
- What PDFBox actually executes on the text-extraction path (bytecode audit):
  `PDDocument.<clinit>` (`Point`, `Raster.createBandedRaster`,
  `BufferedImage`), `clipToRect` on every content stream
  (`PDRectangle.transform` → `GeneralPath`, `PDGraphicsState` clip bookkeeping
  via `Area`/`Path2D`), font-matrix `AffineTransform`/`Point2D`, and image
  classes for type resolution only. **Graphics operators (`m`/`l`/`re`/`W`) are
  never registered by `LegacyPDFStreamEngine` → `unsupportedOperator()` is a
  no-op**; images are skipped by `DrawObject` before any decode, so no
  `javax.imageio` code ever runs.
- `awt-stubs/` compiles ~42 replacement classes with **`--release 8`** — the
  only javac mode that accepts `package java.awt` (JDK 9+ modules reject it).
  Only `:app` depends on it; JVM tests keep the platform's real AWT via
  parent-first class loading. ART loads app-DEX `java.*` classes without
  complaint (this was an untested assumption — now proven).
- Both stub-gap and execution audit are iterative-safe: a missing class fails
  loudly with `NoClassDefFoundError` naming itself.

**Parity proof (Majeeda fixture):** on-device rect `[405.2, 654.1, 472.5,
664.1]` vs PyMuPDF `[405.19, 654.12, 472.47, 664.08]` → **<0.01pt deviation**.
Output re-verified on the host with PyMuPDF: placeholder gone, blue signature
pixels present inside the expected rect.

**M1 scaffolding cleanup (done at M2, finished in the post-M2 review):**
`DebugTest.kt` deleted; `SpikeActivity` + debug manifest entry + fixture
asset (`app/src/debug/`) retired — `:app:assembleDebug` verified after
removal. `Spike.kt` / `SpikeTest.kt` were superseded by `Pipeline` and
deleted in the post-M2 review; `ContentSurgery.kt` remains a real `engine`
source (surgery runs inside the production pipeline).

## M2 findings (Dec 2026) — parity PASSED

**Gate result:** `./gradlew build` green — **5/5 tests**, all 3 fixtures
from `input/` at full parity against `tools/dump_golden.py` (which runs the
real Python modules; goldens in `engine/src/test/resources/golden/`).

`PipelineTest` asserts every recorded intermediate per page: page size,
placeholder + signer-name search rects, raw block/line bboxes **and line
order**, and the whole per-placeholder decision chain (space lookups,
boundaries, dimensions, alignment, final image rect) at 0.01 pt tolerance,
plus: placeholder absent from the signed output (surgery), and the signed
output **renders** with the signature's blue block inside the computed
image rect. `TransparencyTest` locks the numpy uint8-wrap behaviour
(probe pixel (235,245,250) → alpha 127). `SpikeTest` (M1) stayed green
until it was retired in the post-M2 review.

### Post-M2 code review fixes (applied before M3)

Review of the M0–M2 commit found one silent-failure bug, crash vectors on
untrusted PDFs and test/architecture gaps; all fixed, tests green:

- **B1 `/Contents` arrays**: array elements are `COSObject` wrappers after
  reload — `arr.get(i) as? COSStream` always failed, so every stream was
  silently skipped (surgery no-op on multi-stream PDFs). Now `getObject(i)`.
- **B2 byte offsets**: `decode()` returns per-char source-byte spans
  (`Decoded`), so cuts land on code boundaries when a code maps to several
  chars (ligatures) or none (`.notdef`) — previously an
  `IndexOutOfBoundsException` or a partial placeholder surviving.
- **B3 hex strings**: non-hex chars dropped and odd-length hex zero-padded
  (spec) instead of `NumberFormatException` on malformed input.
- **B4 overlapping patches**: `Tj` inside a `TJ` array could emit two
  overlapping replacements (`check` crash) — `handledStrs` dedupes tokens.
- **B5 stale font**: a `Tf` whose font lookup misses now leaves the font
  `null` (fail closed) instead of keeping the previous font.
- **B6 offset boxes**: drawing and page size now use `page.cropBox`
  (PyMuPDF page space = crop box top-left, matching PDFBox TextPosition
  normalization — both verified with probes); previously `mediaBox`
  assumed an origin-(0,0) page.
- **A1 public facade**: `Pipeline`, `SignResult`, `PageResult`,
  `PlaceholderDecision` are public (`:app` could not call `internal`).
- **A2 dedup**: single `PLACEHOLDER` constant (`Models.kt`);
  `golden/manifest.json` maps fixture file → slug/signer (no duplicated
  slug/signer rules in the test); the test reads signature params from the
  golden instead of hard-coding them.
- **A3 Spike retired**: `Spike.kt` + `SpikeTest.kt` deleted (copy-pasted
  helpers, superseded by `Pipeline`).
- **A4 tests**: `PipelineTest` is parameterized per fixture (first failure
  no longer hides the rest) and skips *loudly* when `input/` is absent;
  added `ContentSurgeryTest` (13: parser forms, malformed input,
  fail-closed fonts, byte-offset cuts) and `MuPdfGrouperTest` (9: synthetic
  indent/paragraph/bullet/fake-bold/space/hyphen/no-glyph paths).
- **A5 API hygiene**: `aspectRatio` parameter dropped (derived from
  `signature`); `SignResult`/`SignatureImage` are regular classes
  (ByteArray identity `equals` in data classes was misleading); one
  content stream and one shared image XObject per document instead of per
  placeholder.

Test count after the review: **27/27 green** (3 parameterized fixture tests
+ 2 TransparencyTest + 13 ContentSurgeryTest + 9 MuPdfGrouperTest).

**Left for M3 (app boundary) — done in M3:** sealed `SignException` +
`SignLimits` and background-dispatcher execution (S1); input file-size cap
and page-count cap (S2). Strip input JS/OpenAction (S4) added at M5.

**What was ported:** MuPDF device grouping (`fz_add_stext_char_imp` — no
boxer: `TEXTFLAGS_DICT` lacks `TEXT_SEGMENT`), search (`fz_search_stext_page`
flatten + case-fold transform + quad merge + PyMuPDF rect join), layout,
space finder, dimensions, position, transparency, writer (white fill +
raw-pixel XObject/SMask, no `ImageIO`), pipeline. `StreamOrderExtractor`
emits glyphs in content-stream order with FontDescriptor ascent/descent
(verified == MuPDF metrics for all fixture fonts).

**Traps hit & resolved:**
- Kotlin has **nested block comments** — `golden/*.json` inside a KDoc
  comment opened a nested depth and broke the file with "Unclosed comment".
- `LegacyPDFStreamEngine` is package-private → Kotlin rejects the subclass
  (`EXPOSED_SUPER_TYPE`); the extractor is **Java** (public subclass in the
  same package is legal), in `engine/src/main/java/`.
- `AlignmentBlock` field order must mirror the Python dataclass
  `(align, block_x0, block_x1, block_y0, block_y1)` — a positional-call
  slip here silently swapped x1/y0 and failed parity.

## M3 findings (Dec 2026) — single-file flow PASSED on device

**Gate result:** end-to-end on the API 36 emulator (`-gpu guest`): install
debug APK → push the Majeeda fixture + `hulya_signature.png` to Downloads →
pick PDF via SAF → pick signature via Photo Picker (transparency preview
over a checkerboard) → type the signer name → **Sign PDF** → result card
"Signed · 1 placeholder filled on 1 page." → **Save copy** via SAF →
`CreateDocument("application/pdf")` suggested `Majeeda_Letter_signed.pdf`
in Downloads. Pulled the saved file and verified on the host with PyMuPDF
against the real Python pipeline (`make_transparent_from_bytes` +
`process_pdf`): placeholder absent, embedded 283×216 image with 11-level
SMask, identical image rect, rendered diff confined to the signature region
(0.11% anti-aliased edge pixels, max channel delta 65, visually identical).
**Share** opened the system chooser ("Sharing 1 file / Majeeda_Letter_signed.pdf")
from a FileProvider cache URI with no `FileUriExposed`; **Take photo**
launched the camera app with the FileProvider capture URI; a PDF without a
placeholder showed the "No placeholder found" warning and offered no
save/share actions. Reset keeps the signature + name for the next PDF.

**Engine boundary safety (S1/S2):**
- `SignException` sealed class — `NotAPdf`, `TooLarge`, `TooManyPages`,
  `InvalidSignerName`, `Corrupt`, `EngineFailure` — plus `SignLimits`
  (`DEFAULT`: 50 MiB input, 200 pages, 200 signer-name chars).
- `Pipeline.processPdf(..., limits)` validates size, exact `%PDF-` header
  and name length before loading, maps parse/password failures to `Corrupt`,
  checks page count before processing and wraps the rest as `EngineFailure`.
- `SignatureImage.fromArgbPixels` computes the server's white→alpha
  (threshold 240, softness 10, uint8-wrap parity) on device from decoded
  bitmaps (source alpha ignored, matching PIL `convert("RGBA")`).
- New engine tests: `PipelineInputTest` (6) + `SignatureImageTest` (5).

**App (M3):**
- `MainActivity` → `ui/SignRoute`: Material 3 light/dark theme, edge-to-edge.
- `sign/SignViewModel` (AndroidViewModel + StateFlow): IO dispatcher for
  decode/sign/save/share; persistable read permission on the picked PDF;
  picker metadata + header pre-check; streamed read with a hard 50 MiB cap
  before calling the engine; one-shot `shareUri`/`toast` events.
- `sign/SignatureLoader`: bounds pass, 50 MP cap, `inSampleSize` downscale to
  ≤1200 px edge, ARGB → `SignatureImage` + transparent preview bitmap.
- `sign/InputRules`: pure JVM mirror of `web/security.py` filename rules
  (`sanitize_filename` + `secure_filename_for_download`), size formatting,
  exhaustive `SignException` → user-facing messages.
- UI: three step cards (PDF picker `OpenDocument("application/pdf")`,
  signature gallery `PickVisualMedia` + camera `TakePicture`, signer name
  limited to 200 chars and non-blank), busy/progress state, result card
  ("Signed" or "No placeholder found"), Save copy, Share, dismissible error
  banner, snackbar. Manifest: FileProvider (`${applicationId}.fileprovider`,
  cache paths `captures/` + `share/`), **no permissions** (no INTERNET, no
  CAMERA needed for `TakePicture`).
- App unit tests: `InputRulesTest` (3: filename parity against real Python
  outputs, size formatting, failure messages). **Total JVM tests: 41**
  (38 engine + 3 app). `./gradlew build` green (debug/release APKs, lint,
  all tests).

**Traps hit & resolved:**
- Emulator cold boot with `-gpu guest` restarted `system_server` once while
  settling; `/sdcard` was briefly inaccessible. Wait for boot to settle
  (and `ls /sdcard/Download` to work) before pushing files. Launcher/System
  UI/IntentResolver ANR dialogs appear under software GPU emulation; dismissing
  them with Wait/Close app lets automation proceed.
- `adb shell input text` dropped/mangled characters (including apostrophe)
  on the slow emulator; use one-character `input text` calls and keyevent 75
  for `'`.
- APK install was fine but `content call ... scan_file` initially failed
  before the media provider settled; retry after storage is mounted.

## M4 findings (Dec 2026) — preview overlays + batch/ZIP PASSED on device

**Gate result:** end-to-end on the API 36 emulator (`-gpu guest`): installed
the debug APK → picked the `hulya_signature.png` signature (Photo Picker) →
picked **6 PDFs** in one SAF multi-select (`OpenMultipleDocuments`) — the
three fixtures plus two duplicate-content Majeeda copies (`Report.pdf.pdf`,
`Report.pdf`) and a no-placeholder PDF → typed the signer name → preview
rendered the first PDF's page with the amber dashed placeholder outline and
the signature drawn inside its exact blue `imageRect` → **Sign 6 PDFs** with
per-file progress list → result card **"Signed 5 of 6 PDFs"** ("5
placeholders filled across 5 PDFs (5 pages). 1 had no `{{SIGNATURE}}`
placeholder and was skipped.") → **Save ZIP** via SAF (suggested
`signed_pdfs.zip`) → pulled and verified on the host with PyMuPDF against
the real Python pipeline using the same signature bytes/signer string:
- ZIP has the expected 5 DEFLATED entries, CRC valid; name dedupe works —
  the two `Report.pdf*` picks became `Report_signed.pdf` and
  `Report_signed_2.pdf`, and the three fixture outputs match the server
  filename-sanitizing rules (e.g. `… Majeeda Anna_ma_signed.pdf`).
- Every output has `{{SIGNATURE}}` gone, a new 283×216 image with SMask
  (79–99 alpha levels) at the reference rect within 0.1 pt, and a rendered
  diff vs the Python reference of only **0.110–0.115%** channels
  (anti-aliased edges, max delta 65). Diff vs the input is confined to the
  placeholder + signature rect. Duplicate-source outputs are byte-identical.
- **Share ZIP** opened the system chooser ("Sharing 1 file · signed_pdfs.zip",
  `application/zip` FileProvider URI); **Sign other PDFs** reset cleared
  PDFs/preview/results while keeping the signature + name.
- Single-file flow did not regress: after reset, picking Majeeda alone
  auto-rendered the preview → **Sign PDF** → "Signed" → **Save copy**
  suggested `Letter of Acceptance MTs Sains Karimiyya - Majeeda Anna_ma_signed.pdf`,
  the saved file is byte-identical to the batch ZIP entry, and **Share**
  opened the PDF chooser.

**Engine (M4):**
- `Pipeline.analyzePdf(pdfBytes, signerName, signature, limits)` shares
  `withDocument` validation/error mapping and the per-page `analyzePage`
  decision chain with `processPdf`, so preview rects are guaranteed to be
  the exact `imageRect`s signing will use; the document is never mutated.
- New `Preview.kt` models (`PreviewPlaceholder`, `PagePreview` with
  crop-box size + normalized rotation, `PreviewResult`) — pages without
  placeholders are omitted but counted. New `PipelinePreviewTest` (5):
  fixture preview == sign result + golden rects, synthetic placeholder,
  rotation reporting (0/90/270 normalized), empty pages, shared input guards.
- Probe note: PDFBox text positions are already in **display space** for
  `/Rotate` pages (confirmed by rendering), so preview normalization divides
  by the rotated display size. Rotated-page extraction itself has a
  pre-existing limitation from the horizontal-only `MuPdfGrouper`
  (`/Rotate 90` yields repeated partial matches, `/Rotate 180` none); all
  fixtures are rotation 0 and preview matches signing on them.

**App (M4):**
- `sign/DocumentIo`: streamed reads with hard cap + exact `%PDF-` header
  check shared by preview and signing.
- `sign/PreviewGeometry`: pure display-size/normalize/render-size math
  (Android-free, JVM-tested).
- `sign/PreviewLoader`: engine `analyzePdf` → temp cache PDF → Android
  `PdfRenderer` (white fill, long edge ≤960 px, max 6 placeholder pages with
  "+N more" notice) → normalized `PreviewPageUi` rects; failures become
  `PreviewState.Failed` without blocking signing. Unique temp file per run
  so a cancelled render cannot delete the next one's input.
- `ui/PreviewSection`: horizontal page cards with amber dashed placeholder
  outline, translucent blue `imageRect`, signature bitmap drawn at the exact
  target rect, page/placeholder summary and multi-PDF source label.
- Batch ViewModel (`SignUiState`, `BatchItem`, `BatchProgress`,
  `SignedOutput`): multi-select capped at `InputRules.MAX_BATCH_FILES = 20`,
  per-file validation (metadata, size ≤50 MiB, header; invalid files are
  skipped with an error banner), persistable permission, debounced preview
  (400 ms cancel/restart on name edits, sequence guard against stale
  results), sequential signing on IO with per-item status and progress,
  per-file failures never abort the batch, outputs streamed to
  `cacheDir/outputs/` (not kept on the heap) and cleaned on new batch/reset.
- Export: `SignViewModel.saveTo` / `share` run streamed single-PDF or
  `ZipExporter` (pure JVM, DEFLATED, 64 KiB buffer) ZIP (`signed_pdfs.zip`);
  `InputRules.uniqueFileName` dedupes names case-insensitively with `_2`,
  `_3`, … before the extension. FileProvider `share/` cache path reused.
- `ui/SignRoute`/`SignScreen`: `OpenMultipleDocuments` picker, PDF list with
  per-file remove + "Change PDFs", preview step card, "Sign N PDFs" button,
  progress card with linear progress + per-file rows, result card (single
  → `Save copy` + `Share`; multiple → `Save ZIP` + `Share ZIP`; failed /
  no-placeholder rows), `CreateDocument("application/pdf" / "application/zip")`.
- App unit tests: `PreviewGeometryTest` (5), `ZipExporterTest` (3),
  `InputRulesTest` expanded to 5 (dedupe, batch cap/ZIP name). **Total JVM
  tests: 56** (43 engine + 13 app). `./gradlew build` green (debug/release
  APKs, lint 0 errors, all tests).
- Emulator trap (again): `adb shell input text` duplicated/dropped chars on
  the slow emulator; keyevent letter codes (A=29…Z=54, space=62, `'`=75)
  were reliable, and UI dumps can be stale/fail — verify fields by
  screenshot or fresh dump.

## M5 findings (Dec 2026) — polish PASSED on device

**Gate result:** `./gradlew build` green — **61 JVM tests** (45 engine + 16
app), lint 0 errors, debug + release APKs. On-device E2E on the API 36
emulator:
- **Stored signature**: picked `hulya_signature.png` via Photo Picker →
  Signature card shows "Saved encrypted on this device for next time." and
  `Remove signature`. `shared_prefs/signature_store.xml` holds only a
  base64 AES-GCM payload (`payload` key, no plaintext/PNG bytes).
  `am force-stop` + relaunch restored the signature preview automatically
  (no picker, "Saved encrypted…" caption). After picking `Report.pdf`, typing
  the signer name and signing, **Save copy** produced `Report_signed.pdf`
  that matches the Python reference pipeline with the same signature and
  signer string: placeholder gone, 283×216 SMask image at the reference
  rect, rendered diff **0.110%** (anti-aliased edges only). **Remove
  signature** cleared `signature_store.xml` (`<map />`), reverted the step to
  Choose image/Take photo and cleared preview while keeping PDFs/name; after
  force-stop + relaunch no signature was restored.
- **Licenses**: top-bar **Licenses** opens the full-screen notice with the
  component list (PDFBox 3.0.8, Commons Logging 1.4.0, Kotlin/coroutines,
  AndroidX), "no AGPL components" note, bundled third-party NOTICE and full
  license texts (scrollable, verified by screenshot/scroll). Debug APK has
  zero MuPDF/PyMuPDF/AGPL strings and only the AndroidX
  `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` auto-added by the manifest
  merger — app manifest still declares **no permissions** (no `INTERNET`).
- **Icon/splash**: adaptive vector launcher icon (blue document + signature
  squiggle, monochrome-safe foreground) appears in the launcher; splash via
  `androidx.core:core-splashscreen:1.2.0` (`Theme.PdfSigner.Starting` →
  `postSplashScreenTheme`) on day/night launch backgrounds. README gained an
  "Android app (offline)" section (features, build/test commands, license
  and duplicated-engine notes) and `mobile/` in the project structure.

**Security review S4 (engine):** new `Sanitizer.kt` strips active content on
the signing path before saving (preview never saves): catalog `/OpenAction`,
catalog/page/annotation/form-field `/AA`, `/Names /JavaScript`, and
JavaScript actions on annotations/form fields (including `/Next` chains);
benign non-JS actions such as URI links are preserved. `Pipeline.processPdf`
calls it for every signed document (also no-placeholder documents).
`SanitizerTest` (2): synthetic PDF carrying all of the above + a benign URI
link → output raw bytes contain no JS payload, catalog/page/annotation/field
entries removed, URI link still present, placeholder still signed/text gone;
no-placeholder document sanitized too.

**Stored signature design:** instead of the deprecated
`androidx.security:security-crypto`/Tink `EncryptedSharedPreferences`, M5
uses the same primitive directly with no extra dependency: a non-exportable
AES-256-GCM key in the Android Keystore (`AndroidKeyStore`) encrypts the
original image bytes; only a versioned `[ver][ivLen][iv][ciphertext]`
envelope base64 is kept in private `SharedPreferences`
(`SignatureEnvelope.kt`, JVM-tested with `SignatureEnvelopeTest` (3) for
round-trip/truncation/version/IV validation). `SignatureStore.kt` caps
stored source images at 16 MiB (larger images still sign, just not stored),
treats corrupt/undecryptable data as absent and clears it. `SignViewModel`
restores on cold start (IO), saves on successful pick/capture, exposes
`signatureStored` for the UI caption, and `clearSignature()` deletes the
encrypted copy. Share chooser launch now catches `ActivityNotFoundException`
and reports an error banner instead of crashing.

## M6 findings (Dec 2026) — hardening pass PASSED on device

**Gate result:** `./gradlew build` green — **72 JVM tests** (55 engine + 17
app), 0 failures, lint clean, debug + release APKs; on-device E2E on the API
36 emulator (`-gpu guest`) through the new file-based pipeline.

**Engine hardening (S1–S5):**
- `Sanitizer.kt` now whitelists only benign `/GoTo` and `/URI` actions
  (strips `/Launch`, `/SubmitForm`, `/ImportData`, `/GoToR`, and any other
  action including `/Next` chains), removes `/Names /JavaScript` **and**
  `/Names /EmbeddedFiles`, `/AcroForm /XFA`, outline `/A`+`/AA` actions, and
  RichMedia annotations. Field `/Kids` and outline traversal are iterative
  with identity-based visited sets, so cyclic or shared dictionaries cannot
  cause exponential work or stack overflow.
- `ContentSurgery.kt` preserves the line/spacing semantics of `'` and `"`
  text operators, escapes CR/LF/control bytes when re-encoding literal
  strings, and strengthens inline-image `EI` lookahead so binary image data
  cannot be mistaken for an operator boundary.
- `Pipeline.kt` verifies after surgery that `{{SIGNATURE}}` no longer
  extracts (fail-closed `SignException.PlaceholderRemovalFailed`), guards
  `Throwable`/OOM/cancellation paths, bounds content-stream reads, adds
  `processPdfToFile` (temp-file-backed PDFBox `ScratchFile` cache) and
  `preparePreview(File)` byte/file variants.
- `Preview.kt` adds reusable `PreviewSession`/`PreviewBlueprint`: one parsed
  document is reused across signer-name/signature changes, while extraction
  never mutates blueprint blocks.

**App concurrency / robustness (B1–B9, P1–P5):**
- `SignViewModel`: loading flags + sequence guards for stale PDF/signature
  loads; single-thread preview and signature-store dispatchers; cancellation
  is rethrown instead of reported as failure; camera cleanup and
  `onCameraUnavailable`; persistable URI grants are not kept; signing uses the
  file-based pipeline; captured-file cache cleanup removes stale `captures`,
  `work`, `outputs`, and `preview` files; `openDestination` falls back when
  no viewer handles the URI; restore applies once even if PDFs are loading;
  `createCaptureUri` respects busy state.
- `PreviewLoader`: reusable `PreviewSession` + in-memory bitmap cache,
  serialized preview work, stale temp cleanup, `MAX_RENDER_DIM = 800`,
  dedicated OOM message, cancellation checked before temp-file writes and
  `clearCache()` on ViewModel clear/selection reset.
- `DocumentIo`: bounded copy-to-file and loop header reads with zero-read
  guards; `InputRules`: UTF-8 byte-aware filename clamping and failure
  messages; `SignatureLoader.encodeForStorage` stores a compact opaque PNG
  (alpha is recomputed identically on restore); `SignatureStore` caps
  base64 input length (4 MiB image cap), uses `commit()`, and runs on the IO
  dispatcher.
- Share uses `ClipData` (grantable URI) and catches camera launcher
  `ActivityNotFoundException`; manifest sets `allowBackup="false"` and
  `fullBackupContent="false"` so the encrypted signature store is never
  backed up.

**Tests added:** sanitizer expanded active-content/cycle cases, quote
operator + CR/LF escaping + inline-image `EI` cases, placeholder-inside-Form-
XObject fail-closed, bounded input guards, `processPdfToFile`, file-based
`preparePreview(File)`/cancellation, filename UTF-8 byte clamping. README
Android section documents visual-only signatures (not PAdES), live-text
placeholder/content-surgery limits, rotated-page extraction limitation, and
input caps.

**Post-release fix (v0.1.1):** a Google Docs/Skia-exported PDF failed signing
with `PlaceholderRemovalFailed` because the renderer emits one
`BT ... Tf ... Tm/Td <glyph> Tj ET` block per glyph, so `{{SIGNATURE}}` was
split across 13 separate text-showing operators. `ContentSurgery.strip` now
decodes all text-showing operations on a page into one logical text stream,
maps placeholder matches back to byte spans in the owning string tokens, and
patches each token (full removal keeps the operator; partial removal preserves
spacing/quote semantics; arrays replace affected elements in place). Unit
tests cover per-glyph hex `Tj` sequences and split literal `Tj` ops; the
reported fixture signs cleanly in the JVM engine and matches the Python
reference render (0.078% diff, placeholder removed, image present). README
limitations updated accordingly (Form XObjects still fail closed).

**Post-release fix (v0.1.2):** typing in the signer-name field bounced the
screen with the keyboard open because `schedulePreview` set
`PreviewState.Loading` on every `onNameChange`, collapsing the tall Ready
preview to a one-line spinner and back for each character (changing scroll
content height). Name/signature edits now keep the current preview visible
(stale-while-revalidate) and only the background recompute updates it; PDF
selection still shows Loading. Also removed a duplicate `loadingPdfs` update.

**Post-release fix (v0.1.3):** the signer-name bounce still occurred on a
physical phone (and reproduced on the emulator with Gboard visible). Root
cause: without `windowSoftInputMode`, Android resolved the activity to
`adjust=pan`, so the IME panned the whole window and re-panned it as the
focused text field/cursor changed on each character. The activity now declares
`windowSoftInputMode="adjustResize"` and the scrollable form applies
`imePadding()` so the viewport shrinks above the keyboard without window
translation. Emulator screen recordings while typing confirm the app content
and top bar stay at a fixed vertical offset; the earlier stale-preview change
is kept as an additional layout-stability improvement.

**On-device verification (API 36 emulator):** picked `mukid_signature.png`
via Photo Picker → encrypted store saved + restored after force-stop;
selected all 4 `input/mukid` fixtures (including one without placeholder),
typed `Mukid bin Mukiyo` → preview rendered the first placeholder page with
orange placeholder + blue signature overlay; signing reported **Signed 3 of 4
PDFs** (no-placeholder PDF skipped), preview rects/status correct; **Save ZIP**
wrote `signed_pdfs.zip` (3 files) and **Share ZIP** opened the system chooser.
Pulled ZIP outputs match the Python reference pipeline: page counts/images
preserved, `{{SIGNATURE}}` removed, rendered diff **0.01–0.23%** (anti-aliased
edges / Base-14 font metric differences). File-based signing exercised the
temp-file PDFBox stream cache on Android with no crash or OOM.

## Release status and remaining prep (Dec 2026)

- **Releases:** `android-v0.1.0` (initial offline app), `android-v0.1.1`
  (Google Docs/Skia split-operator placeholder fix), `android-v0.1.2`
  (stale preview during signer-name edits), `android-v0.1.3` (real keyboard
  bounce fix via `adjustResize` + `imePadding`), `android-v0.1.4` (R8
  minification + resource shrinking). All are signed with the same release key
  (`mobile/keystore/release.jks` + untracked `mobile/keystore.properties`);
  future APK updates must keep using that key.
- **APK size / R8 (v0.1.4):** release builds now enable `isMinifyEnabled = true`
  and `isShrinkResources = true` with `mobile/app/proguard-rules.pro`, cutting
  the signed APK from ~11.7 MB to ~3.1 MB. Rules cover PDFBox's unused
  AWT/ImageIO/SLF4J/log4j references, reflective `StandardSecurityHandler`
  construction, commons-logging's reflective factory/fallback loggers, and
  `org.apache.fontbox.cmap.CMapParser`. `CMapParser` was the critical catch:
  it loads built-in CMaps such as `Identity-H` via relative
  `Class.getResourceAsStream("Identity-H")`, so R8 repackaging broke embedded
  CID fonts until the class name/package was kept.
- **v0.1.4 on-device verification (API 36 emulator):** installed the signed R8
  release APK; signature preview rendered; signed a batch of 8 PDFs (7 signed,
  1 no-placeholder skipped), including the Google Docs/Skia `WFA.pdf` and
  `Identity-H` CID-font letters; Save ZIP wrote `signed_pdfs.zip` and Share ZIP
  opened the system chooser. Pulled outputs all rendered, had 0 placeholders
  remaining, and had no missing-CMap failures.
- **Current release verification:** `./gradlew build --no-daemon` green —
  **74 JVM tests** (57 engine + 17 app), lint clean, debug + release APKs;
  on-device API 36 emulator verified multi-PDF signing, preview, Save/Share
  ZIP, stable typing with the keyboard open, and R8 release signing.
- **Optional remaining work:** CI workflow for `./gradlew build`, final
  physical-device regression (including Samsung keyboard/SAF/camera), and
  app-store/AAB packaging only if Play Store distribution is desired.
- **Documentation:** user-facing Android guide is in
  [USER_GUIDE.md](USER_GUIDE.md); README links the latest release and guide.

## Key risks & mitigations

1. **PDFBox `java.awt` usage on Android** — **resolved at M1.** Android ships
   only `java.awt.font.{NumericShaper,TextAttribute}` (verified against
   `core-oj.jar`/`core-libart.jar`); PDFBox references `java.awt.geom/image`
   on its normal text path. Solution: the `awt-stubs/` module provides the
   ~42 referenced classes; ART loads them from app DEX (verified on device).
   Fallback if a stub gap ever bites: fork PDFBox source (Apache-2.0).
   Never fall back to an AGPL engine.
2. **Redaction parity** — **resolved at M1.** PDFBox has no redaction API, so
   placeholder removal is content-stream surgery (see port map); parity proven
   against PyMuPDF (<0.01pt rect deviation) and by re-extracting text from the
   signed output (`{{SIGNATURE}}` no longer present).
3. **Block-grouping differences** — PyMuPDF block clustering vs the Kotlin
   heuristic can shift CENTER-alignment detection; covered by parity tests
   (`ALIGN_TOLERANCE = 8pt` gives slack).
4. **Large PDFs / memory** — process page-by-page, sized worker heap,
   consider incremental save.
5. **JDK 25 vs build tools** — host JDK is 25; AGP/Gradle versions must
   support it (or install a JDK 17 toolchain). Checked at M0.
6. **License hygiene** — **resolved at M5.** In-app Licenses screen ships
   PDFBox's and commons-logging's NOTICE + full bundled license texts.
   PyMuPDF is not linked into the APK (verified: no MuPDF/AGPL strings or
   deps), so no AGPL obligation.

## Testing strategy

- Port `test_main.py` cases to JVM unit tests in `engine/`.
- Golden fixtures from `input/`: assert placeholder rects and layout decisions
  match the Python engine's output.
- Manual visual checks on device/emulator at M1, M3, M4, M5.

## Out of scope

- iOS
- Any change to `web/`, `cli/`, `deploy/`
- App-store publication (can be added later)
- Keeping the two engines in sync after future logic changes — a change to
  signing logic must be made **twice** (Python + Kotlin); documented in README
