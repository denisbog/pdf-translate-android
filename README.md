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
- **Double-tap for the properties sidebar** — a double-tap anywhere (or the home screen button)
  opens the sidebar modelled on `../android-app-template` (drawer gestures, scrim, back,
  scrollable panel):
  - **Open documents** — every PDF opened in the session stays open; tap one to jump to it,
    close one with its ×. Each document keeps its own scroll position, zoom, selection,
    translation cache and rendered pages.
  - **Mistral API key** — the only translation backend. The key is stored in the app's private
    `SharedPreferences`; the panel shows its last two characters (`Saved (…ab)`) and can clear
    it.
  - **Target language** — the same 11 languages as the desktop app.
  - **Mistral model** — `Mistral Small` (`mistral-small-latest`, the default) or `Mistral
    Large` (`mistral-large-latest`); nothing else.
  - **Colour scheme** — `System`, `Light` or `Dark`; dark uses a pure black background for
    OLED screens.
  - **Open another PDF** — opens the picker and adds the chosen PDF as another open document.
- **Cache** — every translation is written per document to a JSON file under
  `files/translations/` keyed by target language and the normalised paragraph text, so
  reopening a PDF or switching back to a language never asks Mistral twice.
- **Reopens the last active document on the page where you left it**, and accepts `ACTION_VIEW` PDF intents from other apps (each opens as another document). Per-document page/scroll position is persisted, so reopening a document later also returns to that page.
- **Colour scheme** — follows the system by default; can be pinned to Light or pure-black Dark in the properties sidebar.
- **Display orientation** — follows the system orientation; the last OS-applied orientation is remembered and used as the initial layout on the next launch. With rotation lock on, the app mirrors that orientation into the system rotation preference (using *Modify system settings*, requested once or from the sidebar's **Allow rotation control** row) so Android's rotate-suggestion button still appears and changes layout only when tapped. With auto-rotate on, control returns to the OS normally. OS configuration changes are intercepted via `onConfigurationChanged`.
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
| `PdfViewModel.kt` | multi-document lifecycle (`DocumentState` per open PDF), lazy page render/text extraction, translation jobs, cache, sidebar state |
| `pdf/PdfEngine.kt` | PdfBox-Android text layer extraction + PDFium page rasterisation |
| `pdf/TextLayout.kt` `pdf/Paragraphs.kt` | port of the desktop glyph layout, columns, reading order and paragraph grouping |
| `ui/` | full-screen reader, page overlay marks/chips, translation popup, properties sidebar (documents + settings + theme), home screen, sidebar drawer |
| `data/SettingsStore.kt` `data/TranslationStore.kt` | preferences and the JSON translation cache |
| `translate/Mistral.kt` | Mistral chat-completions client, sentence splitting, numbered-line parsing (handles thinking + text content parts) |
