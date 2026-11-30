# Safe 3D Rendering — Device & Manual Verification Checklist

Use this checklist to verify Safe 3D Rendering behavior on a physical Android device or streaming Android emulator (since WebGL GPU contexts, `PixelCopy`, `PowerManager.getCurrentThermalStatus()`, and `MediaCodec` depend on device hardware/WebView).

## 1. Non-WebGL Regression Check
- [ ] Paste a standard 2D SVG/HTML storyboard (`window.STORYBOARD_SCENES` without `THREE.` or `webgl`).
- [ ] Confirm **3D WebGL Scene Check** card does **NOT** appear on StudioScreen.
- [ ] Render to MP4 and confirm `window.setAspectRatio`, `window.setSceneTimings`, and `window.seekToTime` run cleanly and produce a normal MP4.

## 2. Read-Only Static 3D HTML Validator
- [ ] Paste a 3D HTML containing `<script type="module">`, `import ...`, `GLTFLoader`, `THREE.Clock`, `TextureLoader`, or an external `https://...` URL.
- [ ] Confirm the **3D WebGL Scene Check (Read-Only)** card appears below the script box showing compatibility **Errors** and **Warnings** (`shadowMap.enabled = true`, `>3` lights, `requestAnimationFrame`, `devicePixelRatio`).
- [ ] Verify the pasted text in the script box is **NOT** modified or rewritten.

## 3. 3D Doctor (Settings & Auto First-Time Run)
- [ ] Open **Settings → Safe 3D Mode & 3D Doctor**.
- [ ] Tap **Test my phone's 3D** (and inspect **Details** dialog).
- [ ] Confirm 3D Doctor renders `assets/doctor_3d_test.html` at `270×480` through `WebViewFrameRenderer` and reports:
  - Status (`OK`, `Needs Safe Mode`, or `Not Supported`)
  - Unmasked GPU Renderer string (`WEBGL_debug_renderer_info`) and WebGL version
  - Warning banner if a software renderer (`SwiftShader`, `llvmpipe`, `Software`) is detected
  - Average capture time (`ms/frame`) and non-blank differing frames check
- [ ] On a fresh install (or after incrementing `versionCode`), paste a valid 3D HTML storyboard and start rendering; confirm 3D Doctor auto-runs once before the first 3D render and saves the report.

## 4. Render Tiers (Auto / Tier 0 / Tier 1 / Tier 2)
- [ ] Switch **3D Mode** in Settings between `Auto`, `Tier 0`, `Tier 1`, and `Tier 2`.
- [ ] On **Tier 1 (Safe WebGL)**, confirm WebGL1 is used (`webgl2` returns `null`) with `antialias: false`.
- [ ] On **Tier 2 (Compatibility)**, confirm the clear warning banner states that HTML DOM overlays (HUD/fade) are not captured (canvas `toDataURL('image/jpeg', 0.92)` capture).
- [ ] Open **Preview (360×640)** tab with a 3D HTML storyboard and confirm smooth scrubbing and playback.

## 5. Pre-Render 3D Scan (Before Audio Synthesis)
- [ ] Render a 3D HTML storyboard and observe the **Pre-Render 3D Scan** metrics (`maxTriangles`, `maxDrawCalls`, `avgFrameMs`, estimated capture duration) before TTS audio generation starts.
- [ ] Test a heavy 3D scene (`> 150,000` triangles or `> 300` draw calls) and confirm the Taglish warning appears cleanly.

## 6. WebGL Robustness & Automatic Safe 3D Fallback
- [ ] Confirm WebGL warm-up (`t=0` and mid-timeline ×2) completes without corrupting initial frames and `drawingBufferWidth`/`Height` mismatch logs/warns if mismatched.
- [ ] Simulate/trigger blank WebGL frames, repeated PixelCopy failure, or >2 `webglcontextlost` events.
- [ ] Confirm the **3D Render Failed** dialog offers **Retry in Safe 3D mode (Tier N)**, **Copy log**, and **Cancel**.
- [ ] Tap **Retry in Safe 3D mode** and confirm the render restarts at the suggested tier and persists `rememberedDevice3dTier` for future `Auto` renders.
- [ ] Trigger a missing Three.js addon error (e.g., `THREE.GLTFLoader is not a constructor`) and verify the error explains bundled Three.js is **r128 core only**.

## 7. Thermal & Memory Protection (Android 10+)
- [ ] During a long 3D render, simulate thermal throttling (`adb shell dumpsys thermalservice override-status 3` on a local dev device).
- [ ] Confirm the pipeline pauses up to 60s displaying `"Mainit ang phone, nagpapalamig muna"` until status drops to `<= MODERATE`.
- [ ] Keep status `>= SEVERE` across 3 pauses and confirm the pipeline saves a checkpoint and stops gracefully, allowing **Resume** later.
- [ ] Confirm `onTrimMemory` and all Safe 3D events appear in **Copy log** without leaking any ElevenLabs API keys.

## 8. Post-Mux 8-Frame Verification
- [ ] After muxing completes, inspect logs/warnings for the 8-frame `MediaMetadataRetriever` check; test a frozen or mostly black MP4 to confirm the post-mux warning triggers.
