# TWIS — Direct Script Video Studio

**TWIS** is an on-device Android **1080p @ 30fps** storytelling, documentary, and custom storyboard video studio built with **Kotlin**, **Jetpack Compose (Material 3)**, **Jetpack DataStore**, **OkHttp (with Cloudflare/Google DoH DNS fallback)**, **Media3 ExoPlayer**, and hardware-accelerated **EGL14 + MediaCodec H.264 + AAC MP4** export.

TWIS runs **without any LLM API** and **without built-in cartoon or puppet animation templates**: you import your own **videos (`.mp4`)** and **photos (`.jpg` / `.png` / `.webp`)** into the **Media Vault** (stored by **exact filename**, with zero auto-numbering), reference those filenames inside your **script** (JSON, Plain Text, or Custom HTML5/SVG/Three.js), and TWIS handles multi-character voiceovers, 48 kHz stereo audio mastering, live previewing, deterministic frame capture, burned-in captions or `.srt` subtitles, and MP4 muxing directly on your phone.

---

## Quick Start (End-to-End Workflow)

1. **Add Your Footage & Photos (Optional):** In **Studio → 02 Media & Audio**, bulk-pick `.mp4` clips and photos into the **Media Vault** (exact filenames preserved) and/or pin a clip directly to a scene via **Per-Scene Override**.
2. **Write or Paste Your Script:** In **Studio → 01 Direct Script**, type, import (`.html`, `.svg`, `.json`, `.txt`), or tap **Auto-Paste** from your clipboard.
3. **Choose Format, Voices & Audio:** In **Studio → 03 Export Format & Voices** (and **Settings**), pick your aspect ratio (`9:16`, `16:9`, `4:3`, or `3:4`), bitrate, caption options, BGM mode, voice provider, and character voice IDs.
4. **Preview Live:** Tap **Preview** (or switch to the **Preview** tab) to scrub scenes, inspect pulled `.mp4` / photo / Three.js visuals, and verify caption styling in real time.
5. **Render or Queue:** Tap **Generate Video** to render immediately inside a foreground service—or tap **Queue** to batch up to **5 videos** sequentially—then watch, share, or delete finished MP4s in the **Videos** tab.

---

## App Navigation (5 Tabs)

| Tab | Purpose & Key Controls |
| :--- | :--- |
| **Studio** | 3-step workspace with quick jump pills (`01 Script`, `02 Media & Audio`, `03 Export`), **01 Direct Script** editor (Import File, 1-tap **Auto-Paste**, **Preview**, Clear), **02 Media & Audio** accordions (**Media Vault (By Filename)**, **Per-Scene Override**, **Background Music**), automatic **Static 3D HTML Check** card (when Three.js/WebGL is detected), **03 Export Format & Voices** (Aspect Ratio 2×2 grid, Bitrate, Burned-In Captions / `.SRT` toggle, 5 Caption Presets, Primary/Secondary Voices, **Extra Character Voices**), **Batch Queue** / **Resume Checkpoint** cards, pinned **Generate / Queue** action dock, live 5-step progress card, and 1-tap scrubbed **Diagnostic Log** copy. |
| **Preview** | Interactive live stage synced to real generated audio timings (if a checkpoint exists) or estimated speech timings. Features Play/Pause, Restart, Previous/Next Scene, timeline scrubber, live active-scene info card, WYSIWYG burned-in caption overlay preview, WebView crash recovery (**Reload Preview**), async `.glb` wait handling, automatic paused redraw once `.mp4`/photo frames finish decoding, and exact aspect ratio fit-to-box scaling (`9:16`, `16:9`, `4:3`, `3:4`). |
| **Models** | Import local `.glb` 3D assets (`OpenDocument`), store them in `tf_assets/`, inspect parsed binary stats (`GlbBinaryParser`: valid GLB header, meshes, materials, textures, animations, triangle estimates, >10 MB / >30k-triangle warnings, unsupported extension checks), copy `https://tf-assets.local/tf_assets/<name>.glb` URLs for Three.js HTML, or delete assets. |
| **Videos** | Browse exported `.mp4` files saved in `Movies/ToonForgeTagalog` with cover thumbnails, duration badges, file sizes, timestamps, in-app **Media3 ExoPlayer** playback (adaptive aspect ratio dialog), Android Share sheet, Delete, and Refresh. |
| **Settings** | Switch Voice Provider (*ElevenLabs*, *Edge Voice*, *Phone Voice*), manage rotating ElevenLabs API keys & remaining character credits, customize TTS Base URL / Model ID / Voice IDs / Narration Speed, run **3D Doctor** & choose **Safe 3D Mode**, edit **Secondary Speaker Map**, **Extra Character Voices**, and **Pronunciation Dictionary**, toggle **48 kHz Audio Mastering** niche presets / WSOLA pitch shift / scene swoosh / BGM source, configure optional **Freesound** & **Pexels** API keys, and view/clear **SFX**, **Image**, and **Video** caches. |

---

## Script Formats & Media Pulling (`DirectStoryboardParser` & `JsonSanitizer`)

**Direct Storyboard** mode automatically detects whether your script is **HTML5/SVG/Three.js**, **JSON**, or **Plain Text**, binds exact Media Vault filenames (`mediaFile`), and strips media directives so filenames are never read aloud by TTS.

### 1. JSON Storyboards (`{"scenes": [...]}` or `[...]`)
Automatically repaired by `JsonSanitizer` (strips markdown code fences, fixes truncated arrays/braces, and fills sensible defaults for omitted fields).

Supported per-scene keys include:
- **Narration:** `tagalog_narration` or `narration` (required text per scene)
- **Local Media Filename:** `media`, `media_file`, `mediaFile`, `image_file`, `imageFile`, `video_file`, `videoFile`, `video`, `image`, or `file`
- **Speaker Routing:** `speaker` (e.g., `"narrator"`, `"secondary"`, or any custom character tag)
- **Optional Stock Queries:** `imageQuery` / `videoQuery`
- **Optional Overlays & Audio Cues:** `callout_banner`, `status_pill`, `sfx` (cue names/timings)

```json
{
  "scenes": [
    { "scene_id": 1, "speaker": "narrator", "narration": "Panimulang eksena.", "media": "intro_clip.mp4" },
    { "scene_id": 2, "speaker": "elder", "narration": "Pangalawang eksena.", "media": "hero shot.png" }
  ]
}
```

### 2. Plain Text Scripts
Paragraphs are split cleanly into balanced scenes while extracting inline `[media: filename.ext]`, `@media(filename.ext)`, or `@media: filename.ext` tags without reading them aloud:

```text
[media: intro_clip.mp4] Panimulang eksena sa kwento.

[media: hero shot.png] Pangalawang eksena na may eksaktong larawan.
```

> **Note for ElevenLabs `eleven_v4`:** Inline delivery tags such as `[whispers]`, `[tense]`, `[excited]`, or `[pause]` are preserved for ElevenLabs v4 expressive speech synthesis and stripped automatically for caption timing and non-ElevenLabs providers.

### 3. Custom HTML5 / SVG / Three.js Storyboards (`<!DOCTYPE html>`, `<html>`, or `<svg>`)
- **Metadata Extraction:** Reads embedded scene narration/timing metadata from `#episode-data`, `#storyboard-json`, `#storyboard-data`, `STORYBOARD_SCENES`, `storyboardScenes`, or `<meta name="toonforge-narration">`. Standalone `<svg>` inputs are automatically wrapped in a full-bleed deterministic HTML host.
- **Deterministic Timeline & Aspect Ratio Contract:**
  - `window.seekToTime(seconds)` — called synchronously frame-by-frame during export and interactively in **Preview**.
  - `window.setAspectRatio(ratio)` — receives `"9:16"`, `"16:9"`, `"4:3"`, or `"3:4"`.
  - `window.setSceneTimings(timings)` — receives real measured audio timings when available.
  - `window.__toonforgeReady` — wait flag respected before frame capture when loading async `.glb` models or heavy media.
- **Media Pulling Inside HTML/Canvas:**
  - Set `"media"` or `"mediaFile"` inside `STORYBOARD_SCENES` entries (populates `window.TF_IMAGES` and `window.TF_VIDEOS` + helpers `window.drawTfHeroImage(...)` and `window.drawTfHeroVideo(...)`).
  - Reference any Media Vault file directly via `https://tf-assets.local/tf_media/<filename>` (served offline via `WebViewAssetLoader` / `MediaVaultRepository`).
  - Use `window.TF_MEDIA_FILES` or `window.drawTfMediaByName(ctx, "hero.jpg", x, y, w, h, mode)` for canvas rendering of both photos and `.mp4` video frames.

---

## Media Vault, Per-Scene Override & Video/Photo Engine

### Media Vault (By Filename) (`MediaVaultRepository`)
- Uses Android's zero-permission **Photo Picker** (`PickMultipleVisualMedia` with `ImageAndVideo`) to import videos and photos into internal storage (`filesDir/tf_media/`), up to **512 MB** per file.
- **Exact Filename Preservation:** Original names—including spaces, casing, underscores, and extensions—are kept intact. Uploads are **never auto-numbered** or auto-assigned to Scene `1..N`.
- **Overwrite & Cache Invalidation:** Importing a file with the same filename overwrites the old copy, automatically clears stale decoded image/video caches (`ImageAssetRepository` / `VideoClipRepository`), and forces a fresh **Preview** reload.
- **Vault Controls:** Each item displays a `PHOTO` or `VIDEO` badge, filename, file size, 1-tap **Copy Filename** button, individual Delete, and Clear All.

### Per-Scene Override (Optional)
- In **Studio → 02 Media & Audio**, you can manually pin any `.mp4` video or photo directly to a specific `Scene #` using `PickVisualMedia(ImageAndVideo)`.
- **Strict Resolution Priority Order:**
  1. **Per-Scene Override** (`Scene #` manual attachment)
  2. **Script Media Filename in Media Vault** (matched by exact filename, then case-insensitive fallback)
  3. **Optional Stock Query** (`videoQuery` / `imageQuery`) **or Clean `#07080B` Obsidian Stage** (scenes without matching media never steal another scene's named Media Vault asset)

### MP4 & Photo Playback (`UserMediaPreviewBuilder`, `ExternalClipFrameSource`, `SceneCompositor`)
- **MP4 Video Clips:**
  - **Live Preview:** Extracts a **12fps** frame cache in `tf_vid/` (supports looping short `<1s` clips, handles clips up to 512 MB, and automatically redraws a paused preview canvas once async image/video frame decoding completes).
  - **Final Export:** Uses hardware-accelerated **`MediaCodec`** frame decoding with a **2-decoder LRU cache** (preventing hardware decoder exhaustion across multi-scene MP4 exports) and seamlessly falls back to **`MediaMetadataRetriever`** when needed.
- **Photos (`.jpg` / `.png` / `.webp`):** Decoded with EXIF orientation awareness and rendered with smooth subtle Ken Burns motion over an Obsidian backdrop.
- **Optional Stock Fallback (`ImageAssetRepository`, `VideoClipRepository`):**
  - Photos can fall back to **Wikimedia Commons** (no key required) or **Pexels** (requires optional Pexels API key), cached in `tf_img/`.
  - Clips with `videoQuery` can pull lightweight **Pexels** stock `.mp4` clips when a Pexels API key is configured, cached in `tf_vid/`.

---

## Voice Providers, Multi-Character Routing & 48 kHz Stereo Mastering

### Voice Normalization & Pronunciation (`TagalogNarrationValidator`, `TagalogPhoneticNormalizer`)
Before speech synthesis, TWIS cleans stage directions and strips `[media: ...]` / `@media` directives, normalizes Filipino/English currency and acronyms (e.g., `₱` → `piso`, `%` → `porsyento`, `GCash` → `ji-kash`), and applies entries from your editable **Pronunciation Dictionary** in **Settings**.

### 3 Selectable Voice Providers
**One provider is used across the entire render** (providers are never silently mixed mid-video; if a provider fails mid-batch, TWIS prompts you to retry the entire video on an available alternative):
1. **ElevenLabs** (`ElevenLabsClient`): Cloud AI voices with exact word-level timestamps for captions, rotating multi-key pool with pre-flight character quota checks, configurable base URL and model ID (default `eleven_v4`), 6 built-in voice presets + custom Voice IDs.
2. **Edge Voice** (`EdgeTtsClient`): Free Microsoft Read Aloud neural voices (defaults: `fil-PH-BlessicaNeural` and `fil-PH-AngeloNeural`), no login or API key required.
3. **Phone Voice** (`PhoneTtsProvider`): 100% offline Android `TextToSpeech` using voices installed on the device.

### Multi-Character Routing & Extra Character Voices (`ExtraVoicesCard`)
- **Primary Voice:** Default narrator (`narrator`).
- **Secondary Voice & Secondary Speaker Map:** Maps editable character tags (default: `cat`, `elder`, `lola`, `secondary`) to your secondary voice across all providers.
- **Unlimited Extra Character Voices:** Tap **+1 Slot** or **+3 Slots** in **Studio** to create named character slots, bind comma-separated speaker tags (e.g. `doctor, guard`), assign provider-specific Voice IDs, and test voices in 1 tap.

### 48 kHz Stereo Audio Mastering (`Audio48kStereoMaster`, `AudioPcmStitcher`, `SonicPitchShifter`, `SfxTimelineMixer`)
1. **De-Thump & Clean Trim:** Strips engine release artifacts, removes DC offset, and applies smooth half-cosine fades.
2. **Duration-Preserving WSOLA Pitch Shift:** Adjustable `-1.50 st` to `+1.00 st` without altering speech timing (`SonicPitchShifter`).
3. **Voice Shaping:** Stateful 2nd-order Butterworth **80 Hz HPF** + **3 kHz (+2.5 dB)** vocal presence EQ.
4. **4 Selectable BGM Modes + Sidechain Auto-Ducking:**
   - **None (Off)** (`0.0x` gain)
   - **Dark Horror Drone** (built-in atmospheric drone)
   - **Ambient Lo-Fi Synth** (built-in 84 BPM chill synth)
   - **Custom Audio** (import `.mp3`, `.wav`, `.m4a`, `.aac`, or `.ogg`)
   - Continuous **RMS sidechain ducking** with a **750 ms smooth release** that holds smoothly across short inter-scene gaps.
5. **Niche Mastering Presets & Swoosh Toggle (Settings):**
   - **Horror / Docu Noir:** `-0.85 st` deep voice, dark ambience bed on, scene swoosh off.
   - **Explainer / Other Niche:** `0.00 st` natural voice, dark ambience bed off, scene swoosh on.
   - **Scene Transition Swoosh:** Optional automatic inter-scene whoosh cuts.
6. **SFX Engine (Freesound CC0 + Built-In Synth):** Downloads and caches real CC0 sound effects in `tf_sfx/` when a **Freesound API key** is provided, or synthesizes effects cleanly offline (including `WHOOSH_CUT`, `POP_CALLOUT`, `SUB_BASS_IMPACT`, `HEARTBEAT_THUMP`, `ELECTRIC_HUM`, `DOOR_KNOCK_3X`, `TENSION_RISER`) with a 45 Hz sub-bass bus high-pass filter.
7. **Broadcast Limiter & M4A Encoding:** Final stereo mix passes through a **-1.0 dBFS soft-knee brickwall limiter**, appends an exact **1.5-second digital silence tail**, and encodes to **48 kHz stereo AAC (`.m4a`)** via `CleanM4aMuxer`.

---

## 3D Models (`.glb`), WebGL Rendering & Safe 3D Doctor

- **3D Models Tab (`ModelsScreen`, `GlbAssetRepository`, `GlbBinaryParser`):**
  - Imports `.glb` files offline into `tf_assets/`, verifies magic header/version, lists mesh/material/texture/animation/triangle counts, flags oversized files (>10 MB / >30k tris) or unsupported glTF extensions, and generates `https://tf-assets.local/tf_assets/<name>.glb` URLs for Three.js scenes.
- **Static 3D HTML Check (Studio):**
  - Automatically appears in **Studio** whenever your script contains WebGL/Three.js markup, auditing referenced `.glb` assets and geometry warnings before you render.
- **Safe 3D Mode & 3D Doctor (`Safe3dSupport`, `Doctor3dRunner`, `assets/doctor_3d_test.html`):**
  - Runs an on-device WebGL probe measuring GPU renderer string, WebGL version, max texture size, software-renderer detection, average frame render time, non-blank output, frame progression, and context stability.
  - Supports **Auto (3D Doctor)** plus manual overrides:
    - **Tier 0 • Standard:** Full WebGL + PixelCopy capture.
    - **Tier 1 • Safe WebGL:** WebGL1 fallback, antialias off, default GPU preference.
    - **Tier 2 • Compatibility:** Safe WebGL + direct canvas capture (`toDataURL`; excludes HTML DOM overlays).
  - If a 3D render hits a WebGL context failure mid-export, TWIS offers a 1-tap **Retry in Safe 3D mode** dialog and remembers the working tier for that device.

---

## Export Pipeline, Batch Queue, Checkpoints & Thermal Guard

### Aspect Ratios, Bitrates & Captions
- **4 Aspect Ratios** (with automatic hardware-codec scaling fallback if a device encoder rejects native dimensions):
  - **9:16 Vertical** — `1080×1920` (fallback `720×1280`)
  - **16:9 Widescreen** — `1920×1080` (fallback `1280×720`)
  - **4:3 Classic** — `1440×1080` (fallback `960×720`)
  - **3:4 Portrait** — `1080×1440` (fallback `720×960`)
- **3 Video Quality Bitrates:** **Low (6 Mbps)**, **Standard (9 Mbps)**, **High (12 Mbps)**.
- **Captions & Subtitles:**
  - **Burned-In Captions** toggle with **5 Karaoke Presets** (*Classic Dark*, *Bold Cyan*, *No Pill Outline*, *Warm Paper*, *Neon Mint*) previewed live in **Settings** and **Preview**.
  - **Export `.SRT` Sidecar** toggle saves synchronized `.srt` subtitles into `Downloads/ToonForgeTagalog`.

### Foreground Service, Batch Queue, Checkpoints & Thermal Safety (`VideoGenerationService`)
- **Batch Render Queue:** Stage up to **5 videos** (`MAX_BATCH_QUEUE_SIZE = 5`) from **Studio**, add more while a render is already running, inspect queued topics, remove items, or cancel the whole batch.
- **Segment Checkpoints & Resume (`RenderCheckpointManager`):** Saves rendered progress periodically so interrupted or paused renders can be resumed from the saved checkpoint card (or discarded cleanly) without regenerating TTS audio from scratch.
- **Thermal Throttling Guard (`ThermalGuardTracker`):** Checks Android thermal status roughly every 100 frames and pauses safely to let the device cool down if severe thermal throttling is reported.
- **Completion Notification & Diagnostic Logs:** Posts a high-importance notification (`TWIS • Render Complete`) when finished (tapping opens **Videos** directly). Diagnostic logs scrub any API keys automatically before copying to clipboard.

---

## Configuration & Storage Overview

**Zero build-time keys or secrets are needed.** All optional keys live strictly inside the **Settings** tab via **Jetpack DataStore**:
- **ElevenLabs API Key(s):** Optional (required only when using ElevenLabs TTS).
- **Pexels API Key:** Optional (enables stock Pexels B-roll image/clip fallback).
- **Freesound API Key:** Optional (enables CC0 SFX auto-downloads; built-in synth SFX work offline without any key).

### App Data & Export Locations
- **Exported Videos:** `Movies/ToonForgeTagalog` (via Android MediaStore)
- **Exported `.srt` Subtitles:** `Downloads/ToonForgeTagalog`
- **Media Vault (Exact Filenames):** `filesDir/tf_media/`
- **3D `.glb` Assets:** `filesDir/tf_assets/`
- **Internal Caches (clearable in Settings):** `tf_sfx/` (SFX), `tf_img/` (Images), `tf_vid/` (Extracted/Cached Video Frames & Clips)

---

## Building Locally (Android Studio / CLI)

1. Ensure `debug.keystore` exists once after cloning (decode `debug.keystore.base64` if present, or generate a debug keystore):
   ```bash
   if [ -f debug.keystore.base64 ]; then
     base64 -d debug.keystore.base64 > debug.keystore
   else
     keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   fi
   ```
2. Open the project in **Android Studio** (Gradle `9.3.1`), or run from the CLI:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ./gradlew :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

---

## GitHub Actions CI

Pushing or opening a pull request to `main` or `master` runs `.github/workflows/android-build.yml`, executes `:app:testDebugUnitTest`, builds `app-debug.apk`, and uploads the APK artifact. Optional repository secrets (`KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`) also enable signed `assembleRelease` builds.
