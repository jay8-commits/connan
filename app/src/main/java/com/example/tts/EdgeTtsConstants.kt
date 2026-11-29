package com.example.tts

object EdgeTtsConstants {
    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    const val WSS_BASE_URL = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
    const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
    const val CHROMIUM_MAJOR_VERSION = "143"
    const val SEC_MS_GEC_VERSION = "1-$CHROMIUM_FULL_VERSION"

    const val ORIGIN_HEADER = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold"
    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$CHROMIUM_MAJOR_VERSION.0.0.0 Safari/537.36 Edg/$CHROMIUM_MAJOR_VERSION.0.0.0"
    const val ACCEPT_LANGUAGE = "en-US,en;q=0.9"
    const val PRAGMA_HEADER = "no-cache"
    const val CACHE_CONTROL_HEADER = "no-cache"

    const val WIN_EPOCH_SECONDS = 11644473600L
    const val ROUND_INTERVAL_SECONDS = 300L
    const val TICKS_PER_SECOND = 10_000_000L
    const val HUNDRED_NS_TICKS_PER_MS = 10_000.0

    const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
    const val DEFAULT_PRIMARY_VOICE = "fil-PH-BlessicaNeural"
    const val DEFAULT_SECONDARY_VOICE = "fil-PH-AngeloNeural"

    const val REQUEST_TIMEOUT_MS = 30_000L
    const val MAX_AUTH_CLOCK_RETRIES = 3
    const val MAX_CHARS_PER_CHUNK = 1200

    const val SAMPLE_TEST_SENTENCE = "Kumusta! Ito ang halimbawa ng boses para sa iyong kwento."

    val PRESET_VOICES: List<DetectedVoice> = listOf(
        DetectedVoice("fil-PH-BlessicaNeural", "Blessica (Tagalog Female)", "fil-PH"),
        DetectedVoice("fil-PH-AngeloNeural", "Angelo (Tagalog Male)", "fil-PH"),
        DetectedVoice("en-US-AriaNeural", "Aria (English Female)", "en-US"),
        DetectedVoice("en-US-GuyNeural", "Guy (English Male)", "en-US")
    )
}
