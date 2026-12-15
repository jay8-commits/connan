package com.example.render

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.view.Choreographer
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.data.GlbAssetRepository
import com.example.data.MediaVaultEntry
import com.example.data.MediaVaultRepository
import com.example.model.Safe3dTier
import com.example.model.SceneMediaType
import com.example.service.DiagnosticLogBuffer
import com.example.tts.ImageAssetRepository
import com.example.tts.SceneVideoClipManifest
import com.example.tts.VideoClipRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class WebGlStatsSnapshot(
    val drawCalls: Long = 0L,
    val triangles: Long = 0L
)

data class WebGlGpuInfo(
    val hasContext: Boolean = false,
    val renderer: String = "",
    val vendor: String = "",
    val version: String = "",
    val maxTextureSize: Int = 0,
    val drawingBufferWidth: Int = 0,
    val drawingBufferHeight: Int = 0,
    val contextLost: Boolean = false
)

class WebViewRenderProcessGoneException(
    val timeSec: Double,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

class WebViewJsException(
    val timeSec: Double,
    val jsError: String,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

class WebViewFrameTimeoutException(
    val timeSec: Double,
    val recentErrors: List<String>,
    message: String
) : RuntimeException(message)

class WebViewWebGlFailureException(
    val timeSec: Double,
    val recentErrors: List<String>,
    val blankFrames: Boolean = false,
    val contextLost: Boolean = false,
    val pixelCopyFailed: Boolean = false,
    message: String
) : RuntimeException(message)

class WebViewModelLoadTimeoutException(
    message: String = WebViewFrameRenderer.MODEL_LOAD_TIMEOUT_MESSAGE
) : RuntimeException(message)

/**
 * Offscreen 1080x1920 / 1920x1080 deterministic WebView frame renderer that drives
 * `window.seekToTime(seconds)` frame-by-frame for [DeterministicVideoExporter].
 * Keeps hardware acceleration (`View.LAYER_TYPE_HARDWARE` + `Presentation` + `PixelCopy`)
 * active for GPU/WebGL Three.js canvases and waits for `requestAnimationFrame` completion.
 */
class WebViewFrameRenderer private constructor(
    private val width: Int,
    private val height: Int
) : Closeable {

    companion object {
        private const val TAG = "WebViewFrameRenderer"
        const val ASSET_BASE_URL = "file:///android_asset/"
        private const val THREE_JS_SCRIPT_TAG = "<script src=\"three.min.js\"></script>"
        private const val GLTF_LOADER_SCRIPT_TAG = "<script src=\"GLTFLoader.js\"></script>"
        private const val HELVETIKER_FONT_SCRIPT_TAG = "<script src=\"helvetiker_bold.typeface.js\"></script>"
        private val THREE_SCRIPT_TAG_REGEX = Regex(
            """<script\b[^>]*\bsrc\s*=\s*["'][^"']*three\.min\.js[^"']*["'][^>]*>\s*</script>""",
            RegexOption.IGNORE_CASE
        )
        private val BARE_TEXT_GEOMETRY_REGEX = Regex("""\bTextGeometry\b""")

        const val MODEL_LOAD_TIMEOUT_MESSAGE = "The 3D models did not finish loading"
        const val ASYNC_MODEL_READY_TIMEOUT_MS = 60_000L
        const val ASYNC_MODEL_READY_POLL_MS = 100L

        private val requestCounter = AtomicLong(1L)
        @Volatile
        private var slowWholeDocEnabled = false

        private const val PER_FRAME_TIMEOUT_MS = 10_000L
        private const val MAX_RECENT_JS_ERRORS = 8

        internal suspend fun awaitReadyFlagWithEvaluator(
            shouldAbort: () -> Boolean,
            evalIsReadyStrictlyFalse: suspend () -> Boolean,
            evalIsReadyStrictlyTrue: suspend () -> Boolean,
            evalFallbackReady: suspend () -> Boolean,
            maxModelWaitMs: Long = ASYNC_MODEL_READY_TIMEOUT_MS,
            modelPollIntervalMs: Long = ASYNC_MODEL_READY_POLL_MS,
            hasGlbAssets: Boolean = true,
            onAsyncModelReady: () -> Unit = {},
            onAsyncModelTimeout: () -> Unit = {}
        ) {
            if (shouldAbort()) return
            if (hasGlbAssets && evalIsReadyStrictlyFalse()) {
                val intervalMs = modelPollIntervalMs.coerceAtLeast(1L)
                val maxPolls = (maxModelWaitMs / intervalMs).toInt().coerceAtLeast(1)
                for (poll in 0..maxPolls) {
                    if (shouldAbort()) return
                    if (evalIsReadyStrictlyTrue()) {
                        onAsyncModelReady()
                        return
                    }
                    if (poll < maxPolls) {
                        kotlinx.coroutines.delay(intervalMs)
                    }
                }
                onAsyncModelTimeout()
                throw WebViewModelLoadTimeoutException(MODEL_LOAD_TIMEOUT_MESSAGE)
            }

            // Immediately return when __toonforgeReady == true / not false, or when no .glb assets exist
            for (attempt in 0 until 20) {
                if (shouldAbort()) return
                val ready = evalFallbackReady()
                if (ready || shouldAbort()) return
                kotlinx.coroutines.delay(25L)
            }
        }

        /**
         * Builds the WebGL diagnostic & Safe 3D shim injected strictly into the in-memory
         * WebView HTML copy whenever the HTML already uses WebGL / Three.js.
         * Keeps literal `preserveDrawingBuffer=true` behavior intact.
         */
        fun buildWebGlShim(safe3dTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD): String {
            val forceSafe = safe3dTier != Safe3dTier.TIER_0_STANDARD
            return """<script>(function(){if(window.__tfWebGlPatched)return;window.__tfWebGlPatched=true;var __tfForceSafe=$forceSafe;window.__tfGl=null;window.__tfGlLost=false;window.__tfStats={drawCalls:0,triangles:0};window.__tfResetStats=function(){window.__tfStats={drawCalls:0,triangles:0};};function __tfTriCount(mode,cnt){if(!cnt||cnt<=0)return 0;if(mode===4)return Math.floor(cnt/3);if(mode===5||mode===6)return Math.max(0,cnt-2);return 0;}function __tfWrapProto(proto){if(!proto||proto.__tfDrawWrapped)return;proto.__tfDrawWrapped=true;if(typeof proto.drawArrays==='function'){var oa=proto.drawArrays;proto.drawArrays=function(m,f,c){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m,c);return oa.apply(this,arguments);};}if(typeof proto.drawElements==='function'){var oe=proto.drawElements;proto.drawElements=function(m,c,t,o){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m,c);return oe.apply(this,arguments);};}if(typeof proto.drawArraysInstanced==='function'){var oai=proto.drawArraysInstanced;proto.drawArraysInstanced=function(m,f,c,p){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m,c)*(p||1);return oai.apply(this,arguments);};}if(typeof proto.drawElementsInstanced==='function'){var oei=proto.drawElementsInstanced;proto.drawElementsInstanced=function(m,c,t,o,p){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m,c)*(p||1);return oei.apply(this,arguments);};}}__tfWrapProto(typeof WebGLRenderingContext!=='undefined'?WebGLRenderingContext.prototype:null);__tfWrapProto(typeof WebGL2RenderingContext!=='undefined'?WebGL2RenderingContext.prototype:null);window.__tfGpuInfo=function(){var g=window.__tfGl;if(!g)return{hasContext:false,renderer:'',vendor:'',version:'',maxTextureSize:0,drawingBufferWidth:0,drawingBufferHeight:0,contextLost:Boolean(window.__tfGlLost)};var dbg=null;try{dbg=g.getExtension('WEBGL_debug_renderer_info');}catch(_e){}var ren='';var ven='';var ver='';var maxTex=0;try{ren=(dbg?g.getParameter(dbg.UNMASKED_RENDERER_WEBGL):null)||g.getParameter(g.RENDERER)||'';}catch(_e){}try{ven=(dbg?g.getParameter(dbg.UNMASKED_VENDOR_WEBGL):null)||g.getParameter(g.VENDOR)||'';}catch(_e){}try{ver=g.getParameter(g.VERSION)||'';}catch(_e){}try{maxTex=Number(g.getParameter(g.MAX_TEXTURE_SIZE))||0;}catch(_e){}return{hasContext:true,renderer:String(ren||''),vendor:String(ven||''),version:String(ver||''),maxTextureSize:maxTex,drawingBufferWidth:Number(g.drawingBufferWidth)||0,drawingBufferHeight:Number(g.drawingBufferHeight)||0,contextLost:Boolean(window.__tfGlLost)};};var orig=HTMLCanvasElement.prototype.getContext;HTMLCanvasElement.prototype.getContext=function(t,a){if(__tfForceSafe&&(t==='webgl2'||t==='experimental-webgl2')){return null;}if(t==='webgl'||t==='webgl2'||t==='experimental-webgl'||t==='experimental-webgl2'){var m={};if(a&&typeof a==='object'){for(var k in a){if(Object.prototype.hasOwnProperty.call(a,k))m[k]=a[k];}}m.preserveDrawingBuffer=true;if(__tfForceSafe){m.antialias=false;m.powerPreference='default';m.failIfMajorPerformanceCaveat=false;}var gl=orig.call(this,t,m);if(gl){window.__tfGl=gl;window.__tfGlLost=false;if(!this.__tfLossHooked){this.__tfLossHooked=true;this.addEventListener('webglcontextlost',function(ev){if(ev&&typeof ev.preventDefault==='function')ev.preventDefault();window.__tfGlLost=true;},false);this.addEventListener('webglcontextrestored',function(){window.__tfGlLost=false;},false);}if(!gl.__tfExtWrapped&&typeof gl.getExtension==='function'){gl.__tfExtWrapped=true;var og=gl.getExtension;gl.getExtension=function(name){var ext=og.call(this,name);if(ext&&name==='ANGLE_instanced_arrays'&&!ext.__tfInstWrapped){ext.__tfInstWrapped=true;if(typeof ext.drawArraysInstancedANGLE==='function'){var oa2=ext.drawArraysInstancedANGLE;ext.drawArraysInstancedANGLE=function(m2,f2,c2,p2){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m2,c2)*(p2||1);return oa2.apply(this,arguments);};}if(typeof ext.drawElementsInstancedANGLE==='function'){var oe2=ext.drawElementsInstancedANGLE;ext.drawElementsInstancedANGLE=function(m2,c2,t2,o2,p2){window.__tfStats.drawCalls++;window.__tfStats.triangles+=__tfTriCount(m2,c2)*(p2||1);return oe2.apply(this,arguments);};}}return ext;};}}return gl;}return orig.call(this,t,a);};})();</script>"""
        }

        fun buildTfImagesBootstrapScript(sceneImagesDataUrls: Map<Int, String> = emptyMap()): String {
            val mapObj = JSONObject()
            sceneImagesDataUrls.forEach { (sceneId, dataUrl) ->
                if (dataUrl.isNotBlank()) {
                    mapObj.put(sceneId.toString(), dataUrl)
                }
            }
            val mapJson = mapObj.toString().replace("</", "<\\/")
            return """<script id="tf-images-bootstrap">(function(){window.TF_IMAGES=Object.assign({},window.TF_IMAGES||{},$mapJson);window.TF_IMAGE_ELEMENTS=window.TF_IMAGE_ELEMENTS||{};var __keys=Object.keys(window.TF_IMAGES);window.__tfImagesDecoded=__keys.length===0;var __decodePromises=__keys.map(function(k){return new Promise(function(resolve){var url=window.TF_IMAGES[k];if(!url){resolve();return;}var settled=false;function done(){if(!settled){settled=true;resolve();}}var img=new Image();img.crossOrigin='anonymous';img.onload=function(){window.TF_IMAGE_ELEMENTS[k]=img;if(typeof img.decode==='function'){img.decode().then(done,done);}else{done();}};img.onerror=function(){done();};img.src=url;setTimeout(done,4000);});});window.__tfImagesReadyPromise=Promise.all(__decodePromises).then(function(){window.__tfImagesDecoded=true;});window.drawTfHeroImage=window.drawTfHeroImage||function(ctx,sceneId,x,y,w,h,mode){try{var els=window.TF_IMAGE_ELEMENTS;var el=els&&(els[String(sceneId)]||els[sceneId]);if(!ctx||!el||!el.naturalWidth||!el.naturalHeight||w<=0||h<=0)return false;var iw=el.naturalWidth,ih=el.naturalHeight;var targetRatio=w/h,srcRatio=iw/ih;var sx=0,sy=0,sw=iw,sh=ih;if(srcRatio>targetRatio){sw=ih*targetRatio;sx=(iw-sw)*0.5;}else{sh=iw/targetRatio;sy=(ih-sh)*0.5;}var m=String(mode||'').toLowerCase();ctx.save();ctx.beginPath();ctx.rect(x,y,w,h);ctx.clip();if(m==='noir'){ctx.filter='grayscale(100%) contrast(128%) brightness(86%)';ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);ctx.filter='none';var g1=ctx.createRadialGradient(x+w*0.5,y+h*0.46,Math.min(w,h)*0.18,x+w*0.5,y+h*0.5,Math.max(w,h)*0.72);g1.addColorStop(0,'rgba(0,0,0,0.0)');g1.addColorStop(1,'rgba(0,0,0,0.52)');ctx.fillStyle=g1;ctx.fillRect(x,y,w,h);}else if(m==='dossier'){ctx.filter='sepia(78%) contrast(112%) brightness(92%)';ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);ctx.filter='none';ctx.fillStyle='rgba(168,122,64,0.14)';ctx.fillRect(x,y,w,h);var g2=ctx.createRadialGradient(x+w*0.5,y+h*0.5,Math.min(w,h)*0.2,x+w*0.5,y+h*0.5,Math.max(w,h)*0.74);g2.addColorStop(0,'rgba(18,12,6,0.0)');g2.addColorStop(1,'rgba(18,12,6,0.38)');ctx.fillStyle=g2;ctx.fillRect(x,y,w,h);}else{ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);}ctx.restore();return true;}catch(_e){try{ctx.restore();}catch(__e){}return false;}};})();</script>"""
        }

        fun buildTfVideosBootstrapScript(sceneVideos: Map<Int, SceneVideoClipManifest> = emptyMap()): String {
            val mapObj = JSONObject()
            sceneVideos.forEach { (sceneId, manifest) ->
                if (manifest.frameUrls.isNotEmpty()) {
                    val framesArr = JSONArray()
                    manifest.frameUrls.forEach { framesArr.put(it) }
                    val entry = JSONObject().apply {
                        put("fps", manifest.fps.coerceAtLeast(1))
                        put("count", manifest.frameUrls.size)
                        put("frames", framesArr)
                    }
                    mapObj.put(sceneId.toString(), entry)
                }
            }
            val mapJson = mapObj.toString().replace("</", "<\\/")
            return """<script id="tf-videos-bootstrap">(function(){window.TF_VIDEOS=Object.assign({},window.TF_VIDEOS||{},$mapJson);window.TF_VIDEO_ELEMENTS=window.TF_VIDEO_ELEMENTS||{};window.__tfVideoReadyMap=window.__tfVideoReadyMap||{};window.__tfVideoPromises=window.__tfVideoPromises||{};window.__tfVideoFramePromises=window.__tfVideoFramePromises||{};window.__tfVideoFrameLru=window.__tfVideoFrameLru||[];window.__tfVideoOrder=window.__tfVideoOrder||[];var MAX_CACHED_FRAMES=12;var INITIAL_PRELOAD_FRAMES=8;var __vKeys=Object.keys(window.TF_VIDEOS);window.__tfVideosDecoded=__vKeys.length===0;function __tfTouchLru(k,idx){var lru=window.__tfVideoFrameLru;for(var i=lru.length-1;i>=0;i--){if(lru[i].k===k&&lru[i].idx===idx){lru.splice(i,1);}}lru.push({k:k,idx:idx});}function __tfEvictFrames(protectK,protectIdx){var lru=window.__tfVideoFrameLru;while(lru.length>MAX_CACHED_FRAMES){var victimPos=-1;for(var i=0;i<lru.length;i++){var item=lru[i];if(item.k!==protectK||Math.abs(item.idx-protectIdx)>2){victimPos=i;break;}}if(victimPos<0){if(lru.length>MAX_CACHED_FRAMES+4){victimPos=0;}else{break;}}var victim=lru.splice(victimPos,1)[0];var arr=window.TF_VIDEO_ELEMENTS[victim.k];if(Array.isArray(arr)&&arr[victim.idx]){var oldIm=arr[victim.idx];try{oldIm.onload=null;oldIm.onerror=null;oldIm.src='';}catch(_e){}arr[victim.idx]=null;}}}function __tfEnsureArr(k,len){var arr=window.TF_VIDEO_ELEMENTS[k];if(!Array.isArray(arr)||arr.length!==len){arr=new Array(len);window.TF_VIDEO_ELEMENTS[k]=arr;}return arr;}function __tfLoadFrame(k,idx,notifyOnReady){var meta=window.TF_VIDEOS&&(window.TF_VIDEOS[k]);if(!meta||!meta.frames||idx<0||idx>=meta.frames.length)return Promise.resolve();var arr=__tfEnsureArr(k,meta.frames.length);var cur=arr[idx];if(cur&&cur.naturalWidth>0&&cur.naturalHeight>0){__tfTouchLru(k,idx);return Promise.resolve();}var pKey=k+':'+idx;if(window.__tfVideoFramePromises[pKey]){return window.__tfVideoFramePromises[pKey];}var url=meta.frames[idx];if(!url)return Promise.resolve();var p=new Promise(function(resolve){var settled=false;function done(ok){if(settled)return;settled=true;delete window.__tfVideoFramePromises[pKey];if(ok&&notifyOnReady&&typeof window.__tfOnVideoReady==='function'){try{window.__tfOnVideoReady(k);}catch(_cbErr){}}resolve();}var img=new Image();img.crossOrigin='anonymous';img.onload=function(){if(window.TF_VIDEO_ELEMENTS[k]===arr){arr[idx]=img;__tfTouchLru(k,idx);__tfEvictFrames(k,idx);}if(typeof img.decode==='function'){img.decode().then(function(){done(true);},function(){done(true);});}else{done(true);}};img.onerror=function(){done(false);};img.src=url;setTimeout(function(){done(false);},4000);});window.__tfVideoFramePromises[pKey]=p;return p;}function __tfWarmWindow(k,startIdx,count,notifyFirst){var meta=window.TF_VIDEOS&&window.TF_VIDEOS[k];if(!meta||!meta.frames||!meta.frames.length)return Promise.resolve();var total=meta.frames.length;var lim=Math.min(total,Math.max(1,count||6));var ps=[];for(var o=0;o<lim;o++){var idx=(startIdx+o)%total;ps.push(__tfLoadFrame(k,idx,Boolean(notifyFirst&&o===0)));}return Promise.all(ps);}window.__tfIsSceneVideoReady=function(sceneId){return Boolean(window.__tfVideoReadyMap[String(sceneId)]);};window.__tfComputeVideoFrameIndex=function(sceneId,localTimeSec){var k=String(sceneId);var meta=window.TF_VIDEOS&&(window.TF_VIDEOS[k]||window.TF_VIDEOS[sceneId]);if(!meta||!meta.frames||!meta.frames.length)return -1;var fps=Number(meta.fps)||12;var t=(typeof localTimeSec==='number'&&isFinite(localTimeSec)&&localTimeSec>=0)?localTimeSec:0;return Math.floor((t*fps)%meta.frames.length);};window.__tfIsSceneVideoFrameReady=function(sceneId,localTimeSec){var k=String(sceneId);var idx=window.__tfComputeVideoFrameIndex(k,localTimeSec);if(idx<0)return true;var els=window.TF_VIDEO_ELEMENTS[k];var el=els&&els[idx];return Boolean(el&&el.naturalWidth>0&&el.naturalHeight>0);};window.__tfEnsureSceneVideoFrame=function(sceneId,localTimeSec){var k=String(sceneId);var meta=window.TF_VIDEOS&&(window.TF_VIDEOS[k]||window.TF_VIDEOS[sceneId]);if(!meta||!meta.frames||!meta.frames.length){window.__tfReleaseOtherSceneVideos(k);window.__tfVideoReadyMap[k]=true;return Promise.resolve();}window.__tfReleaseOtherSceneVideos(k);var idx=window.__tfComputeVideoFrameIndex(k,localTimeSec);if(idx<0)return Promise.resolve();var p=__tfLoadFrame(k,idx,true);__tfLoadFrame(k,(idx+1)%meta.frames.length,false);__tfLoadFrame(k,(idx+2)%meta.frames.length,false);return p.then(function(){window.__tfVideoReadyMap[k]=true;window.__tfVideosDecoded=true;});};window.__tfReleaseOtherSceneVideos=function(keepKey){var existingKeys=Object.keys(window.TF_VIDEO_ELEMENTS||{});for(var i=0;i<existingKeys.length;i++){var oldK=existingKeys[i];if(oldK!==keepKey){var oldArr=window.TF_VIDEO_ELEMENTS[oldK];if(Array.isArray(oldArr)){for(var j=0;j<oldArr.length;j++){var im=oldArr[j];if(im){try{im.onload=null;im.onerror=null;im.src='';}catch(_ce){}oldArr[j]=null;}}}delete window.TF_VIDEO_ELEMENTS[oldK];delete window.__tfVideoReadyMap[oldK];delete window.__tfVideoPromises[oldK];}}var lru=window.__tfVideoFrameLru;for(var r=lru.length-1;r>=0;r--){if(lru[r].k!==keepKey)lru.splice(r,1);}var fKeys=Object.keys(window.__tfVideoFramePromises||{});for(var f=0;f<fKeys.length;f++){if(fKeys[f].indexOf(keepKey+':')!==0)delete window.__tfVideoFramePromises[fKeys[f]];}window.__tfVideoOrder=keepKey?[keepKey]:[];};window.__tfPreloadSceneVideo=function(sceneId){var k=String(sceneId);var meta=window.TF_VIDEOS&&window.TF_VIDEOS[k];if(!meta||!meta.frames||!meta.frames.length){window.__tfReleaseOtherSceneVideos(k);window.__tfVideoReadyMap[k]=true;return Promise.resolve();}window.__tfReleaseOtherSceneVideos(k);if(window.__tfVideoPromises[k]){return window.__tfVideoPromises[k];}__tfEnsureArr(k,meta.frames.length);window.__tfVideoPromises[k]=__tfWarmWindow(k,0,INITIAL_PRELOAD_FRAMES,false).then(function(){if(window.TF_VIDEO_ELEMENTS[k]){window.__tfVideoReadyMap[k]=true;}window.__tfVideosDecoded=true;if(typeof window.__tfOnVideoReady==='function'){try{window.__tfOnVideoReady(k);}catch(_cbErr){}}});return window.__tfVideoPromises[k];};if(__vKeys.length>0){window.__tfPreloadSceneVideo(__vKeys[0]).then(function(){window.__tfVideosDecoded=true;});}window.drawTfHeroVideo=window.drawTfHeroVideo||function(ctx,sceneId,localTimeSec,x,y,w,h,mode){try{var k=String(sceneId);var meta=window.TF_VIDEOS&&(window.TF_VIDEOS[k]||window.TF_VIDEOS[sceneId]);if(!ctx||!meta||!meta.frames||meta.frames.length===0||w<=0||h<=0)return false;if(!window.TF_VIDEO_ELEMENTS[k]){window.__tfPreloadSceneVideo(k);}var els=window.TF_VIDEO_ELEMENTS[k]||[];var totalFrames=meta.frames.length;var fps=Number(meta.fps)||12;var t=(typeof localTimeSec==='number'&&isFinite(localTimeSec)&&localTimeSec>=0)?localTimeSec:0;var frameIndex=Math.floor((t*fps)%totalFrames);__tfWarmWindow(k,frameIndex,6,true);var el=els[frameIndex];if(!el||!el.naturalWidth||!el.naturalHeight){el=null;for(var offset=1;offset<totalFrames;offset++){var back=els[(frameIndex-offset+totalFrames)%totalFrames];if(back&&back.naturalWidth&&back.naturalHeight){el=back;break;}}if(!el){return false;}}else{__tfTouchLru(k,frameIndex);}var iw=el.naturalWidth,ih=el.naturalHeight;var targetRatio=w/h,srcRatio=iw/ih;var sx=0,sy=0,sw=iw,sh=ih;if(srcRatio>targetRatio){sw=ih*targetRatio;sx=(iw-sw)*0.5;}else{sh=iw/targetRatio;sy=(ih-sh)*0.5;}var m=String(mode||'').toLowerCase();ctx.save();ctx.imageSmoothingEnabled=true;try{ctx.imageSmoothingQuality='high';}catch(_iq){}ctx.beginPath();ctx.rect(x,y,w,h);ctx.clip();if(m==='cctv'){var jitterX=Math.round(Math.sin(frameIndex*12.9898)*1.5);var jitterY=Math.round(Math.cos(frameIndex*78.233)*1.0);ctx.filter='grayscale(100%) contrast(155%) brightness(88%)';ctx.drawImage(el,sx,sy,sw,sh,x+jitterX,y+jitterY,w,h);ctx.filter='none';ctx.fillStyle='rgba(0,0,0,0.22)';for(var sl=y;sl<y+h;sl+=4){ctx.fillRect(x,sl,w,1);}var gc=ctx.createRadialGradient(x+w*0.5,y+h*0.5,Math.min(w,h)*0.18,x+w*0.5,y+h*0.5,Math.max(w,h)*0.74);gc.addColorStop(0,'rgba(0,0,0,0.0)');gc.addColorStop(1,'rgba(0,0,0,0.58)');ctx.fillStyle=gc;ctx.fillRect(x,y,w,h);var mm=String(Math.floor(t/60)).padStart(2,'0');var ss=String(Math.floor(t)%60).padStart(2,'0');var ff=String(frameIndex%fps).padStart(2,'0');var ts='REC 00:'+mm+':'+ss+':'+ff;var boxW=Math.min(w-16,162);ctx.fillStyle='rgba(0,0,0,0.62)';ctx.fillRect(x+10+jitterX,y+10,boxW,22);ctx.fillStyle='#ef4444';ctx.beginPath();ctx.arc(x+20+jitterX,y+21,3.5,0,Math.PI*2);ctx.fill();ctx.fillStyle='#f8fafc';ctx.font='bold 12px monospace';ctx.textBaseline='middle';ctx.fillText(ts,x+28+jitterX,y+21);}else if(m==='noir'){ctx.filter='grayscale(100%) contrast(128%) brightness(86%)';ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);ctx.filter='none';var gn=ctx.createRadialGradient(x+w*0.5,y+h*0.48,Math.min(w,h)*0.18,x+w*0.5,y+h*0.5,Math.max(w,h)*0.74);gn.addColorStop(0,'rgba(0,0,0,0.0)');gn.addColorStop(1,'rgba(0,0,0,0.52)');ctx.fillStyle=gn;ctx.fillRect(x,y,w,h);}else{ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);}ctx.restore();return true;}catch(_e){try{ctx.restore();}catch(__e){}return false;}};})();</script>"""
        }

        fun buildTfMediaFilesBootstrapScript(vaultEntries: List<MediaVaultEntry> = emptyList()): String {
            val allMap = JSONObject()
            val imageMap = JSONObject()
            vaultEntries.forEach { entry ->
                val url = entry.webAssetUrl
                allMap.put(entry.fileName, url)
                if (entry.mediaType == SceneMediaType.IMAGE) {
                    imageMap.put(entry.fileName, url)
                }
            }
            val allJson = allMap.toString().replace("</", "<\\/")
            val imgJson = imageMap.toString().replace("</", "<\\/")
            return """<script id="tf-media-files-bootstrap">(function(){window.TF_MEDIA_FILES=Object.assign({},window.TF_MEDIA_FILES||{},$allJson);window.TF_MEDIA_IMAGE_URLS=Object.assign({},window.TF_MEDIA_IMAGE_URLS||{},$imgJson);window.TF_MEDIA_ELEMENTS=window.TF_MEDIA_ELEMENTS||{};var __mKeys=Object.keys(window.TF_MEDIA_IMAGE_URLS);var __mPromises=__mKeys.map(function(name){return new Promise(function(resolve){var url=window.TF_MEDIA_IMAGE_URLS[name];if(!url){resolve();return;}var settled=false;function done(){if(!settled){settled=true;resolve();}}var img=new Image();img.crossOrigin='anonymous';img.onload=function(){window.TF_MEDIA_ELEMENTS[name]=img;window.TF_MEDIA_ELEMENTS[name.toLowerCase()]=img;if(typeof img.decode==='function'){img.decode().then(done,done);}else{done();}};img.onerror=function(){done();};img.src=url;setTimeout(done,4000);});});window.__tfMediaFilesReadyPromise=Promise.all(__mPromises);window.drawTfMediaByName=window.drawTfMediaByName||function(ctx,fileName,x,y,w,h,mode){try{if(!ctx||!fileName||w<=0||h<=0)return false;var k=String(fileName).trim();var els=window.TF_MEDIA_ELEMENTS||{};var el=els[k]||els[k.toLowerCase()];if(!el){var clean=k.replace(/^.*tf_media\//i,'');el=els[clean]||els[clean.toLowerCase()];}if(!el||!el.naturalWidth||!el.naturalHeight)return false;var iw=el.naturalWidth,ih=el.naturalHeight;var targetRatio=w/h,srcRatio=iw/ih;var sx=0,sy=0,sw=iw,sh=ih;if(srcRatio>targetRatio){sw=ih*targetRatio;sx=(iw-sw)*0.5;}else{sh=iw/targetRatio;sy=(ih-sh)*0.5;}var m=String(mode||'').toLowerCase();ctx.save();ctx.beginPath();ctx.rect(x,y,w,h);ctx.clip();if(m==='noir'){ctx.filter='grayscale(100%) contrast(128%) brightness(86%)';}else if(m==='dossier'){ctx.filter='sepia(78%) contrast(112%) brightness(92%)';}ctx.drawImage(el,sx,sy,sw,sh,x,y,w,h);ctx.filter='none';ctx.restore();return true;}catch(_e){try{ctx.restore();}catch(__e){}return false;}};})();</script>"""
        }

        fun buildSetSceneTimingsScript(durationsSec: List<Double>): String {
            val formatted = durationsSec.joinToString(",") { sec ->
                String.format(java.util.Locale.US, "%.4f", sec.coerceAtLeast(0.05))
            }
            return "if(window.setSceneTimings){window.setSceneTimings([$formatted]);}"
        }

        fun buildSetAspectRatioScript(ratioKey: String): String {
            val safeRatio = ratioKey.trim().replace("'", "").replace("\"", "")
            return "if(typeof window.setAspectRatio==='function'){window.setAspectRatio('$safeRatio');}"
        }

        fun buildLoadEpisodeJsonScript(episodeJson: String): String {
            val quotedJson = JSONObject.quote(episodeJson)
            return "if(typeof window.loadEpisodeJSON==='function'){window.loadEpisodeJSON($quotedJson);}"
        }

        fun buildSeekToTimeScript(seconds: Double): String {
            val formattedSec = String.format(java.util.Locale.US, "%.2f", seconds.coerceAtLeast(0.0))
            return "if(typeof window.seekToTime==='function'){window.seekToTime($formattedSec);}"
        }

        fun wrapStatementWithErrorCapture(statement: String): String {
            return "(function(){try{$statement;return 'OK';}catch(e){return 'ERR:'+(e&&e.message?e.message:String(e));}})();"
        }

        fun decodeEvalJsResult(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "null" || trimmed == "undefined") return ""
            return runCatching {
                when (val parsed = JSONTokener(trimmed).nextValue()) {
                    is String -> parsed
                    else -> parsed?.toString().orEmpty()
                }
            }.getOrElse {
                trimmed.removeSurrounding("\"")
            }
        }

        /**
         * Prepares Custom HTML for offline asset loading via `loadDataWithBaseURL("file:///android_asset/", ...)`:
         * - Non-WebGL HTML is returned byte-for-byte untouched.
         * - Automatically injects `<script src="three.min.js"></script>` before `</head>` if the HTML
         *   references `THREE.` and does not already include `three.min.js`.
         * - When the HTML references `THREE.GLTFLoader` and does not already include `GLTFLoader.js`,
         *   injects `<script src="GLTFLoader.js"></script>` right AFTER `three.min.js` (injecting
         *   `three.min.js` too when needed).
         * - When the HTML references `TF_FONT_HELVETIKER_BOLD`, `THREE.Font`, or `TextGeometry` and
         *   does not already include `helvetiker_bold.typeface.js`, injects
         *   `<script src="helvetiker_bold.typeface.js"></script>` right AFTER `three.min.js` (and
         *   `GLTFLoader.js` if present).
         * - Injects the WebGL diagnostics & Safe 3D shim (`preserveDrawingBuffer=true`, context loss
         *   tracking, draw call/triangle stats, GPU info, and Tier 1/2 WebGL1/safe options).
         */
        fun prepareHtmlForWebView(
            htmlDocument: String,
            safe3dTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD,
            sceneImagesDataUrls: Map<Int, String> = emptyMap(),
            sceneVideos: Map<Int, SceneVideoClipManifest> = emptyMap(),
            vaultEntries: List<MediaVaultEntry> = emptyList()
        ): String {
            val trimmed = htmlDocument.trim()
            if (trimmed.isEmpty()) return htmlDocument

            val referencesGltfLoader = htmlDocument.contains("THREE.GLTFLoader")
            val referencesTfFont = htmlDocument.contains("TF_FONT_HELVETIKER_BOLD") ||
                htmlDocument.contains("THREE.Font") ||
                htmlDocument.contains("THREE.TextGeometry") ||
                htmlDocument.contains("THREE.TextBufferGeometry") ||
                BARE_TEXT_GEOMETRY_REGEX.containsMatchIn(htmlDocument)
            val referencesThree = htmlDocument.contains("THREE.") || referencesGltfLoader || referencesTfFont
            val hasThreeScript = htmlDocument.contains("three.min.js", ignoreCase = true)
            val hasGltfLoaderScript = htmlDocument.contains("GLTFLoader.js", ignoreCase = true)
            val hasFontScript = htmlDocument.contains("helvetiker_bold.typeface.js", ignoreCase = true)
            val needsGltfInjection = referencesGltfLoader && !hasGltfLoaderScript
            val needsFontInjection = referencesTfFont && !hasFontScript
            val usesWebGl = Safe3dSupport.isWebGlHtml(htmlDocument)
            val hasWebGlShim = htmlDocument.contains("__tfWebGlPatched")

            val referencesTfImages = sceneImagesDataUrls.isNotEmpty() ||
                htmlDocument.contains("drawTfHeroImage") ||
                htmlDocument.contains("TF_IMAGES") ||
                htmlDocument.contains("TF_IMAGE_ELEMENTS") ||
                htmlDocument.contains("imageQuery")
            val hasTfImagesBootstrap = htmlDocument.contains("tf-images-bootstrap")

            val referencesTfVideos = sceneVideos.isNotEmpty() ||
                htmlDocument.contains("drawTfHeroVideo") ||
                htmlDocument.contains("TF_VIDEOS") ||
                htmlDocument.contains("TF_VIDEO_ELEMENTS") ||
                htmlDocument.contains("videoQuery")
            val hasTfVideosBootstrap = htmlDocument.contains("tf-videos-bootstrap")

            val referencesTfMediaFiles = htmlDocument.contains("TF_MEDIA_FILES") ||
                htmlDocument.contains("drawTfMediaByName")
            val hasTfMediaFilesBootstrap = htmlDocument.contains("tf-media-files-bootstrap")

            val threeTagMatchForExistingScript = if (hasThreeScript && (needsGltfInjection || needsFontInjection)) {
                THREE_SCRIPT_TAG_REGEX.find(htmlDocument)
            } else {
                null
            }

            val headInjections = buildString {
                if (referencesTfMediaFiles && !hasTfMediaFilesBootstrap) {
                    append(buildTfMediaFilesBootstrapScript(vaultEntries))
                    append('\n')
                }
                if (referencesTfVideos && !hasTfVideosBootstrap) {
                    append(buildTfVideosBootstrapScript(sceneVideos))
                    append('\n')
                }
                if (referencesTfImages && !hasTfImagesBootstrap) {
                    append(buildTfImagesBootstrapScript(sceneImagesDataUrls))
                    append('\n')
                }
                if (usesWebGl && !hasWebGlShim) {
                    append(buildWebGlShim(safe3dTier))
                    append('\n')
                }
                if (referencesThree && !hasThreeScript) {
                    append(THREE_JS_SCRIPT_TAG)
                    append('\n')
                    if (needsGltfInjection) {
                        append(GLTF_LOADER_SCRIPT_TAG)
                        append('\n')
                    }
                    if (needsFontInjection) {
                        append(HELVETIKER_FONT_SCRIPT_TAG)
                        append('\n')
                    }
                } else if (threeTagMatchForExistingScript == null) {
                    if (needsGltfInjection) {
                        append(GLTF_LOADER_SCRIPT_TAG)
                        append('\n')
                    }
                    if (needsFontInjection) {
                        append(HELVETIKER_FONT_SCRIPT_TAG)
                        append('\n')
                    }
                }
            }

            var result = htmlDocument
            if (headInjections.isNotEmpty()) {
                val closeHeadIdx = result.indexOf("</head>", ignoreCase = true)
                result = if (closeHeadIdx >= 0) {
                    result.substring(0, closeHeadIdx) +
                        headInjections +
                        result.substring(closeHeadIdx)
                } else {
                    val bodyOpenIdx = result.indexOf("<body", ignoreCase = true)
                    if (bodyOpenIdx >= 0) {
                        result.substring(0, bodyOpenIdx) +
                            "<head>\n$headInjections</head>\n" +
                            result.substring(bodyOpenIdx)
                    } else {
                        "$headInjections$result"
                    }
                }
            }

            if (hasThreeScript && (needsGltfInjection || needsFontInjection) && threeTagMatchForExistingScript != null) {
                val matchInResult = THREE_SCRIPT_TAG_REGEX.find(result)
                if (matchInResult != null) {
                    val afterThree = buildString {
                        if (needsGltfInjection) {
                            append('\n')
                            append(GLTF_LOADER_SCRIPT_TAG)
                        }
                        if (needsFontInjection) {
                            append('\n')
                            append(HELVETIKER_FONT_SCRIPT_TAG)
                        }
                    }
                    val insertPos = matchInResult.range.last + 1
                    result = result.substring(0, insertPos) +
                        afterThree +
                        result.substring(insertPos)
                }
            }

            return result
        }

        fun ensureSlowWholeDocumentDrawEnabled() {
            if (!slowWholeDocEnabled) {
                runCatching { WebView.enableSlowWholeDocumentDraw() }
                slowWholeDocEnabled = true
            }
        }

        @SuppressLint("SetJavaScriptEnabled")
        suspend fun create(
            context: Context,
            htmlDocument: String,
            width: Int = 1080,
            height: Int = 1920,
            sceneDurationsSec: List<Double> = emptyList(),
            aspectRatioKey: String = "",
            episodeJson: String = "",
            safe3dTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD,
            sceneImagesDataUrls: Map<Int, String> = emptyMap(),
            sceneVideos: Map<Int, SceneVideoClipManifest> = emptyMap(),
            sceneTimeSpans: List<Triple<Int, Double, Double>> = emptyList(),
            vaultEntries: List<MediaVaultEntry> = emptyList()
        ): WebViewFrameRenderer = withContext(Dispatchers.Main.immediate) {
            ensureSlowWholeDocumentDrawEnabled()

            val isWebGl = Safe3dSupport.isWebGlHtml(htmlDocument)
            val renderer = WebViewFrameRenderer(width, height).apply {
                this.appContext = context.applicationContext
                this.rawHtmlDocument = htmlDocument
                this.initSceneDurationsSec = sceneDurationsSec
                this.initAspectRatioKey = aspectRatioKey
                this.initEpisodeJson = episodeJson
                this.safe3dTier = safe3dTier
                this.isWebGlDoc = isWebGl
                this.initSceneImagesDataUrls = sceneImagesDataUrls
                this.initSceneVideos = sceneVideos
                this.initSceneTimeSpans = sceneTimeSpans
                this.initVaultEntries = vaultEntries
            }
            renderer.initializeOnMain(
                context = context,
                htmlDocument = htmlDocument,
                sceneDurationsSec = sceneDurationsSec,
                aspectRatioKey = aspectRatioKey,
                episodeJson = episodeJson,
                safe3dTier = safe3dTier,
                sceneImagesDataUrls = sceneImagesDataUrls,
                sceneVideos = sceneVideos,
                vaultEntries = vaultEntries
            )
            renderer
        }
    }

    private var appContext: Context? = null
    private var rawHtmlDocument: String = ""
    private var initSceneDurationsSec: List<Double> = emptyList()
    private var initAspectRatioKey: String = ""
    private var initEpisodeJson: String = ""
    private var initSceneImagesDataUrls: Map<Int, String> = emptyMap()
    private var initSceneVideos: Map<Int, SceneVideoClipManifest> = emptyMap()
    private var initSceneTimeSpans: List<Triple<Int, Double, Double>> = emptyList()
    private var initVaultEntries: List<MediaVaultEntry> = emptyList()
    var safe3dTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD
        private set
    var isWebGlDoc: Boolean = false
        private set

    private var contextLossRecoveriesUsed = 0
    private var consecutivePixelCopyFailures = 0

    private var webView: WebView? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var presentation: Presentation? = null
    private var useHardwarePresentation: Boolean = false
    @Volatile
    private var rendererCrashed: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val pendingRafLatches = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val jsErrorLock = Any()
    private val recentJsErrors = ArrayDeque<String>(MAX_RECENT_JS_ERRORS)

    fun recordJsError(message: String) {
        val rawClean = message.replace('\n', ' ').trim()
        if (rawClean.isEmpty()) return
        val guided = Safe3dSupport.detectThreeJsRuntimeErrorGuidance(rawClean) ?: rawClean
        synchronized(jsErrorLock) {
            if (recentJsErrors.size >= MAX_RECENT_JS_ERRORS) {
                recentJsErrors.removeFirst()
            }
            recentJsErrors.addLast(guided)
        }
        Log.w(TAG, guided)
        DiagnosticLogBuffer.record("WEBVIEW_JS", guided, isError = true)
    }

    fun getRecentJsErrors(): List<String> = synchronized(jsErrorLock) {
        recentJsErrors.toList()
    }

    private inner class RafJsBridge {
        @JavascriptInterface
        fun onRafDone(token: String) {
            pendingRafLatches.remove(token)?.complete(Unit)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun initializeOnMain(
        context: Context,
        htmlDocument: String,
        sceneDurationsSec: List<Double> = emptyList(),
        aspectRatioKey: String = "",
        episodeJson: String = "",
        safe3dTier: Safe3dTier = Safe3dTier.TIER_0_STANDARD,
        sceneImagesDataUrls: Map<Int, String> = emptyMap(),
        sceneVideos: Map<Int, SceneVideoClipManifest> = emptyMap(),
        vaultEntries: List<MediaVaultEntry> = emptyList()
    ) {
        val pageFinished = CompletableDeferred<Unit>()
        val preparedHtml = prepareHtmlForWebView(htmlDocument, safe3dTier, sceneImagesDataUrls, sceneVideos, vaultEntries)

        // Create hardware-accelerated offscreen VirtualDisplay + Presentation surface
        val displayContext: Context = tryCreateHardwarePresentationContext(context) ?: context

        val wv = WebView(displayContext).apply {
            setBackgroundColor(Color.BLACK)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setInitialScale(100)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = false
                allowFileAccess = true
                allowContentAccess = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_NO_CACHE
                builtInZoomControls = false
                displayZoomControls = false
            }
            addJavascriptInterface(RafJsBridge(), "__tfBridge")
            layoutParams = ViewGroup.LayoutParams(width, height)
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null) {
                        val level = consoleMessage.messageLevel()
                        val msg = consoleMessage.message().orEmpty()
                        if (level == ConsoleMessage.MessageLevel.ERROR ||
                            msg.contains("Uncaught", ignoreCase = true) ||
                            msg.contains("TypeError", ignoreCase = true) ||
                            msg.contains("ReferenceError", ignoreCase = true) ||
                            msg.contains("SyntaxError", ignoreCase = true) ||
                            (level == ConsoleMessage.MessageLevel.WARNING &&
                                (msg.contains("GLTFLoader", ignoreCase = true) ||
                                    msg.contains("tf-asset", ignoreCase = true)))
                        ) {
                            recordJsError("Console(L${consoleMessage.lineNumber()}): $msg")
                        }
                    }
                    return super.onConsoleMessage(consoleMessage)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean = true

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    return GlbAssetRepository.interceptWebViewRequest(context, request)
                        ?: MediaVaultRepository.interceptWebViewRequest(context, request)
                        ?: ImageAssetRepository.interceptWebViewRequest(context, request)
                        ?: VideoClipRepository.interceptWebViewRequest(context, request)
                        ?: super.shouldInterceptRequest(view, request)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (!pageFinished.isCompleted) {
                        pageFinished.complete(Unit)
                    }
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    val didCrash = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        detail?.didCrash() == true
                    } else {
                        true
                    }
                    rendererCrashed = true
                    recordJsError("WebView renderer process gone (didCrash=$didCrash)")
                    Log.e(TAG, "Offscreen WebView renderer process gone (didCrash=$didCrash)")
                    if (!pageFinished.isCompleted) {
                        pageFinished.complete(Unit)
                    }
                    pendingRafLatches.values.forEach { it.cancel() }
                    pendingRafLatches.clear()
                    runCatching {
                        (view?.parent as? ViewGroup)?.removeView(view)
                        view?.stopLoading()
                        view?.destroy()
                    }
                    if (webView === view) {
                        webView = null
                    }
                    tearDownHardwarePresentation()
                    return true
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching {
                    setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                }
            }
        }
        webView = wv

        if (useHardwarePresentation && presentation != null) {
            wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            runCatching {
                presentation?.setContentView(wv)
                presentation?.show()
            }.onFailure { err ->
                Log.e(TAG, "Failed to attach/show hardware Presentation surface: ${err.message}", err)
            }
        } else {
            Log.w(TAG, "Hardware Presentation unavailable (API=${Build.VERSION.SDK_INT}); using default layer")
            wv.setLayerType(View.LAYER_TYPE_NONE, null)
        }

        layoutWebView(wv)
        wv.loadDataWithBaseURL(ASSET_BASE_URL, preparedHtml, "text/html", "UTF-8", null)

        withTimeoutOrNull(12_000L) {
            pageFinished.await()
        }
        if (rendererCrashed) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView bago magsimula ang pag-render."
            )
        }
        layoutWebView(wv)
        awaitReadyFlag(wv)
        if (rendererCrashed) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView habang hinihintay ang storyboard."
            )
        }
        if (sceneImagesDataUrls.isNotEmpty()) {
            awaitDecodedImagesIfPresent(wv)
        }
        if (sceneVideos.isNotEmpty()) {
            awaitInitialVideoFramesIfPresent(wv)
        }
        if (episodeJson.isNotBlank()) {
            evaluateLoadEpisodeJsonOnWebView(wv, episodeJson)
        }
        if (aspectRatioKey.isNotBlank()) {
            evaluateAspectRatioOnWebView(wv, aspectRatioKey)
        }
        if (sceneDurationsSec.isNotEmpty()) {
            evaluateSceneTimingsOnWebView(wv, sceneDurationsSec)
        }
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun loadEpisodeJson(episodeJson: String) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (episodeJson.isBlank()) return@withContext
        evaluateLoadEpisodeJsonOnWebView(wv, episodeJson)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun setAspectRatio(ratioKey: String) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (ratioKey.isBlank()) return@withContext
        evaluateAspectRatioOnWebView(wv, ratioKey)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    suspend fun setSceneTimings(durationsSec: List<Double>) = withContext(Dispatchers.Main.immediate) {
        val wv = webView ?: return@withContext
        if (durationsSec.isEmpty()) return@withContext
        evaluateSceneTimingsOnWebView(wv, durationsSec)
        wv.invalidate()
        awaitNextAnimationFrame(wv)
        awaitVisualCommit(wv)
    }

    private suspend fun evaluateJsCapturingErrors(wv: WebView, label: String, js: String): String {
        if (rendererCrashed || webView !== wv) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView renderer habang nag-e-execute ng $label."
            )
        }
        val raw = withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript(js) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        }
        if (rendererCrashed) {
            throw WebViewRenderProcessGoneException(
                timeSec = 0.0,
                recentErrors = getRecentJsErrors(),
                message = "Nag-crash ang WebView renderer habang nag-e-execute ng $label."
            )
        }
        if (raw == null) {
            return "ERR:TIMEOUT"
        }
        val decoded = decodeEvalJsResult(raw)
        if (decoded.startsWith("ERR:")) {
            recordJsError("$label -> ${decoded.removePrefix("ERR:")}")
        }
        return decoded
    }

    private suspend fun evaluateLoadEpisodeJsonOnWebView(wv: WebView, episodeJson: String) {
        val js = wrapStatementWithErrorCapture(buildLoadEpisodeJsonScript(episodeJson))
        evaluateJsCapturingErrors(wv, "loadEpisodeJSON", js)
    }

    private suspend fun evaluateAspectRatioOnWebView(wv: WebView, ratioKey: String) {
        val js = wrapStatementWithErrorCapture(buildSetAspectRatioScript(ratioKey))
        evaluateJsCapturingErrors(wv, "setAspectRatio", js)
    }

    private suspend fun evaluateSceneTimingsOnWebView(wv: WebView, durationsSec: List<Double>) {
        val js = wrapStatementWithErrorCapture(buildSetSceneTimingsScript(durationsSec))
        evaluateJsCapturingErrors(wv, "setSceneTimings", js)
    }

    private fun tryCreateHardwarePresentationContext(context: Context): Context? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        return runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                ?: return null
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3).apply {
                setOnImageAvailableListener({ r ->
                    runCatching { r.acquireLatestImage()?.close() }
                }, mainHandler)
            }
            val vd = dm.createVirtualDisplay(
                "ToonForgeOffscreenWeb",
                width,
                height,
                160,
                reader.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            )
            val displayCtx = context.createDisplayContext(vd.display)
            val pres = Presentation(displayCtx, vd.display)
            imageReader = reader
            virtualDisplay = vd
            presentation = pres
            useHardwarePresentation = true
            displayCtx
        }.getOrElse { err ->
            Log.e(TAG, "Failed to create VirtualDisplay/Presentation for hardware WebGL: ${err.message}", err)
            tearDownHardwarePresentation()
            null
        }
    }

    private fun tearDownHardwarePresentation() {
        useHardwarePresentation = false
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
    }

    private fun layoutWebView(wv: WebView) {
        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        wv.measure(wSpec, hSpec)
        wv.layout(0, 0, width, height)
    }

    private suspend fun evalBooleanExpr(wv: WebView, expr: String): Boolean {
        return withTimeoutOrNull(800L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                wv.evaluateJavascript(expr) { raw ->
                    if (cont.isActive) cont.resume(raw == "true")
                }
            }
        } ?: false
    }

    private suspend fun awaitReadyFlag(wv: WebView) {
        val hasGlbAssets = rawHtmlDocument.contains(".glb", ignoreCase = true)
        awaitReadyFlagWithEvaluator(
            shouldAbort = { rendererCrashed || webView !== wv },
            evalIsReadyStrictlyFalse = { evalBooleanExpr(wv, "window.__toonforgeReady === false") },
            evalIsReadyStrictlyTrue = { evalBooleanExpr(wv, "window.__toonforgeReady === true") },
            evalFallbackReady = {
                evalBooleanExpr(
                    wv,
                    "Boolean(window.__toonforgeReady) || (document.readyState === 'complete' && (typeof window.seekToTime === 'function' || (document.body && document.body.children.length > 0)))"
                )
            },
            hasGlbAssets = hasGlbAssets,
            onAsyncModelReady = {
                DiagnosticLogBuffer.record("TF_ASSET", "Async 3D models ready (window.__toonforgeReady === true)")
            },
            onAsyncModelTimeout = {
                val errSuffix = getRecentJsErrors().takeLast(2).joinToString("; ")
                val detail = if (errSuffix.isNotBlank()) " | JS: $errSuffix" else ""
                DiagnosticLogBuffer.record("TF_ASSET", "$MODEL_LOAD_TIMEOUT_MESSAGE$detail", isError = true)
            }
        )
    }

    private suspend fun awaitDecodedImagesIfPresent(wv: WebView) {
        val maxPolls = 200 // up to 6s max, never throws model-load timeout
        for (poll in 0..maxPolls) {
            if (rendererCrashed || webView !== wv) return
            val decoded = evalBooleanExpr(wv, "window.__tfImagesDecoded === true")
            if (decoded) {
                DiagnosticLogBuffer.record("TF_IMG", "Pre-decoded hero/B-roll images in WebView")
                return
            }
            if (poll < maxPolls) {
                kotlinx.coroutines.delay(30L)
            }
        }
        DiagnosticLogBuffer.record("TF_IMG", "Timed out waiting for img.decode(); proceeding with render")
    }

    private suspend fun awaitInitialVideoFramesIfPresent(wv: WebView) {
        val maxPolls = 266 // up to ~8s max, never throws model-load timeout
        for (poll in 0..maxPolls) {
            if (rendererCrashed || webView !== wv) return
            val decoded = evalBooleanExpr(wv, "window.__tfVideosDecoded === true")
            if (decoded) {
                DiagnosticLogBuffer.record("TF_VID", "Pre-decoded initial scene video frames in WebView")
                return
            }
            if (poll < maxPolls) {
                kotlinx.coroutines.delay(30L)
            }
        }
        DiagnosticLogBuffer.record("TF_VID", "Timed out waiting for initial video frame decode; proceeding with render")
    }

    private fun findActiveVideoSceneSpan(seconds: Double): Pair<Int, Double>? {
        if (initSceneVideos.isEmpty()) return null
        if (initSceneTimeSpans.isNotEmpty()) {
            for ((sceneId, startSec, endSec) in initSceneTimeSpans) {
                if (seconds >= startSec - 1e-4 && seconds < endSec) {
                    return sceneId to (seconds - startSec).coerceAtLeast(0.0)
                }
            }
            val last = initSceneTimeSpans.lastOrNull()
            if (last != null) {
                return last.first to (seconds - last.second).coerceAtLeast(0.0)
            }
        }
        val firstId = initSceneVideos.keys.firstOrNull() ?: return null
        return firstId to seconds.coerceAtLeast(0.0)
    }

    private suspend fun ensureSceneVideoFrameReadyOnMain(
        wv: WebView,
        sceneId: Int,
        localTimeSec: Double
    ) {
        if (rendererCrashed || webView !== wv) return
        val tStr = String.format(java.util.Locale.US, "%.4f", localTimeSec.coerceAtLeast(0.0))
        val frameReady = evalBooleanExpr(
            wv,
            "Boolean(window.__tfIsSceneVideoFrameReady && window.__tfIsSceneVideoFrameReady($sceneId,$tStr))"
        )
        if (frameReady) return

        wv.evaluateJavascript(
            "if(typeof window.__tfEnsureSceneVideoFrame==='function'){window.__tfEnsureSceneVideoFrame($sceneId,$tStr);}else if(typeof window.__tfPreloadSceneVideo==='function'){window.__tfPreloadSceneVideo($sceneId);}",
            null
        )
        val maxPolls = 400 // up to 6s per frame decode, never throws model-load timeout
        for (poll in 0..maxPolls) {
            if (rendererCrashed || webView !== wv) return
            val ready = evalBooleanExpr(
                wv,
                "Boolean(window.__tfIsSceneVideoFrameReady && window.__tfIsSceneVideoFrameReady($sceneId,$tStr))"
            )
            if (ready) return
            if (poll < maxPolls) {
                kotlinx.coroutines.delay(15L)
            }
        }
        DiagnosticLogBuffer.record("TF_VID", "Timed out preloading video frame for Scene $sceneId at local t=${tStr}s; continuing")
    }

    private suspend fun awaitNextAnimationFrame(wv: WebView) {
        if (rendererCrashed || webView !== wv) return
        val token = "raf_${requestCounter.getAndIncrement()}"
        val latch = CompletableDeferred<Unit>()
        pendingRafLatches[token] = latch
        wv.evaluateJavascript(
            "(function(){requestAnimationFrame(function(){if(window.__tfBridge&&window.__tfBridge.onRafDone){window.__tfBridge.onRafDone('$token');}});})();",
            null
        )
        withTimeoutOrNull(450L) {
            latch.await()
        }
        pendingRafLatches.remove(token)
    }

    private suspend fun seekAndAwaitAnimationFrame(
        wv: WebView,
        seconds: Double,
        formattedSec: String
    ) {
        val token = "raf_${requestCounter.getAndIncrement()}"
        val latch = CompletableDeferred<Unit>()
        pendingRafLatches[token] = latch
        val js = "(function(){" +
            "try{" +
            "if(typeof window.seekToTime!=='function'){return 'ERR:MISSING_SEEK';}" +
            "window.seekToTime($formattedSec);" +
            "}catch(e){" +
            "return 'ERR:THROW:'+(e&&e.message?e.message:String(e));" +
            "}" +
            "requestAnimationFrame(function(){" +
            "if(window.__tfBridge&&window.__tfBridge.onRafDone){window.__tfBridge.onRafDone('$token');}" +
            "});" +
            "return 'OK';" +
            "})();"

        val evalResult = evaluateJsCapturingErrors(wv, "seekToTime($formattedSec)", js)
        if (evalResult == "ERR:MISSING_SEEK") {
            pendingRafLatches.remove(token)
            val errMsg = "Walang window.seekToTime function sa HTML (t=${formattedSec}s)."
            recordJsError(errMsg)
            throw WebViewJsException(
                timeSec = seconds,
                jsError = "window.seekToTime is not defined",
                recentErrors = getRecentJsErrors(),
                message = errMsg
            )
        }
        if (evalResult.startsWith("ERR:THROW:")) {
            pendingRafLatches.remove(token)
            val rawJsErr = evalResult.removePrefix("ERR:THROW:").ifBlank { "Unknown JavaScript exception" }
            val jsErr = Safe3dSupport.detectThreeJsRuntimeErrorGuidance(rawJsErr) ?: rawJsErr
            val errMsg = "May JS error sa window.seekToTime sa t=${formattedSec}s: $jsErr"
            recordJsError(errMsg)
            throw WebViewJsException(
                timeSec = seconds,
                jsError = jsErr,
                recentErrors = getRecentJsErrors(),
                message = errMsg
            )
        }

        withTimeoutOrNull(450L) {
            latch.await()
        }
        pendingRafLatches.remove(token)
    }

    suspend fun queryGpuInfo(): WebGlGpuInfo = withContext(Dispatchers.Main.immediate) {
        val wv = webView
        if (rendererCrashed || wv == null) return@withContext WebGlGpuInfo()
        val raw = withTimeoutOrNull(1200L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript(
                    "(function(){try{return JSON.stringify(window.__tfGpuInfo?window.__tfGpuInfo():{hasContext:false});}catch(e){return JSON.stringify({hasContext:false});}})();"
                ) { v -> if (cont.isActive) cont.resume(v) }
            }
        } ?: return@withContext WebGlGpuInfo()
        val decoded = decodeEvalJsResult(raw)
        if (decoded.isBlank()) return@withContext WebGlGpuInfo()
        runCatching {
            val obj = JSONObject(decoded)
            WebGlGpuInfo(
                hasContext = obj.optBoolean("hasContext", false),
                renderer = obj.optString("renderer", ""),
                vendor = obj.optString("vendor", ""),
                version = obj.optString("version", ""),
                maxTextureSize = obj.optInt("maxTextureSize", 0),
                drawingBufferWidth = obj.optInt("drawingBufferWidth", 0),
                drawingBufferHeight = obj.optInt("drawingBufferHeight", 0),
                contextLost = obj.optBoolean("contextLost", false)
            )
        }.getOrDefault(WebGlGpuInfo())
    }

    suspend fun queryAndResetStats(): WebGlStatsSnapshot = withContext(Dispatchers.Main.immediate) {
        val wv = webView
        if (rendererCrashed || wv == null) return@withContext WebGlStatsSnapshot()
        val raw = withTimeoutOrNull(1200L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript(
                    "(function(){try{var s=window.__tfStats||{drawCalls:0,triangles:0};var out={drawCalls:Number(s.drawCalls)||0,triangles:Number(s.triangles)||0};if(window.__tfResetStats)window.__tfResetStats();return JSON.stringify(out);}catch(e){return '{}';}})();"
                ) { v -> if (cont.isActive) cont.resume(v) }
            }
        } ?: return@withContext WebGlStatsSnapshot()
        val decoded = decodeEvalJsResult(raw)
        if (decoded.isBlank()) return@withContext WebGlStatsSnapshot()
        runCatching {
            val obj = JSONObject(decoded)
            WebGlStatsSnapshot(
                drawCalls = obj.optLong("drawCalls", 0L),
                triangles = obj.optLong("triangles", 0L)
            )
        }.getOrDefault(WebGlStatsSnapshot())
    }

    private suspend fun isWebGlContextLostOnMain(wv: WebView): Boolean {
        if (rendererCrashed || webView !== wv) return false
        val raw = withTimeoutOrNull(800L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript("Boolean(window.__tfGlLost)") { v ->
                    if (cont.isActive) cont.resume(v)
                }
            }
        } ?: return false
        return raw == "true"
    }

    /**
     * Requirement 6: Warm up shader compilation by seeking & rendering t=0 and mid-timeline twice each,
     * discarding the warm-up frames.
     */
    suspend fun warmUpWebGl(midTimeSec: Double) = withContext(Dispatchers.Main.immediate) {
        if (!isWebGlDoc || rendererCrashed) return@withContext
        val wv = webView ?: return@withContext
        val warmupBitmap = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            val targets = listOf(0.0, 0.0, midTimeSec.coerceAtLeast(0.1), midTimeSec.coerceAtLeast(0.1))
            for (t in targets) {
                currentCoroutineContext().ensureActive()
                if (rendererCrashed || webView !== wv) break
                withTimeoutOrNull(Safe3dSupport.WEBGL_FIRST_FRAME_TIMEOUT_MS) {
                    attemptRenderFrameOnMain(wv, t, warmupBitmap)
                }
            }
            if (rendererCrashed) {
                throw WebViewRenderProcessGoneException(
                    timeSec = 0.0,
                    recentErrors = getRecentJsErrors(),
                    message = "Nag-crash ang WebView renderer habang nagwa-warm up ng WebGL."
                )
            }
            queryAndResetStats()
            DiagnosticLogBuffer.record(
                "3D_WARMUP",
                "Completed WebGL shader warm-up (t=0 & t=${String.format(java.util.Locale.US, "%.2f", midTimeSec)}s x2, tier=${safe3dTier.shortLabel})"
            )
        } finally {
            runCatching { if (!warmupBitmap.isRecycled) warmupBitmap.recycle() }
        }
    }

    private suspend fun reloadAndReapplyHooksOnMain(timeSec: Double): WebView {
        val ctx = appContext ?: throw WebViewWebGlFailureException(
            timeSec = timeSec,
            recentErrors = getRecentJsErrors(),
            contextLost = true,
            message = "Nawala ang WebGL context at walang Context para mag-reload."
        )
        pendingRafLatches.values.forEach { it.cancel() }
        pendingRafLatches.clear()
        val oldWv = webView
        webView = null
        if (oldWv != null) {
            runCatching {
                (oldWv.parent as? ViewGroup)?.removeView(oldWv)
                oldWv.stopLoading()
                oldWv.destroy()
            }
        }
        tearDownHardwarePresentation()
        rendererCrashed = false
        initializeOnMain(
            context = ctx,
            htmlDocument = rawHtmlDocument,
            sceneDurationsSec = initSceneDurationsSec,
            aspectRatioKey = initAspectRatioKey,
            episodeJson = initEpisodeJson,
            safe3dTier = safe3dTier,
            sceneImagesDataUrls = initSceneImagesDataUrls,
            sceneVideos = initSceneVideos,
            vaultEntries = initVaultEntries
        )
        return webView ?: throw WebViewWebGlFailureException(
            timeSec = timeSec,
            recentErrors = getRecentJsErrors(),
            contextLost = true,
            message = "Nabigo ang pag-recover ng WebGL context matapos i-reload."
        )
    }

    suspend fun renderFrameAt(
        seconds: Double,
        targetBitmap: Bitmap,
        isFirstCapturedFrame: Boolean = false
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            currentCoroutineContext().ensureActive()
            val formattedSec = String.format(java.util.Locale.US, "%.2f", seconds.coerceAtLeast(0.0))
            if (rendererCrashed || webView == null) {
                throw WebViewRenderProcessGoneException(
                    timeSec = seconds,
                    recentErrors = getRecentJsErrors(),
                    message = "Nag-crash ang WebView renderer habang nagre-render sa t=${formattedSec}s."
                )
            }

            val timeoutMs = if (isWebGlDoc && isFirstCapturedFrame) {
                Safe3dSupport.WEBGL_FIRST_FRAME_TIMEOUT_MS
            } else {
                PER_FRAME_TIMEOUT_MS
            }

            var lastAttemptTimedOut = false
            for (attempt in 1..2) {
                currentCoroutineContext().ensureActive()
                var wv = webView ?: throw WebViewRenderProcessGoneException(
                    timeSec = seconds,
                    recentErrors = getRecentJsErrors(),
                    message = "Nawala ang WebView renderer habang nagre-render sa t=${formattedSec}s."
                )

                // Check WebGL context loss BEFORE capture (Requirement 6)
                if (isWebGlDoc && isWebGlContextLostOnMain(wv)) {
                    if (contextLossRecoveriesUsed >= Safe3dSupport.MAX_WEBGL_CONTEXT_RECOVERIES) {
                        throw WebViewWebGlFailureException(
                            timeSec = seconds,
                            recentErrors = getRecentJsErrors(),
                            contextLost = true,
                            message = "Paulit-ulit na nawala ang WebGL context (${contextLossRecoveriesUsed}x recovery limit) sa t=${formattedSec}s."
                        )
                    }
                    contextLossRecoveriesUsed++
                    val note = "WebGL context lost sa t=${formattedSec}s — reloading WebView (recovery $contextLossRecoveriesUsed/${Safe3dSupport.MAX_WEBGL_CONTEXT_RECOVERIES})"
                    recordJsError(note)
                    DiagnosticLogBuffer.record("3D_RECOVERY", note, isError = true)
                    wv = reloadAndReapplyHooksOnMain(seconds)
                }

                val result = withTimeoutOrNull(timeoutMs) {
                    attemptRenderFrameOnMain(wv, seconds, targetBitmap)
                }

                if (rendererCrashed) {
                    throw WebViewRenderProcessGoneException(
                        timeSec = seconds,
                        recentErrors = getRecentJsErrors(),
                        message = "Nag-crash ang WebView renderer process sa t=${formattedSec}s."
                    )
                }

                // Check if WebGL context became lost during this frame
                if (isWebGlDoc && isWebGlContextLostOnMain(wv)) {
                    if (contextLossRecoveriesUsed >= Safe3dSupport.MAX_WEBGL_CONTEXT_RECOVERIES) {
                        throw WebViewWebGlFailureException(
                            timeSec = seconds,
                            recentErrors = getRecentJsErrors(),
                            contextLost = true,
                            message = "Nawala ang WebGL context sa t=${formattedSec}s kahit naka-2 recoveries na."
                        )
                    }
                    contextLossRecoveriesUsed++
                    val note = "WebGL context lost during capture sa t=${formattedSec}s — reloading (recovery $contextLossRecoveriesUsed/${Safe3dSupport.MAX_WEBGL_CONTEXT_RECOVERIES})"
                    recordJsError(note)
                    DiagnosticLogBuffer.record("3D_RECOVERY", note, isError = true)
                    reloadAndReapplyHooksOnMain(seconds)
                    continue
                }

                if (result == true) {
                    consecutivePixelCopyFailures = 0
                    return@withContext true
                }

                lastAttemptTimedOut = (result == null)
                if (attempt == 1) {
                    val note = if (lastAttemptTimedOut) {
                        "Nag-timeout ang frame (>${timeoutMs / 1000}s) sa t=${formattedSec}s; nag-retry ulit..."
                    } else {
                        "Nabigo ang frame capture sa t=${formattedSec}s; nag-retry ulit..."
                    }
                    recordJsError(note)
                    runCatching { wv.invalidate() }
                }
            }

            val recent = getRecentJsErrors()
            val rawErr = recent.lastOrNull().orEmpty()
            val guided = Safe3dSupport.detectThreeJsRuntimeErrorGuidance(rawErr)
            if (guided != null) {
                throw WebViewJsException(
                    timeSec = seconds,
                    jsError = guided,
                    recentErrors = recent,
                    message = guided
                )
            }

            if (isWebGlDoc && !lastAttemptTimedOut) {
                consecutivePixelCopyFailures++
                throw WebViewWebGlFailureException(
                    timeSec = seconds,
                    recentErrors = recent,
                    pixelCopyFailed = true,
                    message = "Nabigo ang ${safe3dTier.shortLabel} WebGL frame capture sa t=${formattedSec}s.${rawErr.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}"
                )
            }

            val errSuffix = rawErr.takeIf { it.isNotBlank() }?.let { " Last JS note: $it" }.orEmpty()
            val failMsg = if (lastAttemptTimedOut) {
                "Nag-timeout (${timeoutMs / 1000}s) ang WebView frame sa t=${formattedSec}s kahit na-retry na.$errSuffix"
            } else {
                "Hindi ma-capture ang WebView frame sa t=${formattedSec}s kahit na-retry na.$errSuffix"
            }
            throw WebViewFrameTimeoutException(
                timeSec = seconds,
                recentErrors = recent,
                message = failMsg
            )
        }

    private suspend fun attemptRenderFrameOnMain(
        wv: WebView,
        seconds: Double,
        targetBitmap: Bitmap
    ): Boolean {
        val formattedSec = String.format(java.util.Locale.US, "%.6f", seconds.coerceAtLeast(0.0))

        // 0. Ensure active scene's exact target video frame is decoded before seekToTime
        if (initSceneVideos.isNotEmpty()) {
            val activeSpan = findActiveVideoSceneSpan(seconds)
            if (activeSpan != null && initSceneVideos.containsKey(activeSpan.first)) {
                ensureSceneVideoFrameReadyOnMain(wv, activeSpan.first, activeSpan.second)
            }
        }

        // 1. Drive deterministic seekToTime(t) and wait for requestAnimationFrame completion
        seekAndAwaitAnimationFrame(wv, seconds, formattedSec)
        if (rendererCrashed) return false

        // Tier 2 Compatibility capture: read WebGL canvas via toDataURL('image/jpeg', 0.92)
        if (isWebGlDoc && safe3dTier == Safe3dTier.TIER_2_COMPAT_CAPTURE) {
            awaitNextAnimationFrame(wv)
            if (rendererCrashed) return false
            if (captureViaCanvasToDataUrl(wv, targetBitmap, formattedSec)) {
                return true
            }
            awaitNextAnimationFrame(wv)
            return captureViaCanvasToDataUrl(wv, targetBitmap, formattedSec)
        }

        wv.invalidate()
        awaitVisualCommit(wv)
        if (rendererCrashed) return false

        // 2. Capture hardware-accelerated VirtualDisplay + Presentation surface via PixelCopy
        if (useHardwarePresentation && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val win = presentation?.window
            if (win != null) {
                if (captureViaPixelCopy(win, targetBitmap, formattedSec)) {
                    return true
                }
                // Retry once after an additional rAF + visual commit while keeping LAYER_TYPE_HARDWARE active
                awaitNextAnimationFrame(wv)
                wv.invalidate()
                awaitVisualCommit(wv)
                if (captureViaPixelCopy(win, targetBitmap, formattedSec)) {
                    return true
                }
                Log.e(
                    TAG,
                    "PixelCopy capture failed at t=${formattedSec}s; keeping View.LAYER_TYPE_HARDWARE active."
                )
                return false
            } else {
                Log.e(
                    TAG,
                    "Presentation window is null at t=${formattedSec}s while hardware presentation is active."
                )
                return false
            }
        }

        // Software draw path only used when API < 26 or DisplayManager/Presentation couldn't initialize
        val canvas = Canvas(targetBitmap)
        wv.draw(canvas)
        return true
    }

    private suspend fun captureViaCanvasToDataUrl(
        wv: WebView,
        targetBitmap: Bitmap,
        formattedSec: String
    ): Boolean {
        val raw = withTimeoutOrNull(1800L) {
            suspendCancellableCoroutine<String?> { cont ->
                wv.evaluateJavascript(
                    "(function(){try{var c=(window.__tfGl&&window.__tfGl.canvas)||document.querySelector('canvas');if(!c)return '';return c.toDataURL('image/jpeg',0.92);}catch(e){return 'ERR:'+(e&&e.message?e.message:String(e));}})();"
                ) { value ->
                    if (cont.isActive) cont.resume(value)
                }
            }
        } ?: run {
            recordJsError("Tier 2 canvas capture timeout at t=${formattedSec}s")
            return false
        }
        val decodedStr = decodeEvalJsResult(raw)
        if (decodedStr.startsWith("ERR:")) {
            recordJsError("Tier 2 toDataURL error: ${decodedStr.removePrefix("ERR:")}")
            return false
        }
        val commaIdx = decodedStr.indexOf(',')
        if (!decodedStr.startsWith("data:image", ignoreCase = true) || commaIdx < 0) {
            return false
        }
        return runCatching {
            val b64 = decodedStr.substring(commaIdx + 1)
            val jpegBytes = Base64.decode(b64, Base64.DEFAULT)
            val decodedBmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                ?: return false
            try {
                val canvas = Canvas(targetBitmap)
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(
                    decodedBmp,
                    null,
                    Rect(0, 0, targetBitmap.width, targetBitmap.height),
                    null
                )
            } finally {
                decodedBmp.recycle()
            }
            true
        }.getOrElse { err ->
            recordJsError("Tier 2 bitmap decode failed at t=${formattedSec}s: ${err.message}")
            false
        }
    }

    private suspend fun awaitVisualCommit(wv: WebView) {
        if (rendererCrashed || webView !== wv) return
        withTimeoutOrNull(400L) {
            suspendCancellableCoroutine<Unit> { cont ->
                val reqId = requestCounter.getAndIncrement()
                wv.postVisualStateCallback(
                    reqId,
                    object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            Choreographer.getInstance().postFrameCallback {
                                if (cont.isActive) cont.resume(Unit)
                            }
                        }
                    }
                )
            }
        }
    }

    private suspend fun captureViaPixelCopy(
        window: android.view.Window,
        targetBitmap: Bitmap,
        formattedSec: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return withTimeoutOrNull(500L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                runCatching {
                    PixelCopy.request(
                        window,
                        targetBitmap,
                        { copyResult ->
                            if (copyResult != PixelCopy.SUCCESS) {
                                Log.e(TAG, "PixelCopy.request failed with code=$copyResult at t=${formattedSec}s")
                            }
                            if (cont.isActive) {
                                cont.resume(copyResult == PixelCopy.SUCCESS)
                            }
                        },
                        mainHandler
                    )
                }.onFailure { err ->
                    Log.e(TAG, "PixelCopy.request threw at t=${formattedSec}s: ${err.message}", err)
                    if (cont.isActive) cont.resume(false)
                }
            }
        } ?: run {
            Log.e(TAG, "PixelCopy.request timed out at t=${formattedSec}s")
            false
        }
    }

    suspend fun closeAsync() = withContext(NonCancellable + Dispatchers.Main.immediate) {
        close()
    }

    override fun close() {
        pendingRafLatches.values.forEach { it.cancel() }
        pendingRafLatches.clear()
        val cleanup = {
            val wv = webView
            webView = null
            if (wv != null) {
                runCatching {
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.destroy()
                }
            }
            tearDownHardwarePresentation()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cleanup()
        } else {
            mainHandler.post(cleanup)
        }
    }
}
