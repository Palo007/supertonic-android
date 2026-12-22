use std::fs::File;
use std::io::BufReader;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};

use anyhow::{bail, ensure, Context, Result};
use ndarray::Array3;
use ort::session::{builder::GraphOptimizationLevel, Session};
use ort::value::{Tensor, TensorRef};
use rand_distr::{Distribution, StandardNormal};
use serde::de::DeserializeOwned;
use serde::Deserialize;

use crate::lang::get_normalizer;

/// Every V3 language; V1 only knows English.
const AVAILABLE_LANGS: &[&str] = &["en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi", "na"];

const ORT_THREADS: usize = 4;

/// Silence between two chunks of one text.
const CHUNK_PAUSE_SECS: f32 = 0.1;

/// Set from another thread to stop the running synthesis. One flag, because the process has one engine.
pub static CANCEL: AtomicBool = AtomicBool::new(false);

fn check_cancelled() -> Result<()> {
    ensure!(!CANCEL.load(Ordering::Acquire), "Synthesis cancelled by user");
    Ok(())
}

fn read_json<T: DeserializeOwned>(path: &Path) -> Result<T> {
    Ok(serde_json::from_reader(BufReader::new(File::open(path)?))?)
}

// ============================================================================
// Model files
// ============================================================================

/// tts.json
#[derive(Deserialize)]
struct Config {
    ae: AEConfig,
    ttl: TTLConfig,
}

#[derive(Deserialize)]
struct AEConfig {
    sample_rate: i32,
    base_chunk_size: usize,
}

#[derive(Deserialize)]
struct TTLConfig {
    chunk_compress_factor: usize,
    latent_dim: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ModelVersion {
    V1,
    V3,
}

impl ModelVersion {
    fn available_langs(self) -> &'static [&'static str] {
        match self {
            ModelVersion::V1 => &["en"],
            ModelVersion::V3 => AVAILABLE_LANGS,
        }
    }

    /// Models live in `<version>/onnx`. A model whose indexer lacks `<` or `>` can't read language tags, so it counts as V1.
    fn from_path_and_indexer(onnx_dir: &Path, indexer: &[i64]) -> Self {
        let has = |c: char| indexer.get(c as usize).is_some_and(|&id| id >= 0);
        let in_v1_dir = onnx_dir
            .parent()
            .and_then(Path::file_name)
            .is_some_and(|name| name.eq_ignore_ascii_case("v1"));
        if in_v1_dir || !has('<') || !has('>') {
            ModelVersion::V1
        } else {
            ModelVersion::V3
        }
    }
}

// ============================================================================
// Text processing
// ============================================================================

fn preprocess_text(text: &str, lang: &str, model_version: ModelVersion) -> Result<String> {
    let langs = model_version.available_langs();
    if !langs.contains(&lang) {
        bail!("Invalid language: {} for {:?}. Available: {:?}", lang, model_version, langs);
    }
    let preprocessed = get_normalizer(lang).preprocess(text);
    Ok(match model_version {
        // V1 has no tokens for the tags.
        ModelVersion::V1 => preprocessed,
        ModelVersion::V3 => format!("<{lang}>{preprocessed}</{lang}>"),
    })
}

/// Maps every character to its token; the ones the model doesn't know (-1 or past the end) become 0, a space.
fn to_token_ids(text: &str, indexer: &[i64]) -> Vec<i64> {
    text.chars()
        .map(|c| indexer.get(c as usize).map_or(0, |&id| id.max(0)))
        .collect()
}

fn char_len(text: &str) -> usize {
    text.chars().count()
}

/// Adds `piece` to `current`. When that would exceed `max_len`, `current` is finished and `piece` starts the next chunk.
fn append(chunks: &mut Vec<String>, current: &mut String, piece: &str, separator: &str, max_len: usize, len: fn(&str) -> usize) {
    if piece.is_empty() {
        return;
    }
    if !current.is_empty() {
        if len(current) + 1 + len(piece) > max_len {
            chunks.push(std::mem::take(current));
        } else {
            current.push_str(separator);
        }
    }
    current.push_str(piece);
}

/// The chunks with something to say, or `fallback` when there are none.
fn speakable(mut chunks: Vec<String>, fallback: &str) -> Vec<String> {
    chunks.retain(|c| c.chars().any(char::is_alphanumeric));
    if chunks.is_empty() {
        chunks.push(fallback.to_string());
    }
    chunks
}

/// Groups whole sentences up to the language's maximum number of characters. Only a longer sentence is
/// split: at commas, and what is still too long at spaces.
pub fn chunk_text(text: &str, lang: &str) -> Vec<String> {
    let normalizer = get_normalizer(lang);
    let max_len = normalizer.max_chunk_len();
    let text = text.trim();
    if char_len(text) <= max_len {
        return speakable(vec![text.to_string()], "");
    }

    let mut chunks = Vec::new();
    let mut current = String::new();
    for sentence in normalizer.split_sentences(text) {
        let sentence = sentence.trim();
        if char_len(sentence) <= max_len {
            append(&mut chunks, &mut current, sentence, " ", max_len, char_len);
            continue;
        }
        chunks.push(std::mem::take(&mut current));
        for part in sentence.split(',').map(str::trim) {
            if char_len(part) <= max_len {
                append(&mut chunks, &mut current, part, ", ", max_len, char_len);
                continue;
            }
            chunks.push(std::mem::take(&mut current)); // keeps the order: what came before this part goes first
            let mut words = String::new();
            for word in part.split_whitespace() {
                append(&mut chunks, &mut words, word, " ", max_len, char_len);
            }
            chunks.push(words);
        }
    }
    chunks.push(current);
    speakable(chunks, "")
}

/// Like `chunk_text`, but never splits inside a sentence: whole sentences are grouped up to `max_len`
/// bytes (the callers' limits were tuned in bytes); a longer sentence becomes its own piece.
pub fn chunk_text_sentences(text: &str, lang: &str, max_len: usize) -> Vec<String> {
    let text = text.trim();
    let mut chunks = Vec::new();
    let mut current = String::new();
    for sentence in get_normalizer(lang).split_sentences(text) {
        append(&mut chunks, &mut current, sentence.trim(), " ", max_len, str::len);
    }
    chunks.push(current);
    speakable(chunks, text)
}

// ============================================================================
// Voice styles
// ============================================================================

pub struct Style {
    ttl: Array3<f32>,
    dp: Array3<f32>,
}

#[derive(Deserialize)]
struct StyleFile {
    style_ttl: StyleComponent,
    style_dp: StyleComponent,
}

#[derive(Deserialize)]
struct StyleComponent {
    data: Vec<Vec<Vec<f32>>>,
    dims: [usize; 3],
}

impl StyleComponent {
    /// Fails when the amount of data doesn't match `dims`: users can import their own style files.
    fn into_array(self) -> Result<Array3<f32>> {
        let data = self.data.into_iter().flatten().flatten().collect();
        Ok(Array3::from_shape_vec(self.dims, data)?)
    }
}

/// `spec` is `path`, or `path1;path2;alpha` for a mix with `alpha` as the share of the second voice.
pub fn load_style(spec: &str) -> Result<Style> {
    match spec.split(';').collect::<Vec<_>>()[..] {
        [path] => load_voice_style(path),
        [path1, path2, alpha] => mix_styles(
            &load_voice_style(path1)?,
            &load_voice_style(path2)?,
            alpha.parse().unwrap_or(0.5),
        ),
        _ => bail!("Invalid mix format. Expected: path1;path2;alpha"),
    }
}

fn load_voice_style(path: &str) -> Result<Style> {
    let file: StyleFile = read_json(Path::new(path)).context("Failed to read voice style file")?;
    Ok(Style {
        ttl: file.style_ttl.into_array().context("Bad style_ttl")?,
        dp: file.style_dp.into_array().context("Bad style_dp")?,
    })
}

fn mix_styles(a: &Style, b: &Style, alpha: f32) -> Result<Style> {
    ensure!(
        a.ttl.dim() == b.ttl.dim() && a.dp.dim() == b.dp.dim(),
        "Voice style dimensions mismatch"
    );
    Ok(Style {
        ttl: &a.ttl * (1.0 - alpha) + &b.ttl * alpha,
        dp: &a.dp * (1.0 - alpha) + &b.dp * alpha,
    })
}

// ============================================================================
// Synthesis
// ============================================================================

pub struct TextToSpeech {
    cfgs: Config,
    indexer: Vec<i64>,
    model_version: ModelVersion,
    dp_ort: Session,
    text_enc_ort: Session,
    vector_est_ort: Session,
    vocoder_ort: Session,
}

fn create_session(onnx_dir: &Path, name: &str) -> Result<Session> {
    Session::builder()?
        .with_optimization_level(GraphOptimizationLevel::Level3)?
        // Idle threads sleep instead of spinning: less battery use and heat.
        .with_config_entry("session.intra_op.allow_spinning", "0")?
        .with_config_entry("session.inter_op.allow_spinning", "0")?
        .with_intra_threads(ORT_THREADS)?
        .commit_from_file(onnx_dir.join(name))
        .with_context(|| format!("Failed to load model: {name}"))
}

impl TextToSpeech {
    pub fn load(onnx_dir: &Path) -> Result<Self> {
        let indexer: Vec<i64> = read_json(&onnx_dir.join("unicode_indexer.json")).context("unicode_indexer.json")?;
        let model_version = ModelVersion::from_path_and_indexer(onnx_dir, &indexer);
        let tts = TextToSpeech {
            cfgs: read_json(&onnx_dir.join("tts.json")).context("tts.json")?,
            indexer,
            model_version,
            dp_ort: create_session(onnx_dir, "duration_predictor.onnx")?,
            text_enc_ort: create_session(onnx_dir, "text_encoder.onnx")?,
            vector_est_ort: create_session(onnx_dir, "vector_estimator.onnx")?,
            vocoder_ort: create_session(onnx_dir, "vocoder.onnx")?,
        };
        log::info!("Loaded model version {:?} with {} threads", model_version, ORT_THREADS);
        Ok(tts)
    }

    pub fn sample_rate(&self) -> i32 {
        self.cfgs.ae.sample_rate
    }

    /// The samples for `text`, spoken chunk by chunk with a short pause in between. Fails when [CANCEL] is set.
    pub fn call(&mut self, text: &str, lang: &str, style: &Style, total_step: usize, speed: f32) -> Result<Vec<f32>> {
        let pause_len = (CHUNK_PAUSE_SECS * self.sample_rate() as f32) as usize;
        let mut samples = Vec::new();
        for chunk in chunk_text(text, lang) {
            check_cancelled()?;
            let wav = self.infer(&chunk, lang, style, total_step, speed)?;
            if !samples.is_empty() {
                samples.resize(samples.len() + pause_len, 0.0);
            }
            samples.extend_from_slice(&wav);
        }
        // A stop during the last vocoder run.
        check_cancelled()?;
        Ok(samples)
    }

    fn infer(&mut self, text: &str, lang: &str, style: &Style, total_step: usize, speed: f32) -> Result<Vec<f32>> {
        let ids = to_token_ids(&preprocess_text(text, lang, self.model_version)?, &self.indexer);
        let len = ids.len();
        let text_ids = Tensor::from_array(([1, len], ids))?;
        let text_mask = Tensor::from_array(([1, 1, len], vec![1.0f32; len]))?;
        // Passed on as `&*style_ttl`: `clone()` on a tensor copies its data with a model run of its own.
        let style_ttl = TensorRef::from_array_view(&style.ttl)?;
        let style_dp = TensorRef::from_array_view(&style.dp)?;

        let dp_outputs = self.dp_ort.run(ort::inputs! {
            "text_ids" => &text_ids,
            "style_dp" => &*style_dp,
            "text_mask" => &text_mask
        })?;
        let (_, durations) = dp_outputs["duration"].try_extract_tensor::<f32>()?;
        // At least 0.1 s, so that the latent is never empty.
        let duration = (durations.first().context("No duration predicted")? / speed).max(0.1);
        let sample_count = (duration * self.cfgs.ae.sample_rate as f32) as usize;

        let text_emb = self
            .text_enc_ort
            .run(ort::inputs! {
                "text_ids" => &text_ids,
                "style_ttl" => &*style_ttl,
                "text_mask" => &text_mask
            })?
            .remove("text_emb")
            .context("No text_emb output")?;

        // Denoising starts from standard normal noise.
        let compress = self.cfgs.ttl.chunk_compress_factor;
        let latent_dim = self.cfgs.ttl.latent_dim * compress;
        let latent_len = sample_count.div_ceil(self.cfgs.ae.base_chunk_size * compress).max(1);
        let noise: Vec<f32> = StandardNormal
            .sample_iter(rand::thread_rng())
            .take(latent_dim * latent_len)
            .collect();
        let mut latent = Tensor::from_array(([1, latent_dim, latent_len], noise))?.into_dyn();
        let latent_mask = Tensor::from_array(([1, 1, latent_len], vec![1.0f32; latent_len]))?;
        let total_step_value = Tensor::from_array(([1], vec![total_step as f32]))?;

        for step in 0..total_step {
            check_cancelled()?;
            let current_step = Tensor::from_array(([1], vec![step as f32]))?;
            latent = self
                .vector_est_ort
                .run(ort::inputs! {
                    "noisy_latent" => &latent,
                    "text_emb" => &text_emb,
                    "style_ttl" => &*style_ttl,
                    "latent_mask" => &latent_mask,
                    "text_mask" => &text_mask,
                    "current_step" => &current_step,
                    "total_step" => &total_step_value
                })?
                .remove("denoised_latent")
                .context("No denoised_latent output")?;
        }
        check_cancelled()?;

        let outputs = self.vocoder_ort.run(ort::inputs! { "latent" => &latent })?;
        let (_, wav) = outputs["wav_tts"].try_extract_tensor::<f32>()?;
        // The vocoder fills whole latent frames; what follows the predicted duration is silence.
        Ok(wav[..sample_count.min(wav.len())].to_vec())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::lang::remove_unmatched_quotes;

    #[test]
    fn test_chunk_text_sentences_never_splits_sentence() {
        let long = "This is a rather long sentence, with several commas, clauses, and extra words, \
            meant to exceed the limit by a wide margin, so that it must stay whole.";
        assert!(long.len() > 140);
        let text = format!("{} Short one. Another short one.", long);
        let chunks = chunk_text_sentences(&text, "en", 100);
        // The long sentence must be one piece, whole, commas included.
        assert!(chunks.len() >= 2, "{:?}", chunks);
        assert_eq!(chunks[0], long);
        assert!(chunks.iter().all(|c| c.len() <= 100 || c == long), "{:?}", chunks);
    }

    #[test]
    fn test_preprocess_text_french_apostrophe() {
        // Test with right-single-quote (typographic apostrophe U+2019)
        let input_typographic = "l’oiseau s’envole";
        let result_typographic = preprocess_text(input_typographic, "fr", ModelVersion::V3).unwrap();
        assert_eq!(result_typographic, "<fr>l'oiseau s'envole.</fr>");

        // Test with straight apostrophe U+0027
        let input_straight = "l'oiseau s'envole";
        let result_straight = preprocess_text(input_straight, "fr", ModelVersion::V3).unwrap();
        assert_eq!(result_straight, "<fr>l'oiseau s'envole.</fr>");
    }

    #[test]
    fn test_preprocess_text_english_normalization() {
        // Test English-specific expansion and ending punctuation
        let input = "hello @ world";
        // V1: tags are NOT wrapped
        let result_v1 = preprocess_text(input, "en", ModelVersion::V1).unwrap();
        assert_eq!(result_v1, "hello at world.");

        // V3: tags ARE wrapped with <en>
        let result_v3 = preprocess_text(input, "en", ModelVersion::V3).unwrap();
        assert_eq!(result_v3, "<en>hello at world.</en>");

        // Test if a trailing period is correctly preserved without duplication
        let input_period = "hello world.";
        let result_period_v1 = preprocess_text(input_period, "en", ModelVersion::V1).unwrap();
        assert_eq!(result_period_v1, "hello world.");

        let result_period_v3 = preprocess_text(input_period, "en", ModelVersion::V3).unwrap();
        assert_eq!(result_period_v3, "<en>hello world.</en>");
    }

    #[test]
    fn test_preprocess_text_korean_no_period() {
        // Test Korean text normalization - it should not have trailing period
        let input = "안녕하세요";
        let result = preprocess_text(input, "ko", ModelVersion::V3).unwrap();
        assert!(!result.contains('.'));
        assert!(result.starts_with("<ko>"));
        assert!(result.ends_with("</ko>"));
    }

    #[test]
    fn test_remove_unmatched_quotes() {
        // Test unmatched double quote at start
        let input_double_start = "\"I wanted to go to the store,";
        assert_eq!(remove_unmatched_quotes(input_double_start), "I wanted to go to the store,");

        // Test unmatched double quote at end
        let input_double_end = "He talked to her first.\"";
        assert_eq!(remove_unmatched_quotes(input_double_end), "He talked to her first.");

        // Test unmatched double quote in text split with other matched quotes
        let input_mixed = "He talked to her first.\" \"Yes, he did.\"";
        assert_eq!(remove_unmatched_quotes(input_mixed), "He talked to her first. \"Yes, he did.\"");

        // Test fully balanced double quotes (should not modify)
        let input_balanced = "\"He talked to her first.\"";
        assert_eq!(remove_unmatched_quotes(input_balanced), "\"He talked to her first.\"");

        // Test unmatched single quote at start
        let input_single_start = "'I wanted to go to the store,";
        assert_eq!(remove_unmatched_quotes(input_single_start), "I wanted to go to the store,");

        // Test unmatched single quote at end
        let input_single_end = "He talked to her first.'";
        assert_eq!(remove_unmatched_quotes(input_single_end), "He talked to her first.");

        // Test that internal apostrophes are NOT removed/touched
        let input_apostrophes = "don't l'oiseau s'envole";
        assert_eq!(remove_unmatched_quotes(input_apostrophes), "don't l'oiseau s'envole");

        // Test combined unmatched single quotes with apostrophes
        let input_apostrophes_unmatched = "'don't l'oiseau s'envole";
        assert_eq!(remove_unmatched_quotes(input_apostrophes_unmatched), "don't l'oiseau s'envole");

        // Test user's specific chunk 1 and chunk 2 split example
        let chunk1 = "Fletcher was silent for a moment, then he said, \"The big guy who was riding with Gibson. Who is he?\" \"No Idea.\" \"He doesn't have ID?\" \"No.\" \"Any luggage? A backpack at least?\" \"Just this.\" Vidic took a pistol from his waistband and handed it to Fletcher. \"A Glock 17. The FBI's weapon of choice.";
        let chunk1_expected = "Fletcher was silent for a moment, then he said, \"The big guy who was riding with Gibson. Who is he?\" \"No Idea.\" \"He doesn't have ID?\" \"No.\" \"Any luggage? A backpack at least?\" \"Just this.\" Vidic took a pistol from his waistband and handed it to Fletcher. A Glock 17. The FBI's weapon of choice.";
        assert_eq!(remove_unmatched_quotes(chunk1), chunk1_expected);

        let chunk2 = "Make of that what you will.\"";
        let chunk2_expected = "Make of that what you will.";
        assert_eq!(remove_unmatched_quotes(chunk2), chunk2_expected);

        // Test quote classification heuristic fixes (comma as prefix, opening parenthesis as suffix/next boundary)
        let test_comma_prefix = "said, \"Hello\" \"World";
        // Under correct classification:
        // - "Hello" is balanced (quote 1 is opening, quote 2 is closing).
        // - "World" is unmatched (only opening quote), so it gets stripped.
        assert_eq!(remove_unmatched_quotes(test_comma_prefix), "said, \"Hello\" World");

        let test_paren_suffix = "\"Hello\"( \"World";
        // Under correct classification:
        // - "Hello" is balanced (quote 2 is followed by ( but is closing, quote 1 is opening).
        // - "World" is unmatched (only opening quote), so it gets stripped.
        assert_eq!(remove_unmatched_quotes(test_paren_suffix), "\"Hello\"( World");
    }

    #[test]
    fn test_preprocess_text_unmatched_quotes() {
        // Test double quote cleanup in preprocess_text
        let input = "He talked to her first.\"";
        let result = preprocess_text(input, "en", ModelVersion::V1).unwrap();
        assert_eq!(result, "He talked to her first.");

        // Test single quote cleanup in preprocess_text
        let input_single = "He talked to her first.'";
        let result_single = preprocess_text(input_single, "en", ModelVersion::V1).unwrap();
        assert_eq!(result_single, "He talked to her first.");
    }

    #[test]
    fn test_split_sentences_french() {
        let input = "Bonjour M. Dupont. Comment allez-vous ?";
        let sentences = get_normalizer("fr").split_sentences(input);
        assert_eq!(sentences.len(), 2);
        assert_eq!(sentences[0].trim(), "Bonjour M. Dupont.");
        assert_eq!(sentences[1].trim(), "Comment allez-vous ?");
        
        let input2 = "Le 1er. jour de l'année. C'est le 2e. test.";
        let sentences2 = get_normalizer("fr").split_sentences(input2);
        assert_eq!(sentences2.len(), 2);
        assert_eq!(sentences2[0].trim(), "Le 1er. jour de l'année.");
        assert_eq!(sentences2[1].trim(), "C'est le 2e. test.");
    }

    #[test]
    fn test_preprocess_text_french_punc_spacing() {
        // Test that spaces before punctuation are handled and sentences still split correctly
        let input = "Bonjour ! Comment allez-vous ?";
        // preprocess_text should normalize this.
        let result = preprocess_text(input, "fr", ModelVersion::V3).unwrap();
        // Since preprocess_text adds <fr> tags and common_preprocess/fr_preprocess remove space before !
        assert_eq!(result, "<fr>Bonjour! Comment allez-vous?</fr>");
        
        // Test that it doesn't fuse when there's a space after
        let sentences = get_normalizer("fr").split_sentences("Bonjour ! Comment allez-vous ?");
        assert_eq!(sentences.len(), 2);
    }

    #[test]
    fn test_preprocess_text_french_guillemets() {
        let input = "« Bonjour »";
        let result = preprocess_text(input, "fr", ModelVersion::V3).unwrap();
        assert_eq!(result, "<fr>\"Bonjour\"</fr>");
    }

    #[test]
    fn test_preprocess_text_v3_languages() {
        // Test Japanese / V3 tag wrapping
        let result_ja = preprocess_text("こんにちは", "ja", ModelVersion::V3).unwrap();
        assert_eq!(result_ja, "<ja>こんにちは.</ja>");

        // Test Japanese / V3 preserving existing Japanese full stop
        let result_ja_punct = preprocess_text("こんにちは。", "ja", ModelVersion::V3).unwrap();
        assert_eq!(result_ja_punct, "<ja>こんにちは。</ja>");

        // Test Arabic / V3 tag wrapping
        let result_ar = preprocess_text("مرحبا", "ar", ModelVersion::V3).unwrap();
        assert_eq!(result_ar, "<ar>مرحبا.</ar>");

        // Test Hindi / V3 tag wrapping and check that purna viram (U+0964) is treated as punctuation
        let result_hi = preprocess_text("पहला पड़ाव था- UAE।", "hi", ModelVersion::V3).unwrap();
        assert_eq!(result_hi, "<hi>पहला पड़ाव था- UAE।</hi>");

        // Test that invalid language code fails
        assert!(preprocess_text("hello", "invalid", ModelVersion::V3).is_err());
    }

    #[test]
    fn test_split_sentences_hindi() {
        let input = "पहला पड़ाव था- UAE। मोदी यहां करीब 3 घंटे रुके। राष्ट्रपति शेख मोहम्मद बिन जायद से मुलाकात की।";
        let sentences = get_normalizer("hi").split_sentences(input);
        assert_eq!(sentences.len(), 3);
        assert_eq!(sentences[0].trim(), "पहला पड़ाव था- UAE।");
        assert_eq!(sentences[1].trim(), "मोदी यहां करीब 3 घंटे रुके।");
        assert_eq!(sentences[2].trim(), "राष्ट्रपति शेख मोहम्मद बिन जायद से मुलाकात की।");
    }

    #[test]
    fn test_chunk_text_groups_whole_sentences() {
        // Sentences per item: as many as fit in 300 characters, in Japanese 120.
        let cases = [
            ("en", " ", [2, 1],
             ["Hello Mr. Smith, this is a very long sentence designed to fill up some space in the chunking test so that we can verify that the text is correctly split.",
             "We want to make sure that the sentence boundaries are respected and that the final chunks are well under the limit of three hundred characters.",
             "This is a third sentence that should definitely be pushed into a separate chunk because the combined length exceeds the limit."]),
            ("hi", " ", [1, 2],
             ["पहला पड़ाव संयुक्त अरब अमीरात यानी यूएई था जहां प्रधानमंत्री नरेंद्र मोदी करीब तीन घंटे रुके और वहां के राष्ट्रपति शेख मोहम्मद बिन जायद से अत्यंत महत्वपूर्ण मुलाकात की।",
             "इस ऐतिहासिक बैठक के दौरान दोनों देशों के बीच कुल सात महत्वपूर्ण सहमति पत्रों पर हस्ताक्षर किए गए जिनमें सबसे प्रमुख रणनीतिक पेट्रोलियम रिजर्व समझौता था।",
             "इस नए समझौते के तहत अब दोनों देश मिलकर ऊर्जा सुरक्षा के क्षेत्र में एक दूसरे का सहयोग करेंगे और व्यापारिक रिश्तों को और अधिक मजबूत बनाएंगे।"]),
            ("ja", "", [2, 1],
             ["本日は晴天なり、非常に気持ちの良い風が吹いており、散歩をするには最適な一日になること間違いなしです。",
             "このような素晴らしい日には、外に出て新鮮な空気を吸い、日頃の運動不足を解消するために少し長めに歩くのが良いでしょう。",
             "皆さんもぜひ健康維持のために、日々の生活の中に適度なウォーキングや軽い運動を取り入れてみてはいかがでしょうか？"]),
        ];
        for (lang, space, groups, s) in cases {
            let chunks = chunk_text(&s.join(space), lang);
            let expected = [s[..groups[0]].join(" "), s[groups[0]..].join(" ")];
            let flat = |t: &str| t.split_whitespace().collect::<String>();
            assert_eq!(chunks.iter().map(|c| flat(c)).collect::<Vec<_>>(), expected.map(|e| flat(&e)), "{lang}");
        }
    }

    #[test]
    fn test_english_chapter_chunking() {
        let file_path = "../app/src/test/resources/part1_text.txt";
        let text = std::fs::read_to_string(file_path).expect("Failed to read part1_text.txt");
        let start = std::time::Instant::now();
        let chunks = chunk_text(&text, "en");
        let duration = start.elapsed();
        println!("Rust Chunked {} chars into {} chunks in {:?}", text.len(), chunks.len(), duration);
        assert!(!chunks.is_empty());
        for (i, chunk) in chunks.iter().enumerate().take(5) {
            println!("Rust Chunk {}: {}", i, chunk);
        }
    }

    #[test]
    fn test_model_version_available_langs() {
        for (version, lang, valid) in [
            (ModelVersion::V1, "en", true),
            (ModelVersion::V1, "ko", false),
            (ModelVersion::V1, "sk", false),
            (ModelVersion::V3, "en", true),
            (ModelVersion::V3, "sk", true),
            (ModelVersion::V3, "na", true),
            (ModelVersion::V3, "xx", false),
        ] {
            assert_eq!(preprocess_text("hello", lang, version).is_ok(), valid, "{version:?} {lang}");
        }
        assert_eq!(preprocess_text("hello", "na", ModelVersion::V3).unwrap(), "<na>hello.</na>");
    }

    #[test]
    fn test_model_version_from_path() {
        let version = |dir: &str, indexer: &[i64]| ModelVersion::from_path_and_indexer(Path::new(dir), indexer);
        let mut indexer = vec![0i64; 65];

        assert_eq!(version("/app/files/v1/onnx", &indexer), ModelVersion::V1);
        assert_eq!(version("/app/files/v3/onnx", &indexer), ModelVersion::V3);
        assert_eq!(version("/app/files/V1/onnx", &indexer), ModelVersion::V1);
        // Only the parent directory counts.
        assert_eq!(version("/data/v1/app/files/v3/onnx", &indexer), ModelVersion::V3);

        // No token for '<': tags can't be used.
        indexer['<' as usize] = -1;
        assert_eq!(version("/app/files/v3/onnx", &indexer), ModelVersion::V1);
        assert_eq!(version("/app/files/v3/onnx", &[]), ModelVersion::V1);
    }

    #[test]
    fn test_to_token_ids_unknown_is_zero() {
        let mut indexer = vec![-1i64; 'c' as usize];
        indexer['a' as usize] = 7;
        assert_eq!(to_token_ids("abc\u{1F600}", &indexer), [7, 0, 0, 0]);
    }

    #[test]
    fn test_chunk_text_limits_count_characters() {
        // 120 characters are 360 bytes in Korean; the limit is 120 characters.
        let sentence = format!("{}.", "가".repeat(58));
        let text = format!("{sentence} {sentence} {sentence}");
        assert_eq!(chunk_text(&text, "ko"), [format!("{sentence} {sentence}"), sentence]);
    }

    #[test]
    fn test_chunk_text_splits_a_long_sentence_at_commas_then_spaces() {
        let clause = "word ".repeat(30).trim().to_string(); // 149 characters
        let chunks = chunk_text(&format!("{clause}, {clause}, {clause}."), "en");
        assert_eq!(chunks, [format!("{clause}, {clause}"), format!("{clause}.")]);

        let chunks = chunk_text(&"word ".repeat(100), "en");
        assert_eq!(chunks.len(), 2);
        assert!(chunks.iter().all(|c| c.len() <= 300), "{:?}", chunks);
    }

    #[test]
    fn test_chunk_text_keeps_the_order_in_a_long_sentence() {
        let text = format!("Short start, {}end, last part.", "word ".repeat(100));
        let words = |t: &str| t.split_whitespace().map(|w| w.trim_matches(',').to_string()).collect::<Vec<_>>();
        assert_eq!(words(&chunk_text(&text, "en").join(" ")), words(&text));
    }

    #[test]
    fn test_chunk_text_without_words() {
        assert_eq!(chunk_text("  ", "en"), [""]);
        assert_eq!(chunk_text("...", "en"), [""]);
        assert_eq!(chunk_text_sentences(" ... ", "en", 100), ["..."]);
    }

    #[test]
    fn test_style_data_must_match_dims() {
        let array = |json: &str| -> Result<Array3<f32>> { serde_json::from_str::<StyleComponent>(json)?.into_array() };
        assert_eq!(array(r#"{"data":[[[1,2],[3,4]]],"dims":[1,2,2],"type":"float32"}"#).unwrap()[[0, 1, 0]], 3.0);
        assert!(array(r#"{"data":[[[1,2],[3,4]]],"dims":[2,2]}"#).is_err());
        assert!(array(r#"{"data":[[[1,2],[3,4],[5,6]]],"dims":[1,2,2]}"#).is_err());
        assert!(array(r#"{"data":[[[1,2]]],"dims":[1,2,2]}"#).is_err());
    }
}
