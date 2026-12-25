# Plan: Offline Android PDF Signer

> Status: approved for execution. Created after requirement assessment (Dec 2026).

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
| Preview API (`web/routers/preview.py`) | engine exposes `detectPlaceholders()`; pages rendered with built-in `android.graphics.pdf.PdfRenderer` (zero extra deps) | easy |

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
8. Optional: persist signature in `EncryptedSharedPreferences` for reuse

## Milestones (~2–3 weeks)

| # | Work | Est. |
|---|---|---|
| **M0** ✅ | Toolchain: Android SDK, Gradle, empty Compose app running on emulator/device | 0.5–1 day |
| **M1** ✅ | **PDFBox-on-Android spike (de-risk gate)** — see M1 findings below. | 1–2 days |
| **M2** ✅ | Engine port + parity unit tests mirroring `test_main.py`, fixtures from `input/` — see M2 findings below | 2–3 days |
| **M3** ✅ | Compose UI: pick → signature → name → sign → save/share — see M3 findings below | 3–5 days |
| **M4** | Preview overlays + multi-file batch with progress and ZIP export | 2–3 days |
| **M5** | Polish: stored signature, error states, icon/splash, OSS-license notice, README section | 1–2 days |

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
and page-count cap (S2). Still open: strip input JS/OpenAction at M5 (S4).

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

**Left for M4/M5:** `PdfRenderer` preview overlays + batch/ZIP with progress,
stored signature (`EncryptedSharedPreferences`), strip input JS/OpenAction
(S4), icon/splash, OSS-license notice, README section.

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
6. **License hygiene** — app stays proprietary-compatible; ship PDFBox's
   Apache-2.0 notice in an OSS-licenses screen. PyMuPDF is not linked into
   the APK, so no AGPL obligation.

## Testing strategy

- Port `test_main.py` cases to JVM unit tests in `engine/`.
- Golden fixtures from `input/`: assert placeholder rects and layout decisions
  match the Python engine's output.
- Manual visual checks on device/emulator at M1, M3, M4.

## Out of scope

- iOS
- Any change to `web/`, `cli/`, `deploy/`
- App-store publication (can be added later)
- Keeping the two engines in sync after future logic changes — a change to
  signing logic must be made **twice** (Python + Kotlin); documented in README
