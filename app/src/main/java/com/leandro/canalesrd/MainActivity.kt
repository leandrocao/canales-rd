package com.leandro.canalesrd

import android.annotation.SuppressLint
import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

@androidx.annotation.OptIn(UnstableApi::class)
class MainActivity : Activity() {

    // --- Vistas ---
    private lateinit var playerView: PlayerView
    private lateinit var webView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var loading: ProgressBar
    private lateinit var errorView: TextView
    private lateinit var banner: View
    private lateinit var bannerNumber: TextView
    private lateinit var bannerLogo: ImageView
    private lateinit var bannerName: TextView
    private lateinit var bannerNav: TextView
    private lateinit var numberEntry: TextView
    private lateinit var guide: View
    private lateinit var guideList: ListView
    private lateinit var keyDebug: TextView

    // --- Estado ---
    private var player: ExoPlayer? = null
    private lateinit var repo: ChannelRepository
    private lateinit var prefs: SharedPreferences
    private val logoLoader = LogoLoader()
    private val handler = Handler(Looper.getMainLooper())

    private var channels: List<Channel> = emptyList()
    private var index = 0
    private var usingFallback = false
    private var retryCount = 0
    private var lastBackPress = 0L
    private var keyDebugEnabled = false
    private var typedNumber = ""
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val hideBannerRunnable = Runnable { banner.visibility = View.GONE }
    private val playRunnable = Runnable { playCurrent(keepFallback = false) }
    private val retryRunnable = Runnable { playCurrent(keepFallback = true) }
    private val commitNumberRunnable = Runnable { commitTypedNumber() }

    // ------------------------------------------------------------------
    // Ciclo de vida
    // ------------------------------------------------------------------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_main)

        playerView = findViewById(R.id.player_view)
        webView = findViewById(R.id.web_view)
        fullscreenContainer = findViewById(R.id.fullscreen_container)
        loading = findViewById(R.id.loading)
        errorView = findViewById(R.id.error_view)
        banner = findViewById(R.id.banner)
        bannerNumber = findViewById(R.id.banner_number)
        bannerLogo = findViewById(R.id.banner_logo)
        bannerName = findViewById(R.id.banner_name)
        bannerNav = findViewById(R.id.banner_nav)
        numberEntry = findViewById(R.id.number_entry)
        guide = findViewById(R.id.guide)
        guideList = findViewById(R.id.guide_list)
        keyDebug = findViewById(R.id.key_debug)

        prefs = getSharedPreferences("canalesrd", MODE_PRIVATE)
        repo = ChannelRepository(this, BuildConfig.CHANNELS_URL)

        setupWebView()
        setupGuide()

        channels = sortChannels(repo.loadLocal())
        val last = prefs.getInt(PREF_LAST_CHANNEL, -1)
        index = channels.indexOfFirst { it.number == last }.takeIf { it >= 0 } ?: 0
        refreshGuide()

        repo.refreshRemote { remote -> runOnUiThread { onRemoteChannels(remote) } }
    }

    override fun onStart() {
        super.onStart()
        createPlayer()
        playCurrent(keepFallback = false)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
    }

    override fun onStop() {
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
        webView.stopLoading()
        webView.loadUrl("about:blank")
        super.onStop()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    // ------------------------------------------------------------------
    // Reproductor nativo (ExoPlayer)
    // ------------------------------------------------------------------

    private fun createPlayer() {
        if (player != null) return
        val p = ExoPlayer.Builder(this).build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> loading.visibility = View.VISIBLE
                    Player.STATE_READY -> {
                        loading.visibility = View.GONE
                        errorView.visibility = View.GONE
                        retryCount = 0
                        scheduleBannerHide(BANNER_MS)
                    }
                    // En un directo, "terminado" significa que la señal se cortó.
                    Player.STATE_ENDED -> if (isNativeActive()) handleFailure()
                    else -> Unit
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    // Nos quedamos atrás en el directo: volver al momento actual.
                    player?.seekToDefaultPosition()
                    player?.prepare()
                    return
                }
                if (!isNativeActive()) return
                val httpError = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                handleFailure(skipRetries = httpError)
            }
        })
        playerView.player = p
        player = p
    }

    /** Evita que un error tardío de ExoPlayer afecte a un canal web. */
    private fun isNativeActive(): Boolean {
        val ch = currentChannel() ?: return false
        return currentSource(ch).isNative && playerView.visibility == View.VISIBLE
    }

    private fun releasePlayer() {
        playerView.player = null
        player?.release()
        player = null
    }

    private fun playNative(src: Source) {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.visibility = View.GONE
        playerView.visibility = View.VISIBLE

        val builder = MediaItem.Builder().setUri(src.url)
        when (src.type) {
            "hls" -> builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            "dash" -> builder.setMimeType(MimeTypes.APPLICATION_MPD)
        }
        player?.apply {
            setMediaItem(builder.build())
            prepare()
            playWhenReady = true
        }
    }

    // ------------------------------------------------------------------
    // Reproductor web (Dailymotion y páginas oficiales)
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.setBackgroundColor(Color.BLACK)
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false   // permite autoplay con sonido
            loadWithOverviewMode = true
            useWideViewPort = true
            userAgentString = userAgentString.replace("; wv", "")
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) {
                if (url == null || url == "about:blank") return
                val ch = currentChannel() ?: return
                val src = currentSource(ch)
                if (src.type == "web") view.evaluateJavascript(FIT_VIDEO_JS, null)
                startAutoplayAttempts()
                loading.visibility = View.GONE
                // En los canales web el banner se queda más rato (puede haber un anuncio antes).
                scheduleBannerHide(BANNER_WEB_MS)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && isWebActive()) handleFailure()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400 && isWebActive()) handleFailure()
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // Bloquea enlaces tipo "abrir en la app" (intent://, market://...).
                val scheme = request.url.scheme ?: return true
                if (scheme != "http" && scheme != "https") return true
                // Si algo intenta sacar la página principal a otra web (un anuncio), no se deja.
                if (request.isForMainFrame) {
                    val ch = currentChannel() ?: return false
                    val allowedHost = Uri.parse(currentSource(ch).url).host ?: return false
                    val host = request.url.host ?: return true
                    return !sameSite(host, allowedHost)
                }
                return false
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // Evita el icono gris de "play" mientras carga el vídeo.
            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
                fullscreenContainer.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                exitWebFullscreen()
            }
        }
    }

    private var autoplayTries = 0
    private var tappedForAutoplay = false
    private val autoplayRunnable = object : Runnable {
        override fun run() {
            if (!isWebActive()) return
            webView.evaluateJavascript(AUTOPLAY_JS) { result ->
                if (!isWebActive()) return@evaluateJavascript
                val state = result?.trim('"') ?: "none"
                if (state == "playing") return@evaluateJavascript   // ya está en marcha: no tocar nada
                // Si no llegamos al vídeo por dentro (reproductor de otra web), un toque real en el centro.
                if (state == "none" && !tappedForAutoplay && autoplayTries >= TAP_AFTER_TRIES) {
                    tappedForAutoplay = true
                    tapCenter()
                }
                autoplayTries++
                if (autoplayTries < AUTOPLAY_MAX_TRIES) handler.postDelayed(this, AUTOPLAY_INTERVAL_MS)
            }
        }
    }

    /** Intenta arrancar el vídeo durante un rato (el reproductor puede tardar en estar listo). */
    private fun startAutoplayAttempts() {
        handler.removeCallbacks(autoplayRunnable)
        autoplayTries = 0
        tappedForAutoplay = false
        handler.postDelayed(autoplayRunnable, AUTOPLAY_INTERVAL_MS)
    }

    /** Simula un toque en el centro del reproductor web, como un dedo en una pantalla táctil. */
    private fun tapCenter() {
        if (webView.width == 0 || webView.height == 0) return
        val x = webView.width / 2f
        val y = webView.height / 2f
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 60, MotionEvent.ACTION_UP, x, y, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    /** telemicro.com.do y live2.telemicro.com.do cuentan como el mismo sitio. */
    private fun sameSite(a: String, b: String): Boolean {
        fun base(h: String) = h.removePrefix("www.").split('.').takeLast(3).joinToString(".")
        return a == b || base(a) == base(b) || a.endsWith("." + b.removePrefix("www.")) || b.endsWith("." + a.removePrefix("www."))
    }

    private fun isWebActive(): Boolean {
        val ch = currentChannel() ?: return false
        return !currentSource(ch).isNative && webView.visibility == View.VISIBLE
    }

    private fun exitWebFullscreen() {
        customView?.let { fullscreenContainer.removeView(it) }
        fullscreenContainer.visibility = View.GONE
        customViewCallback?.onCustomViewHidden()
        customView = null
        customViewCallback = null
    }

    private fun playWeb(src: Source) {
        player?.stop()
        player?.clearMediaItems()
        playerView.visibility = View.GONE
        exitWebFullscreen()
        webView.visibility = View.VISIBLE
        webView.loadUrl(prepareWebUrl(src))
    }

    /** Dailymotion: forzar autoplay y quitar el silencio que ponen las webs. */
    private fun prepareWebUrl(src: Source): String {
        if (src.type != "dailymotion") return src.url
        var u = src.url.replace("mute=true", "mute=false")
        if (!u.contains("autoplay=")) u += (if (u.contains("?")) "&" else "?") + "autoplay=1"
        return u
    }

    // ------------------------------------------------------------------
    // Canales
    // ------------------------------------------------------------------

    private fun sortChannels(list: List<Channel>) = list.filter { it.enabled }.sortedBy { it.number }

    private fun currentChannel(): Channel? = channels.getOrNull(index)

    private fun currentSource(ch: Channel): Source =
        if (usingFallback && ch.fallback != null) ch.fallback else ch.primary

    private fun playCurrent(keepFallback: Boolean) {
        handler.removeCallbacks(autoplayRunnable)
        handler.removeCallbacks(retryRunnable)
        handler.removeCallbacks(playRunnable)
        val ch = currentChannel()
        if (ch == null) {
            loading.visibility = View.GONE
            errorView.setText(R.string.error_no_channels)
            errorView.visibility = View.VISIBLE
            return
        }
        if (!keepFallback) {
            usingFallback = false
            retryCount = 0
        }
        prefs.edit().putInt(PREF_LAST_CHANNEL, ch.number).apply()

        showBanner(ch, autoHide = false)
        errorView.visibility = View.GONE
        loading.visibility = View.VISIBLE

        val src = currentSource(ch)
        if (src.isNative) playNative(src) else playWeb(src)
    }

    /** Reintenta, pasa al plan B y, si nada funciona, muestra el aviso y reintenta más tarde. */
    private fun handleFailure(skipRetries: Boolean = false) {
        val ch = currentChannel() ?: return
        handler.removeCallbacks(retryRunnable)
        if (!skipRetries && retryCount < MAX_RETRIES) {
            retryCount++
            handler.postDelayed(retryRunnable, RETRY_MS)
            return
        }
        if (!usingFallback && ch.fallback != null) {
            usingFallback = true
            retryCount = 0
            playCurrent(keepFallback = true)
            return
        }
        loading.visibility = View.GONE
        errorView.setText(R.string.error_channel)
        errorView.visibility = View.VISIBLE
        retryCount = 0
        handler.postDelayed(retryRunnable, LONG_RETRY_MS)
    }

    /** Cambio de canal con retardo: al pulsar varias veces seguidas solo carga el último. */
    private fun changeChannel(delta: Int) {
        if (channels.isEmpty()) return
        index = ((index + delta) % channels.size + channels.size) % channels.size
        showBanner(channels[index], autoHide = false)
        handler.removeCallbacks(playRunnable)
        handler.postDelayed(playRunnable, ZAP_DELAY_MS)
    }

    private fun goToNumber(number: Int) {
        val i = channels.indexOfFirst { it.number == number }
        if (i >= 0) {
            index = i
            playCurrent(keepFallback = false)
        } else {
            Toast.makeText(this, "El canal $number no existe", Toast.LENGTH_SHORT).show()
        }
    }

    private fun onRemoteChannels(remote: List<Channel>) {
        val list = sortChannels(remote)
        if (list.isEmpty() || list == channels) return
        val previous = currentChannel()
        channels = list
        index = list.indexOfFirst { it.number == previous?.number }.takeIf { it >= 0 } ?: 0
        refreshGuide()
        // Solo recarga si el canal que se está viendo ha cambiado.
        if (channels[index] != previous) playCurrent(keepFallback = false)
    }

    // ------------------------------------------------------------------
    // Banner
    // ------------------------------------------------------------------

    private fun showBanner(ch: Channel, autoHide: Boolean) {
        bannerNumber.text = ch.number.toString()
        bannerName.text = ch.name
        if (channels.size > 1) {
            val next = channels[(index + 1) % channels.size]
            val prev = channels[(index - 1 + channels.size) % channels.size]
            bannerNav.text = "▲ ${next.number} ${next.name}      ▼ ${prev.number} ${prev.name}"
        } else {
            bannerNav.text = ""
        }
        logoLoader.load(ch.logo, bannerLogo)
        bannerLogo.visibility = if (ch.logo.isBlank()) View.GONE else View.VISIBLE
        banner.visibility = View.VISIBLE
        handler.removeCallbacks(hideBannerRunnable)
        if (autoHide) handler.postDelayed(hideBannerRunnable, BANNER_MS)
    }

    private fun scheduleBannerHide(delay: Long) {
        handler.removeCallbacks(hideBannerRunnable)
        handler.postDelayed(hideBannerRunnable, delay)
    }

    // ------------------------------------------------------------------
    // Guía de canales
    // ------------------------------------------------------------------

    private fun setupGuide() {
        guideList.setOnItemClickListener { _, _, position, _ ->
            if (position >= channels.size) {
                keyDebugEnabled = !keyDebugEnabled
                keyDebug.visibility = if (keyDebugEnabled) View.VISIBLE else View.GONE
                keyDebug.text = if (keyDebugEnabled) "Diagnóstico activado: pulsa botones" else ""
                hideGuide()
                return@setOnItemClickListener
            }
            index = position
            hideGuide()
            playCurrent(keepFallback = false)
        }
    }

    private fun refreshGuide() {
        val items = channels.map { "${it.number}   ${it.name}" } + ("🔧  " + getString(R.string.key_diag))
        guideList.adapter = ArrayAdapter(this, R.layout.item_channel, R.id.text, items)
    }

    private fun showGuide() {
        guide.visibility = View.VISIBLE
        guideList.requestFocus()
        guideList.setSelection(index)
    }

    private fun hideGuide() {
        guide.visibility = View.GONE
    }

    // ------------------------------------------------------------------
    // Mando a distancia
    // ------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode

        if (keyDebugEnabled && event.action == KeyEvent.ACTION_DOWN) {
            keyDebug.text = "Tecla: ${KeyEvent.keyCodeToString(code)} ($code)"
        }

        // Con la guía abierta, las flechas y OK los gestiona la lista.
        if (guide.visibility == View.VISIBLE) {
            if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_GUIDE ||
                code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_DPAD_LEFT
            ) {
                if (event.action == KeyEvent.ACTION_DOWN) hideGuide()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (code !in HANDLED_KEYS && code !in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
            return super.dispatchKeyEvent(event)
        }
        // Las teclas que gestionamos no llegan nunca a la WebView.
        if (event.action != KeyEvent.ACTION_DOWN) return true

        when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP ->
                changeChannel(+1)

            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN ->
                changeChannel(-1)

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_INFO -> {
                currentChannel()?.let { showBanner(it, autoHide = true) }
                // En canales web, OK da al play solo si el vídeo no está ya reproduciéndose.
                if (isWebActive()) {
                    webView.evaluateJavascript(AUTOPLAY_JS) { result ->
                        if (result?.trim('"') != "playing" && isWebActive()) tapCenter()
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_MENU ->
                if (event.repeatCount == 0) showGuide()

            KeyEvent.KEYCODE_BACK -> onBackKey()

            else -> if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) {
                typeDigit(code - KeyEvent.KEYCODE_0)
            }
        }
        return true
    }

    /** ATRÁS no cierra la app de golpe: hay que pulsarlo dos veces. */
    private fun onBackKey() {
        if (customView != null) {
            exitWebFullscreen()
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastBackPress < BACK_EXIT_MS) {
            finish()
        } else {
            lastBackPress = now
            Toast.makeText(this, R.string.back_again, Toast.LENGTH_SHORT).show()
        }
    }

    private fun typeDigit(digit: Int) {
        typedNumber += digit.toString()
        numberEntry.text = typedNumber
        numberEntry.visibility = View.VISIBLE
        handler.removeCallbacks(commitNumberRunnable)
        if (typedNumber.length >= 2) commitTypedNumber()
        else handler.postDelayed(commitNumberRunnable, NUMBER_ENTRY_MS)
    }

    private fun commitTypedNumber() {
        handler.removeCallbacks(commitNumberRunnable)
        val n = typedNumber.toIntOrNull()
        typedNumber = ""
        numberEntry.visibility = View.GONE
        if (n != null) goToNumber(n)
    }

    companion object {
        private const val PREF_LAST_CHANNEL = "last_channel"
        private const val BANNER_MS = 4000L
        private const val BANNER_WEB_MS = 8000L
        private const val ZAP_DELAY_MS = 600L
        private const val RETRY_MS = 3000L
        private const val LONG_RETRY_MS = 30000L
        private const val MAX_RETRIES = 2
        private const val BACK_EXIT_MS = 2500L
        private const val NUMBER_ENTRY_MS = 2000L
        private const val AUTOPLAY_INTERVAL_MS = 1500L
        private const val AUTOPLAY_MAX_TRIES = 20
        private const val TAP_AFTER_TRIES = 3

        private val HANDLED_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_BACK
        )

        /**
         * Arranca el vídeo principal si está en pausa y le quita el silencio.
         * No toca anuncios: solo llama a play() sobre el vídeo más grande de la página.
         */
        private const val AUTOPLAY_JS = """
            (function () {
              var vids = [];
              function collect(root, depth) {
                if (!root || depth > 4) return;
                try {
                  var v = root.querySelectorAll('video');
                  for (var i = 0; i < v.length; i++) vids.push(v[i]);
                  var all = root.querySelectorAll('*');
                  for (var j = 0; j < all.length; j++) { if (all[j].shadowRoot) collect(all[j].shadowRoot, depth + 1); }
                  var fr = root.querySelectorAll('iframe');
                  for (var k = 0; k < fr.length; k++) {
                    try { var d = fr[k].contentDocument; if (d) collect(d, depth + 1); } catch (e) {}
                  }
                } catch (e) {}
              }
              collect(document, 0);
              if (!vids.length) return 'none';
              for (var i = 0; i < vids.length; i++) {
                var x = vids[i];
                if (!x.paused && x.readyState > 2) { if (x.muted) x.muted = false; return 'playing'; }
              }
              vids.sort(function (a, b) { return (b.clientWidth * b.clientHeight) - (a.clientWidth * a.clientHeight); });
              var v = vids[0];
              var doc = v.ownerDocument || document;
              var sel = ['.vjs-big-play-button', '.jw-icon-display', '.plyr__control--overlaid', '.fp-play',
                         '[aria-label="Play"]', '[aria-label="Reproducir"]', 'button[class*="play" i]', '[class*="big-play" i]'];
              for (var s = 0; s < sel.length; s++) {
                try { var btn = doc.querySelector(sel[s]); if (btn) { btn.click(); break; } } catch (e) {}
              }
              try { v.muted = false; var p = v.play(); if (p && p.catch) p.catch(function () {}); } catch (e) {}
              return 'paused';
            })();
        """

        /** Para páginas web: estira el vídeo (o el reproductor más grande) a toda la pantalla. */
        private const val FIT_VIDEO_JS = """
            (function () {
              function biggest(list) {
                var best = null, area = 0;
                for (var i = 0; i < list.length; i++) {
                  var r = list[i].getBoundingClientRect(), a = r.width * r.height;
                  if (a > area) { area = a; best = list[i]; }
                }
                return best;
              }
              function fit() {
                var players = document.querySelectorAll('iframe[src*="dailymotion"], iframe[src*="youtube"], iframe[src*="player"], iframe[src*="players"]');
                var el = biggest(players) || biggest(document.querySelectorAll('video')) || biggest(document.querySelectorAll('iframe'));
                if (!el) return;
                document.documentElement.style.background = '#000';
                if (document.body) { document.body.style.background = '#000'; document.body.style.overflow = 'hidden'; }
                el.style.cssText += ';position:fixed!important;top:0!important;left:0!important;' +
                  'width:100vw!important;height:100vh!important;z-index:2147483647!important;' +
                  'background:#000!important;object-fit:contain!important;';
              }
              fit();
              if (!window.__crdFit) { window.__crdFit = setInterval(fit, 2000); }
            })();
        """
    }
}
