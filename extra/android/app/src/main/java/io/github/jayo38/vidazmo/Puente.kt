package io.github.jayo38.vidazmo

import android.webkit.JavascriptInterface
import io.github.jayo38.vidazmo.Actualizaciones.Estado
import androidx.core.os.bundleOf
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.downloads.DownloadsFragment
import org.jellyfin.mobile.utils.extensions.addFragment
import org.jellyfin.sdk.model.serializer.toUUIDOrNull

/** Lo que la web del servidor puede pedirle a la app: window.VidazmoApp. */
@Suppress("unused")
class Puente(private val activity: MainActivity) {
    @JavascriptInterface
    fun version(): Int = Actualizaciones.instalada

    /** Busca una versión nueva de la app. Si la hay, sale su ventana. */
    @JavascriptInterface
    fun comprobar() = activity.runOnUiThread { Actualizaciones.comprobar(activity) }

    @JavascriptInterface
    fun direcciones() = activity.runOnUiThread { DireccionesFragment.abrir(activity) }

    @JavascriptInterface
    fun ajustesDescargas() = activity.runOnUiThread {
        if (!activity.supportFragmentManager.isStateSaved) {
            activity.supportFragmentManager.addFragment<DownloadsFragment>(bundleOf(Descargas.CON_AJUSTES to true))
        }
    }

    /** Cómo va la descarga de una película o capítulo: {"estado":"BAJANDO","parte":37}, o nada si no está. */
    @JavascriptInterface
    fun descarga(item: String): String = item.toUUIDOrNull()?.let(Descargas::paraLaWeb).orEmpty()

    @JavascriptInterface
    fun estado(): String = when (val estado = Actualizaciones.estado.value) {
        Estado.SinComprobar, Estado.Buscando -> "buscando"
        Estado.AlDia -> "al_dia"
        is Estado.Error -> if (estado.version == null) "error" else "nueva"
        else -> "nueva"
    }
}
