//! JNI side of `SupertonicTTS.kt`; the `external fun` list there is the interface.

use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::atomic::Ordering;
use std::time::Instant;

use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jboolean, jbyteArray, jfloat, jint, jlong, jstring};
use jni::JNIEnv;

mod filter;
mod helper;
mod lang;
mod thermal;

use filter::FilterPipeline;
use helper::{load_style, Style, TextToSpeech};
use thermal::SocClass;

struct SupertonicEngine {
    tts: TextToSpeech,
    /// The last parsed voice style, by `style_cache_key`.
    style_cache: Option<(String, Style)>,
}

/// Runs `f`, or returns `fallback` if it panics: a panic must not leave a JNI function, it would abort the app.
fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

/// The style path with time and size of its files, so a custom style saved again at the same path is read again.
fn style_cache_key(style_path: &str) -> String {
    let mut key = style_path.to_string();
    for part in style_path.split(';') {
        if let Ok(meta) = std::fs::metadata(part) {
            key.push_str(&format!("|{:?}:{}", meta.modified().ok(), meta.len()));
        }
    }
    key
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_init(
    mut env: JNIEnv,
    _this: JObject,
    model_path: JString,
) -> jlong {
    guard(0, || {
        android_logger::init_once(android_logger::Config::default().with_max_level(log::LevelFilter::Info));
        // Only the place: the message can quote the text that is being read.
        std::panic::set_hook(Box::new(|info| {
            log::error!("Native panic at {}", info.location().map_or("?".to_string(), |l| l.to_string()));
        }));

        // ort switches ONNX Runtime's usage reporting to Microsoft on by default; the privacy page promises none.
        // False after the first model: the environment stays for the whole process.
        ort::init().with_name("supertonic-tts").with_telemetry(false).commit();

        let tts = env
            .get_string(&model_path)
            .map_err(anyhow::Error::from)
            .and_then(|path| TextToSpeech::load(Path::new(&String::from(path))));
        match tts {
            Ok(tts) => Box::into_raw(Box::new(SupertonicEngine { tts, style_cache: None })) as jlong,
            Err(e) => {
                log::error!("Failed to load TTS: {:?}", e);
                0
            }
        }
    })
}

/// 16-bit mono PCM, or null on error or cancel.
#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_synthesize(
    mut env: JNIEnv,
    _this: JObject,
    ptr: jlong,
    text: JString,
    lang: JString,
    style_path: JString,
    speed: jfloat,
    steps: jint,
    gain: jfloat,
    sibilance_mode: jint,
) -> jbyteArray {
    guard(std::ptr::null_mut(), || {
        // SAFETY: Kotlin passes the pointer from `init` and holds its monitor, so nobody else uses or closes the engine.
        let Some(engine) = (unsafe { (ptr as *mut SupertonicEngine).as_mut() }) else {
            log::error!("Native synthesize called with null pointer");
            return std::ptr::null_mut();
        };
        let mut run = || -> anyhow::Result<JByteArray> {
            let text: String = env.get_string(&text)?.into();
            let lang: String = env.get_string(&lang)?.into();
            let style_path: String = env.get_string(&style_path)?.into();

            let key = style_cache_key(&style_path);
            let style = match engine.style_cache.take() {
                Some((cached_key, style)) if cached_key == key => style,
                _ => load_style(&style_path)?,
            };
            let (_, style) = engine.style_cache.insert((key, style));

            let start = Instant::now();
            let samples = engine.tts.call(&text, &lang, style, steps as usize, speed)?;
            let elapsed = start.elapsed().as_secs_f32();
            let sample_rate = engine.tts.sample_rate() as f32;
            let duration = samples.len() as f32 / sample_rate;
            log::info!("Inference RTF: {:.2}x ({}s audio in {}s)", duration / elapsed, duration, elapsed);

            let mut audio_filter = FilterPipeline::new(sibilance_mode, sample_rate);
            let mut pcm = Vec::with_capacity(samples.len() * 2);
            for sample in samples {
                let filtered = (audio_filter.process(sample) * gain).clamp(-1.0, 1.0);
                pcm.extend_from_slice(&((filtered * 32767.0) as i16).to_le_bytes());
            }
            Ok(env.byte_array_from_slice(&pcm)?)
        };
        match run() {
            Ok(pcm) => pcm.into_raw(),
            Err(e) => {
                log::error!("Synthesis failed: {:?}", e);
                std::ptr::null_mut()
            }
        }
    })
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_getSoC(_env: JNIEnv, _this: JObject) -> jint {
    match thermal::soc_class() {
        SocClass::Flagship => 3,
        SocClass::HighEnd => 2,
        SocClass::MidRange => 1,
        SocClass::LowEnd => 0,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_getSampleRate(
    _env: JNIEnv,
    _this: JObject,
    ptr: jlong,
) -> jint {
    // SAFETY: as in `synthesize`.
    unsafe { (ptr as *const SupertonicEngine).as_ref() }.map_or(44100, |engine| engine.tts.sample_rate())
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_close(_env: JNIEnv, _this: JObject, ptr: jlong) {
    if ptr != 0 {
        // SAFETY: as in `synthesize`; Kotlin replaces the pointer right after this call.
        guard((), || drop(unsafe { Box::from_raw(ptr as *mut SupertonicEngine) }));
    }
}

/// Called from any thread while `synthesize` runs, so it touches nothing but the flag.
#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_nativeSetCancelled(
    _env: JNIEnv,
    _this: JObject,
    cancelled: jboolean,
) {
    helper::CANCEL.store(cancelled != 0, Ordering::Release);
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_nativeChunkText(
    env: JNIEnv,
    _this: JObject,
    text: JString,
    lang: JString,
) -> jstring {
    split(env, text, lang, helper::chunk_text)
}

#[no_mangle]
pub extern "system" fn Java_com_brahmadeo_supertonic_tts_SupertonicTTS_nativeChunkTextMax(
    env: JNIEnv,
    _this: JObject,
    text: JString,
    lang: JString,
    max_len: jint,
) -> jstring {
    split(env, text, lang, |text, lang| helper::chunk_text_sentences(text, lang, max_len.max(20) as usize))
}

/// The pieces joined with U+001E, or null on error.
fn split(mut env: JNIEnv, text: JString, lang: JString, splitter: impl Fn(&str, &str) -> Vec<String>) -> jstring {
    guard(std::ptr::null_mut(), || {
        let mut run = || -> jni::errors::Result<JString> {
            let text: String = env.get_string(&text)?.into();
            let lang: String = env.get_string(&lang)?.into();
            env.new_string(splitter(&text, &lang).join("\u{001E}"))
        };
        run().map_or(std::ptr::null_mut(), |joined| joined.into_raw())
    })
}
