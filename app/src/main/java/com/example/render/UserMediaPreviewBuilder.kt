package com.example.render

import com.example.model.TimelineScene
import com.example.model.VideoAspectRatio
import org.json.JSONArray
import org.json.JSONObject

/**
 * Generates a minimal, template-free HTML5 Canvas preview document for non-HTML scripts
 * (JSON or Plain Text). Displays user-attached Scene Videos (`TF_VIDEOS`) and Photos (`TF_IMAGES`)
 * cleanly over an Obsidian stage with smooth seek stepping for [PreviewScreen].
 */
object UserMediaPreviewBuilder {

    fun buildHtmlDocument(
        scenes: List<TimelineScene>,
        title: String = "TWIS Preview",
        aspectRatio: VideoAspectRatio = VideoAspectRatio.PORTRAIT_9_16
    ): String {
        val scenesJson = JSONArray().apply {
            scenes.forEachIndexed { idx, ts ->
                val sid = ts.scene.sceneId.takeIf { it > 0 } ?: (idx + 1)
                put(
                    JSONObject().apply {
                        put("id", sid)
                        put("speaker", ts.scene.speaker.ifBlank { "narrator" })
                        put("narration", ts.scene.tagalogNarration)
                        put("duration", (ts.durationMs / 1000.0).coerceAtLeast(0.5))
                    }
                )
            }
        }.toString()

        val initialW = aspectRatio.width
        val initialH = aspectRatio.height
        val safeTitle = title
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")

        return """
<!DOCTYPE html>
<html lang="tl">
<head>
<meta charset="utf-8" />
<meta id="vp-meta" name="viewport" content="width=$initialW,height=$initialH,initial-scale=1.0,user-scalable=no" />
<title>$safeTitle</title>
<style>
  html, body {
    margin: 0;
    padding: 0;
    width: 100vw;
    height: 100vh;
    overflow: hidden;
    background: #07080B;
  }
  canvas {
    width: 100vw;
    height: 100vh;
    display: block;
  }
</style>
</head>
<body>
<canvas id="media-stage" width="$initialW" height="$initialH"></canvas>
<script>
(function() {
  var canvas = document.getElementById('media-stage');
  var ctx = canvas.getContext('2d');
  var scenes = $scenesJson;
  var durations = scenes.map(function(s) { return Number(s.duration) || 3.0; });
  var currentRatio = '${aspectRatio.ratioKey}';

  function drawWrappedText(text, cx, cy, maxW, lineH, maxLines) {
    var words = String(text || '').trim().split(/\s+/);
    var lines = [];
    var line = '';
    for (var i = 0; i < words.length; i++) {
      var test = line ? (line + ' ' + words[i]) : words[i];
      if (ctx.measureText(test).width > maxW && line) {
        lines.push(line);
        line = words[i];
        if (lines.length >= maxLines) break;
      } else {
        line = test;
      }
    }
    if (line && lines.length < maxLines) lines.push(line);
    var startY = cy - ((lines.length - 1) * lineH) * 0.5;
    for (var j = 0; j < lines.length; j++) {
      ctx.fillText(lines[j], cx, startY + j * lineH);
    }
  }

  var lastRenderedSec = 0.0;

  function renderAt(tSec) {
    lastRenderedSec = Number(tSec) || 0;
    window.__tfLastSeekTimeSec = lastRenderedSec;
    var w = canvas.width;
    var h = canvas.height;
    ctx.fillStyle = '#07080B';
    ctx.fillRect(0, 0, w, h);

    if (!scenes.length) return;
    var cursor = 0;
    var activeIdx = scenes.length - 1;
    var localSec = 0;
    for (var i = 0; i < scenes.length; i++) {
      var d = durations[i] > 0.1 ? durations[i] : 3.0;
      if (tSec < cursor + d || i === scenes.length - 1) {
        activeIdx = i;
        localSec = Math.max(0, tSec - cursor);
        break;
      }
      cursor += d;
    }

    var scene = scenes[activeIdx];
    var sid = scene.id || (activeIdx + 1);
    var dur = durations[activeIdx] > 0.1 ? durations[activeIdx] : 3.0;
    var progress = Math.max(0, Math.min(1, localSec / dur));

    var drewMedia = false;
    if (typeof window.drawTfHeroVideo === 'function' && window.TF_VIDEOS && window.TF_VIDEOS[sid]) {
      drewMedia = !!window.drawTfHeroVideo(ctx, sid, localSec, 0, 0, w, h, 'clean');
    }
    if (!drewMedia && typeof window.drawTfHeroImage === 'function' && window.TF_IMAGES && window.TF_IMAGES[sid]) {
      var z = 1.0 + 0.045 * progress;
      ctx.save();
      ctx.translate(w * 0.5, h * 0.5);
      ctx.scale(z, z);
      ctx.translate(-w * 0.5, -h * 0.5);
      drewMedia = !!window.drawTfHeroImage(ctx, sid, 0, 0, w, h, 'clean');
      ctx.restore();
    }

    if (!drewMedia) {
      var grad = ctx.createRadialGradient(w * 0.5, h * 0.44, 10, w * 0.5, h * 0.44, Math.max(w, h) * 0.6);
      grad.addColorStop(0, 'rgba(230, 177, 74, 0.16)');
      grad.addColorStop(0.55, 'rgba(17, 20, 28, 0.85)');
      grad.addColorStop(1, '#07080B');
      ctx.fillStyle = grad;
      ctx.fillRect(0, 0, w, h);

      ctx.textAlign = 'center';
      ctx.fillStyle = '#E6B14A';
      ctx.font = 'bold ' + Math.round(Math.min(w, h) * 0.042) + 'px sans-serif';
      ctx.fillText('SCENE ' + sid, w * 0.5, h * 0.40);

      ctx.fillStyle = '#94A3B8';
      ctx.font = Math.round(Math.min(w, h) * 0.025) + 'px sans-serif';
      ctx.fillText('No uploaded video or photo for this scene', w * 0.5, h * 0.46);

      ctx.fillStyle = '#E2E8F0';
      ctx.font = Math.round(Math.min(w, h) * 0.027) + 'px sans-serif';
      drawWrappedText(scene.narration || '', w * 0.5, h * 0.57, w * 0.80, Math.round(Math.min(w, h) * 0.038), 3);
    }
  }

  window.__tfOnVideoReady = function() {
    renderAt(lastRenderedSec);
  };
  if (window.__tfImagesReadyPromise && typeof window.__tfImagesReadyPromise.then === 'function') {
    window.__tfImagesReadyPromise.then(function() {
      renderAt(lastRenderedSec);
    });
  }

  window.setAspectRatio = function(ratio) {
    currentRatio = String(ratio || '9:16');
    var isWide = currentRatio.indexOf('16:9') >= 0;
    var isFourByThree = currentRatio.indexOf('4:3') >= 0;
    var isThreeByFour = currentRatio.indexOf('3:4') >= 0;
    var w = isWide ? 1920 : (isFourByThree ? 1440 : 1080);
    var h = (isWide || isFourByThree) ? 1080 : (isThreeByFour ? 1440 : 1920);
    canvas.width = w;
    canvas.height = h;
    var vp = document.getElementById('vp-meta');
    if (vp) vp.setAttribute('content', 'width=' + w + ',height=' + h + ',initial-scale=1.0,user-scalable=no');
    renderAt(lastRenderedSec);
  };

  window.setSceneTimings = function(newDurations) {
    if (Array.isArray(newDurations) && newDurations.length > 0) {
      durations = newDurations.map(function(d) { return Math.max(0.1, Number(d) || 3.0); });
    }
  };

  window.seekToTime = function(seconds) {
    renderAt(Number(seconds) || 0);
  };

  window.setAspectRatio(currentRatio);
  window.__toonforgeReady = true;
})();
</script>
</body>
</html>
        """.trimIndent()
    }
}
