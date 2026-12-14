# TWIS — Direct Script Video Studio

**TWIS** (*by Jay Solis*) is an on-device Android **1080p @ 30fps** storytelling, documentary, and custom storyboard video studio built with **Kotlin**, **Jetpack Compose (Material 3)**, **Jetpack DataStore**, **OkHttp (with Cloudflare/Google DoH DNS fallback)**, **User Media Compositor + Custom HTML5/SVG/Three.js WebView**, **Media3 ExoPlayer**, and hardware-accelerated **EGL14 + MediaCodec H.264 + AAC MP4** export.

TWIS operates **without any LLM API** and **without built-in cartoon/puppet animation templates**: you bulk-import your own **videos (.mp4)** and **photos (.jpg/.png/.webp)** into the **Media Vault** (stored by **exact filename**, with zero auto-numbering), reference those exact filenames directly inside your **script** (JSON, Plain Text, or Custom HTML5/Three.js), and TWIS handles multi-character voiceovers, 48 kHz stereo audio mastering, EXIF-aware framing, deterministic frame capture, and MP4 muxing directly on your phone.

---

## How the App Works (End-to-End Pipeline)

Every render runs inside `VideoGenerationService` (an Android Foreground Service with wake-lock protection, thermal throttling guard, batch queue, and checkpoint/resume support) across **5 deterministic stages**:

### 1. Script & Storyboard Parsing (`com.example.script`)
`DirectStoryboardParser` automatically detects your input format in **Direct Storyboard** mode and extracts exact scene-to-media filename bindings (`mediaFile`) while stripping media tags from TTS audio:
- **Custom HTML5 / SVG / Three.js Storyboards (`<!DOCTYPE html>` / `<html>` / `<svg>`)**:
  - Reads embedded scene narration/timing metadata (`#episode-data`, `#storyboard-json`, `#storyboard-data`, `STORYBOARD_SCENES`, `storyboardScenes`, or `<meta name="toonforge-narration">`).
  - Supports `"media"` / `"mediaFile"` inside `STORYBOARD_SCENES` entries (feeding `window.TF_IMAGES` / `window.TF_VIDEOS`), direct `https://tf-assets.local/tf_media/<filename>` URLs intercepted by `MediaVaultRepository`, and `window.TF_MEDIA_FILES` / `window.drawTfMediaByName(ctx, "hero.jpg", x, y, w, h, mode)`.
  - Steps custom animations deterministically frame-by-frame via `window.seekToTime(seconds)` and switches viewport framing via `window.setAspectRatio("9:16" | "16:9" | "4:3" | "3:4")`.
- **JSON Storyboards (`{"scenes": [...]}` or `[...]`)**:
  - Parsed and auto-repaired by `JsonSanitizer` (strips markdown fences, repairs truncated arrays, fills defaults).
  - Pulls any Media Vault asset by exact filename via `"media"`, `"media_file"`, `"mediaFile"`, `"image_file"`, `"imageFile"`, `"video_file"`, `"videoFile"`, `"video"`, `"image"`, or `"file"`, alongside `speaker`, `imageQuery` / `videoQuery`, `callout_banner`, `status_pill`, and custom `sfx` cue arrays.
  ```json
  {
    "scenes": [
      { "scene_id": 1, "narration": "Panimulang eksena.", "media": "intro_clip.mp4" },
      { "scene_id": 2, "narration": "Pangalawang eksena.", "media": "hero shot.png" }
    ]
  }
  ```
- **Plain Tagalog / English Text**:
  - Splits paragraphs cleanly and extracts inline `[media: filename.ext]`, `@media(filename.ext)`, or `@media: filename.ext` directives per scene without speaking filenames aloud:
  ```text
  [media: intro_clip.mp4] Panimulang eksena sa kwento.

  [media: hero shot.png] Pangalawang eksena na may eksaktong larawan.
  ```

### 2. Multi-Voice & Custom Character Audio Mastering (`com.example.tts`)
`TagalogNarrationValidator` and `TagalogPhoneticNormalizer` clean stage directions and media tags, preserve Eleven v4 inline audio tags (`[whispers]`, `[tense]`, `[excited]`), normalize currency/acronyms (`₱` → `piso`, `%` → `porsyento`, `GCash` → `ji-kash`), and apply your custom pronunciation rules.

- **3 Selectable TTS Providers** + **Unlimited Custom Character Voice Slots**:
  1. **ElevenLabs TTS** (`ElevenLabsClient`): Multi-key rotation with pre-flight character quota checks, configurable base URL / model ID (default `eleven_v4`), 6 built-in voice presets + custom voice IDs, and word-level timestamps for captions.
  2. **Edge Voice** (`EdgeTtsClient`): Free Microsoft Read Aloud neural voices (e.g., `fil-PH-BlessicaNeural` / `fil-PH-AngeloNeural`), no API key required.
  3. **Phone Voice** (`PhoneTtsProvider`): 100% offline Android `TextToSpeech` with device voice discovery.
  - Route `narrator`, `secondary`, and any custom character tags (such as `elder`, `doc`, `lola`, etc. added via **+ Add Character Voice** in Studio) to distinct voices with one-tap voice testing.
- **48 kHz Stereo Mastering Engine (`Audio48kStereoMaster`, `SonicPitchShifter`, `SfxTimelineMixer`, `CleanM4aMuxer`)**:
  - Trims hardware/engine release thumps from TTS buffers and applies smooth half-cosine de-click fades + DC offset removal.
  - Applies duration-preserving **WSOLA pitch shifting** (`-1.5` to `+1.0` semitones) and a stateful **2nd-order Butterworth 80 Hz HPF + 3 kHz (+2.5 dB) vocal presence EQ**.
  - Mixes **Background Music (BGM)** across 4 selectable modes: **None (Off)**, **Dark Horror Drone**, **Ambient Lo-Fi Synth (84 BPM)**, or **Custom Audio (`.mp3` / `.wav`)**, with **RMS sidechain auto-ducking** (750 ms smooth release held across short inter-scene gaps) running continuously across scene cuts.
  - Schedules **SFX cues** (`WHOOSH_CUT`, `POP_CALLOUT`, `SUB_BASS_IMPACT`, `HEARTBEAT_THUMP`, `ELECTRIC_HUM`, `DOOR_KNOCK_3X`, `TENSION_RISER`, etc.) downloaded & cached from **Freesound CC0** (`tf_sfx/`) with procedural synth fallbacks and a 45 Hz sub-bass bus high-pass filter.
  - Passes the final stereo mix through a **-1.0 dBFS soft-knee brickwall limiter**, appends an exact **1.5s digital silence tail**, and encodes **48 kHz stereo AAC (`.m4a`)**.

### 3. Media Vault (By Filename), Per-Scene Override & 3D Assets (`com.example.data`, `com.example.render`)
No built-in cartoon templates or synthetic puppets are injected—your uploaded footage and photos stay front and center:
- **Media Vault (By Filename) (`MediaVaultRepository` + `StudioScreen`)**:
  - Uses Android's zero-permission **Photo Picker** (`PickMultipleVisualMedia`) with `ImageAndVideo` support to bulk-import unlimited videos and photos into `filesDir/tf_media/`.
  - **Exact Filename Preservation**: Keeps original filenames intact (including spaces, uppercase/lowercase, underscores, and extensions) and **never auto-assigns** uploads sequentially to Scene `1..N`.
  - **Duplicate Overwrite & Cache Invalidation**: Uploading a new file with the same filename cleanly replaces the older stored file, invalidates cached image/video frame extracts (`ImageAssetRepository` / `VideoClipRepository`), and triggers a fresh Preview reload.
  - **Tap-to-Copy Filenames**: Browse stored files with `PHOTO` / `VIDEO` badges, file sizes, 1-tap clipboard copy (`Icons.Rounded.ContentCopy`), individual delete, and clear vault actions.
  - **Strict Resolution Priority**: `Per-Scene Override (Optional)` > `Script Media Filename in Vault` > `Stock Query / Clean Obsidian Stage`. Scenes without a matching media reference stay cleanly on the Obsidian stage without stealing another scene's named asset.
- **MP4 Video & Photo Scene Playback (`ExternalClipFrameSource`, `VideoClipRepository`, `SceneCompositor`, `UserMediaPreviewBuilder`)**:
  - Pin a single video or photo directly onto a specific Scene `#` via **Per-Scene Override**, or pull `.mp4` / photo files by exact filename from the **Media Vault**.
  - **Photos**: Respect EXIF orientation tags and render with smooth ken-burns zoom motion on `#07080B` Obsidian backdrop.
  - **Videos (`.mp4`)**: Live Preview extracts **12fps** frame caches (`tf_vid/`, including seamless looping for short `<1s` clips, up to **512 MB** per local clip, and automatic canvas redraw once paused frames finish decoding). Final Export decodes frame-by-frame via **MediaCodec** (with a **2-decoder LRU cap** to prevent multi-scene hardware decoder exhaustion) and falls back cleanly to **`MediaMetadataRetriever`** when needed.
- **Optional Stock Images (`ImageAssetRepository`) & Stock Videos (`VideoClipRepository`)**:
  - When a scene references `imageQuery` / `videoQuery` and no local Media Vault file or override replaces it, TWIS can fetch documentary photos from **Wikimedia Commons** / **Pexels** (`tf_img/`) or lightweight **Pexels** clips (`tf_vid/`) when a Pexels API key is configured.
- **3D `.glb` Models & Safe 3D Doctor (`GlbAssetRepository`, `Safe3dSupport`, `Doctor3dRunner`)**:
  - For Custom HTML Three.js storyboards, import local `.glb` models into `tf_assets/`, inspect binary headers/meshes/materials/triangles (`GlbBinaryParser`), and intercept via `tf-assets.local/tf_assets/...`.
  - **3D Doctor** runs a hardware WebGL diagnostics suite (`assets/doctor_3d_test.html`) and selects **Tier 0 (Standard WebGL + PixelCopy)**, **Tier 1 (Safe WebGL1)**, or **Tier 2 (Compatibility Capture)**.

### 4. Deterministic 30fps Frame Capture, Encoding & Checkpoints (`DeterministicVideoExporter`)
- Captures user videos/photos (`SceneCompositor`) or Custom HTML/SVG frames synchronously at **30fps** in **9:16 Vertical (`1080x1920`)**, **16:9 Widescreen (`1920x1080`)**, **4:3 Classic (`1440x1080`)**, or **3:4 Portrait (`1080x1440`)** at **Low (6 Mbps)**, **Standard (9 Mbps)**, or **High (12 Mbps)** bitrate.
- Uses **EGL14 + MediaCodec H.264 + MediaMuxer** with optional **burned-in karaoke captions** (5 presets: *Classic Dark*, *Bold Cyan*, *No Pill Outline*, *Warm Paper*, *Neon Mint*) and `.srt` sidecar subtitle export.
- **Checkpoint / Resume & Thermal Guard**: Commits segment checkpoints (`RenderCheckpointManager`) and monitors Android thermal throttling every ~100 frames (`ThermalGuardTracker`), pausing to cool if needed so long renders resume cleanly.

### 5. Completion Alerts & MediaStore Export
- Saves finished `.mp4` videos to `Movies/ToonForgeTagalog` (and `.srt` files to `Downloads/ToonForgeTagalog` when enabled).
- Requests `POST_NOTIFICATIONS` on Android 13+ on startup and posts a high-importance heads-up notification (**`TWIS • Render Complete`**) when rendering finishes—tapping it opens the **Videos** gallery tab directly.

---

## App Navigation (5 Tabs)

| Tab | What It Does |
| :--- | :--- |
| **Studio** | 3-step workspace (**01 Script** with Import HTML/SVG/JSON/TXT, 1-tap **Auto-Paste** from clipboard, and **Preview**; **02 Media & Audio** collapsible accordions for **Media Vault (By Filename)** bulk uploads with tap-to-copy filenames, optional **Per-Scene Override**, and BGM mode/import; **03 Export** aspect ratio, bitrate/captions, voice IDs, and custom character voice slots) + pinned floating **Generate Video** / **Queue** dock and live 5-step progress card. |
| **Preview** | Interactive live WebView previewer displaying Media Vault script-pulled media, Per-Scene Overrides, or Custom HTML/SVG synced to estimated or checkpoint audio timings, play/pause toggle, timeline scrubber, active scene/caption indicator, and `9:16` / `16:9` / `4:3` / `3:4` fit-to-box scaling. |
| **Models** | Import and inspect `.glb` 3D assets (`tf_assets/`), check triangle/mesh/texture counts, and copy `tf-assets.local/tf_assets/...` URLs for custom HTML5 Three.js storyboards. |
| **Videos** | Browse exported MP4s in `Movies/ToonForgeTagalog`, view cover thumbnails, play in-app with **Media3 ExoPlayer**, share, or delete. |
| **Settings** | Switch TTS provider (*ElevenLabs*, *Edge Voice*, *Phone Voice*), manage rotating ElevenLabs API keys & check remaining character credits, enter optional **Pexels** and **Freesound** API keys, configure voice pitch/swooshes/pronunciation rules/dual-speaker names, run **3D Doctor**, and clear SFX/Image/Video caches. |

---

## Configuration (In-App Settings)

No build-time API keys or LLM keys are required. All optional runtime credentials are entered inside the app's **Settings** tab and stored locally via **Jetpack DataStore**:
- **ElevenLabs API Key(s)** *(optional — only needed when using ElevenLabs TTS; supports multi-key rotation)*
- **Pexels API Key** *(optional — enables Pexels stock photo/video fallback when no local scene photo/video is attached)*
- **Freesound API Key** *(optional — enables CC0 SFX auto-downloads alongside built-in procedural SFX)*

Edge Voice, Phone Voice, local Video & Photo uploads, Direct Scripts, Custom HTML/SVG/Three.js storyboards, BGM synthesis, and MP4 export work with **zero API keys**.

---

## Building Locally (Android Studio / CLI)

1. Ensure `debug.keystore` exists once after cloning (if `debug.keystore.base64` is present, decode it; otherwise generate a standard debug keystore):
   ```bash
   if [ -f debug.keystore.base64 ]; then
     base64 -d debug.keystore.base64 > debug.keystore
   else
     keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   fi
   ```
2. Open the project in **Android Studio** (Gradle `9.3.1`), or run from the command line:
   ```bash
   gradle :app:testDebugUnitTest
   gradle :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

---

## GitHub Actions CI

Pushing or opening a pull request to `main` or `master` runs `.github/workflows/android-build.yml`, executes `:app:testDebugUnitTest`, builds `app-debug.apk`, and uploads the APK artifact. Optional repository secrets (`KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`) also enable signed `assembleRelease` builds.
