# TWIS — Direct Script Video Studio

**TWIS** (*by Jay Solis*) is an on-device Android **1080p @ 30fps** animated storytelling, documentary, and 3D explainer video studio built with **Kotlin**, **Jetpack Compose (Material 3)**, **Jetpack DataStore**, **OkHttp (with Cloudflare/Google DoH DNS fallback)**, **WebView (GSAP + SVG + Three.js/WebGL2)**, **Media3 ExoPlayer**, and hardware-accelerated **EGL14 + MediaCodec H.264 + AAC MP4** export.

TWIS operates **without any LLM API**: you paste or import your own **HTML5/GSAP/Three.js storyboard**, **SVG**, **JSON storyboard**, or **plain Tagalog/English script**, and TWIS handles narration timing, 48 kHz stereo audio mastering, visual asset/clip resolution, deterministic frame capture, and MP4 muxing directly on your phone.

---

## How the App Works (End-to-End Pipeline)

Every render runs inside `VideoGenerationService` (an Android Foreground Service with wake-lock protection, thermal throttling guard, batch queue, and checkpoint/resume support) across **5 deterministic stages**:

### 1. Script & Storyboard Parsing (`com.example.script`)
`DirectStoryboardParser` automatically detects your input format in **Direct Script** mode:
- **Custom HTML5 / GSAP / Three.js Storyboards (`<!DOCTYPE html>` / `<html>`)**:
  - Reads embedded scene narration/timing metadata (`#episode-data`, `#storyboard-json`, `#storyboard-data`, `STORYBOARD_SCENES`, `storyboardScenes`, or `<meta name="toonforge-narration">`).
  - Steps animations deterministically frame-by-frame via `window.seekToTime(seconds)` and switches canvas framing via `window.setAspectRatio("9:16" | "16:9")`.
- **Self-Contained `<svg>`**: Wrapped automatically into a responsive viewport HTML stage with deterministic `setCurrentTime(t)` stepping.
- **JSON Storyboards (`{"scenes": [...]}` or `[...]`)**:
  - Parsed and auto-repaired by `JsonSanitizer` (strips markdown fences, repairs truncated arrays, fills defaults).
  - Supports scene narration, `speaker`, `camera_motion`, `character_pose`, `shot_framing`, `actor_role`, `actor_action`, `world_fx`, `status_pill`, `callout_banner`, `hud_widget`, `environment_theme`, `imageQuery`, `videoQuery`, and custom `sfx` cue arrays.
- **Plain Tagalog / English Text**:
  - Splits paragraphs cleanly into balanced **~12–18 word** scenes (`splitIntoBalancedScenes`), assigning varied camera motions, poses, shot framings, and scene cues automatically.

### 2. Multi-Provider Voiceover & 48 kHz Stereo Audio Mastering (`com.example.tts`)
`TagalogNarrationValidator` and `TagalogPhoneticNormalizer` clean stage directions, preserve Eleven v4 inline audio tags (`[whispers]`, `[tense]`, `[excited]`), normalize currency/acronyms (`₱` → `piso`, `%` → `porsyento`, `GCash` → `ji-kash`), and apply your custom pronunciation rules.

- **3 Selectable TTS Providers** (with dual-speaker routing for secondary characters like `cat`, `elder`, `lola`, `secondary`):
  1. **ElevenLabs TTS** (`ElevenLabsClient`): Multi-key rotation with pre-flight character quota checks, configurable base URL / model ID (default `eleven_v4`), 6 built-in voice presets + custom primary/secondary voice IDs, and word-level timestamps for captions.
  2. **Edge Voice** (`EdgeTtsClient`): Free Microsoft Read Aloud neural voices (e.g., `fil-PH-BlessicaNeural` / `fil-PH-AngeloNeural`), no API key required.
  3. **Phone Voice** (`PhoneTtsProvider`): 100% offline Android `TextToSpeech` with device voice discovery and multi-speaker routing.
- **48 kHz Stereo Mastering Engine (`Audio48kStereoMaster`, `SonicPitchShifter`, `SfxTimelineMixer`, `CleanM4aMuxer`)**:
  - Trims hardware/engine release thumps from TTS buffers and applies smooth half-cosine de-click fades + DC offset removal.
  - Applies duration-preserving **WSOLA pitch shifting** (`-1.5` to `+1.0` semitones) and a stateful **2nd-order Butterworth 80 Hz HPF + 3 kHz (+2.5 dB) vocal presence EQ**.
  - Mixes **Background Music (BGM)** across 4 selectable modes: **None (Off)**, **Dark Horror Drone**, **Ambient Lo-Fi Synth (84 BPM)**, or **Custom Audio (`.mp3` / `.wav`)**, with **RMS sidechain auto-ducking** (750 ms smooth release held across short inter-scene gaps).
  - Schedules **SFX cues** (`WHOOSH_CUT`, `POP_CALLOUT`, `SUB_BASS_IMPACT`, `HEARTBEAT_THUMP`, `ELECTRIC_HUM`, `DOOR_KNOCK_3X`, `TENSION_RISER`, etc.) downloaded & cached from **Freesound CC0** (`tf_sfx/`) with procedural synth fallbacks and a 45 Hz sub-bass bus high-pass filter.
  - Passes the final stereo mix through a **-1.0 dBFS soft-knee brickwall limiter**, appends an exact **1.5s digital silence tail**, and encodes **48 kHz stereo AAC (`.m4a`)**.

### 3. Visual Stages, Documentary Media & Safe 3D (`com.example.render`, `com.example.data`, `com.example.art`)
- **Offline GSAP 2.5D Vector Engine (`assets/studio_renderer.html`) + 12 Animation Styles**:
  - Supports *Atmospheric 2D Vector Story*, *2.5D Stylized Vector Explainer*, *Paper Cut-Out & Diorama*, *Kinetic Typography & Diagram*, *Stickman Whiteboard*, *Modern Flat Vector*, *Dark Motion Comic*, *Chibi Anime Storytime*, *Viral HUD & Motion Explainer*, *2D Cutaway & System Explainer*, *Viral 2D Science & Story Explainer*, and *16-Bit Pixel Cutaway*.
  - Supports custom PNG character cutouts (`CharacterSpriteProcessor`) with optional white sticker outlines.
- **Documentary Images (`ImageAssetRepository`)**:
  - Resolves `imageQuery` / `tf-assets.local/tf_img/...` assets from **Wikimedia Commons** or **Pexels** (when a Pexels API key is configured), caching normalized 1280x720 JPEGs locally and intercepting WebView requests seamlessly.
- **12fps Documentary Video Clips (`VideoClipRepository`)**:
  - Supports attaching local `.mp4` clips directly to specific scenes in Studio or auto-fetching lightweight SD/HD MP4 streams from **Pexels**, extracting **12fps JPEG frame sequences** (`tf_vid/`) with coroutine mutex deduplication and clean fallbacks.
- **3D `.glb` Models & Safe 3D Doctor (`GlbAssetRepository`, `Safe3dSupport`, `Doctor3dRunner`)**:
  - Import local `.glb` models or auto-download remote GLBs into `tf_assets/`, inspect binary headers/meshes/materials/triangles (`GlbBinaryParser`), and intercept via `tf-assets.local/tf_assets/...`.
  - **3D Doctor** runs a hardware WebGL diagnostics suite (`assets/doctor_3d_test.html`) and automatically selects the safest capture tier: **Tier 0 (Standard WebGL + PixelCopy)**, **Tier 1 (Safe WebGL1)**, or **Tier 2 (Compatibility Capture)**.

### 4. Deterministic 30fps Frame Capture, Encoding & Checkpoints (`DeterministicVideoExporter`)
- Captures WebView / Canvas / Video-clip frames synchronously at **30fps** in either **9:16 Vertical (`1080x1920`)** or **16:9 Widescreen (`1920x1080`)** at **Low (6 Mbps)**, **Standard (9 Mbps)**, or **High (12 Mbps)** bitrate.
- Uses **EGL14 + MediaCodec H.264 + MediaMuxer** with optional **burned-in karaoke captions** (5 presets: *Classic Dark*, *Bold Cyan*, *No Pill Outline*, *Warm Paper*, *Neon Mint*) and `.srt` sidecar subtitle export.
- **Checkpoint / Resume & Thermal Guard**: Commits segment checkpoints (`RenderCheckpointManager`) and monitors Android thermal throttling every ~100 frames (`ThermalGuardTracker`), pausing to cool if needed or saving progress so long renders can resume seamlessly.

### 5. Completion Alerts & MediaStore Export
- Saves finished `.mp4` videos to `Movies/ToonForgeTagalog` (and `.srt` files to `Downloads/ToonForgeTagalog` when enabled).
- Requests `POST_NOTIFICATIONS` on Android 13+ on startup and posts a high-importance heads-up notification (**`TWIS • Render Complete`**) when rendering finishes—tapping it opens the **Videos** gallery tab directly.

---

## App Navigation (5 Tabs)

| Tab | What It Does |
| :--- | :--- |
| **Studio** | 3-step workspace (**01 Script** with Import HTML/SVG/JSON/TXT, 1-tap **Auto-Paste** from clipboard, JSON **Template**, and **Preview**; **02 Media & Audio** collapsible accordions for per-scene 12fps clips and BGM mode/import; **03 Export** aspect ratio, bitrate/captions, voice IDs) + pinned floating **Generate Video** / **Queue** dock and live 5-step progress card. |
| **Preview** | Interactive live WebView previewer synced to estimated or checkpoint audio timings, play/pause toggle, timeline scrubber, active scene/caption indicator, and accurate `9:16` / `16:9` fit-to-box scaling. |
| **Models** | Import and inspect `.glb` 3D assets (`tf_assets/`), check triangle/mesh/texture counts, and copy `tf-assets.local/tf_assets/...` URLs for HTML5 Three.js storyboards. |
| **Videos** | Browse exported MP4s in `Movies/ToonForgeTagalog`, view cover thumbnails, play in-app with **Media3 ExoPlayer**, share, or delete. |
| **Settings** | Switch TTS provider (*ElevenLabs*, *Edge Voice*, *Phone Voice*), manage rotating ElevenLabs API keys & check remaining character credits, enter optional **Pexels** and **Freesound** API keys, configure voice pitch/swooshes/pronunciation rules/dual-speaker names, upload custom character PNG sprites, run **3D Doctor**, and clear SFX/Image/Video caches. |

---

## Configuration (In-App Settings)

No build-time API keys or LLM keys are required. All optional runtime credentials are entered inside the app's **Settings** tab and stored locally via **Jetpack DataStore**:
- **ElevenLabs API Key(s)** *(optional — only needed when using ElevenLabs TTS; supports multi-key rotation)*
- **Pexels API Key** *(optional — enables Pexels stock photo/video search in HTML/JSON documentary scenes)*
- **Freesound API Key** *(optional — enables CC0 SFX auto-downloads alongside built-in procedural SFX)*

Edge Voice, Phone Voice, Direct Storyboards, 2.5D GSAP Vector rendering, BGM synthesis, and MP4 export work with **zero API keys**.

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
