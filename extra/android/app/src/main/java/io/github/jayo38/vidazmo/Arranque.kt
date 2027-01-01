package io.github.jayo38.vidazmo

import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.jellyfin.mobile.webapp.WebViewFragment
import kotlin.coroutines.resume

/**
 * Deja el logo del arranque puesto hasta que la web tiene algo que enseñar.
 * Es una tapa encima, y no `setKeepOnScreenCondition`, porque esa impide dibujar y la web se quedaría parada debajo.
 */
object Arranque {
    /** Con mala conexión: a partir de aquí se ve lo de debajo (el círculo de espera y «Usar otro servidor»). */
    private const val MAXIMO_MS = 10_000L
    private const val CADA_MS = 100L
    private const val FUNDIDO_MS = 200L

    /** Lo mismo que mide el icono de la pantalla de arranque de Android. */
    private const val LOGO_DP = 288

    private const val WEB_LISTA = """
        (function () {
            var p = document.querySelector('.page:not(.hide)');
            if (!p || !p.offsetHeight) return false;
            return !p.matches('#indexPage, .homePage') || !!p.querySelector('.card, .vidazmo-portada-lamina');
        })()
    """

    fun tapar(activity: MainActivity) {
        val lado = (LOGO_DP * activity.resources.displayMetrics.density).toInt()
        val tapa = FrameLayout(activity).apply {
            setBackgroundResource(R.color.theme_background)
            isClickable = true
            // Sin esto se queda con el foco y Android la aclara para resaltarla
            isFocusable = false
            val logo = ImageView(activity).apply { setImageResource(R.drawable.ic_splash) }
            addView(logo, FrameLayout.LayoutParams(lado, lado, Gravity.CENTER))
        }
        activity.addContentView(tapa, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        activity.lifecycleScope.launch {
            withTimeoutOrNull(MAXIMO_MS) {
                while (!listo(activity)) delay(CADA_MS)
            }
            tapa.animate().alpha(0f).setDuration(FUNDIDO_MS).withEndAction { (tapa.parent as? ViewGroup)?.removeView(tapa) }
        }
    }

    private suspend fun listo(activity: MainActivity): Boolean {
        val pantalla = activity.supportFragmentManager.findFragmentById(R.id.fragment_container) ?: return false
        // Elegir servidor o sin conexión: no hay web que esperar
        if (pantalla !is WebViewFragment) return true
        val web = pantalla.view?.findViewById<WebView>(R.id.web_view)?.takeIf { it.isVisible } ?: return false
        return suspendCancellableCoroutine { sigue ->
            web.evaluateJavascript(WEB_LISTA) { if (sigue.isActive) sigue.resume(it == "true") }
        }
    }
}
