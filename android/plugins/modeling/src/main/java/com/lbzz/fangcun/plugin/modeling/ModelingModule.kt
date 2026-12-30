package com.lbzz.fangcun.plugin.modeling

import android.annotation.SuppressLint
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.lbzz.guard.components.FathomColors
import com.lbzz.guard.components.FathomSubPage
import com.lbzz.guard.components.FathomSubPageHint
import com.lbzz.guard.plugin.FangcunModule
import com.lbzz.guard.plugin.LocalModuleHost
import com.lbzz.guard.plugin.ModuleHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

class ModelingModule : FangcunModule {
    @Composable
    override fun Content(host: ModuleHost, onBack: () -> Unit) {
        val path = host.argument()
        val title = path.substringAfterLast('/').ifBlank { "3D 预览" }
        val hostRef = LocalModuleHost.current
        var modelBase by remember(path) { mutableStateOf<String?>(null) }
        var error by remember(path) { mutableStateOf<String?>(null) }
        LaunchedEffect(path) {
            error = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val encoded = URLEncoder.encode(path, "UTF-8")
                    val bytes = hostRef.bytes("/api/v1/files/raw?path=$encoded")
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                }
            }
            result.onSuccess { modelBase = it }
                .onFailure { error = it.message ?: "模型文件下载失败" }
        }
        FathomSubPage(title = title, onBack = onBack) { topInset ->
            Box(Modifier.fillMaxSize()) {
                val data = modelBase
                when {
                    error != null -> FathomSubPageHint("模型加载失败：$error")
                    data == null -> FathomSubPageHint("正在加载模型…")
                    else -> ModelWebView(hostRef, data, path.substringAfterLast('.', "").lowercase())
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ModelWebView(host: ModuleHost, base64: String, ext: String) {
    val html = remember { MODEL_HTML }
    val baseUrl = remember(host.baseUrl()) {
        host.baseUrl().trimEnd('/') + "/h5/_modeling/"
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                webViewClient = WebViewClient()
                addJavascriptInterface(ModelBridge(base64, ext), "Android")
                loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null)
            }
        },
        update = { view ->
            view.loadUrl("javascript:void(0)")
        },
    )
}

private class ModelBridge(private val data: String, private val ext: String) {
    @JavascriptInterface
    fun modelBase64(): String = data

    @JavascriptInterface
    fun modelExt(): String = ext
}

private const val MODEL_HTML = """<!doctype html>
<html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>html,body{margin:0;height:100%;overflow:hidden;background:#101114}#info{position:fixed;left:0;right:0;top:46%;text-align:center;color:#aab;font:14px sans-serif;padding:0 16px}</style>
<script type="importmap">{"imports":{"three":"./three.module.js","three/addons/":"./addons/"}}</script>
</head><body><div id="info">正在加载模型…</div>
<script type="module">
import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { STLLoader } from 'three/addons/loaders/STLLoader.js';
import { OBJLoader } from 'three/addons/loaders/OBJLoader.js';
import { PLYLoader } from 'three/addons/loaders/PLYLoader.js';
import { ThreeMFLoader } from 'three/addons/loaders/3MFLoader.js';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';
const info = document.getElementById('info');
function fail(e){ info.style.display='block'; info.textContent='模型解析失败：'+(e && e.message ? e.message : e); }
try {
  const renderer = new THREE.WebGLRenderer({antialias:true});
  renderer.setPixelRatio(window.devicePixelRatio || 1);
  renderer.setSize(window.innerWidth, window.innerHeight);
  document.body.appendChild(renderer.domElement);
  const scene = new THREE.Scene();
  scene.background = new THREE.Color(0x101114);
  const camera = new THREE.PerspectiveCamera(45, window.innerWidth / Math.max(1, window.innerHeight), 0.01, 100000);
  const controls = new OrbitControls(camera, renderer.domElement);
  controls.enableDamping = true;
  scene.add(new THREE.HemisphereLight(0xffffff, 0x444444, 2.2));
  const light = new THREE.DirectionalLight(0xffffff, 2.4);
  light.position.set(1, 1.3, 1.1);
  scene.add(light);
  const root = new THREE.Group();
  scene.add(root);
  function frame(obj){
    const box = new THREE.Box3().setFromObject(obj);
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    const r = Math.max(size.x, size.y, size.z) || 1;
    root.position.sub(center);
    camera.position.set(r * 1.5, r * 1.2, r * 1.5);
    camera.near = r / 100;
    camera.far = r * 100;
    camera.updateProjectionMatrix();
    controls.target.set(0, 0, 0);
    controls.update();
  }
  function done(obj){
    root.add(obj);
    frame(obj);
    info.style.display = 'none';
  }
  function buffer(){
    const bin = atob(Android.modelBase64());
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out.buffer;
  }
  const ext = Android.modelExt();
  const buf = buffer();
  if (ext === 'stl') {
    const g = new STLLoader().parse(buf);
    done(new THREE.Mesh(g, new THREE.MeshStandardMaterial({color:0x8ab4f8, metalness:0.15, roughness:0.6, side:THREE.DoubleSide})));
  } else if (ext === 'obj') {
    done(new OBJLoader().parse(new TextDecoder().decode(buf)));
  } else if (ext === 'ply') {
    const g = new PLYLoader().parse(buf);
    done(new THREE.Mesh(g, new THREE.MeshStandardMaterial({color:0x8ab4f8, vertexColors:!!g.hasColors, side:THREE.DoubleSide})));
  } else if (ext === '3mf') {
    done(new ThreeMFLoader().parse(buf));
  } else {
    new GLTFLoader().parse(buf, '', done, fail);
  }
  window.addEventListener('resize', () => {
    camera.aspect = window.innerWidth / Math.max(1, window.innerHeight);
    camera.updateProjectionMatrix();
    renderer.setSize(window.innerWidth, window.innerHeight);
  });
  (function animate(){
    requestAnimationFrame(animate);
    controls.update();
    renderer.render(scene, camera);
  })();
} catch (e) { fail(e); }
</script></body></html>
"""
