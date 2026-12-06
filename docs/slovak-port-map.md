# Slovak reading: what supertonic-reader does that Android should copy

Source: `/workspace/supertonic-reader`. It is the Windows app, using the same Supertonic 3 model. Checked 2026-12-06.
This document goes deeper than item 12 of `reader-feature-analysis.md`.

## What Android does with Slovak today

- `TextNormalizer.normalize("…", "sk")` runs only the user Lexicon and then returns. There are no rules for numbers, dates, money, abbreviations or capitals.
- Digits go to the model as they are written.
- Rust `get_normalizer("sk")` falls back to `DefaultNormalizer`. It splits sentences on every `. `, so it splits after `napr.`, inside `3. januára`, and inside `4. 9. 2026`.
- `LexiconManager.apply` runs its rows one after another. A row cannot be limited to one language, each regex is compiled on every call, and one rule's output can feed the next rule.
- Nothing corrects soft or hard consonants. Loan words come out soft (`tím` → "ťím", `ostatní`, `pripravení`), and long vowels sound short.

## The reader's chain, in order

`preprocess` → `normalize_text(sk)` → `caps` → user Dictionary (`respelling`) → `slovak.soften()` → `slovak.engine_fixes(…, "supertonic")` → model.

The Dictionary comes before soften on purpose. A word the user has rewritten no longer matches any built-in key, so the user's spelling always wins.

The text shown on screen never changes. Only the text sent to the engine is rewritten.

---

## A. Numbers, dates and abbreviations (`normalize.py`): pure rules, port to Kotlin

Guiding rule: **digits stay digits unless the spoken form follows from the digits alone.** A wrong case ending sounds broken. A digit read as a digit is still understood.

| # | Rule | Example | Effort |
|---|---|---|---|
| A1 | **Slovak cardinal speller.** `NumberUtils` has none, and the reader uses num2words. Words are written as one solid word. `jeden/jedna/jedno` and `dva/dve` follow the noun's gender. A leading zero is read digit by digit. Runs of more than 9 digits stay as digits. | `1234` → `tisícdvestotridsaťštyri` | S (~100 lines) |
| A2 | **Sentence splitter for `sk`** (`ends_sentence` + `NON_TERMINAL_ABBREV`). A dot does not end a sentence when it closes a known abbreviation, when there is a digit on both sides, or when the next word starts lowercase. | `napr. Peter`, `3. januára`, `4. 9. 2026` stay one sentence | S, add `rust/src/lang/sk.rs` |
| A3 | **Dates** in ISO, dotted and compact forms → genitive, using hand-written tables (`_SK_DAY_UNITS`, `_SK_MONTHS_GEN`) | `2026-09-04`, `4.9.2026` → `štvrtého septembra dvetisícdvadsaťšesť` | S |
| A4 | **Ordinals, only where the ending is certain:** (1) a month name follows, so genitive; (2) a nominative noun follows and there is no preposition before the number, so gender comes from the noun's ending, and `-a` nouns are looked up in `data/sk_nouns_a.json` (50 KB). Every other case keeps its digits. | `3. januára` → `tretieho januára`; `3. osoba` → `tretia osoba`; `v 3. rade` stays digits | S–M |
| A5 | **Currency** (€ $ £ Kč and EUR/USD/GBP/CZK, before or after the amount), with the 4-form agreement 1 / 2–4 / 5+ / decimal and cents read after the unit | `12,50 €` → `dvanásť eur päťdesiat`; `2 €` → `dve eurá` | S (rewrite `CurrencyNormalizer` for sk) |
| A6 | **Percent and `mil.`/`mld.`** with the same agreement | `3 %` → `tri percentá`; `5 mil.` → `päť miliónov` | XS |
| A7 | **Decimals on a comma.** The whole part takes the feminine form and `celá/celé/celých` agrees with it. A dot between digits is not treated as a decimal (it is usually a version number). | `12,5` → `dvanásť celých päť` | XS |
| A8 | **Times** and **thousands separators** (space or dot, groups of exactly 3 digits) | `14:30` → `štrnásť tridsať`; `1.234.567` | XS |
| A9 | **Invariable abbreviations:** `atď. apod. resp. t.j.`, plus the seed rows `napr. tzn. tj. č. tzv.` | `atď.` → `a tak ďalej` | XS |
| A10 | **Skip numbers glued to letters or codes:** `COVID19`, `A4`, `1/2`, `3.14`, `1.2.3` | | XS |

Planned in the reader but not built yet: ordinals that agree in case (`v 3. rade` → `treťom`), from `docs/sk-ordinal-case-agreement-brief.md`. Port A4 first, then follow the reader.

## B. Pronunciation (`slovak.py` + `data/`): measured on this same model

Supertonic softens `ti di ni li` (and `te de ne`) by itself. The real fault is the **opposite** case: words that should stay hard. Since the model reads only letters, every fix is a respelling. Slovak reads `ty dy ny ly` hard, and `y` sounds exactly like `i`.

| # | What | Data | Needs espeak? | Effort |
|---|---|---|---|---|
| B1 | **Loan-word hardening.** A stem, exact word or compound numeral match rewrites the word's soft-looking `i/í` → `y/ý`. It skips the diphthongs `ie ia iu`, and it handles the Latin endings `-ium/-ius` as a special case (`lítium` → `lítyum`). `soft_words` blocks it. | `sk_hard_words.json` (6 KB: 186 stems, 144 exact words, 11 suffixes, 14 soft words, numeral prefixes) | No for stems and exact words. Suffix rows (`-nej -deho …`) protect only positions espeak would soften, so for Supertonic just leave the suffix alone. | S |
| B2 | **Hard adjective plurals:** `ostatní` → `ostatný`, `pripravení` → `pripravený`. "Twin" spellings that are also nouns or verbs decide by the word before or after: a preposition means noun (`pri trénovaní` stays soft), `sú/boli` means adjective, `on tvrdí` means verb. | `sk_adj_plural.json` (50 KB: 1321 hard, 561 twins, 144 soft) | No, because only the last letter changes | S |
| B3 | **Supertonic-only rules confirmed by ear** (blind A/B, D16/D17): <br>• long vowels written double, `é→éé í→ií ý→yý ú→uú ó→óó` (the model makes long vowels barely longer than short ones); <br>• `t/d/n + e` at the end of an adjective (`-eho -emu -ej`) → `è`, so `šestnásteho` stays hard (skip `nádej zlodej menej matej…`); <br>• prefix `d` before forms of *ísť*: `odísť` → `odýsť`, `podíde`. | none: regex, ~50 lines | No | XS |
| B4 | **Measured fix rows for this engine:** 255 + 50 rows (e.g. `žiaden` → `žiaDen`, `tunika` → `tunyka`). Ear-verified rows beat diff rows. | `sk_fixes.supertonic.json` + `.diff.json` (54 KB) | **Caveat:** the `from` keys are the *softened* spelling (`tuňika`). Either bake them (see B5), or re-key them to plain spelling and drop the rows whose key has no plain form. | S |
| B5 | **The full espeak softening pass.** I ran the reader's own `soften` + `engine_fixes` over the 200k most common words, using espeak-ng 1.52 here: **53,912 words change, 1.5 MB JSON / 0.5 MB gzip.** Most of these only write out softening the model already does. | could be baked offline into `assets/sk_spoken.json` | Offline only | M |

**Recommendation:** ship B1 + B2 + B3 + re-keyed B4 as runtime rules over about 110 KB of data. Do not bake the full B5 table at first, because it mostly repeats what the model does anyway and it loses context (twins). Revisit it only if listening tests show soft-for-hard faults the rules miss. Running espeak-ng itself on the device is possible (GPL-3, same licence as this app), but it is an NDK build plus data for little extra gain.

## C. The Dictionary (`respelling.py`): upgrade `LexiconManager`

- Each row has a `lang` and an `enabled` flag. Slovak rows must not fire on English text.
- **One regex pass, longest match first.** A replacement is never matched again, so two runs give the same text.
- NFC-normalize both the rows and the text, so `č` typed as `c` + combining caron still matches.
- Warn when a replacement contains characters the model cannot say.
- Write a `.bak` on every save, and refuse to save when the list never loaded.
- Move it *after* the number rules, as in the reader: number expansion runs first, and the user row still wins over the B rules.
- Seed rows from `pronunciation.default.json`: import **only** the abbreviation rows. The rest are the reader author's personal rows (`Lone Wolf`, `macka`, `—`). Some are now covered by B1 (`tím`, `medit`), one has the wrong case (`kondícia` → `kondýcie`), and `4.` → `štvrtého` is wrong outside dates.

## D. Related reading quality (already listed in `reader-feature-analysis.md`)

- Capitals (`caps.py`, item 2): `NASA` stays, shouted text is lowercased, math-font letters are folded with NFKC. Run it before the Slovak rules.
- Noise filter (`preprocess.py`, item 3): URLs, markdown and `[12]` citations.
- Pauses that follow layout (item 4).
- Language per sentence, sk/en (`detect_lang.py`, item 9). Mixed Slovak/English text is common. Note that the Slovak rules then run per sentence.

## E. Do not port

- The `sk_diff` tester and its listening tools: about 4.7 GB of cache, CC-BY-NC wav2vec models, desktop only. Keep the *results* (B4), not the tools.
- `to_ipa`: Supertonic takes no phonemes.
- Softening `l`/`ľ`: the reader found its detection only about 50 % right.
- Whisper as a soft/hard judge: it writes spelling, so it cannot tell.
- The voicing patterns P7–P10 (`hrad` → "hrat", `s bratom`): the model handles them itself. Only measured fix rows touch them (`vtedy` → `ftedy`).

## Licences

The reader's code is Apache-2.0: keep attribution in `NOTICE`. The data in B1, B2 and A4 is built from Wiktionary, WikiPron and UD-SNK (**CC BY-SA 4.0**) and FrequencyWords (MIT). Ship `data/sources/ATTRIBUTION.md` with the assets and credit it in the About screen. CC BY-SA applies to the data files, not to the app's code.

## Suggested order

1. **A2 + A1 + A3–A10** (Kotlin `normalizeSlovak` + Rust `sk.rs`): the biggest audible gain, deterministic, testable against the reader's `tests/test_normalize.py` cases.
2. **B3 + B1 + B2** (`SlovakPronunciation.kt` + 3 assets): fixes loan words, adjective plurals and short-sounding long vowels.
3. **C** (Lexicon upgrade), then **B4** re-keyed.
4. Port the reader's cases as JVM unit tests: `tests/test_normalize.py` (81 tests) and `tests/test_slovak_supertonic_rules.py`. Do not use `test_sk_supertonic.golden.json`: it holds the full espeak output (B5), which the rules-only port does not reproduce.
