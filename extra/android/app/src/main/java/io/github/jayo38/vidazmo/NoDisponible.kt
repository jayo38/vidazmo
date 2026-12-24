package io.github.jayo38.vidazmo

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.PlayerException
import org.jellyfin.mobile.player.PlayerViewModel
import org.jellyfin.mobile.player.source.RemoteJellyfinMediaSource
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.model.api.MediaProtocol
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Si un vídeo no se puede ver, cierra el reproductor y lo dice, en vez de quedarse cargando. */
class NoDisponible(private val viewModel: PlayerViewModel) : KoinComponent {
    private val context: Context by inject()
    private val apiClient: ApiClient by inject()

    private var visto: UUID? = null
    private var comprobado: RemoteJellyfinMediaSource? = null
    private var comprobacion: Job? = null

    /** Al primer fallo de carga se mira si el archivo existe, sin esperar a los reintentos. */
    fun vigilar(player: ExoPlayer) {
        player.addListener(
            object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) visto = viewModel.mediaSourceOrNull?.itemId
                }
            },
        )
        player.addAnalyticsListener(
            object : AnalyticsListener {
                override fun onLoadError(
                    t: AnalyticsListener.EventTime,
                    carga: LoadEventInfo,
                    datos: MediaLoadData,
                    error: IOException,
                    cancelada: Boolean,
                ) {
                    val source = viewModel.mediaSourceOrNull as? RemoteJellyfinMediaSource ?: return
                    if (source === comprobado || source.sourceInfo.protocol != MediaProtocol.FILE) return
                    comprobado = source
                    comprobacion?.cancel()
                    comprobacion = viewModel.viewModelScope.launch {
                        if (falta(source) && viewModel.mediaSourceOrNull?.itemId == source.itemId) {
                            cerrar(R.string.vidazmo_no_disponible)
                        }
                    }
                }
            },
        )
    }

    /** Fallo al pedir el vídeo, antes de cargar nada. Devuelve null si ya se ha avisado. */
    fun alEmpezar(error: PlayerException?): PlayerException? {
        if (error == null) return null
        if ((error.cause as? InvalidStatusException)?.status == HttpURLConnection.HTTP_NOT_FOUND) {
            cerrar(R.string.vidazmo_no_disponible)
            return null
        }
        cerrar(null)
        return error
    }

    /** Se han acabado los reintentos. Si el vídeo ya se estaba viendo no se cierra: será un corte de la conexión. */
    fun sinRemedio() {
        when (visto) {
            viewModel.mediaSourceOrNull?.itemId -> avisar(R.string.vidazmo_cortado)
            else -> cerrar(R.string.vidazmo_no_se_puede)
        }
    }

    private suspend fun falta(source: RemoteJellyfinMediaSource): Boolean = withContext(Dispatchers.IO) {
        val codigo = runCatching {
            val url = apiClient.createUrl(
                "/Videos/${source.itemId}/stream",
                queryParameters = mapOf("static" to true, "mediaSourceId" to source.id),
            )
            val conexion = URL(url).openConnection() as HttpURLConnection
            try {
                conexion.connectTimeout = ESPERA_MS
                conexion.readTimeout = ESPERA_MS
                conexion.setRequestProperty("Authorization", "MediaBrowser Token=\"${apiClient.accessToken}\"")
                conexion.setRequestProperty("Range", "bytes=0-0")
                conexion.responseCode
            } finally {
                conexion.disconnect()
            }
        }.getOrNull()
        Timber.i("Vidazmo: fallo de carga, el archivo responde %s", codigo)
        codigo == HttpURLConnection.HTTP_NOT_FOUND
    }

    private fun cerrar(@StringRes mensaje: Int?) {
        if (viewModel.playerOrNull == null) return
        mensaje?.let(::avisar)
        viewModel.cancelFallbackRetry()
        viewModel.stop()
    }

    private fun avisar(@StringRes mensaje: Int) = Toast.makeText(context, mensaje, Toast.LENGTH_LONG).show()

    private companion object {
        private const val ESPERA_MS = 8_000
    }
}
