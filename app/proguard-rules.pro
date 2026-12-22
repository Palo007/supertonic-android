# Native bridge: the Rust side looks these names up through JNI
-keep class com.brahmadeo.supertonic.tts.SupertonicTTS { *; }

# Optional JPEG 2000 decoder of PdfBox, not included
-dontwarn com.gemalto.jp2.JP2Decoder
