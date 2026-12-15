package com.streamnext.app.data.extractor

import android.util.Base64
import org.mozilla.javascript.ClassShutter
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.ScriptableObject

data class InterceptedJsRequest(
    val url: String,
    val method: String = "GET",
    val body: String = ""
)

data class SandboxExtractionResult(
    val outputs: List<String>,
    val interceptedRequests: List<InterceptedJsRequest>
)

/**
 * Sandbox JavaScript nativo 2.0 (Mozilla Rhino en modo interpretado) inspirado en CloudStream / Aniyomi.
 * - Ejecuta scripts ofuscados (`eval`, `atob`, decoders de Streamtape/VidHide/VOE/MixDrop) en milisegundos sin abrir WebView.
 * - Intercepta reproductores web modernos (`jwplayer`, `Playerjs`, `Clappr`, `Artplayer`, `videojs`, `DPlayer`, `Plyr`, `Hls`, `Shaka`)
 *   y llamadas dinámicas `fetch(...)` / `XMLHttpRequest` / `$.post(...)` / `axios` para que Kotlin resuelva el flujo directo vía OkHttp.
 * - Aislamiento estricto: `ClassShutter { false }` impide acceder a clases Java y `observeInstructionCount`
 *   corta scripts infinitos o pesados después de 200,000 instrucciones o 900ms.
 */
object NativeJsSandbox {
    private const val MAX_INSTRUCTIONS = 200_000
    private const val MAX_EXEC_MS = 900L

    private class SandboxContext(factory: ContextFactory) : Context(factory) {
        var deadlineMs: Long = 0L
        var executedInstructions: Int = 0
    }

    private val sandboxFactory = object : ContextFactory() {
        override fun makeContext(): Context {
            val cx = SandboxContext(this)
            cx.optimizationLevel = -1 // Requerido en Android ART/Dalvik (modo interpretado)
            cx.languageVersion = Context.VERSION_ES6
            cx.instructionObserverThreshold = 4_000
            cx.setClassShutter(ClassShutter { false })
            return cx
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            val scx = cx as? SandboxContext ?: return
            scx.executedInstructions += instructionCount
            if (scx.executedInstructions > MAX_INSTRUCTIONS || System.currentTimeMillis() > scx.deadlineMs) {
                throw SecurityException("JS sandbox execution budget exceeded")
            }
        }
    }

    private val JS_SHIM_PRELUDE = """
        var __capturedOutputs = [];
        var __capturedRequests = [];
        var __domElements = {};
        function __recOut(v) {
            if (v !== undefined && v !== null) {
                var s = String(v);
                if (s && __capturedOutputs.indexOf(s) === -1) __capturedOutputs.push(s);
            }
        }
        function __recReq(method, url, body) {
            if (!url) return;
            var u = String(url).trim();
            if (!u) return;
            __recOut(u);
            var m = method ? String(method).toUpperCase() : 'GET';
            var b = body !== undefined && body !== null ? String(body) : '';
            __capturedRequests.push(m + '||' + u + '||' + b);
        }
        function __dummyPromise() {
            var p = {
                then: function() { return p; },
                catch: function() { return p; },
                finally: function() { return p; }
            };
            return p;
        }
        var __nativeEval = eval;
        var __evalDepth = 0;
        var eval = function(code) {
            var s = String(code);
            __recOut(s);
            if (__evalDepth >= 8) return s;
            __evalDepth++;
            try {
                return __nativeEval(s);
            } catch(e) {
                return s;
            } finally {
                __evalDepth--;
            }
        };
        var window = this;
        var self = this;
        var top = this;
        var parent = this;
        window.open = function(u) { __recOut(u); return {}; };
        var location = { href: '', replace: function(u){ __recOut(u); }, assign: function(u){ __recOut(u); } };
        var navigator = { userAgent: 'Mozilla/5.0', platform: 'Linux', language: 'es-ES' };
        var localStorage = { _m: {}, getItem: function(k){ return this._m[k] || null; }, setItem: function(k,v){ this._m[k]=String(v); } };
        var sessionStorage = { _m: {}, getItem: function(k){ return this._m[k] || null; }, setItem: function(k,v){ this._m[k]=String(v); } };
        var document = {
            cookie: '',
            referrer: '',
            getElementById: function(id) {
                if (!__domElements[id]) {
                    var el = {
                        id: id,
                        _html: '',
                        _src: '',
                        style: {},
                        canPlayType: function() { return 'probably'; },
                        play: function() { return __dummyPromise(); },
                        load: function() {},
                        setAttribute: function(k,v){ if (k==='src'||k==='href'||k==='data-src'||k==='data-hls') __recOut(v); }
                    };
                    Object.defineProperty(el, 'innerHTML', {
                        get: function(){ return this._html; },
                        set: function(v){ this._html = String(v); __recOut(this._html); }
                    });
                    Object.defineProperty(el, 'src', {
                        get: function(){ return this._src; },
                        set: function(v){ this._src = String(v); __recOut(this._src); }
                    });
                    __domElements[id] = el;
                }
                return __domElements[id];
            },
            querySelector: function() { return this.getElementById('__qs'); },
            querySelectorAll: function() { return []; },
            createElement: function() { return this.getElementById('__ce'); },
            write: function(s) { __recOut(s); },
            writeln: function(s) { __recOut(s); },
            addEventListener: function() {}
        };
        function __extractPlayerCfg(cfg) {
            if (!cfg) return;
            try { __recOut(JSON.stringify(cfg)); } catch(e) {}
            if (typeof cfg === 'string') { __recOut(cfg); return; }
            if (Array.isArray(cfg)) {
                for (var k = 0; k < cfg.length; k++) { __extractPlayerCfg(cfg[k]); }
                return;
            }
            if (cfg.file) __recOut(cfg.file);
            if (cfg.source) __recOut(cfg.source);
            if (cfg.src) __recOut(cfg.src);
            if (cfg.url) __recOut(cfg.url);
            if (cfg.hls) __recOut(cfg.hls);
            if (cfg.subtitle) __recOut(cfg.subtitle);
            if (cfg.video && cfg.video.url) __recOut(cfg.video.url);
            if (cfg.sources && cfg.sources.length) {
                for (var i = 0; i < cfg.sources.length; i++) {
                    var s = cfg.sources[i];
                    if (typeof s === 'string') __recOut(s);
                    else if (s) {
                        if (s.file) __recOut(s.file);
                        if (s.src) __recOut(s.src);
                        if (s.url) __recOut(s.url);
                    }
                }
            }
            if (cfg.quality && cfg.quality.length) {
                for (var j = 0; j < cfg.quality.length; j++) {
                    if (cfg.quality[j] && cfg.quality[j].url) __recOut(cfg.quality[j].url);
                }
            }
        }
        function jwplayer() {
            return {
                setup: function(cfg) { __extractPlayerCfg(cfg); return this; },
                on: function() { return this; },
                load: function(cfg) { __extractPlayerCfg(cfg); return this; }
            };
        }
        function Playerjs(cfg) { __extractPlayerCfg(cfg); return this; }
        function Artplayer(cfg) { __extractPlayerCfg(cfg); return this; }
        function DPlayer(cfg) { __extractPlayerCfg(cfg); return this; }
        function Plyr(el, cfg) {
            this._source = null;
            if (cfg) __extractPlayerCfg(cfg);
            Object.defineProperty(this, 'source', {
                get: function() { return this._source; },
                set: function(v) { this._source = v; __extractPlayerCfg(v); }
            });
            return this;
        }
        function fluidPlayer(id, cfg) { __extractPlayerCfg(cfg); return {}; }
        var Clappr = { Player: function(cfg) { __extractPlayerCfg(cfg); return { attachTo: function(){} }; } };
        function videojs(id, cfg, fn) {
            var player = {
                src: function(v) { __extractPlayerCfg(v); return this; },
                ready: function(cb) { try { if (cb) cb.call(this); } catch(e) {} return this; },
                on: function() { return this; }
            };
            if (typeof cfg === 'function') {
                try { cfg.call(player); } catch(e) {}
            } else if (cfg) {
                __extractPlayerCfg(cfg);
            }
            if (typeof fn === 'function') {
                try { fn.call(player); } catch(e) {}
            }
            return player;
        }
        var shaka = {
            Player: function() {
                this.load = function(u) { __recOut(u); return __dummyPromise(); };
                this.configure = function() {};
            }
        };
        function Hls() {
            this.loadSource = function(u) { __recOut(u); };
            this.attachMedia = function() {};
            this.on = function() {};
        }
        function fetch(input, init) {
            var url = (typeof input === 'string') ? input : (input && input.url ? input.url : '');
            var method = (init && init.method) ? init.method : 'GET';
            var body = (init && init.body) ? init.body : '';
            __recReq(method, url, body);
            return __dummyPromise();
        }
        function XMLHttpRequest() {
            this._method = 'GET';
            this._url = '';
            this.open = function(m, u) { this._method = m || 'GET'; this._url = u || ''; };
            this.setRequestHeader = function() {};
            this.send = function(b) { __recReq(this._method, this._url, b || ''); };
        }
        var $ = {
            get: function(u) { __recReq('GET', u, ''); return { done: function(){ return this; }, fail: function(){ return this; } }; },
            post: function(u, d) {
                var b = typeof d === 'string' ? d : (d ? JSON.stringify(d) : '');
                __recReq('POST', u, b);
                return { done: function(){ return this; }, fail: function(){ return this; } };
            },
            ajax: function(o) {
                if (o && o.url) {
                    var b = typeof o.data === 'string' ? o.data : (o.data ? JSON.stringify(o.data) : '');
                    __recReq(o.type || o.method || 'GET', o.url, b);
                }
            }
        };
        var jQuery = $;
        var axios = {
            get: function(u) { __recReq('GET', u, ''); return __dummyPromise(); },
            post: function(u, d) {
                var b = typeof d === 'string' ? d : (d ? JSON.stringify(d) : '');
                __recReq('POST', u, b);
                return __dummyPromise();
            }
        };
        function setTimeout() { return 0; }
        function setInterval() { return 0; }
        var console = { log: function(){}, warn: function(){}, error: function(){} };
    """.trimIndent()

    private fun installBase64Helpers(scope: ScriptableObject, cx: Context) {
        val atobFn = object : org.mozilla.javascript.BaseFunction() {
            override fun call(
                cx: Context,
                scope: org.mozilla.javascript.Scriptable,
                thisObj: org.mozilla.javascript.Scriptable?,
                args: Array<out Any?>
            ): Any {
                val input = if (args.isNotEmpty()) Context.toString(args[0]) else ""
                return runCatching {
                    val norm = input.trim().replace('-', '+').replace('_', '/')
                    String(Base64.decode(norm, Base64.DEFAULT), Charsets.ISO_8859_1)
                }.getOrDefault("")
            }
        }
        val btoaFn = object : org.mozilla.javascript.BaseFunction() {
            override fun call(
                cx: Context,
                scope: org.mozilla.javascript.Scriptable,
                thisObj: org.mozilla.javascript.Scriptable?,
                args: Array<out Any?>
            ): Any {
                val input = if (args.isNotEmpty()) Context.toString(args[0]) else ""
                return runCatching {
                    Base64.encodeToString(input.toByteArray(Charsets.ISO_8859_1), Base64.NO_WRAP)
                }.getOrDefault("")
            }
        }
        ScriptableObject.putProperty(scope, "atob", atobFn)
        ScriptableObject.putProperty(scope, "btoa", btoaFn)
        cx.evaluateString(scope, JS_SHIM_PRELUDE, "prelude.js", 1, null)
    }

    /**
     * Evalúa una expresión JS de cadena (por ejemplo concatenaciones, `.substring()`, `.slice()`, `atob(...)`).
     */
    fun evalStringExpression(expression: String): String? {
        if (expression.isBlank() || expression.length > 24_000) return null
        return runCatching {
            val cx = sandboxFactory.enterContext() as SandboxContext
            try {
                cx.deadlineMs = System.currentTimeMillis() + MAX_EXEC_MS
                cx.executedInstructions = 0
                val scope = cx.initSafeStandardObjects()
                installBase64Helpers(scope, cx)
                val res = cx.evaluateString(scope, "($expression)", "expr.js", 1, null)
                val out = Context.toString(res)
                if (out == "undefined" || out == "null") null else out
            } finally {
                runCatching { Context.exit() }
            }
        }.getOrNull()
    }

    /**
     * Ejecuta un script ofuscado en sandbox y devuelve tanto las URLs/cadenas capturadas como
     * cualquier llamada dinámica `fetch` / `XMLHttpRequest` / `$.post` / `axios` interceptada.
     */
    fun extractWithInterceptedRequests(scriptBody: String): SandboxExtractionResult {
        if (scriptBody.isBlank() || scriptBody.length > 180_000) {
            return SandboxExtractionResult(emptyList(), emptyList())
        }
        return runCatching {
            val cx = sandboxFactory.enterContext() as SandboxContext
            try {
                cx.deadlineMs = System.currentTimeMillis() + MAX_EXEC_MS
                cx.executedInstructions = 0
                val scope = cx.initSafeStandardObjects()
                installBase64Helpers(scope, cx)
                val wrapped = """
                    try {
                        $scriptBody
                    } catch(__e) {}
                    try {
                        if (typeof links !== 'undefined' && links) __recOut(JSON.stringify(links));
                        if (typeof video_source !== 'undefined' && video_source) __recOut(video_source);
                        if (typeof fileUrl !== 'undefined' && fileUrl) __recOut(fileUrl);
                        if (typeof streamUrl !== 'undefined' && streamUrl) __recOut(streamUrl);
                        if (typeof hlsUrl !== 'undefined' && hlsUrl) __recOut(hlsUrl);
                        if (typeof hls_url !== 'undefined' && hls_url) __recOut(hls_url);
                        if (typeof mp4_url !== 'undefined' && mp4_url) __recOut(mp4_url);
                        if (typeof sourceUrl !== 'undefined' && sourceUrl) __recOut(sourceUrl);
                        if (typeof videoUrl !== 'undefined' && videoUrl) __recOut(videoUrl);
                        if (typeof playerConfig !== 'undefined' && playerConfig) __extractPlayerCfg(playerConfig);
                        if (typeof MDCore !== 'undefined' && MDCore) __extractPlayerCfg({ url: MDCore.wurl || MDCore.vfile || MDCore.furl || '' });
                        if (typeof location !== 'undefined' && location.href) __recOut(location.href);
                    } catch(__e2) {}
                    __capturedOutputs.join("\n<<<CINEHUB_SEP>>>\n") + "\n<<<CINEHUB_REQ_BLOCK>>>\n" + __capturedRequests.join("\n<<<CINEHUB_SEP>>>\n");
                """.trimIndent()
                val res = cx.evaluateString(scope, wrapped, "sandbox.js", 1, null)
                val joined = Context.toString(res)
                if (joined.isBlank() || joined == "undefined") {
                    SandboxExtractionResult(emptyList(), emptyList())
                } else {
                    val parts = joined.split("\n<<<CINEHUB_REQ_BLOCK>>>\n")
                    val outputs = parts.getOrNull(0).orEmpty()
                        .split("\n<<<CINEHUB_SEP>>>\n")
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    val reqs = parts.getOrNull(1).orEmpty()
                        .split("\n<<<CINEHUB_SEP>>>\n")
                        .mapNotNull { raw ->
                            val segs = raw.split("||", limit = 3)
                            val url = segs.getOrNull(1)?.trim().orEmpty()
                            if (url.isBlank()) return@mapNotNull null
                            InterceptedJsRequest(
                                method = segs.getOrNull(0)?.trim().orEmpty().ifBlank { "GET" },
                                url = url,
                                body = segs.getOrNull(2)?.trim().orEmpty()
                            )
                        }
                        .distinctBy { "${it.method}:${it.url}:${it.body}" }
                    SandboxExtractionResult(outputs = outputs, interceptedRequests = reqs)
                }
            } finally {
                runCatching { Context.exit() }
            }
        }.getOrDefault(SandboxExtractionResult(emptyList(), emptyList()))
    }

    /**
     * Ejecuta un script ofuscado en sandbox y devuelve todos los strings/URLs capturados mediante
     * `eval(...)`, `document.getElementById(...).innerHTML`, `jwplayer().setup(...)`, `Hls.loadSource(...)`, etc.
     */
    fun extractFromObfuscatedScript(scriptBody: String): List<String> =
        extractWithInterceptedRequests(scriptBody).outputs
}
