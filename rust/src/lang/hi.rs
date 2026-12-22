use regex::Regex;
use std::sync::OnceLock;
use super::{common_preprocess, check_and_add_ending_punctuation, split_sentences_generic, LanguageNormalizer};

pub struct HindiNormalizer;

pub static HINDI_NORMALIZER: HindiNormalizer = HindiNormalizer;

impl LanguageNormalizer for HindiNormalizer {
    fn preprocess(&self, text: &str) -> String {
        let cleaned = common_preprocess(text);
        check_and_add_ending_punctuation(cleaned)
    }

    fn split_sentences(&self, text: &str) -> Vec<String> {
        static HINDI_SENTENCE_RE: OnceLock<Regex> = OnceLock::new();
        let re = HINDI_SENTENCE_RE.get_or_init(|| Regex::new(r"([.!?\u{0964}\u{0965}]['\u{2019}\u{201D}\u{0022}\)\}\]]?)\s+").unwrap());
        split_sentences_generic(text, re, &[])
    }

    fn max_chunk_len(&self) -> usize {
        300
    }
}
