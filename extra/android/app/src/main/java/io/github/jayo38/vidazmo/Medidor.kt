package io.github.jayo38.vidazmo

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter

/**
 * Mide la conexión para la calidad automática. El medidor normal solo recuerda uno o dos trozos: con una wifi que va y
 * viene, cada trozo bueno hace subir y cada malo bajar. Aquí se mira también el último rato y vale la menor de las dos:
 * se baja enseguida, pero para subir tiene que haber ido bien un rato.
 */
class Medidor private constructor(context: Context) : BandwidthMeter, TransferListener {
    private val corto = DefaultBandwidthMeter.Builder(context).build()
    private val largo = DefaultBandwidthMeter.Builder(context).setSlidingWindowMaxWeight(MEMORIA).build()

    /** Lo recibido en los últimos segundos: (momento, bytes). */
    private val recibido = ArrayDeque<Pair<Long, Int>>()

    @Volatile
    private var tope = Long.MAX_VALUE

    @Volatile
    private var porMedir = 0
    private var bajado = 0L

    override fun getBitrateEstimate(): Long = minOf(corto.bitrateEstimate, largo.bitrateEstimate, tope)

    /** Empieza un vídeo: lo medido con el anterior puede ser de otra red. No se pasa de [limite] hasta bajar unos trozos. */
    fun empezar(limite: Long) {
        porMedir = TROZOS_PARA_FIARSE
        tope = limite
    }

    override fun getTimeToFirstByteEstimateUs(): Long = corto.timeToFirstByteEstimateUs

    override fun getTransferListener(): TransferListener = this

    override fun addEventListener(eventHandler: Handler, eventListener: BandwidthMeter.EventListener) =
        corto.addEventListener(eventHandler, eventListener)

    override fun removeEventListener(eventListener: BandwidthMeter.EventListener) = corto.removeEventListener(eventListener)

    /**
     * Lo que ha llegado de verdad en los últimos segundos, en b/s. El original es una sola descarga larga, y de esas los
     * medidores no dicen nada hasta que acaban. Solo sirve mientras el vídeo está parado, que es cuando se descarga sin pausa.
     */
    fun ahora(): Long = synchronized(recibido) {
        limpiar(SystemClock.elapsedRealtime())
        recibido.sumOf { it.second.toLong() } * C.BITS_PER_BYTE * C.MILLIS_PER_SECOND / RATO_MS
    }

    private fun limpiar(ahora: Long) {
        while (recibido.isNotEmpty() && ahora - recibido.first().first > RATO_MS) recibido.removeFirst()
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        corto.onTransferInitializing(source, dataSpec, isNetwork)
        largo.onTransferInitializing(source, dataSpec, isNetwork)
    }

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        corto.onTransferStart(source, dataSpec, isNetwork)
        largo.onTransferStart(source, dataSpec, isNetwork)
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        corto.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
        largo.onBytesTransferred(source, dataSpec, isNetwork, bytesTransferred)
        if (!isNetwork) return
        bajado += bytesTransferred
        synchronized(recibido) {
            val ahora = SystemClock.elapsedRealtime()
            val ultimo = recibido.lastOrNull()
            // De décima en décima, para no guardar miles de apuntes
            if (ultimo != null && ahora - ultimo.first < DECIMA_MS) {
                recibido[recibido.lastIndex] = ultimo.first to ultimo.second + bytesTransferred
            } else {
                recibido.addLast(ahora to bytesTransferred)
                limpiar(ahora)
            }
        }
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        corto.onTransferEnd(source, dataSpec, isNetwork)
        largo.onTransferEnd(source, dataSpec, isNetwork)
        if (!isNetwork || porMedir == 0) return
        // Las listas y los subtítulos son muy pequeños para medir nada
        if (bajado >= TROZO_MINIMO && --porMedir == 0) tope = Long.MAX_VALUE
        bajado = 0
    }

    companion object {
        /** Peso de lo que se recuerda; el normal es 2000. Son unos 25 s de vídeo. */
        private const val MEMORIA = 8000
        private const val TROZOS_PARA_FIARSE = 4
        private const val TROZO_MINIMO = 150_000L
        private const val RATO_MS = 6_000L
        private const val DECIMA_MS = 100L

        // Segundos de vídeo guardado para atreverse a subir. El normal, 10, es poco si luego la conexión no aguanta
        private const val PARA_SUBIR_MS = 25_000
        private const val PARA_NO_BAJAR_MS = 25_000

        // No se tira lo ya descargado para volverlo a bajar mejor: con mala conexión sale caro
        private const val SIN_TIRAR_MS = 300_000

        @Volatile
        private var unico: Medidor? = null

        fun de(context: Context): Medidor = unico ?: synchronized(this) {
            unico ?: Medidor(context.applicationContext).also { unico = it }
        }

        fun seleccion() = AdaptiveTrackSelection.Factory(PARA_SUBIR_MS, PARA_NO_BAJAR_MS, SIN_TIRAR_MS, Calidad.MARGEN.toFloat())
    }
}
