## About this fork

This is a fork of [DevGitPit/supertonic-android](https://github.com/DevGitPit/supertonic-android).
It adds AI summaries, a screen reader, faster playback and Slovak support on top of the original app.

**[Download the latest fork APK](https://github.com/Palo007/supertonic-android/releases/latest)** (arm64).
It is a release build that installs next to the original app, so you can keep both. New versions update earlier fork versions in place.

### What you get compared to the original app

- **AI summaries read aloud.** Share a web page, YouTube video or text to Supertonic, or select text in any app, and hear a Short, Medium, Detailed or Key points summary. You can also read the full text without summarizing. Uses your own free Gemini API key.
- **Fast, reliable summaries.** A summary takes about 2–3 seconds with the default models. You can pick a primary and a backup model and set a timeout. The app switches to the backup when the primary is slow, busy or out of quota, and it tracks each model's daily quota.
- **Screen reader in Supertonic's voice.** An in-app Select to Speak: tap text on screen to hear it at the app's own speed. It starts from a Quick Settings tile and has an OCR fallback for apps that hide their text (such as X). Choose "Section" (stops at the next heading or at the buttons below the text), "Selection" (from your tap to the end of the screen) or "To end" (the whole text, also below the screen), and switch on "Summary" to hear only a summary of it.
- **Much faster start of speech.** With the V3 model, audio starts about 2 seconds after you press play, compared to about 20 in the original app. With V1 it is about 1.5 seconds instead of 6 (measured on one phone right after opening the app). Resume is nearly instant, and queue transitions are smoother.
- **A smaller, faster V3 model.** The multilingual model takes about 200 MB instead of 380 MB and creates speech about twice as fast. In a blind listening test (one listener, Slovak and English) it sounded the same.
- **Slovak, and mixed Slovak/English.** Full Slovak text normalization, plus language auto-detection for each sentence.
- **Natural pauses and cleaner reading.** Pauses follow headings and paragraphs, with an adjustable sentence gap. Markdown, code and tables are not read aloud, and English numbers are read more naturally.
- **Redesigned home and settings.** Read and Summarize in one place, quick voice and speed controls, and grouped settings pages.
- **Complete history.** Summaries, shared text and screen-reader reads are saved to History along with editor text, labelled by source.

See [CHANGELOG.md](CHANGELOG.md) for details. The original README follows.

---

## Get Supertonic for Android

Supertonic is a Text-to-Speech (TTS) engine available across multiple platforms. This repository is for the Systemwide TTS implementation on Android specifically, supporting most/all `ARM` ABIs on Play Store and GitHub releases APKs. On F-Droid release currently only `arm64-v8a` is implemented. 

Please note that functionality and bug fixes may vary slightly between the F-Droid and Play Store builds as there can be version difference as they get submitted and approved following different timetables.

### Download Options

* **Stable Release:** Available now on [F-Droid](https://f-droid.org/packages/com.brahmadeo.supertonic.tts/)
* **Stable Release:** Available on [Google Play Store](https://play.google.com/store/apps/details?id=com.brahmadeo.supertonic.tts)

---

> **Note:** This repository currently tracks both versions of the application.

---

## Adding or Improving Language Support (Submit a PR)

We welcome community contributions to support new languages or improve existing ones. The text-processing pipeline works as follows:
1. **Kotlin Text Normalizer**: Expands shorthand notations (numbers, currency, percentages, ranges) into full spoken words (in the target language).
2. **JNI / Rust Chunker**: Receives the normalized text and splits it into optimal sentences and audio chunks (maximum 300 characters, or 120 for CJK languages).

To add or improve support for a language, follow these steps:

### 1. Text Normalization (Kotlin)

Text normalization prevents the engine from reading symbols literally, for example "3" as English "three" in a Slovak text.

- **Path:** [`app/src/main/java/com/brahmadeo/supertonic/tts/utils/TextNormalizer.kt`](app/src/main/java/com/brahmadeo/supertonic/tts/utils/TextNormalizer.kt)
- **Action:** Add a check for your language inside the `normalize` function and call your own normalizer. It turns numbers, dates, currency, ranges and abbreviations into spoken words.
- **Example:** Slovak, in [`utils/sk/SlovakTextNormalizer.kt`](app/src/main/java/com/brahmadeo/supertonic/tts/utils/sk/SlovakTextNormalizer.kt) (rules) and [`utils/sk/SlovakNumberSpeller.kt`](app/src/main/java/com/brahmadeo/supertonic/tts/utils/sk/SlovakNumberSpeller.kt) (numbers to words).

### 2. Sentence Splitting and Chunking (Rust)

The JNI layer delegates text chunking to Rust, ensuring the display UI in `PlaybackActivity` matches the underlying audio chunks.

- **Paths:** 
  - [`rust/src/lang/mod.rs`](rust/src/lang/mod.rs) (Language Normalizer Registry)
  - `rust/src/lang/<lang_code>.rs` (Language normalizer implementation)
  - `rust/src/lang/configs/<lang_code>.json` (JSON config for abbreviations)
- **Action:** 
  1. Add your language configuration JSON containing punctuation splits, abbreviations, and rules.
  2. Implement the `LanguageNormalizer` trait for your language:
     ```rust
     pub struct HindiNormalizer;
     impl LanguageNormalizer for HindiNormalizer {
         fn preprocess(&self, text: &str) -> String { ... }
         fn split_sentences(&self, text: &str) -> Vec<String> { ... }
         fn max_chunk_len(&self) -> usize { 300 }
         fn should_wrap_tags(&self) -> bool { false }
     }
     ```
  3. Register your normalizer in the `get_normalizer` factory function in `rust/src/lang/mod.rs`.

### 3. Language Menu (Kotlin)

- **Action:** Declare the name of the language in [`strings.xml`](app/src/main/res/values/strings.xml) and add a line to the list in [`utils/Languages.kt`](app/src/main/java/com/brahmadeo/supertonic/tts/utils/Languages.kt):
  ```kotlin
  Language("hi", R.string.lang_hindi, "hin-IND"),
  ```

### 4. Writing and Running Tests

Always write tests for the normalization expansions and chunking rules to prevent regressions.

- **Kotlin Tests Path:** [`app/src/test/java/com/brahmadeo/supertonic/tts/utils/TextNormalizerTest.kt`](app/src/test/java/com/brahmadeo/supertonic/tts/utils/TextNormalizerTest.kt)
- **Run Rust Tests:**
  ```bash
  cd rust
  cargo test
  ```
- **Run Kotlin Tests:**
  ```bash
  .\gradlew.bat testDebugUnitTest
  ```

---

## Pronunciation Dictionary (Lexicon) Import/Export Format

To easily share or modify pronunciation rules, you can import and export them as a JSON file.

### JSON Schema
The file must be a JSON array containing objects with the following fields:
* **`term`** (or **`word`**): The source text or word pattern you wish to replace. (Required)
* **`replacement`** (or **`pronunciation`** / **`ipa`**): The target text to substitute. (Required)
  * *Note: `replacement` is a plain-text substitution applied before synthesis, not phonetic IPA notation.*
* **`ignoreCase`** (optional, default: `true`): Boolean specifying whether matching is case-insensitive.
* **`isRegex`** (optional, default: `false`): Boolean specifying whether to treat the matching term as a regular expression pattern.

### Example JSON
```json
[
  {
    "term": "LLMs",
    "replacement": "L L Ems",
    "ignoreCase": true,
    "isRegex": false
  },
  {
    "word": "read",
    "pronunciation": "red",
    "ignoreCase": false
  }
]
```

---

### Credits
* [Supertonic](https://github.com/supertone-inc/supertonic) - For creating lightweight, high-performance, and great-sounding TTS models optimized for edge compute.
* [soniqo](https://huggingface.co/soniqo/Supertonic-3-ONNX-INT8) - For the int8 version of the Supertonic 3 network (OpenRAIL-M).
* [Readium Kotlin Toolkit](https://github.com/readium/kotlin-toolkit) (BSD 3-Clause) - For EPUB and PDF parsing, manifest structures, and book rendering navigation.
* [PdfBox-Android by Tom Roush](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0) - For parsing and extracting text from PDF documents.
* [jsoup](https://jsoup.org/) (MIT) - For cleaning, parsing, and normalising HTML content.
* [ONNX Runtime](https://github.com/microsoft/onnxruntime) (MIT) - For running cross-platform neural model inference on device.
