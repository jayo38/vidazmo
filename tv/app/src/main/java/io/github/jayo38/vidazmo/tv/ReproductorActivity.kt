package io.github.jayo38.vidazmo.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.text.TextOutput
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Date
import java.util.Locale

/**
 * Ve un vídeo. La calidad la prepara el servidor (Movil.cs y Tele.cs): da el original solo si la red va sobrada o, si no, una
 * lista con varias calidades. Mandos en pantalla, audio, subtítulos, saltar intro y capítulo siguiente.
 */
@OptIn(UnstableApi::class)
class ReproductorActivity : Pantalla() {
    private data class PistaAudio(val indice: Int, val idioma: String, val titulo: String, val nombre: String, val esVo: Boolean) {
        val espanol get() = idioma.startsWith("es", true) || idioma.startsWith("spa", true)
    }
    private data class PistaSub(val indice: Int, val idioma: String, val titulo: String, val nombre: String, val forzado: Boolean, val codec: String, val url: String, val pegado: Boolean)
    private data class SegmentoIntro(val inicioMs: Long, val finMs: Long)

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

    private var pistasAudio: List<PistaAudio> = emptyList()
    private var pistasSubs: List<PistaSub> = emptyList()
    private var audioIndex: Int? = null
    private var subIndex: Int = -1
    private var pistaElegidaManual = false

    private var intros: List<SegmentoIntro> = emptyList()
    private var introActiva: SegmentoIntro? = null
    private var introSaltadaAuto = false
    private var siguiente: JSONObject? = null
    private var serie = ""
    private var ficha = JSONObject()
    private lateinit var temporadas: TemporadasVista

    /** Cuánto más tarde salen los subtítulos. Lo lee el hilo del reproductor. */
    @Volatile private var desfaseMs = 0L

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
        if (intent.hasExtra("audioIndex")) {
            audioIndex = intent.getIntExtra("audioIndex", -1).takeIf { it >= 0 }
            pistaElegidaManual = true
        }
        if (intent.hasExtra("subIndex")) {
            subIndex = intent.getIntExtra("subIndex", -1)
            pistaElegidaManual = true
        }

        prepararMandos()

        // En un aparato justo, la memoria es para el vídeo
        if (Equipo.ligero(this)) SingletonImageLoader.get(this).memoryCache?.clear()
        cargarSegmentosIntro()
        buscarSiguiente()
        abrir()
        tareas.launch {
            var n = 0
            while (true) {
                delay(1_000)
                if (!::player.isInitialized) continue
                pintar()
                comprobarIntro()
                prever()
                if (++n % AVISO_S == 0) contar("Sessions/Playing/Progress")
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("posicion", aqui())
    }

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

    // ---- Saltar intro (MediaSegments de Jellyfin) ----

    private fun cargarSegmentosIntro() {
        if (Tema.saltarIntro == "off") return
        tareas.launch {
            runCatching {
                val r = Servidor.objeto("GET", "MediaSegments/$id")
                val arr = r.optJSONArray("Items") ?: JSONArray()
                val lista = mutableListOf<SegmentoIntro>()
                for (i in 0 until arr.length()) {
                    val s = arr.getJSONObject(i)
                    if (s.texto("Type").equals("Intro", ignoreCase = true)) {
                        val ini = s.optLong("StartTicks", 0L) / 10_000
                        val fin = s.optLong("EndTicks", 0L) / 10_000
                        if (fin > ini + 2_000) lista += SegmentoIntro(ini, fin)
                    }
                }
                intros = lista
            }
        }
    }

    private fun comprobarIntro() {
        if (!visto || intros.isEmpty() || Tema.saltarIntro == "off") return
        val pos = aqui()
        val actual = intros.firstOrNull { pos in it.inicioMs..(it.finMs - 1_500) }
        introActiva = actual
        val btn = texto(R.id.btn_saltar_intro)
        if (actual == null) {
            btn.visibility = View.GONE
            introSaltadaAuto = false
            return
        }
        if (Tema.saltarIntro == "auto" && !introSaltadaAuto) {
            introSaltadaAuto = true
            saltarIntroAhora()
            avisar("Intro saltada")
            return
        }
        if (btn.visibility != View.VISIBLE) {
            btn.visibility = View.VISIBLE
            if (!mandosVisibles) btn.requestFocus()
        }
    }

    private fun saltarIntroAhora() {
        val seg = introActiva ?: return
        if (!::player.isInitialized) return
        saltando = true
        // Exacto: el fotograma clave más cercano puede caer dentro de la intro
        player.setSeekParameters(SeekParameters.EXACT)
        player.seekTo(seg.finMs)
        player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
        introActiva = null
        if (mandosVisibles) btnPlay.requestFocus()
        texto(R.id.btn_saltar_intro).visibility = View.GONE
    }

    // ---- Audio (con VO) y Subtítulos ----

    private fun leerPistas(f: JSONObject) {
        val streams = f.optJSONArray("MediaStreams") ?: JSONArray()
        val auds = mutableListOf<PistaAudio>()
        val subs = mutableListOf<PistaSub>()
        for (i in 0 until streams.length()) {
            val s = streams.getJSONObject(i)
            when (s.texto("Type")) {
                "Audio" -> {
                    val lang = s.texto("Language")
                    val title = s.texto("DisplayTitle").ifEmpty { s.texto("Title").ifEmpty { lang.uppercase(Locale.ROOT).ifEmpty { "Audio ${auds.size + 1}" } } }
                    auds += PistaAudio(s.getInt("Index"), lang, title, nombrePista(s, title), s.optBoolean("IsOriginal"))
                }
                "Subtitle" -> {
                    val lang = s.texto("Language")
                    val title = s.texto("DisplayTitle").ifEmpty { s.texto("Title").ifEmpty { lang.uppercase(Locale.ROOT).ifEmpty { "Subtítulo ${subs.size + 1}" } } }
                    val url = s.texto("DeliveryUrl")
                    subs += PistaSub(s.getInt("Index"), lang, title, nombrePista(s, title), s.optBoolean("IsForced"), s.texto("Codec"), url, s.texto("DeliveryMethod") == "Encode")
                }
            }
        }
        pistasAudio = auds
        pistasSubs = subs

        if (!pistaElegidaManual) {
            val delServidor = auds.firstOrNull { it.indice == f.optInt("DefaultAudioStreamIndex", -1) } ?: auds.firstOrNull()
            val elegida = when (Tema.audioPreferido) {
                "vo" -> auds.firstOrNull { it.esVo }
                "es" -> auds.firstOrNull { it.espanol }
                else -> null
            } ?: delServidor
            audioIndex = elegida?.indice
            val comoElServidor = elegida == delServidor
            val cuales = Tema.subtitulosPreferidos.let { if (it != "auto" || comoElServidor) it else if (elegida?.espanol == true) "forzados" else "es" }
            subIndex = when (cuales) {
                "auto" -> f.optInt("DefaultSubtitleStreamIndex", -1)
                "off" -> -1
                "forzados" -> subs.firstOrNull { it.forzado && (it.idioma.startsWith("es", true) || it.idioma.startsWith("spa", true)) }?.indice ?: -1
                else -> subs.firstOrNull { !it.forzado && (it.idioma.startsWith("es", true) || it.idioma.startsWith("spa", true)) }?.indice
                    ?: subs.firstOrNull { it.idioma.startsWith("es", true) || it.idioma.startsWith("spa", true) }?.indice ?: -1
            }
        }
    }

    private fun elegirAudio() = Panel.elegir(
        this, getString(R.string.audio), pistasAudio.map { it.nombre }.ifEmpty { listOf("No hay más") },
        pistasAudio.indexOfFirst { it.indice == audioIndex }, { mostrar(findViewById(R.id.btn_audio)) },
    ) { i ->
        val elegida = pistasAudio.getOrNull(i)
        if (elegida != null && elegida.indice != audioIndex) {
            audioIndex = elegida.indice
            pistaElegidaManual = true
            // En el original están todas las pistas: se cambia sin volver a abrir
            if (directo && aplicarAudioDirecto()) contar("Sessions/Playing/Progress") else abrir()
        }
    }

    /** Por su sitio en el archivo y no por idioma: puede haber dos en español, castellano y latino. */
    private fun aplicarAudioDirecto(): Boolean {
        if (!::player.isInitialized) return false
        val grupos = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        val grupo = grupos.getOrNull(pistasAudio.indexOfFirst { it.indice == audioIndex }) ?: return false
        if (grupos.size != pistasAudio.size || !grupo.isTrackSupported(0)) return false
        if (!grupo.isSelected) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(grupo.mediaTrackGroup, 0))
                .build()
        }
        return true
    }

    private fun elegirSubtitulos() = Panel.elegir(
        this, getString(R.string.subtitulos), listOf(getString(R.string.desactivados)) + pistasSubs.map { it.nombre },
        pistasSubs.indexOfFirst { it.indice == subIndex } + 1, { mostrar(findViewById(R.id.btn_subs)) },
    ) { i ->
        val nuevo = if (i == 0) -1 else pistasSubs[i - 1].indice
        if (nuevo != subIndex) {
            val eraPegado = subActivo?.pegado == true
            subIndex = nuevo
            pistaElegidaManual = true
            subtitulos.mostrar(emptyList())
            if (nuevo == -1 && ::player.isInitialized && !eraPegado) {
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            } else {
                abrir()
            }
        }
    }

    // ---- Capítulo siguiente ----

    private fun buscarSiguiente() {
        tareas.launch {
            try {
                serie = Servidor.serie(id)
                if (serie.isEmpty()) return@launch
                findViewById<View>(R.id.btn_episodios).visibility = View.VISIBLE
                siguiente = Servidor.siguiente(id, serie)
                findViewById<View>(R.id.btn_siguiente).visibility = if (siguiente == null) View.GONE else View.VISIBLE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Solo falta el botón
            }
        }
    }

    private fun verSiguiente() {
        val c = siguiente ?: return
        abrirCapitulo(c.getString("Id"), Servidor.nombreCapitulo(c), c.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0)
    }

    private fun abrirCapitulo(cual: String, detalle: String, posicion: Long) {
        // Antes de abrir el otro: los aparatos justos no pueden con dos vídeos a la vez
        parar()
        abriendo?.cancel()
        vigilante?.cancel()
        if (::player.isInitialized) player.release()
        startActivity(
            Intent(this, ReproductorActivity::class.java)
                .putExtra("id", cual.replace("-", ""))
                .putExtra("titulo", intent.getStringExtra("titulo"))
                .putExtra("detalle", detalle)
                .putExtra("posicion", posicion / 10_000),
        )
        finish()
    }

    private fun verEpisodios() {
        tareas.launch {
            try {
                val lista = Servidor.objeto("GET", "Vidazmo/Tv/Ficha/$serie").optJSONArray("temporadas").objetos()
                temporadas.poner(lista, id, getString(R.string.viendo_ahora)) { e ->
                    capaEpisodios.visibility = View.GONE
                    if (e.getString("id").replace("-", "") == id) mostrar(btnPlay) else abrirCapitulo(e.getString("id"), nombreEpisodio(e), e.optLong("posicion"))
                }
                ocultar()
                capaEpisodios.visibility = View.VISIBLE
                // Cuando la fila ya tenga tarjetas
                temporadas.episodios.lista.post { temporadas.episodios.lista.requestFocus() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                avisar(R.string.sin_conexion)
            }
        }
    }

    // ---- Más opciones ----

    private fun verMas() {
        var info = false
        Panel(this, getString(R.string.mas_opciones)).apply {
            fila(getString(R.string.desplazar_subs), R.drawable.ic_subtitulos) { ajustarSubtitulos() }
            fila(getString(R.string.info_video), R.drawable.ic_info) {
                info = true
                verInfo()
            }
        }.ver { if (!info && ajuste.visibility != View.VISIBLE) mostrar(findViewById(R.id.btn_mas)) }
    }

    private fun ajustarSubtitulos() {
        val s = subActivo ?: return avisar(R.string.sin_subs)
        if (s.pegado) return avisar(R.string.subs_pegados)
        ocultar()
        moverSubtitulos(0)
        ajuste.visibility = View.VISIBLE
    }

    private fun moverSubtitulos(ms: Long) {
        desfaseMs = (desfaseMs + ms).coerceIn(-MAXIMO_DESFASE_MS, MAXIMO_DESFASE_MS)
        texto(R.id.ajuste_valor).text = getString(R.string.ajuste_subs, String.format(Locale.getDefault(), if (desfaseMs == 0L) "%.1f" else "%+.1f", desfaseMs / 1000.0))
    }

    /** Qué se está viendo y por qué el servidor lo convierte, si lo convierte. */
    private fun verInfo() = Panel(this, getString(R.string.info_video)).apply {
        fun dato(nombre: String, vararg valores: String) {
            val v = valores.filter { it.isNotEmpty() }
            if (v.isEmpty()) return
            rotulo(nombre)
            texto(v.joinToString("\n"))
        }
        val video = ficha.optJSONArray("MediaStreams").objetos().firstOrNull { it.texto("Type") == "Video" }
        val ahora = calidad
        val sub = subActivo
        val motivos = Uri.parse(ficha.texto("TranscodingUrl")).getQueryParameter("TranscodeReasons").orEmpty().split(',').filter { it.isNotEmpty() }
        dato(
            "Cómo llega",
            if (directo) "Original, sin convertir" else "Convertido por el servidor",
            if (directo) "" else motivos.map { MOTIVOS[it] ?: it }.distinct().joinToString(", ").ifEmpty { if (convertir) "el original no se abría" else "" }.let { if (it.isEmpty()) "" else "Motivo: $it" },
            if (ahora == null || ahora.width <= 0) "" else "Viendo ${ahora.width}x${ahora.height}" + (ahora.bitrate.takeIf { it > 0 && !directo }?.let { " · ${mega(it.toLong())} Mb/s" } ?: ""),
        )
        dato("Archivo", video?.texto("DisplayTitle").orEmpty(), listOf(ficha.texto("Container").uppercase(Locale.ROOT), if (ocupa > 0) mega(ocupa) + " Mb/s" else "").filter { it.isNotEmpty() }.joinToString(" · "))
        dato("Sonido", pistasAudio.firstOrNull { it.indice == audioIndex }?.titulo.orEmpty())
        dato("Subtítulos", sub?.titulo ?: getString(R.string.desactivados), if (sub?.pegado == true) "Pegados a la imagen" else "")
        if (::medidor.isInitialized) dato("Conexión", "${mega(medidor.bitrateEstimate)} Mb/s · ${player.totalBufferedDuration / 1000} s guardados · $paradas paradas")
        fila(getString(R.string.cerrar)) {}
    }.ver { mostrar(findViewById(R.id.btn_mas)) }

    // ---- Abrir y volver a abrir ----

    private fun abrir(tope: Long = Long.MAX_VALUE, medido: Long? = null) {
        vigilante?.cancel()
        abriendo?.cancel()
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
        val peticion = JSONObject()
            .put("UserId", Servidor.usuario)
            .put("MediaSourceId", id)
            .put("StartTimeTicks", aqui() * 10_000)
            .put("MaxStreamingBitrate", cabe)
            .put("EnableDirectPlay", !convertir)
            .put("EnableDirectStream", !convertir)
            .put("AllowVideoStreamCopy", !convertir)
            .put("AutoOpenLiveStream", true)
            .put("DeviceProfile", Equipo.perfil(this))
        audioIndex?.let { peticion.put("AudioStreamIndex", it) }
        // La primera vez no se sabe cuáles tocan: los dice el servidor
        if (pistasSubs.isNotEmpty() || pistaElegidaManual) peticion.put("SubtitleStreamIndex", subIndex)

        val r = Servidor.objeto("POST", "Items/$id/PlaybackInfo?userId=${Servidor.usuario}", peticion)
        val f = r.optJSONArray("MediaSources")?.optJSONObject(0)
        if (r.texto("ErrorCode") == "RateLimitExceeded") throw Rechazo(503)
        if (f == null) return rendirse()
        val pedido = audioIndex ?: f.optInt("DefaultAudioStreamIndex", -1)
        leerPistas(f)
        // Convertido solo lleva un audio: si en esta tele se prefiere otro, hay que volver a pedirlo
        if (!f.optBoolean("SupportsDirectPlay") && pedido >= 0 && audioIndex != pedido) return preparar(medido)
        ficha = f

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
        val seguir = !::player.isInitialized || player.playWhenReady
        if (::player.isInitialized) player.release()
        crear(cabe)

        val itemBuilder = MediaItem.Builder()
            .setUri(url)
            .setMimeType(if (directo) null else MimeTypes.APPLICATION_M3U8)

        // Si hay subtítulo seleccionado, adjuntamos su pista desde Jellyfin. Si va pegado a la imagen, ya está puesto
        val sub = subActivo?.takeIf { !it.pegado }
        if (sub != null) {
            val subUrl = if (sub.url.isNotEmpty()) {
                if (sub.url.startsWith("http")) sub.url else Servidor.direccion + sub.url
            } else {
                "${Servidor.direccion}/Videos/$id/$fuente/Subtitles/${sub.indice}/0/Stream.vtt"
            }
            val mime = when {
                subUrl.contains(".srt", true) -> MimeTypes.APPLICATION_SUBRIP
                subUrl.contains(".ass", true) || subUrl.contains(".ssa", true) -> MimeTypes.TEXT_SSA
                else -> MimeTypes.TEXT_VTT
            }
            itemBuilder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(subUrl))
                        .setMimeType(mime)
                        .setLanguage(sub.idioma.ifEmpty { "es" })
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build(),
                ),
            )
        }

        player.setMediaItem(itemBuilder.build(), posicion)
        // Aplicar idioma de audio y estado de subtítulos en ExoPlayer
        val params = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, sub == null)
        pistasAudio.firstOrNull { it.indice == audioIndex }?.idioma?.takeIf { it.isNotEmpty() }?.let {
            params.setPreferredAudioLanguage(it)
        }
        player.trackSelectionParameters = params.build()

        player.prepare()
        player.playWhenReady = seguir
        contar("Sessions/Playing")
    }

    private fun crear(cabe: Long) {
        medidor = DefaultBandwidthMeter.Builder(this).setInitialBitrateEstimate(cabe).setResetOnNetworkTypeChange(false).build()
        val http = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(CORTE_MS).setReadTimeoutMs(CORTE_MS)
            .setDefaultRequestProperties(mapOf("Authorization" to Servidor.cabecera))
        val reserva = Equipo.reserva(this)
        val salidas = Salidas().setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        player = ExoPlayer.Builder(this, salidas)
            .setBandwidthMeter(medidor)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http).setLoadErrorHandlingPolicy(Insistir()))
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

    /** Los subtítulos van con el reloj adelantado o atrasado; el resto, igual. */
    private inner class Salidas : DefaultRenderersFactory(this) {
        override fun buildTextRenderers(context: Context, output: TextOutput, outputLooper: Looper, extensionRendererMode: Int, out: ArrayList<Renderer>) {
            val antes = out.size
            super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
            for (i in antes until out.size) out[i] = object : ForwardingRenderer(out[i]) {
                override fun render(positionUs: Long, elapsedRealtimeUs: Long) = super.render(positionUs - desfaseMs * 1_000, elapsedRealtimeUs)
            }
        }
    }

    private class Insistir : DefaultLoadErrorHandlingPolicy() {
        override fun getMinimumLoadableRetryCount(dataType: Int) = Int.MAX_VALUE

        override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
            val dice = info.exception as? InvalidResponseCodeException ?: return super.getRetryDelayMsFor(info)
            val original = "static=true" in dice.dataSpec.uri.toString()
            return if (original || info.errorCount > 3) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
    }

    private val escucha = object : Player.Listener {
        override fun onCues(cueGroup: CueGroup) {
            subtitulos.mostrar(if (subIndex == -1) emptyList() else cueGroup.cues)
        }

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
            contar("Sessions/Playing/Progress")
            pintar()
        }

        override fun onVideoSizeChanged(v: VideoSize) = encajar(v)

        override fun onTracksChanged(tracks: Tracks) {
            if (directo) aplicarAudioDirecto()
        }

        override fun onPlayerError(e: PlaybackException) {
            Log.w(TAG, "error ${e.errorCodeName}: ${e.cause}")
            if (abriendo?.isActive == true) return esperar(R.string.cargando)
            if (e.errorCode !in 2000..2999) {
                if (convertir) return rendirse()
                convertir = true
            }
            if (++fallos > MAXIMO_FALLOS) rendirse() else abrir()
        }
    }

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
                tareas.launch { abrir(tope, ahora) }
                return@launch
            }
        }
    }

    private fun prever() {
        if (!visto || !player.isPlaying || abriendo?.isActive == true || player.bufferedPercentage >= 100) return llegado.clear()
        if (player.currentTracks.groups.any { it.type == C.TRACK_TYPE_VIDEO && it.length > 1 }) return
        llegado.addLast(player.bufferedPosition)
        if (llegado.size <= MIRAR_S) return
        val llega = (player.bufferedPosition - llegado.removeFirst()) / (MIRAR_S * 1000.0)
        if (llega > 0.8 || player.totalBufferedDuration > POCO_MS) return
        val ahora = if (directo) (player.bufferedPosition - llegado[llegado.size - 3]) / 2_000.0 else llega
        val cabe = (ocupa * ahora).toLong().coerceAtLeast(1)
        Log.i(TAG, "el original no llega a tiempo: se pide convertido para $cabe b/s")
        Servidor.recordar(cabe)
        llegado.clear()
        abrir(cabe, cabe)
    }

    private fun rendirse() {
        avisar(R.string.nada)
        finish()
    }

    // ---- Avisos al servidor ----

    private fun contar(ruta: String) {
        val s = sesion ?: return
        val cuerpo = JSONObject()
            .put("ItemId", id).put("MediaSourceId", fuente).put("PlaySessionId", s)
            .put("PositionTicks", aqui() * 10_000)
            .put("IsPaused", !player.isPlaying)
            .put("CanSeek", true).put("PlayMethod", if (directo) "DirectPlay" else "Transcode")
            .put("SubtitleStreamIndex", subIndex)
        // Lo que ponga el ajuste de esta tele no cuenta como elegido para la serie
        if (pistaElegidaManual || Tema.audioPreferido == "auto") cuerpo.put("AudioStreamIndex", audioIndex)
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
    private val mandosVisibles get() = controles.visibility == View.VISIBLE
    private val subtitulos get() = findViewById<SubtitulosView>(R.id.subtitulo)
    private val subActivo get() = pistasSubs.firstOrNull { it.indice == subIndex }
    private val ajuste get() = findViewById<View>(R.id.ajuste_subs)
    private val capaEpisodios get() = findViewById<View>(R.id.capa_episodios)
    private val barra get() = findViewById<SeekBar>(R.id.barra)
    private val btnPlay get() = findViewById<ImageView>(R.id.btn_play)
    private val enMarcha get() = !::player.isInitialized || player.playWhenReady

    private fun prepararMandos() {
        barra.progressDrawable = Tema.barraProgreso(this)
        temporadas = TemporadasVista(this, findViewById(R.id.bloque_temporadas))
        texto(R.id.estado).visibility = if (Tema.datosTecnicos) View.VISIBLE else View.GONE
        texto(R.id.btn_saltar_intro).setOnClickListener { saltarIntroAhora() }
        btnPlay.setOnClickListener { pausa(enMarcha) }
        findViewById<View>(R.id.btn_atras).setOnClickListener { mover(-ATRAS_MS) }
        findViewById<View>(R.id.btn_adelante).setOnClickListener { mover(ADELANTE_MS) }
        findViewById<View>(R.id.btn_siguiente).setOnClickListener { verSiguiente() }
        findViewById<View>(R.id.btn_mas).setOnClickListener { ocultar(); verMas() } // con un panel abierto, los mandos estorban
        findViewById<View>(R.id.btn_episodios).setOnClickListener { verEpisodios() }
        findViewById<View>(R.id.btn_audio).setOnClickListener { ocultar(); elegirAudio() }
        findViewById<View>(R.id.btn_subs).setOnClickListener { ocultar(); elegirSubtitulos() }
        mostrar(btnPlay)
    }

    /** Enseña los mandos y los esconde solos al rato, menos en pausa. */
    private fun mostrar(foco: View? = null) {
        controles.visibility = View.VISIBLE
        foco?.requestFocus()
        subtitulos.subir = dp(SUBE_SUBS)
        pintar()
        esconder?.cancel()
        esconder = tareas.launch {
            delay(CONTROLES_MS)
            if (enMarcha) ocultar()
        }
    }

    private fun ocultar() {
        esconder?.cancel()
        controles.visibility = View.GONE
        subtitulos.subir = 0
        texto(R.id.btn_saltar_intro).let { if (it.visibility == View.VISIBLE) it.requestFocus() }
    }

    private fun pintar() {
        // El icono dice lo que hace el botón; el del centro, que está parado
        btnPlay.setImageResource(if (enMarcha) R.drawable.ic_pausa else R.drawable.ic_play)
        btnPlay.contentDescription = getString(if (enMarcha) R.string.pausar else R.string.reproducir)
        findViewById<View>(R.id.en_pausa).visibility = if (enMarcha || findViewById<View>(R.id.espera).visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (!::player.isInitialized || !mandosVisibles) return
        val total = player.duration.takeIf { it > 0 } ?: 0
        if (total > 0) {
            barra.progress = (aqui() * 1000 / total).toInt()
            barra.secondaryProgress = (player.bufferedPosition * 1000 / total).toInt()
            texto(R.id.total).text = hora(total)
            texto(R.id.acaba).text = getString(R.string.acaba, DateFormat.getTimeFormat(this).format(Date(System.currentTimeMillis() + total - aqui())))
        }
        texto(R.id.tiempo).text = hora(aqui())
        if (!Tema.datosTecnicos) return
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
        val baja = e.action == KeyEvent.ACTION_DOWN
        // Las teclas de vídeo hacen lo suyo siempre, esté donde esté el foco
        when (e.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE -> return true.also { if (baja && e.repeatCount == 0) pausa(enMarcha) }
            KeyEvent.KEYCODE_MEDIA_PLAY -> return true.also { if (baja) pausa(false) }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> return true.also { if (baja) pausa(true) }
            KeyEvent.KEYCODE_MEDIA_REWIND -> return true.also { if (baja) mover(-ATRAS_MS, e.repeatCount) }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return true.also { if (baja) mover(ADELANTE_MS, e.repeatCount) }
            KeyEvent.KEYCODE_MEDIA_NEXT -> return true.also { if (baja && e.repeatCount == 0) verSiguiente() }
        }
        val lado = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -ATRAS_MS
            KeyEvent.KEYCODE_DPAD_RIGHT -> ADELANTE_MS
            else -> 0
        }
        val ok = e.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        val flecha = lado != 0L || e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        if (!ok && !flecha || capaEpisodios.visibility == View.VISIBLE) return super.dispatchKeyEvent(e)
        if (ajuste.visibility == View.VISIBLE) {
            if (!baja) return true
            // Con la tecla pulsada, más deprisa
            val paso = PASO_SUBS_MS * if (e.repeatCount > 5) 5 else 1
            if (lado != 0L) moverSubtitulos(if (lado < 0) -paso else paso)
            if (ok && e.repeatCount == 0) ajuste.visibility = View.GONE
            return true
        }

        if (!mandosVisibles) {
            if (!baja) return true
            when {
                lado != 0L -> mover(lado, e.repeatCount)
                e.repeatCount > 0 -> Unit
                ok && introActiva != null -> saltarIntroAhora()
                ok -> pausa(enMarcha)
                else -> mostrar(btnPlay)
            }
            return true
        }
        // Mantener OK no pulsa muchas veces
        if (ok && e.repeatCount > 0) return true
        if (baja) mostrar()
        if (currentFocus === barra) {
            if (lado != 0L) return true.also { if (baja) mover(lado, e.repeatCount) }
            if (ok) return true.also { if (baja) pausa(enMarcha) }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun pausa(si: Boolean) {
        if (!::player.isInitialized) return
        player.playWhenReady = !si
        mostrar(if (mandosVisibles) null else btnPlay)
    }

    /** Con la tecla pulsada, cada vez más deprisa. Si los mandos no estaban, el foco va a la barra para seguir moviéndose. */
    private fun mover(paso: Long, veces: Int = 0) {
        if (!::player.isInitialized || !visto) return
        val total = player.duration.takeIf { it > 0 } ?: return
        destino = (aqui() + paso * (1 + veces / 10)).coerceIn(0, (total - 5_000).coerceAtLeast(0))
        mostrar(if (mandosVisibles) null else barra)
        saltar?.cancel()
        saltar = tareas.launch {
            delay(600)
            val a = destino ?: return@launch
            saltando = true
            player.seekTo(a)
            destino = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (ajuste.visibility == View.VISIBLE) {
            ajuste.visibility = View.GONE
        } else if (capaEpisodios.visibility == View.VISIBLE) {
            capaEpisodios.visibility = View.GONE
            mostrar(findViewById(R.id.btn_episodios))
        } else if (mandosVisibles && visto) {
            ocultar()
        } else {
            finish()
        }
    }

    private companion object {
        const val MAXIMO_DESFASE_MS = 60_000L
        const val PASO_SUBS_MS = 100L

        /** Por qué convierte Jellyfin, en cristiano. */
        val MOTIVOS = mapOf(
            "ContainerNotSupported" to "tipo de archivo", "VideoCodecNotSupported" to "formato del vídeo", "AudioCodecNotSupported" to "formato del sonido",
            "SubtitleCodecNotSupported" to "subtítulos de imagen", "ContainerBitrateExceedsLimit" to "no cabe en la conexión", "VideoBitrateNotSupported" to "no cabe en la conexión",
            "VideoResolutionNotSupported" to "resolución", "VideoBitDepthNotSupported" to "color de 10 bits", "VideoRangeTypeNotSupported" to "HDR", "AudioChannelsNotSupported" to "canales de sonido",
            "VideoProfileNotSupported" to "formato del vídeo", "VideoLevelNotSupported" to "formato del vídeo", "DirectPlayError" to "el original no se abría",
        )
        const val AVISO_S = 5
        const val CORTE_MS = 8_000
        const val PARADA_MS = 5_000L
        const val VUELTA_MS = 5_000L
        const val MIRAR_S = 5
        const val POCO_MS = 12_000L
        const val CONTROLES_MS = 4_500L
        const val SUBE_SUBS = 148
        const val ATRAS_MS = 10_000L
        const val ADELANTE_MS = 30_000L
        const val MAXIMO_FALLOS = 5
    }
}

/** Lo que se le cuenta al servidor sigue aunque se cierre la pantalla, y de uno en uno para que llegue en orden. */
object Avisos {
    private val tareas = MainScope()
    private val turno = Mutex()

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

    suspend fun esperar() {
        withTimeoutOrNull(3_000) { turno.withLock { } }
    }
}
