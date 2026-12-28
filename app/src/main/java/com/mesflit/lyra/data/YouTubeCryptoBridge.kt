package com.mesflit.lyra.data

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Detached, zero-UI, network-blocked (blockNetworkLoads=true) offscreen JavaScript sandbox
 * for on-device YouTube cryptographic tasks:
 *  1) BotGuard Web PO Token minting (Waa/Create -> local BotGuard VM -> Waa/GenerateIT -> mint)
 *  2) Universal YouTube base.js n-parameter and signatureCipher solving via bundled Unlicense EJS solver
 *
 * All network traffic is performed by Kotlin HttpClient; the offscreen sandbox NEVER renders UI,
 * NEVER attaches to an Activity, NEVER loads external URLs, and NEVER stores cookies.
 */
object YouTubeCryptoBridge {

    private const val WEB_REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
    private const val WAA_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
    private const val WAA_CREATE_URL = "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/Create"
    private const val WAA_GEN_IT_URL = "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/GenerateIT"
    private const val WAA_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val warmExecutor = Executors.newSingleThreadExecutor()
    private val callSeq = AtomicInteger(1)
    private val pending = ConcurrentHashMap<String, CallbackSlot>()

    private class CallbackSlot {
        val latch = CountDownLatch(1)
        @Volatile var result: String? = null
        @Volatile var error: String? = null
    }

    @Volatile private var appContext: Context? = null
    @Volatile private var sandboxWebView: WebView? = null
    @Volatile private var sandboxReady = false
    private val sandboxLock = Any()

    // Cached BotGuard minter state
    private val bgInitLock = Any()
    @Volatile private var bgMinterReady = false
    @Volatile private var bgMinterExpireMs = 0L

    // Cached EJS player base.js + signatureTimestamp state
    private val ejsInitLock = Any()
    @Volatile private var cachedPlayerHash: String = ""
    @Volatile private var cachedSts: Int = 0
    @Volatile private var ejsReady = false

    // Solution caches (cleared when player hash rotates)
    private val nCache = ConcurrentHashMap<String, String>()
    private val sigCache = ConcurrentHashMap<String, String>()
    private val poTokenCache = ConcurrentHashMap<String, Pair<String, Long>>()

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
    }

    fun warmUpAsync() {
        warmExecutor.execute {
            try {
                ensureSignatureTimestamp()
            } catch (_: Throwable) {
            }
            try {
                ensureBotGuardMinter()
            } catch (_: Throwable) {
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureSandbox(): Boolean {
        if (sandboxReady && sandboxWebView != null) return true
        val ctx = appContext ?: return false
        synchronized(sandboxLock) {
            if (sandboxReady && sandboxWebView != null) return true
            val readyLatch = CountDownLatch(1)
            mainHandler.post {
                try {
                    val wv = WebView(ctx)
                    val s = wv.settings
                    s.javaScriptEnabled = true
                    s.domStorageEnabled = false
                    s.databaseEnabled = false
                    s.cacheMode = WebSettings.LOAD_NO_CACHE
                    // Strictly block ALL network loads inside the sandbox; Kotlin handles HTTP!
                    s.blockNetworkLoads = true
                    s.loadsImagesAutomatically = false
                    s.userAgentString = WAA_UA

                    wv.addJavascriptInterface(JsBridge(), "LyraBridge")
                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            sandboxReady = true
                            readyLatch.countDown()
                        }
                    }
                    sandboxWebView = wv
                    wv.loadDataWithBaseURL(
                        "https://www.youtube.com/",
                        SANDBOX_HTML,
                        "text/html",
                        "UTF-8",
                        null
                    )
                } catch (_: Throwable) {
                    readyLatch.countDown()
                }
            }
            readyLatch.await(8, TimeUnit.SECONDS)
            return sandboxReady && sandboxWebView != null
        }
    }

    private fun evalAsync(jsBody: String, timeoutSec: Long = 15L): String? {
        if (!ensureSandbox()) return null
        val wv = sandboxWebView ?: return null
        val id = "c${callSeq.getAndIncrement()}"
        val slot = CallbackSlot()
        pending[id] = slot
        val wrapped = """
            (async function() {
              try {
                const __res = await (async function() { $jsBody })();
                LyraBridge.onResult('$id', __res === undefined || __res === null ? '' : String(__res));
              } catch (e) {
                LyraBridge.onError('$id', String(e && e.message ? e.message : e));
              }
            })();
        """.trimIndent()
        mainHandler.post {
            try {
                wv.evaluateJavascript(wrapped, null)
            } catch (t: Throwable) {
                pending.remove(id)
                slot.error = t.message
                slot.latch.countDown()
            }
        }
        val ok = slot.latch.await(timeoutSec, TimeUnit.SECONDS)
        pending.remove(id)
        if (!ok || slot.error != null) return null
        return slot.result
    }

    private class JsBridge {
        @JavascriptInterface
        fun onResult(id: String, value: String) {
            pending[id]?.let {
                it.result = value
                it.latch.countDown()
            }
        }

        @JavascriptInterface
        fun onError(id: String, err: String) {
            pending[id]?.let {
                it.error = err
                it.latch.countDown()
            }
        }
    }

    // ---- 1. BotGuard PO Token Minting ----

    fun mintPoToken(binding: String): String? {
        if (binding.isBlank()) return null
        val now = System.currentTimeMillis()
        poTokenCache[binding]?.let { (tok, exp) ->
            if (now < exp && tok.isNotBlank()) return tok
        }
        if (!ensureBotGuardMinter()) return null
        val quoted = JSONObject.quote(binding)
        val tok = evalAsync("return await window.__lyraMint($quoted);", timeoutSec = 8L)?.trim()
        if (!tok.isNullOrBlank()) {
            poTokenCache[binding] = Pair(tok, now + 6 * 60 * 60_000L)
            return tok
        }
        return null
    }

    private fun ensureBotGuardMinter(): Boolean {
        val now = System.currentTimeMillis()
        if (bgMinterReady && now < bgMinterExpireMs) return true
        synchronized(bgInitLock) {
            if (bgMinterReady && System.currentTimeMillis() < bgMinterExpireMs) return true
            return try {
                val waaHeaders = mapOf(
                    "Content-Type" to "application/json+protobuf",
                    "x-goog-api-key" to WAA_API_KEY,
                    "x-user-agent" to "grpc-web-javascript/0.1",
                    "User-Agent" to WAA_UA
                )
                val createResp = HttpClient.postJson(
                    url = WAA_CREATE_URL,
                    jsonBody = """["$WEB_REQUEST_KEY"]""",
                    headers = waaHeaders,
                    timeoutMs = 8_000
                )
                if (createResp.code !in 200..299 || createResp.body.isBlank()) return false
                val rawArr = JSONArray(createResp.body)
                val challengeArr = if (rawArr.length() > 1 && rawArr.optString(1).isNotBlank()) {
                    val descrambled = descrambleWaa(rawArr.getString(1))
                    JSONArray(descrambled)
                } else {
                    rawArr.optJSONArray(0) ?: return false
                }

                // [messageId, wrappedScript, wrappedUrl, interpreterHash, program, globalName, ...]
                val wrappedScript = challengeArr.optJSONArray(1)
                var interpJs = ""
                if (wrappedScript != null) {
                    for (i in 0 until wrappedScript.length()) {
                        val s = wrappedScript.optString(i)
                        if (s.length > 50) {
                            interpJs = s
                            break
                        }
                    }
                }
                if (interpJs.isBlank()) {
                    val wrappedUrl = challengeArr.optJSONArray(2)
                    var scriptUrl = ""
                    if (wrappedUrl != null) {
                        for (i in 0 until wrappedUrl.length()) {
                            val s = wrappedUrl.optString(i)
                            if (s.contains(".js")) {
                                scriptUrl = if (s.startsWith("//")) "https:$s" else s
                                break
                            }
                        }
                    }
                    if (scriptUrl.isNotBlank()) {
                        interpJs = HttpClient.get(scriptUrl, mapOf("User-Agent" to WAA_UA), timeoutMs = 8_000).body
                    }
                }
                val program = challengeArr.optString(4)
                val globalName = challengeArr.optString(5)
                if (interpJs.isBlank() || program.isBlank() || globalName.isBlank()) return false

                // Step 2: Execute BotGuard VM in offscreen sandbox to get snapshot response
                val b64Interp = Base64.encodeToString(interpJs.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val snapJs = """
                    const interp = window.__lyraB64ToUtf8(${JSONObject.quote(b64Interp)});
                    (0, eval)(interp);
                    return await window.__lyraBgSnapshot(${JSONObject.quote(globalName)}, ${JSONObject.quote(program)});
                """.trimIndent()
                val bgResponse = evalAsync(snapJs, timeoutSec = 12L)?.trim().orEmpty()
                if (bgResponse.isBlank()) return false

                // Step 3: Request Integrity Token from Google WAA GenerateIT
                val itBody = JSONArray().apply {
                    put(WEB_REQUEST_KEY)
                    put(bgResponse)
                }.toString()
                val itResp = HttpClient.postJson(
                    url = WAA_GEN_IT_URL,
                    jsonBody = itBody,
                    headers = waaHeaders,
                    timeoutMs = 8_000
                )
                if (itResp.code !in 200..299 || itResp.body.isBlank()) return false
                val itArr = JSONArray(itResp.body)
                val integrityToken = itArr.optString(0)
                val ttlSecs = itArr.optLong(1, 21_600L).coerceIn(600L, 43_200L)
                if (integrityToken.isBlank()) return false

                // Step 4: Build cached WebPoMinter inside sandbox
                val initRes = evalAsync(
                    "return await window.__lyraInitMinter(${JSONObject.quote(integrityToken)});",
                    timeoutSec = 8L
                )
                if (initRes == "OK") {
                    bgMinterReady = true
                    bgMinterExpireMs = System.currentTimeMillis() + (ttlSecs - 180L) * 1000L
                    true
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    private fun descrambleWaa(scrambled: String): String {
        val norm = scrambled.replace('-', '+').replace('_', '/').replace('.', '=')
        val bytes = Base64.decode(norm, Base64.DEFAULT)
        for (i in bytes.indices) {
            bytes[i] = ((bytes[i].toInt() + 97) and 0xFF).toByte()
        }
        return String(bytes, Charsets.UTF_8)
    }

    // ---- 2. Universal YouTube base.js (signatureTimestamp + n + sig) Solver ----

    fun ensureSignatureTimestamp(): Int {
        if (cachedSts > 0) return cachedSts
        ensurePlayerJsLoaded()
        return cachedSts
    }

    private fun ensurePlayerJsLoaded(): Boolean {
        if (ejsReady && cachedSts > 0) return true
        val ctx = appContext ?: return false
        synchronized(ejsInitLock) {
            if (ejsReady && cachedSts > 0) return true
            return try {
                // 1. Discover current live player hash from iframe_api (fallback: embed page)
                var playerUrl = ""
                var hash = ""
                try {
                    val iframe = HttpClient.get(
                        "https://www.youtube.com/iframe_api",
                        mapOf("User-Agent" to WAA_UA),
                        timeoutMs = 6_000
                    ).body
                    val m = Regex("""\\?/s\\?/player\\?/([a-f0-9]{6,12})\\?/""").find(iframe)
                    if (m != null) {
                        hash = m.groupValues[1]
                        playerUrl = "https://www.youtube.com/s/player/$hash/player_ias.vflset/en_US/base.js"
                    }
                } catch (_: Throwable) {
                }
                if (playerUrl.isBlank()) {
                    val embed = HttpClient.get(
                        "https://www.youtube.com/embed/dQw4w9WgXcQ",
                        mapOf("User-Agent" to WAA_UA),
                        timeoutMs = 6_000
                    ).body
                    val m = Regex(""""jsUrl"\s*:\s*"(/s/player/[^"]+\.js)"""").find(embed)
                    if (m != null) {
                        val rel = m.groupValues[1]
                        playerUrl = "https://www.youtube.com$rel"
                        hash = Regex("""/s/player/([a-f0-9]{6,12})/""").find(rel)?.groupValues?.getOrNull(1).orEmpty()
                    }
                }
                if (playerUrl.isBlank()) return false

                val playerResp = HttpClient.get(playerUrl, mapOf("User-Agent" to WAA_UA), timeoutMs = 15_000)
                if (playerResp.code != 200 || playerResp.body.length < 100_000) return false
                val baseJs = playerResp.body

                val stsMatch = Regex("""signatureTimestamp['":\s]+(\d+)""").find(baseJs)
                val sts = stsMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                if (sts > 0) cachedSts = sts

                if (hash != cachedPlayerHash) {
                    nCache.clear()
                    sigCache.clear()
                    cachedPlayerHash = hash
                }

                // 2. Load bundled Unlicense yt-dlp-ejs solver into sandbox & preprocess base.js ONCE
                val libJs = ctx.assets.open("ejs/lib.min.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val coreJs = ctx.assets.open("ejs/core.min.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
                val b64Lib = Base64.encodeToString(libJs.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val b64Core = Base64.encodeToString(coreJs.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val b64Player = Base64.encodeToString(baseJs.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

                val initSolverJs = """
                    if (!window.__lyraJsc) {
                      const libSrc = window.__lyraB64ToUtf8(${JSONObject.quote(b64Lib)});
                      const coreSrc = window.__lyraB64ToUtf8(${JSONObject.quote(b64Core)});
                      window.__lyraJsc = (new Function(libSrc + "\nconst _m = lib.lib || lib; const require = (k) => _m[k];\n" + coreSrc + "\nreturn jsc.default || jsc;"))();
                    }
                    const pSrc = window.__lyraB64ToUtf8(${JSONObject.quote(b64Player)});
                    const out = window.__lyraJsc({
                      type: "player",
                      player: pSrc,
                      requests: [],
                      output_preprocessed: true
                    });
                    if (out && out.preprocessed_player) {
                      window.__lyraPreprocessed = out.preprocessed_player;
                      return "OK";
                    }
                    return "FAIL";
                """.trimIndent()
                val res = evalAsync(initSolverJs, timeoutSec = 25L)
                if (res == "OK") {
                    ejsReady = true
                    true
                } else {
                    false
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    /**
     * Batch-solves unique `n` and `sig` parameters across all formats of a video in ONE fast JS call (~200ms).
     */
    fun solveBatch(nValues: Collection<String>, sigValues: Collection<String>): Pair<Map<String, String>, Map<String, String>> {
        val nOut = HashMap<String, String>()
        val sigOut = HashMap<String, String>()
        val missingN = ArrayList<String>()
        val missingSig = ArrayList<String>()

        for (n in nValues.distinct()) {
            if (n.isBlank()) continue
            val c = nCache[n]
            if (c != null) nOut[n] = c else missingN.add(n)
        }
        for (s in sigValues.distinct()) {
            if (s.isBlank()) continue
            val c = sigCache[s]
            if (c != null) sigOut[s] = c else missingSig.add(s)
        }

        if (missingN.isEmpty() && missingSig.isEmpty()) {
            return Pair(nOut, sigOut)
        }
        if (!ensurePlayerJsLoaded()) {
            return Pair(nOut, sigOut)
        }

        val reqArr = JSONArray()
        if (missingN.isNotEmpty()) {
            reqArr.put(JSONObject().apply {
                put("type", "n")
                put("challenges", JSONArray(missingN))
            })
        }
        if (missingSig.isNotEmpty()) {
            reqArr.put(JSONObject().apply {
                put("type", "sig")
                put("challenges", JSONArray(missingSig))
            })
        }

        val js = """
            if (!window.__lyraJsc || !window.__lyraPreprocessed) return "";
            const out = window.__lyraJsc({
              type: "preprocessed",
              preprocessed_player: window.__lyraPreprocessed,
              requests: ${reqArr.toString()}
            });
            return JSON.stringify(out && out.responses ? out.responses : []);
        """.trimIndent()

        val respStr = evalAsync(js, timeoutSec = 15L) ?: return Pair(nOut, sigOut)
        try {
            val arr = JSONArray(respStr)
            var idx = 0
            if (missingN.isNotEmpty() && idx < arr.length()) {
                val data = arr.optJSONObject(idx)?.optJSONObject("data")
                if (data != null) {
                    for (k in missingN) {
                        val solved = data.optString(k)
                        if (solved.isNotBlank()) {
                            nCache[k] = solved
                            nOut[k] = solved
                        }
                    }
                }
                idx++
            }
            if (missingSig.isNotEmpty() && idx < arr.length()) {
                val data = arr.optJSONObject(idx)?.optJSONObject("data")
                if (data != null) {
                    for (k in missingSig) {
                        val solved = data.optString(k)
                        if (solved.isNotBlank()) {
                            sigCache[k] = solved
                            sigOut[k] = solved
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return Pair(nOut, sigOut)
    }

    /**
     * Parses a signatureCipher / cipher query string into (baseUrl, sp, s).
     */
    fun parseSignatureCipher(cipher: String): Triple<String, String, String>? {
        if (cipher.isBlank()) return null
        var url = ""
        var sp = "signature"
        var s = ""
        for (part in cipher.split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val k = part.substring(0, eq)
            val v = try {
                URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            } catch (_: Throwable) {
                part.substring(eq + 1)
            }
            when (k) {
                "url" -> url = v
                "sp" -> if (v.isNotBlank()) sp = v
                "s" -> s = v
            }
        }
        return if (url.startsWith("http")) Triple(url, sp, s) else null
    }

    fun extractQueryParam(url: String, key: String): String? {
        return try {
            Uri.parse(url).getQueryParameter(key)
        } catch (_: Throwable) {
            null
        }
    }

    fun replaceOrAppendQueryParam(url: String, key: String, value: String): String {
        val enc = URLEncoder.encode(value, "UTF-8")
        val regex = Regex("""([?&])${Regex.escape(key)}=[^&]*""")
        return if (regex.containsMatchIn(url)) {
            regex.replace(url, "$1$key=$enc")
        } else {
            val sep = if (url.contains('?')) '&' else '?'
            "$url$sep$key=$enc"
        }
    }

    private val SANDBOX_HTML = """
        <!DOCTYPE html><html><head><meta charset="utf-8"><script>
        window.__lyraB64ToUtf8 = function(b64) {
          const bin = atob(b64);
          const bytes = new Uint8Array(bin.length);
          for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
          return new TextDecoder('utf-8').decode(bytes);
        };
        window.__lyraB64ToU8 = function(b64) {
          const norm = b64.replace(/-/g, '+').replace(/_/g, '/').replace(/\./g, '=');
          const bin = atob(norm);
          const u8 = new Uint8Array(bin.length);
          for (let i = 0; i < bin.length; i++) u8[i] = bin.charCodeAt(i);
          return u8;
        };
        window.__lyraU8ToWebsafeB64 = function(u8) {
          let bin = '';
          for (let i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
          return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_');
        };
        window.__lyraBgSnapshot = async function(globalName, program) {
          const vm = window[globalName];
          if (!vm || !vm.a) throw new Error('BG VM missing');
          let asyncFn = null;
          vm.a(
            program,
            function(aFn) { asyncFn = aFn; },
            true,
            undefined,
            function() {},
            [[], []],
            '',
            false,
            [function(){}, function(){}, function(){}, function(){}],
            undefined
          );
          for (let t = 0; t < 200 && !asyncFn; t++) {
            await new Promise(r => setTimeout(r, 15));
          }
          if (!asyncFn) throw new Error('BG asyncSnapshot timeout');
          window.__lyraWebPoSignalOutput = [];
          return await new Promise((resolve, reject) => {
            const timer = setTimeout(() => reject(new Error('BG snapshot timeout')), 8000);
            asyncFn(function(res) {
              clearTimeout(timer);
              resolve(res);
            }, [undefined, undefined, window.__lyraWebPoSignalOutput, undefined]);
          });
        };
        window.__lyraInitMinter = async function(integrityToken) {
          const getMinter = window.__lyraWebPoSignalOutput && window.__lyraWebPoSignalOutput[0];
          if (!getMinter) throw new Error('No webPoSignalOutput minter');
          const u8 = window.__lyraB64ToU8(integrityToken);
          const mintFn = await getMinter(u8);
          if (typeof mintFn !== 'function') throw new Error('Minter creation failed');
          window.__lyraMinter = mintFn;
          return 'OK';
        };
        window.__lyraMint = async function(binding) {
          if (!window.__lyraMinter) throw new Error('Minter not ready');
          const bytes = new TextEncoder().encode(binding);
          const out = await window.__lyraMinter(bytes);
          return window.__lyraU8ToWebsafeB64(out);
        };
        </script></head><body></body></html>
    """.trimIndent()
}
