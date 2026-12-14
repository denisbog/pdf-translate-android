# PDF Translate (Android)

The Android version of [`../pdf-translate`](../pdf-translate): a full-screen PDF reader that
renders the page and translates the paragraph you tap, showing the translation in a card in the
document's own format.

## What it does

- **Full screen** — no status bar, no navigation bar, no toolbars. The reading surface is the
  whole screen; the system bars only appear transiently when swiped in from an edge.
- **PDF reading** — pages render with Android's native PDF renderer (PDFium, crisp embedded
  fonts); the text layer is extracted with PdfBox-Android and grouped into paragraphs using a
  port of the desktop app's reading-order / column / paragraph heuristics.
- **Tap to select, long-press to translate** — a single tap selects a paragraph (an orange margin bar on the left), following a sentence across column and page breaks; a long press sends the
  selected sentence run to Mistral and opens an inline translation popup next to the paragraph:
  white paper, drop shadow, the paragraph's own column width as its content measure (plus its inner padding), its font family (plain upright weight, never bold/italic), size and leading, and
  placed horizontally beside the paragraph when a column-width fits or vertically below/above
  otherwise. Translated paragraphs carry a blue margin bar. Tap a translated paragraph to reopen
  its popup; Retry inside the popup retries a failed request.
- **Double-tap for the options** — a double-tap anywhere (or the home screen background) opens
  the translation options panel:
  - **Mistral API key** — the only translation backend. The key is stored in the app's private
    `SharedPreferences`; the panel shows its last two characters (`Saved (…ab)`) and can clear
    it.
  - **Target language** — the same 11 languages as the desktop app.
  - **Mistral model** — `Mistral Small` (`mistral-small-latest`, the default) or `Mistral
    Large` (`mistral-large-latest`); nothing else.
  - **Open another PDF** — reopens the system document picker.
- **Cache** — every translation is written per document to a JSON file under
  `files/translations/` keyed by target language and the normalised paragraph text, so
  reopening a PDF or switching back to a language never asks Mistral twice.
- **Reopens the last document** on launch, and accepts `ACTION_VIEW` PDF intents from other apps.
- Follows the system light/dark theme.
- Launcher icon: the desktop app's `languages` glyph (Lucide, ISC) in the app accent blue on
  a white adaptive-icon background, with a monochrome layer for themed icons.

## Build & test

The project keeps the `android-app-template` tooling:

```bash
./test.sh                 # boot emulator if needed, build, install, launch, screenshot
./test.sh --no-build      # reuse the installed APK
./ui.sh here              # accessibility tree labels (useful for driving the UI)
./build-release.sh        # signed release APK in the project root
~/tools/gradle-8.13/bin/gradle :app:testDebugUnitTest :app:lintDebug
```

SDK path is in `local.properties` (`~/.android-sdk`). The only extra runtime dependency is
`com.tom-roush:pdfbox-android:2.0.27.0`; rendering uses the platform `android.graphics.pdf`
API (minSdk 32).

## Layout

| path | role |
|---|---|
| `PdfViewModel.kt` | document lifecycle, lazy page render/text extraction, translation jobs, cache, options state |
| `pdf/PdfEngine.kt` | PdfBox-Android text layer extraction + PDFium page rasterisation |
| `pdf/TextLayout.kt` `pdf/Paragraphs.kt` | port of the desktop glyph layout, columns, reading order and paragraph grouping |
| `translate/Mistral.kt` | Mistral chat-completions client, sentence splitting, numbered-line parsing (handles thinking + text content parts) |
| `data/SettingsStore.kt` `data/TranslationStore.kt` | preferences and the JSON translation cache |
| `ui/` | full-screen reader, page overlay marks/chips, translation card, options panel, home screen |
