# PDF Signer Android — User Guide

PDF Signer is an offline Android app that places a signature image over every
`{{SIGNATURE}}` placeholder in one or more PDFs. Everything happens on your
phone: the app has **no `INTERNET` permission** and does not upload PDFs or
signature images anywhere.

> **Latest release:** [Android v0.1.4](https://github.com/syaikh/add_signature_to_pdf/releases/tag/android-v0.1.4)
>
> Direct APK: [pdf-signer-android-v0.1.4.apk](https://github.com/syaikh/add_signature_to_pdf/releases/download/android-v0.1.4/pdf-signer-android-v0.1.4.apk)

---

## 1. Install or update

1. Open the release link above on your phone and download the `.apk`.
2. Open the downloaded file and allow installation from your browser/files app
   if Android asks. The app requires **Android 8.0 (API 26) or newer**.
3. To update an installed copy, install the newer APK over it. All releases use
   the same signing key, so your saved signature and settings are preserved.

The app requests no runtime permissions and has no internet access. It uses
the system file picker, photo picker, and camera app only when you choose a
file or take a photo.

---

## 2. Before you sign

### Prepare each PDF

- Add the exact placeholder text `{{SIGNATURE}}` where the signature should
  appear. Use plain page text — not an image, and not inside a text box or
  embedded object.
  - Capitalisation matters: `{{SIGNATURE}}`.
  - You can use the placeholder on multiple pages or more than once in one
    PDF; all occurrences are filled.
  - PDFs exported from Microsoft Word, LibreOffice, and Google Docs are
    supported, including Google Docs/Skia PDFs that split the placeholder
    across many text operators.
- Leave room for the signature, and keep the signer's printed name below or
  near the placeholder. The app uses the signer name to locate that printed
  name and position the signature neatly above it.
- Compressed archives cannot be opened directly. If your PDFs are inside a
  `.zip`, extract them first with your Files app.

### Prepare the signature image

- Use a PNG or JPG. A transparent PNG is best.
- Crop it tightly around the signature.
- A white background is removed automatically, so a signature written on
  white paper also works. Very faint or dark-background photos may not work as
  well.
- You can choose an existing image or take a new photo with the camera.

### Limits

| Item                    | Limit          |
| ----------------------- | -------------- |
| PDFs per batch          | 20             |
| Size per PDF            | 50 MB          |
| Pages per PDF           | 200 pages      |
| Signer name             | 200 characters |
| Password-protected PDFs | Not supported  |

---

## 3. Sign a PDF or a batch

Open **PDF Signer** and work through the four numbered steps.

### Step 1 — PDF documents

1. Tap **Choose PDFs**.
2. Select one PDF, or select several PDFs at once (up to 20) in the system
   file picker.
3. The chosen files are listed. Use **Remove** to drop one, or **Change PDF**
   / **Change PDFs** to pick a different selection.

### Step 2 — Signature

1. Tap **Choose image** to pick a signature from your gallery, or **Take
   photo** to capture one.
2. Check the preview. A white background becomes transparent automatically.
3. The signature is saved **encrypted on this device** for next time. Use
   **Remove signature** if you do not want it kept, or **Change image** /
   **Retake** to replace it.

### Step 3 — Signer name

Type the signer's name as printed in the PDF. Matching ignores letter case
and extra spacing. For example, if the document shows
`Paimin Sugiman, S.H.` under the placeholder, enter that name.

The name is used to find the printed name near the placeholder and align the
signature correctly. If the name is not found, the app still fills the
placeholder using its fallback placement.

### Step 4 — Preview

After you choose a PDF, a signature, and enter the name, the preview shows
the first selected PDF's placeholder page(s):

- **Orange dashed box** = detected `{{SIGNATURE}}` placeholder.
- **Blue box + signature** = where the signature image will be placed.
- Swipe the preview row sideways if there are multiple placeholder pages.
- The status line shows how many placeholders and pages were found.

If a PDF has no placeholder, the preview says it will not be changed.

### Sign and review results

1. Tap **Sign PDF** (or **Sign N PDFs** for a batch).
2. Wait while the files are processed. Each file shows its status:
   - **Signed** — placeholder(s) filled and removed.
   - **No placeholder found — skipped** — the PDF is left unchanged.
   - **Failed** — a reason is shown for that file.
3. A summary appears showing how many placeholders were filled and how many
   PDFs/pages were signed. Successfully signed files are available even if
   another file in the batch was skipped or failed.

---

## 4. Save or share the result

- **Save copy** / **Save ZIP** opens Android's save dialog. Choose where to
  save (for example, Downloads) and confirm.
- **Share** / **Share ZIP** opens Android's share sheet so you can send the
  signed file to another app.
- Output names:
  - Each signed PDF is named `<original>_signed.pdf`. Duplicate names in a
    batch get `_2`, `_3`, etc.
  - When two or more PDFs are signed, the app creates `signed_pdfs.zip`
    containing only the signed PDFs (unchanged/failed files are not included).
  - When exactly one PDF is signed, it is saved as a single signed PDF rather
    than a ZIP.
- Tap **Sign other PDFs** to start a new batch. This clears the selected PDFs
  and results but keeps your saved signature and signer name.
- Signed results are kept in the app's temporary cache. Save or share them
  before closing the app or starting another batch.

---

## 5. Privacy and security

- The app is fully offline and declares no `INTERNET` permission.
- Selected PDFs are processed locally on the device.
- The saved signature image is encrypted with AES-256-GCM using a key held in
  the Android Keystore and stored in private app preferences. It is not
  included in Android backups (`allowBackup="false"`).
- Signing strips active content from the PDF before writing the output:
  `/OpenAction`, automatic `/AA` actions, JavaScript, actions such as
  `/Launch`, `/SubmitForm`, `/ImportData`, and `/GoToR`, embedded files,
  XFA forms, and RichMedia annotations. Benign `/GoTo` and `/URI` actions are
  kept.
- **The signature is visual only.** It draws the signature image over the
  placeholder. It is not a cryptographic/PAdES digital signature, so PDF
  viewers will not show a verified certificate, signer identity, or
  tamper-evidence seal.

---

## 6. Limitations and troubleshooting

| Message / situation                                         | What it means / what to do                                                                                                                                                                                      |
| ----------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **No placeholder found — skipped**                          | The PDF has no extractable `{{SIGNATURE}}` text. Check the spelling and braces, and make sure it is normal text on a page (not an image/text box). Extract ZIPs before selecting PDFs.                          |
| **Could not remove the `{{SIGNATURE}}` placeholder**        | The placeholder exists in a form the app cannot safely edit, such as inside a Form XObject or drawn with a font without a usable Unicode mapping. Re-export the PDF with the placeholder as ordinary page text. |
| **That file is not a PDF**                                  | Pick `.pdf` files only. Compressed `.zip` files are not accepted as input.                                                                                                                                      |
| **This PDF is too large**                                   | Each PDF must be 50 MB or smaller.                                                                                                                                                                              |
| **This PDF has too many pages**                             | Each PDF must have 200 pages or fewer.                                                                                                                                                                          |
| **Could not read this PDF — damaged or password-protected** | Remove the PDF password/encryption or re-export the file, then try again.                                                                                                                                       |
| **Signer name is too long**                                 | Keep the signer name to 200 characters or fewer.                                                                                                                                                                |
| **Preview unavailable**                                     | The preview could not be rendered, but you can still try signing. Check the PDF is valid and not password-protected.                                                                                            |
| **No signature image shown**                                | Choose a PNG/JPG image or take a photo; if the saved image is missing, pick it again.                                                                                                                           |
| **Rotated pages**                                           | Pages with a non-zero `/Rotate` (90°, 180°, 270°) are not fully supported for placeholder detection/placement. Straighten/export the page upright if signing fails or the preview looks wrong.                  |

### Tips

- Preview shows the **first selected PDF** only. The other files are still
  signed; check the per-file results after signing.
- If a batch has a mix of files, remove PDFs you do not want before tapping
  Sign.
- Keep a backup of the original PDFs; the app writes new `_signed.pdf` output
  files and does not overwrite your originals.
- For a Google Docs-exported PDF, download/export it as PDF with the
  placeholder typed as normal document text, then sign it as usual.

---

## 7. Building from source

See the **Android app** section in [README.md](README.md) for build
requirements, Gradle commands, and release-signing setup.
