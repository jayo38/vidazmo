package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import coil3.SingletonImageLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * Ve un vídeo. La calidad la prepara el servidor (Movil.cs y Tele.cs): da el original solo si la red va sobrada o, si no, una
 * lista con varias calidades. Si algo se corta, se vuelve a pedir el vídeo por donde iba, sin salir de aquí.
 */
@OptIn(UnstableApi::class)
class ReproductorActivity : Activity() {
    private val tareas = MainScope()
    private val id by lazy { intent.getStringExtra("id").orEmpty() }
    private lateinit var player: ExoPlayer
    private lateinit var medidor: DefaultBandwidthMeter

    private var abriendo: Job? = null
    private var vigilante: Job? = null
    private var esconder: Job? = null
    private var saltar: Job? = null

    private var sesion: String? = null
    private var fuente = ""
    private var directo = false
    private var ocupa = 0L
    private var calidad: Format? = null

    private var posicion = 0L
    private var destino: Long? = null
    private var visto = false
    private var saltando = false
    private var paradas = 0
    private var parada = 0L

    /** Hasta dónde había vídeo guardado en los últimos segundos. */
    private val llegado = ArrayDeque<Long>()
    private var fallos = 0
    private var convertir = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.reproductor)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        texto(R.id.titulo).text = intent.getStringExtra("titulo")
        texto(R.id.detalle).text = intent.getStringExtra("detalle")
        posicion = savedInstanceState?.getLong("posicion") ?: intent.getLongExtra("posicion", 0)
        // En un aparato justo, la memoria es para el vídeo
        if (Equipo.ligero(this)) SingletonImageLoader.get(this).memoryCache?.clear()
        mostrar(false)
        abrir()
        tareas.launch {
            var n = 0
            while (true) {
                delay(1_000)
                if (!::player.isInitialized) continue
                pintar()
                prever()
                if (++n % AVISO_S == 0) avisar("Sessions/Playing/Progress")
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("posicion", aqui())
    }

    /** Al salir se guarda por dónde iba. Aquí y no en onStop, que llega después de que el inicio se haya puesto al día. */
    override fun onPause() {
        super.onPause()
        if (isFinishing) parar()
    }

    override fun onStop() {
        super.onStop()
        parar()
        tareas.cancel()
        if (::player.isInitialized) player.release()
        finish()
    }

    private fun texto(id: Int) = findViewById<TextView>(id)

    private fun aqui(): Long = destino ?: if (::player.isInitialized && visto) player.currentPosition else posicion

    // ---- Abrir y volver a abrir ----

    /** Pide el vídeo por donde va. Si no hay red, insiste hasta que la haya. [tope] es lo que se sabe que no cabe. */
    private fun abrir(tope: Long = Long.MAX_VALUE, medido: Long? = null) {
        vigilante?.cancel()
        abriendo?.cancel()
        // Si aún le queda vídeo guardado, se sigue viendo mientras llega el nuevo
        if (!::player.isInitialized || !player.isPlaying) esperar(R.string.cargando)
        abriendo = tareas.launch {
            parar()
            var espera = 1_000L
            while (true) {
                try {
                    return@launch preparar(minOf(medido ?: Long.MAX_VALUE, tope).takeIf { it < Long.MAX_VALUE } ?: Servidor.medir())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Rechazo) {
                    Log.w(TAG, "el servidor no da el vídeo: ${e.codigo}")
                    if (e.codigo in 400..499 || ++fallos > MAXIMO_FALLOS) return@launch rendirse()
                } catch (e: IOException) {
                    Log.i(TAG, "sin red al abrir: $e")
                    esperar(R.string.esperando)
                }
                delay(espera)
                espera = (espera * 2).coerceAtMost(8_000)
            }
        }
    }

    private suspend fun preparar(medido: Long?) {
        val cabe = Servidor.cabe(medido)
        val r = Servidor.objeto(
            "POST", "Items/$id/PlaybackInfo?userId=${Servidor.usuario}",
            JSONObject()
                .put("UserId", Servidor.usuario)
                .put("MediaSourceId", id)
                .put("SubtitleStreamIndex", -1)
                .put("StartTimeTicks", aqui() * 10_000)
                .put("MaxStreamingBitrate", cabe)
                .put("EnableDirectPlay", !convertir)
                .put("EnableDirectStream", !convertir)
                .put("AllowVideoStreamCopy", !convertir)
                .put("AutoOpenLiveStream", true)
                .put("DeviceProfile", Equipo.perfil(this)),
        )
        val f = r.optJSONArray("MediaSources")?.optJSONObject(0)
        // Demasiados vídeos a la vez: puede quedar sitio en un momento
        if (r.optString("ErrorCode") == "RateLimitExceeded") throw Rechazo(503)
        if (f == null) return rendirse()
        sesion = r.getString("PlaySessionId")
        fuente = f.getString("Id")
        ocupa = f.optLong("Bitrate")
        directo = f.optBoolean("SupportsDirectPlay")
        val url = when {
            directo -> "${Servidor.direccion}/Videos/$id/stream?static=true&mediaSourceId=$fuente&PlaySessionId=$sesion&deviceId=${Uri.encode(Servidor.aparato)}"
            f.has("TranscodingUrl") -> Servidor.direccion + f.getString("TranscodingUrl")
            else -> return rendirse()
        }
        Log.i(TAG, "abre en ${aqui() / 1000} s: ${if (directo) "original" else "convertido"}, medido $medido, cabe $cabe, ocupa $ocupa")
        posicion = aqui()
        visto = false
        calidad = null
        llegado.clear()
        // Reproductor nuevo cada vez: el medidor del anterior recuerda una red que ya no es y empezaría demasiado alto
        val seguir = !::player.isInitialized || player.playWhenReady
        if (::player.isInitialized) player.release()
        crear(cabe)
        Log.i(TAG, "cambia")
        player.setMediaItem(
            MediaItem.Builder().setUri(url).setMimeType(if (directo) null else MimeTypes.APPLICATION_M3U8).build(),
            posicion,
        )
        player.prepare()
        player.playWhenReady = seguir
        avisar("Sessions/Playing")
    }

    private fun crear(cabe: Long) {
        medidor = DefaultBandwidthMeter.Builder(this).setInitialBitrateEstimate(cabe).setResetOnNetworkTypeChange(false).build()
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(CORTE_MS).setReadTimeoutMs(CORTE_MS)
            .setDefaultRequestProperties(mapOf("Authorization" to Servidor.cabecera))
        val reserva = Equipo.reserva(this)
        val salidas = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        player = ExoPlayer.Builder(this, salidas)
            .setBandwidthMeter(medidor)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http).setLoadErrorHandlingPolicy(Insistir()))
            // Sube despacio: solo con 20 s guardados
            .setTrackSelector(DefaultTrackSelector(this, AdaptiveTrackSelection.Factory(20_000, 25_000, 25_000, 0.7f)))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(60_000, 120_000, 2_000, 5_000)
                    .setTargetBufferBytes(reserva)
                    .setPrioritizeTimeOverSizeThresholds(false)
                    .build(),
            )
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setSeekParameters(SeekParameters.CLOSEST_SYNC)
            .build()
        player.setVideoSurfaceView(findViewById<SurfaceView>(R.id.imagen))
        player.addListener(escucha)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoInputFormatChanged(t: AnalyticsListener.EventTime, format: Format, cambio: DecoderReuseEvaluation?) {
                if (format.bitrate != calidad?.bitrate || format.height != calidad?.height) Log.i(TAG, "calidad ${format.width}x${format.height} ${format.bitrate} b/s")
                calidad = format
            }
        })
        Log.i(TAG, "reproductor con ${reserva / 1_048_576} MB de reserva")
    }

    /** Si se corta la wifi no da error: espera y sigue. Solo se rinde si es el servidor quien dice que no. */
    private class Insistir : DefaultLoadErrorHandlingPolicy() {
        override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

        override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
            val dice = info.exception as? InvalidResponseCodeException ?: return super.getRetryDelayMsFor(info)
            // Con el original, el servidor corta a propósito cuando no llega a tiempo: hay que volver a pedirlo ya
            val original = "static=true" in dice.dataSpec.uri.toString()
            return if (original || info.errorCount > 3) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
    }

    private val escucha = object : Player.Listener {
        override fun onPlaybackStateChanged(estado: Int) {
            when (estado) {
                Player.STATE_READY -> {
                    if (!visto) Log.i(TAG, "se ve")
                    if (parada > 0) Log.i(TAG, "sigue, tras ${(SystemClock.elapsedRealtime() - parada) / 1000.0} s parado")
                    parada = 0
                    visto = true
                    saltando = false
                    fallos = 0
                    vigilante?.cancel()
                    listo()
                }
                Player.STATE_BUFFERING -> if (visto) {
                    esperar(R.string.cargando)
                    if (!saltando) {
                        paradas++
                        parada = SystemClock.elapsedRealtime()
                        Log.i(TAG, "parada $paradas, en ${player.currentPosition / 1000} s")
                    }
                    vigilar()
                }
                Player.STATE_ENDED -> finish()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            avisar("Sessions/Playing/Progress")
            pintar()
        }

        override fun onVideoSizeChanged(v: VideoSize) = encajar(v)

        override fun onPlayerError(e: PlaybackException) {
            Log.w(TAG, "error ${e.errorCodeName}: ${e.cause}")
            // Ya se está pidiendo otra vez
            if (abriendo?.isActive == true) return esperar(R.string.cargando)
            // De 2000 a 2999 es la red o el servidor; lo demás, que el aparato no puede con el archivo
            if (e.errorCode !in 2000..2999) {
                if (convertir) return rendirse()
                convertir = true
            }
            if (++fallos > MAXIMO_FALLOS) rendirse() else abrir()
        }
    }

    /**
     * Parado demasiado rato. Si la red contesta es que lo que se está bajando no cabe: se pide otra vez con lo que da ahora.
     * Si no contesta, la wifi está cortada y el reproductor sigue solo cuando vuelva.
     */
    private fun vigilar() {
        vigilante?.cancel()
        vigilante = tareas.launch {
            var cortada = false
            while (true) {
                delay(PARADA_MS)
                if (!player.playWhenReady) continue
                val ahora = Servidor.medir()
                if (ahora == null) {
                    cortada = true
                    esperar(R.string.esperando)
                    continue
                }
                // Acaba de volver: el reproductor ya sigue solo, y que se parase no dice nada de lo que cabe
                if (cortada) {
                    cortada = false
                    esperar(R.string.cargando)
                    delay(VUELTA_MS)
                    continue
                }
                if (player.playbackState != Player.STATE_BUFFERING) return@launch
                val actual = calidad?.bitrate?.takeIf { it > 0 }?.toLong() ?: ocupa
                val tope = minOf(ahora, (actual * 0.9).toLong())
                Log.i(TAG, "no llega a tiempo: se pide otra vez para $tope b/s")
                Servidor.recordar(tope)
                // Aparte, porque abrir() para esta espera
                tareas.launch { abrir(tope, ahora) }
                return@launch
            }
        }
    }

    /**
     * Con una sola calidad (el original) no se puede bajar sobre la marcha. Si lo guardado se va gastando y queda poco, se
     * pide convertido antes de que se pare.
     */
    private fun prever() {
        if (!visto || !player.isPlaying || abriendo?.isActive == true || player.bufferedPercentage >= 100) return llegado.clear()
        if (player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.length > 1 }) return
        llegado.addLast(player.bufferedPosition)
        if (llegado.size <= MIRAR_S) return
        // Segundos de vídeo que llegan por segundo
        val llega = (player.bufferedPosition - llegado.removeFirst()) / (MIRAR_S * 1000.0)
        if (llega > 0.8 || player.totalBufferedDuration > POCO_MS) return
        // Con el original se sabe al momento; lo demás llega en trozos de varios segundos
        val ahora = if (directo) (player.bufferedPosition - llegado[llegado.size - 3]) / 2_000.0 else llega
        val cabe = (ocupa * ahora).toLong().coerceAtLeast(1)
        Log.i(TAG, "el original no llega a tiempo: se pide convertido para $cabe b/s")
        Servidor.recordar(cabe)
        llegado.clear()
        abrir(cabe, cabe)
    }

    private fun rendirse() {
        Toast.makeText(this, R.string.nada, Toast.LENGTH_LONG).show()
        finish()
    }

    // ---- Avisos al servidor ----

    private fun avisar(ruta: String) {
        val s = sesion ?: return
        val cuerpo = JSONObject()
            .put("ItemId", id).put("MediaSourceId", fuente).put("PlaySessionId", s)
            .put("PositionTicks", aqui() * 10_000)
            // Cargando también cuenta como parado: así sabe el servidor que no llega a tiempo
            .put("IsPaused", !player.isPlaying)
            .put("CanSeek", true).put("PlayMethod", if (directo) "DirectPlay" else "Transcode")
        Avisos.enviar(ruta, cuerpo, if (ruta == "Sessions/Playing") 3 else 1)
    }

    private fun parar() {
        val s = sesion ?: return
        sesion = null
        Avisos.enviar(
            "Sessions/Playing/Stopped",
            JSONObject().put("ItemId", id).put("MediaSourceId", fuente).put("PlaySessionId", s).put("PositionTicks", aqui() * 10_000), 6,
        )
    }

    // ---- Pantalla ----

    private fun esperar(aviso: Int) {
        findViewById<View>(R.id.espera).visibility = View.VISIBLE
        texto(R.id.aviso).setText(aviso)
    }

    private fun listo() {
        findViewById<View>(R.id.espera).visibility = View.GONE
    }

    /** La imagen entera, sin deformarla. */
    private fun encajar(v: VideoSize) {
        val raiz = findViewById<View>(R.id.raiz)
        if (v.width == 0 || v.height == 0 || raiz.width == 0) return
        val forma = v.width * v.pixelWidthHeightRatio / v.height
        val vista = findViewById<View>(R.id.imagen)
        val ancho = minOf(raiz.width, (raiz.height * forma).toInt())
        val alto = minOf(raiz.height, (raiz.width / forma).toInt())
        if (vista.width != ancho || vista.height != alto) vista.layoutParams = (vista.layoutParams as FrameLayout.LayoutParams).apply { width = ancho; height = alto }
    }

    private val controles get() = findViewById<View>(R.id.controles)

    private fun mostrar(quedarse: Boolean) {
        controles.visibility = View.VISIBLE
        pintar()
        esconder?.cancel()
        if (!quedarse) esconder = tareas.launch {
            delay(CONTROLES_MS)
            controles.visibility = View.GONE
        }
    }

    private fun pintar() {
        if (!::player.isInitialized || controles.visibility != View.VISIBLE) return
        val total = player.duration.takeIf { it > 0 } ?: 0
        val barra = findViewById<ProgressBar>(R.id.barra)
        if (total > 0) {
            barra.progress = (aqui() * 1000 / total).toInt()
            barra.secondaryProgress = (player.bufferedPosition * 1000 / total).toInt()
        }
        texto(R.id.tiempo).text = (if (player.playWhenReady) "" else "❚❚  ") + hora(aqui()) + " / " + hora(total)
        val ahora = calidad
        val cual = if (directo) getString(R.string.directo) else (ahora?.bitrate ?: 0).takeIf { it > 0 }?.let { mega(it.toLong()) + " Mb/s" }.orEmpty()
        texto(R.id.estado).text = getString(R.string.estado, "${ahora?.height ?: 0}p $cual", player.totalBufferedDuration / 1000, mega(medidor.bitrateEstimate), paradas)
    }

    private fun mega(b: Long) = String.format(Locale.getDefault(), "%.1f", b / 1e6)

    private fun hora(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    // ---- Mando ----

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val salto = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -ATRAS_MS
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> ADELANTE_MS
            else -> 0
        }
        if (salto != 0L) {
            // Dejándolo pulsado va más deprisa
            if (e.action == KeyEvent.ACTION_DOWN) mover(salto * (1 + e.repeatCount / 10))
            return true
        }
        val propia = e.keyCode in listOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        )
        if (!propia) return super.dispatchKeyEvent(e)
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return true
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> Unit
            KeyEvent.KEYCODE_MEDIA_PLAY -> pausa(false)
            KeyEvent.KEYCODE_MEDIA_PAUSE -> pausa(true)
            else -> pausa(::player.isInitialized && player.playWhenReady)
        }
        mostrar(::player.isInitialized && !player.playWhenReady)
        return true
    }

    private fun pausa(si: Boolean) {
        if (::player.isInitialized) player.playWhenReady = !si
    }

    /** Junta varias pulsaciones en un solo salto: con mala red, cada uno es volver a cargar. */
    private fun mover(ms: Long) {
        if (!::player.isInitialized || !visto) return
        val total = player.duration.takeIf { it > 0 } ?: return
        destino = (aqui() + ms).coerceIn(0, (total - 5_000).coerceAtLeast(0))
        mostrar(!player.playWhenReady)
        saltar?.cancel()
        saltar = tareas.launch {
            delay(600)
            val a = destino ?: return@launch
            saltando = true
            player.seekTo(a)
            destino = null
        }
    }

    /** Atrás esconde los controles y, si no los hay, sale. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (controles.visibility == View.VISIBLE && visto) {
            esconder?.cancel()
            controles.visibility = View.GONE
        } else {
            finish()
        }
    }

    private companion object {
        const val AVISO_S = 5
        const val CORTE_MS = 8_000
        const val PARADA_MS = 5_000L
        const val VUELTA_MS = 5_000L
        const val MIRAR_S = 5
        const val POCO_MS = 12_000L
        const val CONTROLES_MS = 4_000L
        const val ATRAS_MS = 10_000L
        const val ADELANTE_MS = 30_000L
        const val MAXIMO_FALLOS = 5
    }
}

/** Lo que se le cuenta al servidor sigue aunque se cierre la pantalla, y de uno en uno para que llegue en orden. */
object Avisos {
    private val tareas = MainScope()
    private val turno = Mutex()

    /** Con [veces] en 1 se salta si aún hay otro sin llegar. El de parar lleva por dónde iba: sin red, se insiste un rato. */
    fun enviar(ruta: String, cuerpo: JSONObject, veces: Int) {
        if (veces == 1 && turno.isLocked) return
        tareas.launch(Dispatchers.Main.immediate) {
            turno.withLock {
                for (n in 1..veces) {
                    try {
                        Servidor.pedir("POST", ruta, cuerpo)
                        break
                    } catch (_: Rechazo) {
                        break
                    } catch (_: IOException) {
                        if (n < veces) delay(n * 2_000L)
                    }
                }
            }
        }
    }

    /** Espera un poco a que llegue lo último, para que «Seguir viendo» salga al día. */
    suspend fun esperar() {
        withTimeoutOrNull(3_000) { turno.withLock { } }
    }
}
