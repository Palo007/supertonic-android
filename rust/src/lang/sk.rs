use regex::Regex;
use std::collections::HashSet;
use std::sync::{LazyLock, OnceLock};
use serde::Deserialize;
use unicode_normalization::UnicodeNormalization;
use super::{common_preprocess, check_and_add_ending_punctuation, LanguageNormalizer};

#[derive(Deserialize)]
struct SlovakConfig {
    abbreviations: Vec<String>,
}

/// Abbreviations, NFKD-normalized (common_preprocess decomposes diacritics).
struct Abbrevs {
    /// Entries without spaces, matched against the whole token before the dot.
    tokens: HashSet<String>,
    /// Entries containing spaces ("t. j."), matched as a suffix.
    spaced: Vec<String>,
}

static ABBREVS: LazyLock<Abbrevs> = LazyLock::new(|| {
    let json_str = include_str!("configs/sk.json");
    let cfg: SlovakConfig = serde_json::from_str(json_str).expect("Failed to parse sk.json");
    let mut tokens = HashSet::new();
    let mut spaced = Vec::new();
    for a in cfg.abbreviations {
        let a: String = a.to_lowercase().nfkd().collect();
        if a.contains(' ') {
            spaced.push(a);
        } else {
            tokens.insert(a);
        }
    }
    Abbrevs { tokens, spaced }
});

pub struct SlovakNormalizer;

pub static SLOVAK_NORMALIZER: SlovakNormalizer = SlovakNormalizer;

/// `dot` is the byte index of a '.'; is it a real sentence end?
fn dot_ends_sentence(text: &str, dot: usize) -> bool {
    let after_dot = dot + 1;
    let next = match text[after_dot..].chars().find(|c| !c.is_whitespace()) {
        Some(c) => c,
        None => return true,
    };
    let prev = text[..dot].chars().next_back();

    if next.is_lowercase() {
        return false;
    }
    if next.is_ascii_digit() && prev.map_or(false, |c| c.is_ascii_digit()) {
        return false;
    }

    // token before the dot, walking back over alphanumerics and dots
    let mut start = dot;
    for (i, c) in text[..dot].char_indices().rev() {
        if c.is_alphanumeric() || c == '.' || ('\u{300}'..='\u{36f}').contains(&c) {
            start = i;
        } else {
            break;
        }
    }
    let token: String = text[start..after_dot].to_lowercase().nfkd().collect();
    if ABBREVS.tokens.contains(&token) {
        return false;
    }

    // spaced abbreviations such as "t. j." or "s. r. o."
    // Only the tail is looked at (longer than any spaced abbreviation): lowercasing the whole
    // prefix for every dot is quadratic in the block length.
    let from = text.floor_char_boundary(after_dot.saturating_sub(32));
    let head: String = text[from..after_dot].to_lowercase().nfkd().collect();
    for sp in &ABBREVS.spaced {
        if head.ends_with(sp.as_str()) {
            let before = head[..head.len() - sp.len()].chars().next_back();
            if before.map_or(true, |c| !c.is_alphanumeric()) {
                return false;
            }
        }
    }
    true
}

impl LanguageNormalizer for SlovakNormalizer {
    fn preprocess(&self, text: &str) -> String {
        let cleaned = common_preprocess(text);
        check_and_add_ending_punctuation(cleaned)
    }

    fn split_sentences(&self, text: &str) -> Vec<String> {
        static SK_SENTENCE_RE: OnceLock<Regex> = OnceLock::new();
        let re = SK_SENTENCE_RE.get_or_init(|| {
            Regex::new(r"([.!?\u{2026}]['\u{2019}\u{201D}\u{0022}\)\}\]]?)\s+").unwrap()
        });

        let mut sentences = Vec::new();
        let mut last_end = 0;
        for m in re.find_iter(text) {
            if text[m.start()..].starts_with('.') && !dot_ends_sentence(text, m.start()) {
                continue;
            }
            sentences.push(text[last_end..m.end()].to_string());
            last_end = m.end();
        }
        if last_end < text.len() {
            sentences.push(text[last_end..].to_string());
        }
        if sentences.is_empty() {
            vec![text.to_string()]
        } else {
            sentences
        }
    }

    fn max_chunk_len(&self) -> usize {
        300
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn n(s: &str) -> usize {
        SLOVAK_NORMALIZER.split_sentences(s).len()
    }

    #[test]
    fn splits() {
        assert_eq!(n("Pozri napr. Petra. Potom choď."), 2);
        assert_eq!(n("Dňa 3. januára sme išli. Áno."), 2);
        assert_eq!(n("Stalo sa to 4. 9. 2026 večer. Koniec."), 2);
        assert_eq!(n("To je t. j. príklad. Ďalej."), 2);
        assert_eq!(n("Prišiel Ing. Novák."), 1);
        assert_eq!(n("Hello Mr. Smith. How are you?"), 2);
        assert_eq!(n("Je to 3,5 %. Áno!"), 2);
        assert_eq!(n("Čo? Nie! Možno… Áno."), 4);
    }

    #[test]
    fn splits_after_nfkd() {
        let t = common_preprocess("Pozri atď. Petra. Potom choď. Dňa 3. januára.");
        assert_eq!(n(&t), 3);
    }

    #[test]
    fn preserves_text() {
        let t = "Pozri napr. Petra. Potom choď.  Áno!";
        assert_eq!(SLOVAK_NORMALIZER.split_sentences(t).concat(), t);
    }
}
