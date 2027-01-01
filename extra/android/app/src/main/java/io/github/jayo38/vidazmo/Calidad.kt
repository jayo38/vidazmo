package io.github.jayo38.vidazmo

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.telephony.TelephonyManager
import android.util.Base64
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.PlayerViewModel
import org.jellyfin.mobile.player.source.JellyfinMediaSource
import org.jellyfin.mobile.player.source.RemoteJellyfinMediaSource
import org.jellyfin.mobile.utils.AndroidVersion
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.hlsSegmentApi
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackErrorCode
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Calidad automática. Cuando el servidor convierte el vídeo, se le ofrecen al reproductor varias calidades y
 * cambia entre ellas sin cortes. Si se ve el original y se para, se pasa a convertir.
 */
class Calidad(private val viewModel: PlayerViewModel) : KoinComponent {
    private val context: Context by inject()
    private val apiClient: ApiClient by inject()
    private val dataSourceFactory: DataSource.Factory by inject()

    private var enCasa = false
    private var elegidaAMano = false
    private var sesiones: List<String> = emptyList()
    private var bitrates: List<Int> = emptyList()
    private var enUso: String? = null
    private var pidiendo: String? = null
    private val abiertas = mutableSetOf<String>()

    /** El vídeo que se ha quedado parado: ya no se copia la imagen original, se convierte. */
    private var parado: UUID? = null

    private val activa: Boolean
        get() = Ajustes.calidadAutomatica && !elegidaAMano &&
            Sesion.ajusteWeb("enableautobitratebitrate-Video-$enCasa") != "false"

    /** El usuario ha elegido en el menú del reproductor; null es "automática". */
    fun elegir(bitrate: Int?) {
        elegidaAMano = bitrate != null
    }

    /**
     * Hasta qué bitrate se ve el original directo. La web guarda una hora lo que midió, y con poca cobertura eso engaña:
     * se mide otra vez. El original solo va directo si la red va sobrada; si no, se abre ya la lista de calidades.
     */
    suspend fun limite(enCasa: Boolean, deLaWeb: Int): Int {
        this.enCasa = enCasa
        if (!activa) return deLaWeb
        val medido = medir()
        if (enCasa && medido != null && medido >= CASA_BUENA) return maxOf(deLaWeb, MAXIMO_EN_CASA)
        val conexion = when {
            medido == null -> deLaWeb
            redActual(context) == redDeLaWeb -> minOf(deLaWeb, medido)
            else -> medido
        }
        val recuerdo = recuerdos[conDatos(context)]?.takeIf { SystemClock.elapsedRealtime() - it.second < RECUERDO_MS }?.first
        return minOf(
            (conexion / HOLGURA).toInt(),
            recuerdo ?: Int.MAX_VALUE,
            if (pocaCobertura(context)) POCA_COBERTURA else Int.MAX_VALUE,
        ).coerceAtLeast(MINIMO)
    }

    private suspend fun medir(): Int? = withContext(Dispatchers.IO) {
        var resultado: Int? = null
        for (bytes in listOf(PRUEBA_CORTA, PRUEBA_LARGA)) {
            val inicio = System.nanoTime()
            val leidos = runCatching {
                val url = apiClient.createUrl("/Playback/BitrateTest", queryParameters = mapOf("Size" to bytes))
                val conexion = URL(url).openConnection() as HttpURLConnection
                try {
                    conexion.connectTimeout = ESPERA_MS
                    conexion.readTimeout = ESPERA_MS
                    conexion.setRequestProperty("Authorization", "MediaBrowser Token=\"${apiClient.accessToken}\"")
                    conexion.inputStream.use { entrada ->
                        val trozo = ByteArray(TROZO)
                        var total = 0L
                        while (true) {
                            val n = entrada.read(trozo)
                            if (n < 0) break
                            total += n
                        }
                        total
                    }
                } finally {
                    conexion.disconnect()
                }
            }.getOrNull() ?: break
            val segundos = (System.nanoTime() - inicio) / 1e9
            resultado = (leidos * 8 / segundos * MARGEN).coerceIn(MINIMO.toDouble(), MAXIMO_EN_CASA.toDouble()).toInt()
            if (segundos > PRUEBA_LENTA_S) break
        }
        Timber.i("Vidazmo: conexión medida, %s b/s", resultado)
        resultado
    }

    /** Lista con varias calidades del mismo vídeo, o null para dejarlo como lo hace la app. */
    fun fuente(source: JellyfinMediaSource, url: String, item: MediaItem): MediaSource? {
        sesiones = emptyList()
        enUso = null
        if (!activa || source.playMethod != PlayMethod.TRANSCODE) return null
        val uri = url.toUri()
        val pedido = uri.dato("VideoBitrate")?.toIntOrNull()
        val sesion = uri.dato("PlaySessionId")
        if (uri.lastPathSegment != "master.m3u8" || pedido == null || sesion == null) return null
        if (uri.dato("SubtitleMethod").equals("Hls", ignoreCase = true)) return null

        val video = source.selectedVideoStream ?: return null
        // El original copiado en trozos es la calidad más alta: se llega a él y se deja sin cortar el vídeo. Si ya se ha
        // parado no se copia: los trozos se cortan en otros sitios y el reproductor puede no lograr bajar de ahí
        val copiar = video.bitRate != null && parado != source.itemId &&
            uri.dato("TranscodeReasons").orEmpty().split(',').none(NO_SE_COPIA::containsMatchIn)
        // No más que el original (el doble si es de otro formato, que ocupa menos): por la conexión se pide muchísimo
        val original = video.bitRate ?: pedido
        val tope = if (copiar) original else maxOf(pedido, minOf(original, MAXIMO_CONVERTIDO))
            .coerceAtMost(maxOf(if (video.codec == "h264") original else original * 2, MINIMO))
        val calidades = listOf(tope) + ESCALONES.filter { it <= tope * SEPARACION }
        if (calidades.size < 2) return null
        // Lo que se le dice al reproductor que ocupa cada una. La copia, de más: que no suba a ella si va justa
        val ocupan = calidades.mapIndexed { i, it -> (if (i == 0 && copiar) (it * HOLGURA).toInt() else it) + AUDIO }

        // Cada calidad necesita su propia sesión: el servidor nombra los trozos de vídeo según ella
        val nombres = calidades.indices.map { i -> if (i == 0) sesion else "${sesion}v$i" }
        // El reproductor empieza por la primera de la lista: que sea una que quepa en la conexión
        // y en lo que se ha pedido, que es lo que ha medido la web o lo que ha decidido bajar()
        val conexion = minOf(Medidor.de(context).bitrateEstimate * MARGEN, pedido.toDouble() + AUDIO)
        val primera = ocupan.indexOfFirst { it <= conexion }.takeIf { it >= 0 } ?: calidades.lastIndex
        val lista = buildString {
            appendLine("#EXTM3U")
            // Cada trozo se ve sin el anterior. Sin decirlo, el reproductor solo cambia si le sobra vídeo guardado: en una
            // conexión mala, justo cuando hay que bajar, se quedaba para siempre en la calidad alta
            appendLine("#EXT-X-INDEPENDENT-SEGMENTS")
            for (i in listOf(primera) + (calidades.indices - primera)) {
                val bitrate = calidades[i]
                appendLine("#EXT-X-STREAM-INF:BANDWIDTH=${ocupan[i]},AVERAGE-BANDWIDTH=${ocupan[i]}")
                appendLine(uri.con(bitrate, nombres[i], copiar && i == 0))
            }
        }
        sesiones = nombres
        bitrates = calidades
        Medidor.de(context).empezar((ocupan[primera] / MARGEN).toLong() + 1)
        Timber.i("Vidazmo: %d calidades, hasta %d b/s", calidades.size, tope)
        val datos = Base64.encodeToString(lista.toByteArray(), Base64.NO_WRAP)
        val nuevo = item.buildUpon()
            .setUri("data:${MimeTypes.APPLICATION_M3U8};base64,$datos")
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .build()
        return DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(nuevo)
    }

    private fun android.net.Uri.dato(nombre: String): String? =
        queryParameterNames.find { it.equals(nombre, ignoreCase = true) }?.let(::getQueryParameter)

    private fun android.net.Uri.con(bitrate: Int, sesion: String, copiar: Boolean): String {
        val nueva = buildUpon().clearQuery().path(path!!.removeSuffix("master.m3u8") + "main.m3u8")
        for (nombre in queryParameterNames) {
            val valor = when (nombre.lowercase()) {
                "videobitrate" -> bitrate.toString()
                "playsessionid" -> sesion
                "allowvideostreamcopy" -> if (copiar) getQueryParameter(nombre) else continue
                else -> getQueryParameter(nombre)
            }
            nueva.appendQueryParameter(nombre, valor)
        }
        if (!copiar) nueva.appendQueryParameter("AllowVideoStreamCopy", "false")
        // Entre 2 y 3 Mb/s Jellyfin no reduce la imagen, y a 4 sí: se vería peor cuanto más alto
        if (bitrate in MINIMO..HASTA_720P && dato("MaxWidth") == null) nueva.appendQueryParameter("MaxWidth", ANCHO_720P)
        return nueva.build().toString()
    }

    /** Para en el servidor todas las conversiones de este vídeo. */
    fun parar() {
        abiertas.clear()
        parar(sesiones)
    }

    /** Ha cambiado de calidad: para las que ya no usa. Con un respiro, por si acaba de pedir otra o vuelve a la anterior. */
    private fun pararViejas() {
        viewModel.viewModelScope.launch {
            delay(RESPIRO_MS)
            val viejas = abiertas.filter { it != enUso && it != pidiendo }
            abiertas -= viejas.toSet()
            parar(viejas)
        }
    }

    private fun parar(sobrantes: List<String>) {
        if (sobrantes.isEmpty()) return
        val dispositivo = apiClient.deviceInfo.id
        CoroutineScope(Dispatchers.IO).launch {
            for (sesion in sobrantes) {
                runCatching { apiClient.hlsSegmentApi.stopEncodingProcess(deviceId = dispositivo, playSessionId = sesion) }
            }
        }
    }

    /** Vigila las paradas. Hay que llamarlo con cada reproductor nuevo. */
    fun vigilar(player: ExoPlayer) {
        var preparado = false
        var saltando = false
        var enEspera: Job? = null
        val paradas = ArrayDeque<Long>()

        player.addListener(
            object : Player.Listener {
                override fun onPositionDiscontinuity(a: Player.PositionInfo, b: Player.PositionInfo, reason: Int) {
                    if (reason == Player.DISCONTINUITY_REASON_SEEK) saltando = true
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    enEspera?.cancel()
                    when (playbackState) {
                        Player.STATE_READY -> {
                            preparado = true
                            saltando = false
                        }
                        Player.STATE_BUFFERING -> if (preparado && !saltando && player.playWhenReady) {
                            val ahora = System.currentTimeMillis()
                            paradas.addLast(ahora)
                            while (ahora - paradas.first() > VENTANA_MS) paradas.removeFirst()
                            enEspera = viewModel.viewModelScope.launch {
                                if (paradas.size < 2) delay(PARADA_LARGA_MS)
                                paradas.clear()
                                // Aparte, porque el cambio de estado cancela esta espera
                                viewModel.viewModelScope.launch { bajar(player) }
                            }
                        }
                        else -> preparado = false
                    }
                }
            },
        )
        player.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onLoadStarted(t: AnalyticsListener.EventTime, carga: LoadEventInfo, datos: MediaLoadData, intento: Int) {
                    if (datos.dataType != C.DATA_TYPE_MEDIA || sesiones.isEmpty()) return
                    val sesion = carga.uri.dato("PlaySessionId")?.takeIf { it in sesiones } ?: return
                    pidiendo = sesion
                    abiertas += sesion
                }

                override fun onLoadCompleted(t: AnalyticsListener.EventTime, carga: LoadEventInfo, datos: MediaLoadData) {
                    if (datos.dataType != C.DATA_TYPE_MEDIA || sesiones.isEmpty()) return
                    val sesion = carga.uri.dato("PlaySessionId")?.takeIf { it in sesiones } ?: return
                    if (sesion == enUso) return
                    enUso = sesion
                    if (sesion == sesiones.first()) recuerdos.remove(conDatos(context))
                    pararViejas()
                    Timber.i("Vidazmo: calidad %d de %d", sesiones.indexOf(sesion) + 1, sesiones.size)
                }
            },
        )
    }

    /** No llega a tiempo, ni el original ni la calidad en la que está: pedir una que quepa en la conexión. */
    private suspend fun bajar(player: ExoPlayer) {
        val source = viewModel.mediaSourceOrNull as? RemoteJellyfinMediaSource ?: return
        if (!activa || viewModel.playerOrNull !== player) return
        val convertido = source.playMethod == PlayMethod.TRANSCODE
        // Convertido, el reproductor baja solo; esto es por si se queda esperando un trozo demasiado grande
        val actual = (if (convertido) bitrates.getOrNull(sesiones.indexOf(enUso)) else source.sourceInfo.bitrate) ?: return
        if (actual <= MINIMO) return
        // Con el original lo medido es de hace rato: manda lo que está llegando ahora
        val medidor = Medidor.de(context)
        val conexion = minOf(medidor.bitrateEstimate, medidor.ahora())
        val nuevo = minOf(conexion * MARGEN, actual * MARGEN).toInt().coerceAtLeast(MINIMO)
        parado = source.itemId
        recuerdos[conDatos(context)] = nuevo to SystemClock.elapsedRealtime()
        Timber.i("Vidazmo: se para, se baja a %d b/s", nuevo)
        if (!viewModel.queueManager.changeBitrate(nuevo)) player.play()
    }

    companion object {
        const val MARGEN = 0.7

        /** El original, solo con el doble de conexión de lo que ocupa (MARGEN ya está quitado de lo medido). */
        private const val HOLGURA = 1.4
        private const val CASA_BUENA = 30_000_000
        private const val POCA_COBERTURA = 3_000_000
        private const val RECUERDO_MS = 30 * 60_000L
        private val NO_SE_COPIA = Regex("^(Video(?!Bitrate)|Subtitle|RefFrames|Anamorphic|Interlaced)")
        private const val SEPARACION = 0.75
        private const val AUDIO = 200_000
        private const val MINIMO = 700_000
        private const val HASTA_720P = 3_000_000
        private const val ANCHO_720P = "1280"
        private const val MAXIMO_CONVERTIDO = 20_000_000
        private const val MAXIMO_EN_CASA = 140_000_000
        private val ESCALONES = listOf(10_000_000, 6_000_000, 4_000_000, 2_500_000, 1_500_000, 700_000)
        private const val VENTANA_MS = 120_000L
        private const val PARADA_LARGA_MS = 5_000L
        private const val RESPIRO_MS = 1_500L
        private const val ESPERA_MS = 5_000
        private const val PRUEBA_CORTA = 500_000
        private const val PRUEBA_LARGA = 3_000_000
        private const val PRUEBA_LENTA_S = 0.3
        private const val TROZO = 16_384

        private var redDeLaWeb: Long? = null
        private var lleno = false

        /** Lo que aguantó la última vez que se paró un vídeo, con datos (true) o sin ellos, y cuándo. */
        private val recuerdos = mutableMapOf<Boolean, Pair<Int, Long>>()

        private fun conDatos(context: Context): Boolean =
            context.getSystemService<ConnectivityManager>()?.isActiveNetworkMetered == true

        /** Datos móviles con una raya o ninguna: aunque mida bien, se cae enseguida. */
        private fun pocaCobertura(context: Context): Boolean = conDatos(context) && AndroidVersion.isAtLeastP &&
            (context.getSystemService<TelephonyManager>()?.signalStrength?.level ?: 2) <= 1

        /** La web se acaba de cargar: lo que mida vale para esta red. */
        fun webCargada(context: Context) {
            redDeLaWeb = redActual(context)
        }

        private fun redActual(context: Context): Long? = when {
            AndroidVersion.isAtLeastM -> context.getSystemService<ConnectivityManager>()?.activeNetwork?.networkHandle
            else -> null
        }

        /** Apunta si el servidor ha dicho que no admite más vídeos a la vez. */
        fun apuntar(error: PlaybackErrorCode?) {
            lleno = error == PlaybackErrorCode.RATE_LIMIT_EXCEEDED
        }

        fun mensaje(normal: Int): Int = if (lleno) R.string.vidazmo_lleno else normal
    }
}
