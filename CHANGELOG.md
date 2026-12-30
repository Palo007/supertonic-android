# Changelog (Palo007 fork)

Changes in this fork compared to the original
[DevGitPit/supertonic-android](https://github.com/DevGitPit/supertonic-android).
The fork is based on upstream version 3.3.8.

## v4.4.0-fork.1 — 2026-12-30

- **Read one section**: the Read screen bar has a new choice, Section. A tap reads from there to the end of
  that section and stops at the next heading or at the buttons below the text, such as the choices in a
  story game. A tap on a button reads only its label.
- "On screen" in that bar is now called **Selection**. It works as before.
- **New app icon**: a page whose text turns into sound. It follows the phone's icon shape and supports
  themed icons. The playback notification has a matching simple icon.

## v4.3.2-fork.1 — 2026-12-29

- **History is one tap away**: it has its own button in the top bar of the home screen and is no longer in the ☰ menu.

## v4.3.1-fork.1 — 2026-12-28

- **Media controls while reading**: the app now gives Android a title for the player, so notification
  shades that need one show its media card. A tap on the card opens the player. The title is the app's
  name, not the text, which may be private.
- After a reading ends, the app no longer holds on to the headset buttons.

## v4.3.0-fork.1 — 2026-12-28

- **New Read screen bar**: first choose On screen or To end, then switch Summary on or off.
  A line next to the switch says what a tap will do.
- With Summary on, On screen now summarizes only down to the bottom of the screen, and To end the whole text.

## v4.2.0-fork.1 — 2026-12-28

- **Read to the end of a text, also below the screen.** Switch on "To end" in the Read screen bar and
  tap a text, or select a few words and choose "Supertonic: read to end". Where an app only shows
  part of the text, the reader scrolls it. It stops at a row of buttons, a message field or the end of the page.
- **Hear only a summary of the text.** Switch on "Summary" in the Read screen bar and tap a text, or select a few
  words and choose "Supertonic: summarize to end". Uses the Gemini key and default style from Settings; the text is sent to Google.
- **Summaries of short texts are really shorter than the text**, at most about a third of it.
- **Supertonic's entries are now also in the text menu of the Meta AI app.**
- **Source labels such as "Citation reuters.com +1" are no longer read aloud.**

## v4.1.0-fork.1 — 2026-12-25

- **Voice models page** in Settings: see which models are on the phone and how large they are,
  download, delete or update them. The model choice moved there from Advanced.
- **Automatic now uses V3 for English too.** V1 is used only if it is the only model, or if you choose it.
  A first installation downloads V3.
- A queued or resumed reading no longer goes silent after its model was deleted.

## v4.0.1-fork.1 — 2026-12-22

- **Safer download of the V3 model**: the small V3 file now comes from this fork's own
  GitHub page. If that fails, the app uses the original source on Hugging Face.
- The file is checked after the download, so a damaged file is never used.

## v4.0.0-fork.1 — 2026-12-22

A leaner and faster version. The code, libraries and models were reviewed line by line:
about a quarter of the code and a quarter of the libraries are gone, and the APK is
18% smaller. It updates earlier fork versions in place and keeps your settings,
history, books and saved audio.

### Faster
- **Smaller, faster V3 model**: about 200 MB instead of 380 MB. On one phone, speech
  starts after about 2 seconds instead of 4, and is created at 5.9x real time instead
  of 2.7x (Slovak text, right after opening the app). It sounded the same in a blind
  listening test (one listener, Slovak and English). If you already have V3, the app
  offers a 65 MB update. Until you accept it, the old model keeps working.
- **V1 for English in the app**: only the model that is needed gets loaded.

### Slovak
- Temperatures ("-3 °C"), titles before names ("Ing. Kováčová") and more ordinal
  numbers ("z 2. nástupišťa", "v 1. polroku") are read as words.

### Privacy
- **Microsoft telemetry removed**: ONNX Runtime 1.31 and 1.32, used in all earlier versions
  of this fork, contain a component that can send usage data to Microsoft. It started with
  the app and is now removed and switched off. Whether earlier versions sent any data was not checked.
  Google ML Kit, used to read text from images, still contains a similar component from
  Google.
- **Backup**: the Gemini API key and the models are no longer part of Android's backup.
  Books and saved audio are not included either.

### Fixes
- Words in very long sentences could be read in the wrong order.
- Slovak sentences could be skipped without notice when the home screen was opened
  while reading.
- A new reading started right after Stop could be stopped as well.
- Ebooks: text that belongs to two chapters of one file was read twice, and tapping a
  chapter of a PDF read garbage. The limit of 15 books is gone.
- Unplugging headphones now pauses the reading.
- Exporting audio no longer switches the player to the book, and a cancelled export no
  longer leaves a broken recording.

### Removed
- **Model V2**. Its files are deleted at the first start; V1 and V3 replace it.
- **Special number rules for Hindi, Bulgarian and German**. These languages still work
  with V3, but the model reads their numbers by itself.
- **Spanish, French, Korean and Portuguese app menus**. The app is in English; reading
  in these languages still works.

## v3.3.8-fork.2 — 2026-12-21

The APK is now a release build. The earlier fork APKs were development builds,
which made speech about 7% slower with the V3 model. It updates earlier fork
versions in place and keeps your settings.

### Speed and playback
- **Full engine speed**: with V3, the release build matches the original app
  (3.04x against 3.02x real time on the same phone).
- **Fewer gaps with the V3 model**: later parts of a text are split while there is
  too little audio ready. In tests at 1.7x and 2.45x speed, long texts played
  without gaps.
- **Pause during the last words** now stays paused.
- **Queue**: moving to the next item no longer blocks the app's interface.

### Fixes
- **Speed on the home screen and in Settings** is now used for new readings.
  Before, the previous speed was used instead.
- **System voice**: a stopped request is now reported as stopped, not finished.

### Known limit
- With V3, a very short title followed by a very long sentence can still leave a
  gap of about 2 seconds.

## v3.3.8-fork.1 — 2026-12-21

The APK is a development build. It installs next to the original app and updates
v3.3.7-fork.1 in place.

### From upstream 3.3.8
- **Correct language for the system voice**: apps that ask for a language with a
  3-letter code now get the right one. For example, Estonian (`est`) was read as
  Spanish before. Unsupported languages now fall back to English.
- **ONNX Runtime 1.32** (the speech engine library). Measured on a phone against
  the previous release: models load about 20% faster, and speech speed, start of
  speech and resume are unchanged.
- Build tool updates (Android NDK r30, newer OpenSSL used during the build).

### Fixes in the fork
- **Home screen**: Read and Summarize stay visible when Quick settings is expanded,
  including with long texts. The text box fills the free space and scrolls inside.
- **No pause after a short first sentence**: when a text starts with a short
  sentence (for example a title), playback now waits just long enough before
  starting, so speech flows without a gap after it.

## v3.3.7-fork.1 — 2026-12-21

First public release of the fork. The APK is a development build. It installs
**next to** the original app (package `com.brahmadeo.supertonic.tts.dev`), so you
can keep both and compare them.

### AI summaries (Gemini)
- **Share a link or text to Supertonic** and get a summary read aloud. Works with
  web pages, YouTube videos (from their subtitles) and plain text.
  - *Summarize & read*: one tap, reads the summary right away.
  - *Supertonic* sheet: pick a style first (Short, Medium, Detailed, Key points)
    or read the full text without summarizing.
- **Text-selection menu entries**: select text in any app and pick
  *Supertonic: Summarize & read*, *Supertonic: Read aloud* or the Supertonic sheet.
- **Summaries in the app**: the home screen has a Summarize button next to Read,
  with chips for style, language and "show first" or "read right away".
- **Language control**: summaries keep the language of the source if it is in your
  approved list. Otherwise they use your chosen fallback language (English by
  default). YouTube picks subtitles in an approved language when it can.
- **Fast and reliable model handling**:
  - Primary and backup model dropdowns, filled from the models your key can use.
  - Defaults are the fast Flash-Lite models (a summary in about 2–3 seconds).
  - "Switch to backup after N seconds without an answer" (default 20 s).
  - The backup is used at once when the primary is busy, out of quota or offline.
  - A per-model quota tracker counts today's requests, learns the free-tier daily
    limits and skips a model that is out of quota until it resets.
  - Fast mode asks models to think as little as possible.
- Summaries are written as plain, speakable text, with no markdown symbols read aloud.
- Needs your own free Gemini API key (Settings → Summary). On the free tier,
  Google may use the shared content to improve its models.

### Screen reader (in-app Select to Speak)
- **Supertonic Screen Reader**: tap any text on screen to hear it with Supertonic's
  own voice, speed and language. The system Select to Speak multiplies its speed
  by the system rate; this one uses the speed set in the app.
- Starts from a **Read screen** Quick Settings tile or an app shortcut. There is no
  always-on floating button.
- Reads web pages in document order and works in Chrome and Brave.
- **OCR fallback** for apps that hide their text from accessibility (such as X):
  the screen is read with on-device ML Kit text recognition.

### Speed
- **Much faster start of speech**: the first audio comes about 1 second after
  pressing play, down from about 8 seconds. Resume after pause takes about 0.2 s
  instead of about 5 s.
- Real pause and resume, a cache for audio that was already synthesized, and
  prefetching of the next queue item for smoother transitions.
- The system TTS service (used by other apps) also starts faster and honours
  the system speech rate.

### Slovak and mixed languages
- **Slovak reading pipeline**: numbers, dates, money, ordinals and respellings are
  read correctly in Slovak.
- **Per-sentence Slovak/English auto-detection**: mixed texts are read with the
  right language for each sentence.
- **Layout-aware pauses** between headings, paragraphs and list items, plus a
  sentence-gap slider.

### Better reading of real-world text
- Markdown, code blocks and tables are filtered out across the whole document,
  so symbols and code are not read aloud.
- Smarter English numbers: for example, "5M" is now read as "five million"
  instead of "five meters".

### App
- **New home screen**: a text box with Read and Summarize, a collapsible Quick
  settings card (voice, speed) and a Library menu.
- **Grouped settings** on separate pages instead of one long list.
- **History records everything you listen to**: editor text, books, summaries,
  read-aloud text and screen-reader reads, labelled by source.
- One-shot reads (summaries, shared text) appear in the player with replay, and
  they don't overwrite the resume position of your book.
