# PDF TO TEXT DOCUMENT (100% Offline Android App)

No login, no ads, no AI API keys required.

## Tech Stack
- **Kotlin + Jetpack Compose + Material 3**
- **Google ML Kit Text Recognition Bundled (`latin` + `devanagari`)** — runs 100% offline with models inside APK
- **PDFBox-Android** — extracts text from normal PDFs & handles password-protected/corrupt PDFs
- **Native Android `PdfRenderer` + `PdfDocument`** — renders pages & exports searchable PDF with page-number footer
- **Built-in pure-Kotlin OOXML `.docx` writer** — exports Word `.docx` without Apache POI bloat

## Features
- Home: Select PDF, Recent Files, Language (`English` / `हिन्दी` / `हिन्दी + English`)
- Smart Processing: direct text extraction for text PDFs, offline OCR for scanned/image PDFs, progress (`Page X/Y`), large PDF cap (150 pages) to avoid hangs
- Reader: original page image on top, editable text below, Next/Previous page, Font A-/A+, Dark Mode, Search word
- Offline Auto Fix: joins broken lines, removes extra spaces, fixes OCR errors, highlights doubtful words in yellow with tap-to-fix suggestions, Before/After preview + Undo
- Edit: H1, Bullet, Copy Page, Copy All, Delete Page, Re-OCR single page
- Export: Readable PDF, Word `.docx`, `.txt` (current page or all pages), save to Downloads, share via WhatsApp/Telegram
- Error Handling: Password PDF, wrong password, corrupt PDF, very large PDF, empty/no-text PDF

## How to Build APK (Android Studio or GitHub Actions)
1. **Android Studio (local, recommended if you don't want GitHub Actions):**
   - Unzip this project and open the folder in Android Studio.
   - Wait for Gradle sync, then click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
2. **GitHub Actions (optional cloud build):**
   - Upload these files to a GitHub repo.
   - Go to **Actions → Build Android APK → Run workflow**.
   - Download `PDF-TO-TEXT-DOCUMENT-APK` from Artifacts.
