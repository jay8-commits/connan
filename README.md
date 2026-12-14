# TWIS — Direct Script Video Studio

> **AI Quick-Brief:** Reading **only this `README.md`** gives you the full specification of **TWIS**—both **how to author scripts/HTML5/Three.js/JSON content** that works seamlessly in the app and **how the Android codebase, pipelines, and UI features work end-to-end**.

---

## 1. System Identity & Core Philosophy

**TWIS** (`namespace = "com.example"`, `applicationId = "com.aistudio.toonforgetagalog.k8m3vx"`, `minSdk = 24`, `targetSdk = 36`) is an on-device Android **1080p @ 30fps** storytelling, documentary, and custom storyboard video studio built with **Kotlin**, **Jetpack Compose (Material 3)**, **Jetpack DataStore**, **OkHttp (with Cloudflare/Google DoH DNS fallback)**, **Media3 ExoPlayer**, **WebView**, and hardware-accelerated **EGL14 + MediaCodec H.264 + AAC MP4** export.

### Core Rules (Important Invariants)
- **Zero LLM APIs & Zero Built-In Cartoon Templates:** TWIS does **not** call LLMs to write scripts and does **not** inject synthetic cartoon/puppet characters. Your uploaded footage, photos, or custom HTML5/SVG/Three.js code are rendered directly.
- **Exact-Filename Media Vault:** Uploaded `.mp4` videos and photos live in `filesDir/tf_media/` under their **exact original filenames** (preserving spaces, uppercase/lowercase, underscores, and extensions—never auto-renamed or auto-assigned sequentially to Scene `1..N`).
- **One Voice Provider Per Video:** A render uses **one** selected TTS provider across all scenes (never silently mixed mid-video; if a provider fails, TWIS prompts the user to retry the whole video with an alternative provider).
- **Zero Required Build-Time Keys:** All optional runtime API keys (ElevenLabs, Pexels, Freesound) are entered inside the **Settings** tab and stored locally in Jetpack DataStore. Edge Voice, Phone Voice, local videos/photos, Custom HTML/SVG/Three.js, BGM synthesis, SFX synthesis, and MP4 export work offline/keyless.

---

## 2. Script Authoring Specification (For AI Script & Storyboard Generators)

`DirectStoryboardParser` auto-detects **Custom HTML5/SVG/Three.js**, **JSON**, or **Plain Text** pasted or imported into **Studio → 01 Direct Script**. It extracts scene narrations, speaker tags, SFX cues, and `mediaFile` bindings while automatically stripping media tags so filenames are **never spoken aloud** by TTS.

### A. JSON Storyboard Schema
`JsonSanitizer` strips markdown code fences (` ```json `), unwraps wrapper objects (`scenes`, `storyboard`, `script`, `items`, `data`), repairs truncated brackets/arrays, and fills defaults for omitted optional keys.

```json
{
  "title": "Episode Title",
  "scenes": [
    {
      "scene_id": 1,
      "speaker": "narrator",
      "narration": "[tense] Madilim ang pasilyo nang biglang tumigil ang orasan.",
      "media": "hallway_clip.mp4",
      "sfx": ["SUB_BASS_IMPACT"]
    },
    {
      "scene_id": 2,
      "speaker": "elder",
      "narration": "Huwag kang lilingon sa likuran mo.",
      "media": "old_photo.jpg",
      "callout_banner": "BABALA",
      "sfx": ["DOOR_KNOCK_3X", "HEARTBEAT_THUMP"]
    }
  ]
}
```

#### Recognized JSON Scene Keys
| Purpose | Accepted Keys |
| :--- | :--- |
| **Scene Number** | `scene_id` (1-indexed integer; auto-assigned sequentially if omitted) |
| **Narration Text** | `tagalog_narration` or `narration` (required per scene) |
| **Local Media Filename (Media Vault)** | `media`, `media_file`, `mediaFile`, `image_file`, `imageFile`, `video_file`, `videoFile`, `video`, `image`, or `file` |
| **Speaker Routing** | `speaker` (`"narrator"`, `"secondary"`, default secondary aliases `cat` / `elder` / `lola` / `secondary`, or any custom tag defined in **Extra Character Voices**) |
| **Optional Stock Fallback** | `imageQuery` / `image_query`, `imageSource` (`"auto"` \| `"wikimedia"` \| `"pexels"`), `videoQuery` / `video_query` |
| **Optional Overlays & HUD** | `callout_banner`, `status_pill` (`NONE`, `GOAL`, `PROBLEM`, `FIX`, `SECRET`), `hud_widget` (`NONE`, `PROGRESS_GAUGE`, `WAVEFORM_GRAPH`, `ANIMATED_CHECKLIST`), `hud_label`, `hud_unit`, `hud_value_from`, `hud_value_to`, `checklist_items`, `topic_pill`, `pointer_callouts` |
| **SFX Cues** | `sfx` (string or array of strings—built-in cues: `WHOOSH_CUT`, `POP_CALLOUT`, `DING_SUCCESS`, `BUZZ_ERROR`, `SUB_BASS_IMPACT`, `DOOR_KNOCK_3X`, `HEARTBEAT_THUMP`, `TENSION_RISER`, `ELECTRIC_HUM`; aliases like `KNOCK`, `HEARTBEAT`, `RISER`, `HUM`, `DARK_AMBIENCE`, `DOOR_SLAM`, `FLASHLIGHT_CLICK`, `GLASS_TAP` are also recognized) |

### B. Plain Text Script Format
Paragraphs are split cleanly into balanced scenes. Attach Media Vault files inline using any of these forms:
- `[media: filename.ext]`
- `@media(filename.ext)`
- `@media: filename.ext`

```text
[media: intro_clip.mp4] Noong gabing iyon, walang nakapansin sa bukas na pinto.

[media: evidence_01.png] Sa tabi ng mesa, may naiwang lumang liham.
```

> **ElevenLabs `eleven_v4` Audio Tags:** Expressive delivery tags like `[whispers]`, `[tense]`, `[excited]`, or `[sighs]` are passed directly to ElevenLabs `eleven_v4` / `eleven_v4_turbo` and stripped cleanly from captions, `.srt` subtitles, Edge Voice, and Phone Voice.

### C. Custom HTML5 / SVG / Three.js Storyboard Contract
Inputs starting with `<!DOCTYPE html>`, `<html>`, or `<svg>` run inside a deterministic WebView renderer (`WebViewFrameRenderer`). Standalone `<svg>` inputs are auto-wrapped in an HTML host with `pauseAnimations()` + `setCurrentTime(t)`.

#### 1. Embedded Narration & Scene Metadata (Required for TTS & Timing Sync)
Expose scenes via any of:
- `<script id="episode-data" type="application/json">...</script>` (also `#storyboard-json` or `#storyboard-data`)
- A JS array variable named `STORYBOARD_SCENES = [...]` or `storyboardScenes = [...]`
- `<meta name="toonforge-narration" content="..." />`

#### 2. Required / Supported Global JavaScript Hooks
| Hook | How TWIS Calls It |
| :--- | :--- |
| `window.seekToTime(seconds)` | Called deterministically for **every frame** (`0.0, 1/30, 2/30...` during 30fps export and on scrub/playback in Preview). Never drive core storyboard state solely with free-running `requestAnimationFrame` or `Date.now()`—compute everything from `seconds`. |
| `window.setAspectRatio(ratio)` | Called with `"9:16"` (`1080×1920`), `"16:9"` (`1920×1080`), `"4:3"` (`1440×1080`), or `"3:4"` (`1080×1440`). Resize your `<canvas>` / CSS layout accordingly. |
| `window.setSceneTimings(durationsSec)` | Called with an array of real TTS-measured scene durations `[3.42, 4.18, ...]` in seconds so visuals lock tightly to speech. |
| `window.__toonforgeReady` | Optional boolean. Set `window.__toonforgeReady = false;` before loading async `.glb` models, then `window.__toonforgeReady = true;` once ready (mandatory check when using `THREE.GLTFLoader`). |

#### 3. Media Vault & 3D Asset Injection APIs Inside HTML
- **Scene-Bound Images (`STORYBOARD_SCENES[i].media` = photo):** Injected into `window.TF_IMAGES[sceneId]` and drawn via `window.drawTfHeroImage(ctx, sceneId, x, y, w, h, mode)` (`mode`: `""` / `"clean"`, `"noir"`, or `"dossier"`).
- **Scene-Bound Videos (`STORYBOARD_SCENES[i].media` = `.mp4`):** Extracted to 12fps frame manifests in `window.TF_VIDEOS[sceneId]` (`{ fps, count, frames }`) and drawn via `window.drawTfHeroVideo(ctx, sceneId, localTimeSec, x, y, w, h, mode)` (`mode`: `"clean"`, `"noir"`, or `"cctv"` with REC scanline overlay).
- **By-Name Vault Access (All Vault Photos & Videos):** `window.TF_MEDIA_FILES["filename.ext"]` returns the offline intercepted URL `https://tf-assets.local/tf_media/<filename>`. Photos can also be drawn with `window.drawTfMediaByName(ctx, "filename.ext", x, y, w, h, mode)`.
- **3D `.glb` Models (Three.js):** Import `.glb` files in the **Models** tab (`tf_assets/`) and load via `https://tf-assets.local/tf_assets/<name>.glb` using `THREE.GLTFLoader` (do **not** use Draco compression / `DRACOLoader` or `THREE.SkeletonUtils`, which are not bundled offline).

#### 4. Minimal Copy-Paste HTML5 Template Skeleton
```html
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta id="vp-meta" name="viewport" content="width=1080,height=1920,initial-scale=1.0,user-scalable=no" />
<style>html,body,canvas{margin:0;padding:0;width:100vw;height:100vh;overflow:hidden;background:#07080B;display:block;}</style>
</head>
<body>
<canvas id="stage" width="1080" height="1920"></canvas>
<script id="storyboard-data" type="application/json">
[
  { "scene_id": 1, "speaker": "narrator", "narration": "Panimulang eksena.", "media": "intro_clip.mp4" },
  { "scene_id": 2, "speaker": "narrator", "narration": "Pangalawang eksena.", "media": "evidence.jpg" }
]
</script>
<script>
const STORYBOARD_SCENES = JSON.parse(document.getElementById('storyboard-data').textContent);
let durations = STORYBOARD_SCENES.map(() => 4.0);
const canvas = document.getElementById('stage'), ctx = canvas.getContext('2d');
window.setAspectRatio = (r) => {
  const dims = { '16:9':[1920,1080], '4:3':[1440,1080], '3:4':[1080,1440], '9:16':[1080,1920] }[r] || [1080,1920];
  canvas.width = dims[0]; canvas.height = dims[1];
};
window.setSceneTimings = (arr) => { if (Array.isArray(arr) && arr.length) durations = arr; };
window.seekToTime = (t) => {
  let acc = 0, idx = 0;
  for (let i = 0; i < durations.length; i++) {
    if (t < acc + durations[i] || i === durations.length - 1) { idx = i; break; }
    acc += durations[i];
  }
  const sid = STORYBOARD_SCENES[idx].scene_id, localT = Math.max(0, t - acc);
  ctx.fillStyle = '#07080B'; ctx.fillRect(0, 0, canvas.width, canvas.height);
  if (!(window.drawTfHeroVideo && window.drawTfHeroVideo(ctx, sid, localT, 0, 0, canvas.width, canvas.height, 'clean'))) {
    window.drawTfHeroImage && window.drawTfHeroImage(ctx, sid, 0, 0, canvas.width, canvas.height, 'clean');
  }
};
window.__toonforgeReady = true;
</script>
</body>
</html>
```

---

## 3. Complete Feature Breakdown (All 5 Tabs)

### Tab 1: `Studio` (`StudioScreen.kt`)
- **Top Step Jump Pills:** `01 Script`, `02 Media & Audio`, `03 Export` scroll smoothly to each card.
- **01 Direct Script:** Import `.html`/`.svg`/`.json`/`.txt` (`OpenDocument`), 1-tap **Auto-Paste** from clipboard, live **Preview** shortcut, Clear.
- **02 Media & Audio (Collapsible Accordions):**
  - **Media Vault (By Filename):** Android zero-permission `PickMultipleVisualMedia(ImageAndVideo)` picker; stores up to **512 MB** per file in `filesDir/tf_media/`. Shows `PHOTO`/`VIDEO` badges, exact filenames, file sizes, 1-tap **Copy Filename**, Delete, and Clear Vault. Re-uploading the same filename overwrites cleanly and invalidates stale image/video caches.
  - **Per-Scene Override (Optional):** Pin a video or photo directly to a chosen `Scene #` (`PickVisualMedia(ImageAndVideo)`).
  - **Strict Visual Resolution Priority:**
    1. **Per-Scene Override** (`Scene #` manual attachment)
    2. **Script Media Filename in Media Vault** (exact match, then case-insensitive fallback)
    3. **Optional Stock Query** (`videoQuery` / `imageQuery`) or clean `#07080B` Obsidian stage (unmatched scenes never steal another scene's named asset)
  - **Background Music (BGM):** Choose `None (Off)`, `Dark Horror Drone`, `Ambient Lo-Fi Synth` (84 BPM), or `Custom Audio` (`.mp3` / `.wav` / `.m4a` / `.aac` / `.ogg`).
  - **Static 3D HTML Check Card:** Appears automatically when the script contains WebGL/Three.js, reporting missing `.glb` assets, triangle/file-size warnings, or missing `__toonforgeReady = false` contracts, with 1-tap access to **3D Doctor**.
- **03 Export Format & Voices:**
  - **2×2 Aspect Ratio Grid:** `9:16 Vertical` (`1080×1920`), `16:9 Widescreen` (`1920×1080`), `4:3 Classic` (`1440×1080`), `3:4 Portrait` (`1080×1440`) — with automatic encoder fallback scaling (`720×1280`, `1280×720`, `960×720`, `720×960`).
  - **Export Quality:** `Low (6 Mbps)`, `Standard (9 Mbps)`, `High (12 Mbps)`.
  - **Captions & Subtitles:** **Burned-In Captions** toggle, 5 presets (*Classic Dark*, *Bold Cyan*, *No Pill Outline*, *Warm Paper*, *Neon Mint*), and **Export `.SRT` Sidecar** toggle (`Downloads/ToonForgeTagalog`).
  - **Voice Slots:** Primary Voice ID (default `N2IVS1w4EtoT3dr4eOWO`), Secondary Voice ID, and **Extra Character Voices** (`+1 Slot` / `+3 Slots`, custom character label, comma-separated speaker tags, provider-specific voice IDs, and 1-tap voice test).
- **Floating Action Dock, Batch Queue & Checkpoints:**
  - **Generate Video** / **Render Batch (N)** + **Queue** button (up to **5 videos** max in `VideoGenerationService.MAX_BATCH_QUEUE_SIZE`), **Resume Checkpoint** / **Discard** card when an interrupted render checkpoint exists, live 5-step pipeline card (`Script` → `Audio` → `Art` → `Puppet Render` → `Muxing`), and **Copy Diagnostic Log** (automatically scrubs API keys).

### Tab 2: `Preview` (`PreviewScreen.kt`)
- Live WebView stage synced to real generated audio checkpoint timings (if available) or estimated speech timings.
- Transport bar: **Restart**, **Previous Scene**, **Play/Pause**, **Next Scene**, timeline slider, time readout, active scene badge + speaker + narration card.
- Renders a **WYSIWYG Burned-In Caption Overlay** matching your active `CaptionStylePreset` whenever burned-in captions are enabled.
- Handles `onRenderProcessGone` crash recovery (**Reload Preview**), JS error banners, async `.glb` readiness checks, and automatic paused canvas redraw once async `.mp4`/photo frames finish decoding.

### Tab 3: `Models` (`ModelsScreen.kt`)
- Imports local `.glb` files into `filesDir/tf_assets/`.
- Runs `GlbBinaryParser` to inspect header magic/version, meshes, materials, textures, animations, estimated triangles, warnings (`> 10 MB` or `> 30,000 triangles`), and unsupported required extensions (e.g. Draco/BasisU/Meshopt).
- Copies `https://tf-assets.local/tf_assets/<name>.glb` to clipboard in 1 tap.

### Tab 4: `Videos` (`VideosScreen.kt`)
- Lists exported MP4s in `Movies/ToonForgeTagalog` with cover thumbnails, duration badges, MB sizes, and timestamps.
- Plays videos inside an in-app **Media3 ExoPlayer** dialog that adapts dynamically to `9:16`, `16:9`, `4:3`, or `3:4` video dimensions, plus native Android **Share**, **Delete**, and **Refresh**.

### Tab 5: `Settings` (`SettingsScreen.kt`)
- **Voice Provider Switcher:** `ElevenLabs` (default `eleven_v4`, presets `eleven_v4`, `eleven_v4_turbo`, `eleven_multilingual_v2`, 6 built-in voice presets, multi-key rotation + remaining credit inspector, custom Base URL), `Edge Voice` (`fil-PH-BlessicaNeural` / `fil-PH-AngeloNeural`), or `Phone Voice` (offline Android TTS).
- **Narration Speed (`0.85×`–`1.15×`)**.
- **Video Quality & Captions** (synced with Studio) + live caption sample banner.
- **Safe 3D Mode & 3D Doctor:** `Auto (3D Doctor)`, `Tier 0 • Standard` (WebGL + PixelCopy), `Tier 1 • Safe WebGL` (WebGL1, antialias off), `Tier 2 • Compatibility` (direct `toDataURL` canvas capture without DOM overlays). Runs hardware benchmark probe (`assets/doctor_3d_test.html`) and auto-recovers on mid-render context loss.
- **Secondary Speaker Map:** Editable list of speaker aliases routed to Secondary Voice (defaults: `cat`, `elder`, `lola`, `secondary`).
- **48 kHz Audio Mastering & Niche Presets:**
  - *Horror / Docu Noir* (`-0.85 st` WSOLA pitch, dark ambience on, transition swoosh off) vs *Explainer / Other Niche* (`0.00 st`, dark ambience off, swoosh on).
  - **Voice Pitch Shift (WSOLA)** slider (`-1.50 st` to `+1.00 st`, duration-preserving).
  - **Scene Transition Swoosh** toggle.
- **Background Music & Sidechain Source:** 4 BGM modes + custom audio import.
- **CC0 Sound Effects (Freesound APIv2 + Cache):** Optional Freesound API key for CC0 SFX auto-downloads (`tf_sfx/`) + offline procedural horror/UI synth fallback + cache clear.
- **Documentary & B-Roll (Wikimedia Commons + Pexels + Caches):** Keyless Wikimedia Commons photo search, optional **Pexels API key** for fallback B-roll images/clips, plus cache counters & Clear buttons for `tf_img/` and `tf_vid/`.
- **Editable Pronunciation Dictionary:** Custom word → phonetic replacement rules applied before TTS (e.g., `₱` → `piso`, `%` → `porsyento`, `GCash` → `ji-kash`).

---

## 4. End-to-End Rendering & Audio Pipelines

### A. Video Pipeline (`DeterministicVideoExporter` & `ExternalClipFrameSource`)
- **MP4 Live Preview:** Extracts **12fps** JPEG frames into `tf_vid/` (loops `<1s` clips seamlessly, handles clips up to 512 MB).
- **MP4 Export Decoding:** Uses hardware **`MediaCodec`** with a **2-decoder LRU pool** (prevents `OMX` hardware decoder exhaustion on multi-scene timelines) and falls back cleanly to **`MediaMetadataRetriever`** when needed.
- **Photos:** EXIF-orientation aware decoding (`ImageAssetRepository`) rendered with smooth Ken Burns motion on `#07080B` Obsidian backdrop.
- **Frame Encoding:** Deterministic **30fps** capture via `SceneCompositor` (for user media/JSON/plain text) or `WebViewFrameRenderer` (for HTML/SVG/Three.js) pushed into an **EGL14** surface feeding **`MediaCodec` (`video/avc`) + `MediaMuxer`**.
- **Thermal Guard & Checkpoints:** Monitors device thermal state (`ThermalGuardTracker`) every ~100 frames and commits segment checkpoints (`RenderCheckpointManager`) so long or interrupted renders resume safely without re-paying TTS costs.

### B. 48 kHz Stereo Audio Mastering (`Audio48kStereoMaster`, `AudioPcmStitcher`)
1. De-thump trim + DC offset removal + half-cosine de-click fades on each TTS clip.
2. Duration-preserving **WSOLA pitch shift** (`SonicPitchShifter`).
3. Stateful 2nd-order Butterworth **80 Hz HPF** + **3 kHz (+2.5 dB)** vocal presence EQ.
4. Continuous **BGM mixing + RMS sidechain auto-ducking** (750 ms smooth release across scene cuts).
5. **SFX timeline mixing** (`SfxTimelineMixer`) with 45 Hz sub-bass bus HPF.
6. **-1.0 dBFS soft-knee brickwall limiter** + **1.5s digital silence tail** → **48 kHz stereo AAC (`.m4a`)** via `CleanM4aMuxer`.

---

## 5. Codebase Architecture Map (For Engineering AIs)

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Single-activity Compose host, 5-tab NavigationBar, TTS/3D fallback dialogs, POST_NOTIFICATIONS
├── ui/
│   ├── viewmodel/MainViewModel.kt   # Central state, script preview sync, queue management, settings updates, logs
│   ├── screens/                     # StudioScreen, PreviewScreen, ModelsScreen, VideosScreen, SettingsScreen,
│   │                                # ExtraVoicesCard, RenderPresetComponents, Safe3dUiComponents, StudioProComponents, TtsSettingsComponents
│   ├── icons/                       # Local vector icons (replaces 84 MB material-icons-extended JAR)
│   └── theme/                       # Obsidian/Gold/Coral/Cyan M3 palette, Typography, Shapes
├── model/
│   ├── StoryModels.kt               # Core enums & models: VideoAspectRatio, CaptionStylePreset, VideoQualityPreset,
│   │                                # TtsProviderType, BgmSourceMode, Safe3dMode/Tier, AudioMasteringPresets, StudioSettings
│   └── AnimationStyle.kt            # Animation/visual style definitions
├── script/
│   ├── DirectStoryboardParser.kt    # Auto-detects HTML/SVG vs JSON vs Plain Text; binds mediaFile & embedded scenes
│   ├── JsonSanitizer.kt             # Fence stripping, truncated JSON repair, schema normalization
│   └── TagalogNarrationValidator.kt # Cleans stage directions, media directives, and Eleven v4 tags
├── data/
│   ├── MediaVaultRepository.kt      # Exact-filename storage (filesDir/tf_media/), 512 MB cap, URL interception, cache invalidation
│   ├── GlbAssetRepository.kt        # Local .glb asset storage (filesDir/tf_assets/) & remote .glb caching
│   ├── SettingsDataStore.kt         # Jetpack DataStore persistence for StudioSettings
│   ├── VideoGalleryRepository.kt    # MediaStore query/save/delete for Movies/ToonForgeTagalog & Downloads/ToonForgeTagalog
│   └── BuiltInPrompts.kt            # Built-in ElevenLabs voice presets
├── render/
│   ├── DeterministicVideoExporter.kt# EGL14 + MediaCodec H.264 30fps encoder + Audio/Video muxing + Thermal & Checkpoint hooks
│   ├── ExternalClipFrameSource.kt   # MediaCodec 2-decoder LRU + MediaMetadataRetriever fallback for .mp4 scene clips
│   ├── SceneCompositor.kt           # Compositing engine for local MP4s, EXIF photos, HUD/pills, and Obsidian backdrop
│   ├── UserMediaPreviewBuilder.kt   # Generates deterministic HTML host for JSON/Plain Text live Preview
│   ├── WebViewFrameRenderer.kt      # Synchronous WebView frame stepper, TF_IMAGES/TF_VIDEOS/TF_MEDIA_FILES injectors, WebGL shim
│   ├── Safe3dSupport.kt / Doctor3dRunner.kt # Tier 0/1/2 WebGL compatibility & hardware diagnostic probe
│   ├── GlbBinaryParser.kt / HtmlContractValidator.kt # Offline .glb inspection & static Three.js contract checks
│   ├── KaraokeCaptionRenderer.kt / SrtSubtitleGenerator.kt # Word-timed burned-in karaoke captions & .srt sidecars
│   └── RenderHealthUtils.kt / PreviewTimelineHelper.kt / Easing.kt / WorldFxAndCaptionRenderer.kt
├── tts/
│   ├── ElevenLabsClient.kt / EdgeTtsClient.kt / PhoneTtsProvider.kt / TtsProvider.kt
│   ├── Audio48kStereoMaster.kt / AudioPcmStitcher.kt / AudioMasteringDsp.kt / SonicPitchShifter.kt / CleanM4aMuxer.kt
│   ├── SfxTimelineMixer.kt / SfxAssetRepository.kt
│   ├── ImageAssetRepository.kt / VideoClipRepository.kt # Cache & optional Wikimedia/Pexels fetchers + 12fps preview extractor
│   └── TagalogPhoneticNormalizer.kt / TtsTextUtils.kt
├── service/
│   ├── VideoGenerationService.kt    # Foreground service, 5-step orchestrator, Batch Queue (max 5), Resume, Notifications
│   ├── RenderCheckpointManager.kt   # Segment checkpoint persistence & resume state
│   ├── PipelineProgressBus.kt       # Live progress/error/fallback prompt StateFlow bus
│   └── DiagnosticLogBuffer.kt       # Scrubbed in-memory diagnostic log buffer
├── art/                             # ProceduralBackdropGenerator, EnvironmentRenderer, MagicByteValidator
└── net/                             # SharedHttpClients (Cloudflare/Google DoH fallback), NetworkPreflightHelper
```

### Storage & Output Paths
- **Media Vault:** `context.filesDir/tf_media/` (exact filenames)
- **3D `.glb` Models:** `context.filesDir/tf_assets/`
- **Caches (clearable in Settings):** `tf_sfx/`, `tf_img/`, `tf_vid/`
- **Exported Videos:** `Movies/ToonForgeTagalog/*.mp4`
- **Exported Subtitles:** `Downloads/ToonForgeTagalog/*.srt`

---

## 6. Build, Testing & Engineering Rules

- **Do NOT touch signing configs or `debug.keystore`:** `signingConfigs` (`release` and `debugConfig`) in `app/build.gradle.kts` are wired for automated builds. Keep `namespace = "com.example"` unchanged.
- **No Emulator / Instrumented Tests:** Unit and Android-framework tests run fast on JVM via **Robolectric** (`app/src/test/java/com/example/...`).

### Local Setup & Verification Commands
1. Ensure `debug.keystore` exists once after cloning:
   ```bash
   if [ -f debug.keystore.base64 ]; then
     base64 -d debug.keystore.base64 > debug.keystore
   else
     keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
   fi
   ```
2. Run all JVM + Robolectric unit tests and build the debug APK:
   ```bash
   ./gradlew :app:testDebugUnitTest
   ./gradlew :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

---

## 7. GitHub Actions CI

Pushing or opening a pull request to `main` or `master` runs `.github/workflows/android-build.yml`, executes `:app:testDebugUnitTest`, builds `app-debug.apk`, and uploads the APK artifact. Optional repository secrets (`KEYSTORE_BASE64`, `STORE_PASSWORD`, `KEY_PASSWORD`) also enable signed `assembleRelease` builds.
