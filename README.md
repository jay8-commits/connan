# TWIS — Direct Script Video Studio

> **SELF-CONTAINED MASTER SPEC FOR AIs & DEVELOPERS:** Everything needed to generate working scripts (**Custom HTML5/Canvas, Three.js r128, SVG, JSON, Plain Text**) without black screens—and to understand or modify the entire Android codebase—is documented directly in this file.

---

## 1. CRITICAL FOR AIs: Why Generated HTML Shows a Black Screen (Read This First!)

If you are an AI writing **Custom HTML5 / Canvas / SVG / Three.js** code for TWIS, **violating any rule below will produce a Black Screen, crash WebView JS, or fail Static 3D Validation**:

1. **NO External URLs / CDNs & NO `<script type="module">` / `import`:**
   - The renderer loads HTML offline (`file:///android_asset/`) and blocks remote scripts/fonts/textures (`cdnjs`, `unpkg`, `jsdelivr`, Google Fonts, etc.).
   - `<script type="module">` and ES `import ... from` fail completely. **Use classic `<script>` tags only.**
   - Whenever HTML contains `THREE.`, TWIS **automatically injects** offline assets right before `</head>`:
     - `three.min.js` (**Three.js `r128` core ONLY**)
     - `GLTFLoader.js` (auto-injected when `THREE.GLTFLoader` is referenced)
     - `helvetiker_bold.typeface.js` (auto-injected when `THREE.TextGeometry` or `TF_FONT_HELVETIKER_BOLD` is referenced)
2. **Three.js `r128` Core Restrictions (Missing Classes = Crash = Black Screen):**
   - **FORBIDDEN (not in `r128` core or breaks offline):** `OrbitControls`, `EffectComposer`, `FontLoader` / `FontLoader.load()`, `CapsuleGeometry` (added in r142+), `RoundedBoxGeometry`, `THREE.SkeletonUtils`, `DRACOLoader`, `TextureLoader`, `THREE.Clock`, and bare `GLTFLoader` / `TextGeometry` without `THREE.`.
   - **3D Text MUST use:**
     ```js
     const font = new THREE.Font(window.TF_FONT_HELVETIKER_BOLD);
     const geo = new THREE.TextGeometry("TEXT", {
       font: font, size: 0.6, height: 0.15, curveSegments: 4, bevelEnabled: false
     });
     geo.center();
     ```
   - **Textures MUST use:** Procedural `new THREE.CanvasTexture(canvas)` or vertex/material colors (or `https://tf-assets.local/tf_media/<file>`). Never use `TextureLoader` with external URLs.
   - **GLB 3D Models MUST:** Be exported **without Draco/BasisU/Meshopt compression**, imported in the **Models** tab (`tf_assets/`), loaded via `new THREE.GLTFLoader().load('https://tf-assets.local/tf_assets/model.glb', onLoad, undefined, onError)`, and use:
     ```js
     window.__toonforgeReady = false;
     // Set window.__toonforgeReady = true INSIDE BOTH onLoad AND onError!
     ```
     *(If you omit `window.__toonforgeReady = true` on error, export waits 40s and fails.)*
3. **NEVER Use `localStorage` or `sessionStorage`:**
   - `WebSettings.domStorageEnabled = false` in both Preview and Export WebViews. Calling `localStorage` or `sessionStorage` throws a `SecurityError` immediately and leaves the screen black.
4. **Always Drive ALL Animation & Rendering Inside `window.seekToTime(t)`:**
   - During 30fps export and Preview scrubbing, TWIS advances frames deterministically by calling **`window.seekToTime(seconds)`**, then waits 1 `requestAnimationFrame` and captures (`PixelCopy` / `toDataURL`).
   - Do **NOT** rely on a free-running `requestAnimationFrame(loop)` or `Date.now()` / `THREE.Clock`—compute every position, rotation, fade, and scene transition purely from the `seconds` argument passed to `seekToTime(seconds)`.
   - **Always call `window.seekToTime(0)` (and `renderer.render(scene, camera)` in Three.js) at the end of initialization** before setting `window.__toonforgeReady = true;` so frame 0 is never blank.
5. **Do NOT Use `window.innerWidth` / `window.devicePixelRatio` Unsafely in Three.js:**
   - **Preview** runs inside a compact card with CSS zoom scaling, while **Export** runs at full resolution (`1080×1920`, `1920×1080`, `1440×1080`, `1080×1440`).
   - Always give `html, body` `margin:0; padding:0; width:100vw; height:100vh; overflow:hidden; background:#07080B;` and update buffer dimensions inside `window.setAspectRatio(ratio)` using **`renderer.setPixelRatio(1); renderer.setSize(w, h, false);`** (pass `false` for `updateStyle` while keeping CSS `canvas { width:100vw; height:100vh; display:block; }` and updating `#vp-meta` content!).
   - Pass `{ antialias: true, preserveDrawingBuffer: true }` to `new THREE.WebGLRenderer(...)`. Avoid `renderer.shadowMap.enabled = true` and keep lights `<= 3` for mobile GPU stability.
6. **Three.js Lighting & Clear Color Pitfall:**
   - `MeshStandardMaterial` and `MeshPhongMaterial` render **pitch black** without lights! Always add at least `new THREE.AmbientLight(0xffffff, 0.6)` + `new THREE.DirectionalLight(0xffffff, 1.2)` AND set `scene.background = new THREE.Color(0x0d1220)`.
7. **Media Vault Pulling Trap (`.mp4` vs Photos in Custom HTML):**
   - `window.drawTfMediaByName(ctx, "photo.jpg", ...)` **ONLY decodes Vault PHOTOS (`IMAGE`), NOT `.mp4` videos!**
   - To play an `.mp4` video in Custom HTML, you **MUST** attach `"media": "clip.mp4"` to the scene inside `#storyboard-data` / `#episode-data` / `STORYBOARD_SCENES` so TWIS extracts 12fps frames into `window.TF_VIDEOS[sceneId]` and exposes **`window.drawTfHeroVideo(ctx, sceneId, localTimeSec, x, y, w, h, mode)`**.
   - Always draw a non-black procedural fallback background first when `drawTfHeroVideo` / `drawTfHeroImage` returns `false` (e.g., while async frames decode or if a file isn't uploaded yet), and redraw on `window.__tfOnVideoReady` and `window.__tfImagesReadyPromise`.
8. **Always Include Embedded Scene Narration Metadata in HTML:**
   - Expose scenes via `<script id="storyboard-data" type="application/json">...</script>` (or `#episode-data`, `#storyboard-json`, `STORYBOARD_SCENES = [...]`, `storyboardScenes = [...]`, or `<meta name="toonforge-narration" content="...">`) so TWIS knows exact scene count, narrations, TTS timings, and Media Vault filenames.
9. **Tier 2 Compatibility Capture Note:**
   - On devices using **Safe 3D Tier 2**, TWIS captures directly from `canvas.toDataURL('image/jpeg', 0.92)`, skipping HTML `<div>` overlays above a WebGL canvas. Draw text/HUD onto the canvas or 3D scene (`TextGeometry` / `CanvasTexture`) when targeting maximum 3D compatibility.

---

## 2. Copy-Paste Verified HTML Templates (Zero Black Screen)

### A. Verified 3D Three.js (`r128`) Template
```html
<!DOCTYPE html>
<html lang="tl">
<head>
<meta charset="utf-8" />
<meta id="vp-meta" name="viewport" content="width=1080,height=1920,initial-scale=1.0,user-scalable=no" />
<style>
  html, body { margin: 0; padding: 0; width: 100vw; height: 100vh; overflow: hidden; background: #07080B; }
  canvas { display: block; width: 100vw; height: 100vh; }
</style>
</head>
<body>
<script id="storyboard-data" type="application/json">
[
  { "scene_id": 1, "speaker": "narrator", "narration": "Panimulang eksena sa 3D stage." },
  { "scene_id": 2, "speaker": "narrator", "narration": "Pangalawang eksena na may camera motion." }
]
</script>
<script>
(function() {
  var DIMS = { '16:9': [1920, 1080], '4:3': [1440, 1080], '3:4': [1080, 1440], '9:16': [1080, 1920] };
  var scenesMeta = JSON.parse(document.getElementById('storyboard-data').textContent);
  var durations = scenesMeta.map(function() { return 4.0; });
  var curW = 1080, curH = 1920, lastT = 0;

  var scene = new THREE.Scene();
  scene.background = new THREE.Color(0x0d1220);

  var camera = new THREE.PerspectiveCamera(48, curW / curH, 0.1, 100);
  camera.position.set(0, 0.9, 4.2);
  camera.lookAt(0, 0, 0);

  var renderer = new THREE.WebGLRenderer({ antialias: true, preserveDrawingBuffer: true });
  renderer.setPixelRatio(1);
  renderer.setSize(curW, curH, false);
  document.body.appendChild(renderer.domElement);

  scene.add(new THREE.AmbientLight(0xffffff, 0.55));
  var keyLight = new THREE.DirectionalLight(0xffcf87, 1.3);
  keyLight.position.set(3, 5, 4);
  scene.add(keyLight);

  var box = new THREE.Mesh(
    new THREE.BoxGeometry(1.4, 1.4, 1.4),
    new THREE.MeshStandardMaterial({ color: 0xff6b57, roughness: 0.35, metalness: 0.25 })
  );
  scene.add(box);

  window.setAspectRatio = function(ratio) {
    var key = String(ratio || '9:16').trim();
    var wh = DIMS[key] || DIMS['9:16'];
    curW = wh[0]; curH = wh[1];
    var vp = document.getElementById('vp-meta');
    if (vp) vp.setAttribute('content', 'width=' + curW + ',height=' + curH + ',initial-scale=1.0,user-scalable=no');
    camera.aspect = curW / curH;
    camera.updateProjectionMatrix();
    renderer.setPixelRatio(1);
    renderer.setSize(curW, curH, false);
    window.seekToTime(lastT);
  };

  window.setSceneTimings = function(arr) {
    if (Array.isArray(arr) && arr.length > 0) {
      durations = arr.map(function(d) { return Math.max(0.1, Number(d) || 4.0); });
    }
  };

  window.seekToTime = function(t) {
    lastT = Math.max(0, Number(t) || 0);
    var acc = 0, idx = 0;
    for (var i = 0; i < durations.length; i++) {
      if (lastT < acc + durations[i] || i === durations.length - 1) { idx = i; break; }
      acc += durations[i];
    }
    var localT = Math.max(0, lastT - acc);
    box.rotation.y = lastT * 1.4;
    box.rotation.x = Math.sin(localT * 1.8) * 0.35;
    camera.position.z = idx === 1 ? 3.2 : 4.2;
    renderer.render(scene, camera);
  };

  window.seekToTime(0);
  window.__toonforgeReady = true;
})();
</script>
</body>
</html>
```

### B. Verified 2D HTML5 Canvas Template (With `.mp4` & Photo Vault Support)
```html
<!DOCTYPE html>
<html lang="tl">
<head>
<meta charset="utf-8" />
<meta id="vp-meta" name="viewport" content="width=1080,height=1920,initial-scale=1.0,user-scalable=no" />
<style>
  html, body { margin: 0; padding: 0; width: 100vw; height: 100vh; overflow: hidden; background: #07080B; }
  canvas { display: block; width: 100vw; height: 100vh; }
</style>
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
(function() {
  var DIMS = { '16:9': [1920, 1080], '4:3': [1440, 1080], '3:4': [1080, 1440], '9:16': [1080, 1920] };
  var STORYBOARD_SCENES = JSON.parse(document.getElementById('storyboard-data').textContent);
  var durations = STORYBOARD_SCENES.map(function() { return 4.0; });
  var canvas = document.getElementById('stage'), ctx = canvas.getContext('2d'), lastT = 0;

  function renderFrame(t) {
    lastT = Math.max(0, Number(t) || 0);
    var w = canvas.width, h = canvas.height;
    ctx.fillStyle = '#07080B';
    ctx.fillRect(0, 0, w, h);

    var acc = 0, idx = 0;
    for (var i = 0; i < durations.length; i++) {
      if (lastT < acc + durations[i] || i === durations.length - 1) { idx = i; break; }
      acc += durations[i];
    }
    var sid = STORYBOARD_SCENES[idx].scene_id || (idx + 1);
    var localT = Math.max(0, lastT - acc);
    var drew = false;

    if (typeof window.drawTfHeroVideo === 'function' && window.TF_VIDEOS && window.TF_VIDEOS[sid]) {
      drew = !!window.drawTfHeroVideo(ctx, sid, localT, 0, 0, w, h, 'clean');
    }
    if (!drew && typeof window.drawTfHeroImage === 'function' && window.TF_IMAGES && window.TF_IMAGES[sid]) {
      drew = !!window.drawTfHeroImage(ctx, sid, 0, 0, w, h, 'clean');
    }
    if (!drew) {
      var grad = ctx.createRadialGradient(w * 0.5, h * 0.45, 20, w * 0.5, h * 0.45, Math.max(w, h) * 0.65);
      grad.addColorStop(0, '#1E293B'); grad.addColorStop(1, '#07080B');
      ctx.fillStyle = grad; ctx.fillRect(0, 0, w, h);
    }
  }

  window.__tfOnVideoReady = function() { renderFrame(lastT); };
  if (window.__tfImagesReadyPromise) window.__tfImagesReadyPromise.then(function() { renderFrame(lastT); });
  window.setAspectRatio = function(ratio) {
    var wh = DIMS[String(ratio || '9:16').trim()] || DIMS['9:16'];
    canvas.width = wh[0]; canvas.height = wh[1];
    var vp = document.getElementById('vp-meta');
    if (vp) vp.setAttribute('content', 'width=' + wh[0] + ',height=' + wh[1] + ',initial-scale=1.0,user-scalable=no');
    renderFrame(lastT);
  };
  window.setSceneTimings = function(arr) {
    if (Array.isArray(arr) && arr.length) durations = arr.map(function(d) { return Math.max(0.1, Number(d) || 4.0); });
  };
  window.seekToTime = renderFrame;
  renderFrame(0);
  window.__toonforgeReady = true;
})();
</script>
</body>
</html>
```

---

## 3. All Script Formats & Injected JS APIs Reference

`DirectStoryboardParser` automatically detects **HTML/SVG**, **JSON**, or **Plain Text** pasted or imported in **Studio → 01 Direct Script** and strips media directives so filenames are never spoken by TTS.

### A. JSON Storyboard Schema (`JsonSanitizer`)
`JsonSanitizer` strips markdown fences (` ```json `), unwraps root containers (`scenes`, `storyboard`, `script`, `items`, `data`), repairs truncated JSON, and applies defaults.

| Field | Accepted Keys & Behavior |
| :--- | :--- |
| **Scene ID** | `scene_id` (1-indexed; auto-assigned sequentially if omitted) |
| **Narration** | `tagalog_narration` or `narration` (required) |
| **Media Vault File** | `media`, `media_file`, `mediaFile`, `image_file`, `imageFile`, `video_file`, `videoFile`, `video`, `image`, or `file` |
| **Speaker** | `speaker` (`"narrator"`, `"secondary"`, default secondary tags `cat` / `elder` / `lola` / `secondary`, or custom **Extra Character Voices** tags) |
| **Stock Fallbacks** | `imageQuery` / `image_query`, `imageSource` (`"auto"` \| `"wikimedia"` \| `"pexels"`), `videoQuery` / `video_query` |
| **HUD / Overlays** | `callout_banner`, `status_pill` (`NONE`, `GOAL`, `PROBLEM`, `FIX`, `SECRET`), `hud_widget` (`NONE`, `PROGRESS_GAUGE`, `WAVEFORM_GRAPH`, `ANIMATED_CHECKLIST`), `hud_label`, `hud_unit`, `hud_value_from`, `hud_value_to`, `checklist_items`, `topic_pill`, `pointer_callouts` |
| **SFX Cues** | `sfx` (string or array): `WHOOSH_CUT`, `POP_CALLOUT`, `DING_SUCCESS`, `BUZZ_ERROR`, `SUB_BASS_IMPACT`, `DOOR_KNOCK_3X`, `HEARTBEAT_THUMP`, `TENSION_RISER`, `ELECTRIC_HUM` (+ aliases `KNOCK`, `HEARTBEAT`, `RISER`, `HUM`, `DARK_AMBIENCE`, `DOOR_SLAM`, `FLASHLIGHT_CLICK`, `GLASS_TAP`) |

### B. Plain Text Format
Splits paragraphs cleanly and parses inline `[media: filename.ext]`, `@media(filename.ext)`, or `@media: filename.ext`:
```text
[media: intro_clip.mp4] [tense] Madilim ang kalsada nang bumuhos ang ulan.

[media: letter_01.png] May natagpuang lumang sobre sa ilalim ng pinto.
```
*ElevenLabs `eleven_v4` inline tags (`[whispers]`, `[tense]`, `[excited]`, `[sighs]`) are preserved for ElevenLabs v4 synthesis and stripped for captions, `.srt`, Edge Voice, and Phone Voice.*

### C. Injected WebView Globals & Offline Asset URLs (`WebViewFrameRenderer`)
| Global / URL | Behavior |
| :--- | :--- |
| `window.TF_IMAGES[sceneId]` & `window.drawTfHeroImage(ctx, sceneId, x, y, w, h, mode)` | Injected when scenes reference Vault/Stock images (`mode`: `""` / `"clean"`, `"noir"`, `"dossier"`). Async readiness via `window.__tfImagesReadyPromise`. |
| `window.TF_VIDEOS[sceneId]` & `window.drawTfHeroVideo(ctx, sceneId, localTimeSec, x, y, w, h, mode)` | Injected when scenes reference `.mp4` videos (`mode`: `"clean"`, `"noir"`, `"cctv"` with REC scanlines). Extracts native-aspect HD frames (up to 1080p / 1920px, JPEG Q92 @ 12fps) with bounded sliding-window decoding; hook `window.__tfOnVideoReady` for paused redraws. |
| `window.TF_MEDIA_FILES["name.ext"]` & `window.drawTfMediaByName(ctx, "name.jpg", x, y, w, h, mode)` | Injected when HTML references `TF_MEDIA_FILES` or `drawTfMediaByName`. Map contains all Vault URLs; **`drawTfMediaByName` draws Vault IMAGES only (not `.mp4`)**. |
| `https://tf-assets.local/tf_media/<filename>` | Direct offline URL intercepted by `MediaVaultRepository`. |
| `https://tf-assets.local/tf_assets/<name>.glb` | Direct offline URL intercepted by `GlbAssetRepository` for `THREE.GLTFLoader`. |

---

## 4. App Philosophy & System Rules

- **Zero LLM APIs & Zero Built-In Cartoon Templates:** TWIS executes your scripts directly using uploaded media, stock fallbacks, procedural shaders/canvases, or Custom HTML5/SVG/Three.js.
- **Exact-Filename Media Vault:** Files imported into `filesDir/tf_media/` keep their **exact original filename** (spaces, casing, underscores, extension)—never auto-numbered or auto-assigned sequentially to Scene `1..N`. Re-uploading the same filename overwrites the old copy and invalidates stale decoded image/video caches.
- **One Voice Provider Per Video:** A render uses one selected TTS provider across all scenes (never mixed silently; mid-render failure offers whole-video retry on an alternative provider).
- **Zero Build-Time Keys Required:** ElevenLabs, Pexels, and Freesound keys are optional and entered strictly in the **Settings** tab (stored in Jetpack DataStore).

---

## 5. Complete Feature Guide (All 5 Tabs)

| Tab | Capabilities & Exact Controls |
| :--- | :--- |
| **Studio** | • Top step pills (`01 Script`, `02 Media & Audio`, `03 Export`).<br>• **01 Direct Script:** Import `.html`/`.svg`/`.json`/`.txt`, 1-tap **Auto-Paste**, **Preview**, Clear.<br>• **02 Media & Audio:** **Media Vault (By Filename)** (`PickMultipleVisualMedia(ImageAndVideo)`, 512 MB cap/file, `PHOTO`/`VIDEO` badges, copy filename, delete, clear), **Per-Scene Override** (pin clip/photo directly to Scene `#`), **BGM** (`None (Off)`, `Dark Horror Drone`, `Ambient Lo-Fi Synth`, `Custom Audio`), and **Static 3D HTML Check** card (when Three.js/WebGL is detected).<br>• **03 Export Format & Voices:** 2×2 Aspect Ratio grid (`9:16`, `16:9`, `4:3`, `3:4`), Quality (`Low 6M`, `Std 9M`, `High 12M`), **Burned-In Captions** + 5 presets, **Export `.SRT` Sidecar**, Primary/Secondary Voice IDs, and **Extra Character Voices** (`+1 Slot`/`+3 Slots`, speaker aliases, 1-tap voice test).<br>• **Dock & Queue:** **Generate Video** / **Render Batch (N)**, **Queue** (max **5 videos**), **Resume Checkpoint**, 5-step live progress card, and scrubbed **Diagnostic Log** copy. |
| **Preview** | Interactive WebView synced to real checkpoint audio timings or estimated timings. Includes Restart, Prev/Next Scene, Play/Pause, timeline scrubber, active scene narration/speaker badge, WYSIWYG burned-in caption overlay, `onRenderProcessGone` **Reload Preview** recovery, async `.glb` wait indicator, and dynamic aspect scaling (`9:16`, `16:9`, `4:3`, `3:4`). |
| **Models** | Import `.glb` files (`tf_assets/`), inspect `GlbBinaryParser` stats (magic/version, meshes, materials, textures, animations, triangle estimate, >10 MB / >30k-triangle warnings, unsupported compression checks), copy `https://tf-assets.local/tf_assets/<name>.glb`, or delete. |
| **Videos** | Lists exported `.mp4` files in `Movies/ToonForgeTagalog` with cover thumbnails, duration badges, MB sizes, timestamps, adaptive **Media3 ExoPlayer** playback dialog, Android Share, Delete, and Refresh. |
| **Settings** | • **Voice Provider:** `ElevenLabs` (`eleven_v4`, `eleven_v4_turbo`, `eleven_multilingual_v2`, 6 built-in voice presets, multi-key rotation & character credit check, custom Base URL), `Edge Voice` (`fil-PH-BlessicaNeural` / `fil-PH-AngeloNeural`), `Phone Voice` (offline Android TTS), Narration Speed (`0.85×`–`1.15×`).<br>• **Video Quality & Captions:** Bitrate, Burned-In Captions, `.SRT` toggle, 5 Caption Presets (*Classic Dark*, *Bold Cyan*, *No Pill Outline*, *Warm Paper*, *Neon Mint*) + live preview banner.<br>• **Safe 3D Mode & 3D Doctor:** `Auto (3D Doctor)`, `Tier 0 • Standard` (WebGL + PixelCopy), `Tier 1 • Safe WebGL` (WebGL1, antialias off), `Tier 2 • Compatibility` (direct `toDataURL` canvas capture), plus live hardware benchmark (`assets/doctor_3d_test.html`).<br>• **Secondary Speaker Map & Pronunciation Dictionary:** Editable speaker aliases (`cat`, `elder`, `lola`, `secondary`) and phonetic word rules.<br>• **48 kHz Audio Mastering & Niche Presets:** *Horror / Docu Noir* (`-0.85 st`, dark ambience on, swoosh off) vs *Explainer / Other Niche* (`0.00 st`, dark ambience off, swoosh on), **WSOLA Voice Pitch** slider (`-1.50 st`..`+1.00 st`), **Scene Transition Swoosh**, 4 BGM modes.<br>• **Optional Stock & SFX Keys + Cache Controls:** **Freesound API key** (CC0 SFX downloads in `tf_sfx/` + procedural synth fallback), **Pexels API key** (fallback B-roll images/clips alongside keyless **Wikimedia Commons**), and cache size/Clear buttons for `tf_sfx/`, `tf_img/`, and `tf_vid/`. |

### Visual Media Resolution Priority Order
1. **Per-Scene Override** (`Scene #` manual attachment)
2. **Script Media Filename in Media Vault** (exact match, then case-insensitive fallback)
3. **Optional Stock Query** (`videoQuery` / `imageQuery`) **or Clean `#07080B` Obsidian Stage**

---

## 6. Rendering, Audio & Service Pipelines

- **Aspect Ratios & Codec Fallbacks:**
  - `9:16 Vertical`: `1080×1920` (fallback `720×1280`)
  - `16:9 Widescreen`: `1920×1080` (fallback `1280×720`)
  - `4:3 Classic`: `1440×1080` (fallback `960×720`)
  - `3:4 Portrait`: `1080×1440` (fallback `720×960`)
- **MP4 & Photo Pipeline:** Live Preview & Custom HTML cache `.mp4` clips at **12fps in native aspect ratio up to 1080p (`1920px` max edge, JPEG Q92)** in `tf_vid/` using a **bounded sliding-window LRU frame cache** in WebView (loops `<1s` clips, supports up to 512 MB/file); JSON/Plain Text Final Export decodes `.mp4` clips directly via hardware **`MediaCodec` (2-decoder LRU pool)** and aspect-safe **`MediaMetadataRetriever`** fallback. Photos respect EXIF orientation with smooth Ken Burns motion.
- **30fps Deterministic Encoding (`DeterministicVideoExporter`):** EGL14 surface → `MediaCodec` (`video/avc`) + `MediaMuxer`. Commits segment checkpoints (`RenderCheckpointManager`) and polls device thermals every ~100 frames (`ThermalGuardTracker`, pausing to cool if `THERMAL_SEVERE`). Posts `TWIS • Render Complete` notification linking to **Videos** tab.
- **48 kHz Stereo Audio Mastering (`Audio48kStereoMaster`):** De-thump trim + DC offset removal + half-cosine fades → duration-preserving **WSOLA pitch shift** → **80 Hz HPF + 3 kHz (+2.5 dB) vocal EQ** → continuous **BGM + 750 ms RMS sidechain ducking** → **SFX timeline mix** (45 Hz sub-bass HPF) → **-1.0 dBFS brickwall limiter** + **1.5s digital silence tail** → **48 kHz stereo AAC (`.m4a`)**.

---

## 7. Codebase Map, Storage & Build/Test Commands

```text
app/src/main/
├── assets/                          # Bundled offline WebGL assets: three.min.js (r128), GLTFLoader.js, helvetiker_bold.typeface.js, doctor_3d_test.html
└── java/com/example/
    ├── MainActivity.kt              # Compose host, 5-tab nav, TTS/3D fallback dialogs, POST_NOTIFICATIONS
    ├── ui/viewmodel/MainViewModel.kt# App state, preview sync, batch queue (max 5), checkpoint/resume, scrubbed logs
    ├── ui/screens/                  # StudioScreen, PreviewScreen, ModelsScreen, VideosScreen, SettingsScreen, + component files
    ├── model/StoryModels.kt         # VideoAspectRatio, CaptionStylePreset, VideoQualityPreset, TtsProviderType, BgmSourceMode, Safe3dMode/Tier
    ├── script/                      # DirectStoryboardParser, JsonSanitizer, TagalogNarrationValidator
    ├── data/                        # MediaVaultRepository, GlbAssetRepository, SettingsDataStore, VideoGalleryRepository, BuiltInPrompts
    ├── render/                      # DeterministicVideoExporter, ExternalClipFrameSource, SceneCompositor, UserMediaPreviewBuilder,
    │                                # WebViewFrameRenderer, Safe3dSupport, Doctor3dRunner, GlbBinaryParser, HtmlContractValidator,
    │                                # KaraokeCaptionRenderer, SrtSubtitleGenerator, PreviewTimelineHelper, RenderHealthUtils
    ├── tts/                         # ElevenLabsClient, EdgeTtsClient, PhoneTtsProvider, Audio48kStereoMaster, AudioPcmStitcher,
    │                                # SonicPitchShifter, SfxTimelineMixer, CleanM4aMuxer, ImageAssetRepository, VideoClipRepository
    ├── service/                     # VideoGenerationService (Foreground Service), RenderCheckpointManager, PipelineProgressBus, DiagnosticLogBuffer
    ├── art/ & net/                  # ProceduralBackdropGenerator, SharedHttpClients (DoH fallback)
```

### Internal & Export Paths
- **Media Vault:** `filesDir/tf_media/` | **3D `.glb`:** `filesDir/tf_assets/` | **Caches:** `tf_sfx/`, `tf_img/`, `tf_vid/`
- **MediaStore Exports:** `Movies/ToonForgeTagalog/*.mp4` & `Downloads/ToonForgeTagalog/*.srt`

### Building & Testing Locally
- **Rules:** Never modify `signingConfigs` (`release` / `debugConfig`) in `app/build.gradle.kts`, never change `namespace = "com.example"`, and run JVM tests via Robolectric (no emulator/ADB).
- **1. Keystore Setup (once after cloning):**
  ```bash
  if [ -f debug.keystore.base64 ]; then
    base64 -d debug.keystore.base64 > debug.keystore
  else
    keytool -genkeypair -keystore debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
  fi
  ```
- **2. Run Tests & Build Debug APK:**
  ```bash
  ./gradlew :app:testDebugUnitTest
  ./gradlew :app:assembleDebug
  ```
  Output APK: `app/build/outputs/apk/debug/app-debug.apk`
- **CI (`.github/workflows/android-build.yml`):** Runs `:app:testDebugUnitTest`, `assembleDebug`, and optional signed `assembleRelease` on pushes/PRs to `main` or `master`.
