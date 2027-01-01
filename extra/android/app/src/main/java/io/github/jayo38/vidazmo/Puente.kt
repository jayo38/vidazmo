package io.github.jayo38.vidazmo

import android.webkit.JavascriptInterface
import io.github.jayo38.vidazmo.Actualizaciones.Estado
import org.jellyfin.mobile.MainActivity

/** Lo que la web del servidor puede pedirle a la app: window.VidazmoApp. */
@Suppress("unused")
class Puente(private val activity: MainActivity) {
    @JavascriptInterface
    fun version(): Int = Actualizaciones.instalada

    /** Busca una versión nueva de la app. Si la hay, sale su ventana. */
    @JavascriptInterface
    fun comprobar() = activity.runOnUiThread { Actualizaciones.comprobar(activity) }

    @JavascriptInterface
    fun estado(): String = when (val estado = Actualizaciones.estado.value) {
        Estado.SinComprobar, Estado.Buscando -> "buscando"
        Estado.AlDia -> "al_dia"
        is Estado.Error -> if (estado.version == null) "error" else "nueva"
        else -> "nueva"
    }
}
