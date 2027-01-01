package io.github.jayo38.vidazmo

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jellyfin.mobile.MainActivity
import org.json.JSONObject
import org.json.JSONTokener
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * La web guarda la sesión y los ajustes por dirección. Aquí se guarda una copia y se lleva a la dirección nueva
 * al cambiar, para no tener que iniciar sesión en cada una.
 */
object Sesion : KoinComponent {
    private const val COPIA = "sesion"
    private const val ORIGEN = "sesion_origen"
    private const val PRIMERA_COPIA_MS = 6_000L
    private const val CADA_MS = 20_000L

    private val context: Context by inject()
    private val prefs get() = context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)

    /** Un ajuste de la web, según la última copia. */
    fun ajusteWeb(clave: String): String? = prefs.getString(COPIA, null)?.let { copia ->
        runCatching { JSONObject(copia).optString(clave).ifEmpty { null } }.getOrNull()
    }

    fun preparar(fragment: Fragment, webView: WebView, direccion: String) {
        Portada.alDia(direccion)
        val base = direccion.trimEnd('/')
        Calidad.webCargada(context)
        llevarSesion(webView, base)
        webView.addJavascriptInterface(Puente(fragment.requireActivity() as MainActivity), "VidazmoApp")

        val dueno = fragment.viewLifecycleOwner
        dueno.lifecycleScope.launch {
            delay(PRIMERA_COPIA_MS)
            while (isActive) {
                guardar(webView, base)
                delay(CADA_MS)
            }
        }
        dueno.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onPause(owner: LifecycleOwner) = guardar(webView, base)
            },
        )
    }

    private fun origen(base: String): String = with(Uri.parse(base)) { "$scheme://$encodedAuthority".lowercase() }

    @SuppressLint("RequiresFeature")
    private fun llevarSesion(webView: WebView, base: String) {
        val copia = prefs.getString(COPIA, null) ?: return
        val anterior = prefs.getString(ORIGEN, null) ?: return
        val origen = origen(base)
        // Solo a una dirección que ya se ha comprobado que es el mismo servidor
        if (anterior == base || Direcciones.sinRespuesta || !mismoServidor(copia, base)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return

        val datos = JSONObject(copia)
        val credenciales = JSONObject(datos.getString(CREDENCIALES))
        val servidores = credenciales.getJSONArray("Servers")
        for (i in 0 until servidores.length()) {
            servidores.getJSONObject(i).apply {
                put("ManualAddress", base)
                put("LastConnectionMode", CONEXION_MANUAL)
                remove("LocalAddress")
                remove("RemoteAddress")
            }
        }
        datos.put(CREDENCIALES, credenciales.toString())
        // La marca evita recuperar la sesión si luego se cierra a propósito
        val marca = JSONObject.quote(copia.hashCode().toString())
        val codigo = """
            (function () {
                try {
                    if (sessionStorage.getItem('vidazmo') === $marca) return;
                    var datos = $datos;
                    Object.keys(datos).forEach(function (k) { localStorage.setItem(k, datos[k]); });
                    sessionStorage.setItem('vidazmo', $marca);
                } catch (e) { console.error(e); }
            })();
        """.trimIndent()
        WebViewCompat.addDocumentStartJavaScript(webView, codigo, setOf(origen))
    }

    private fun mismoServidor(copia: String, base: String): Boolean {
        val id = idServidor(copia) ?: return false
        return base in Ajustes.direcciones || prefs.getString("id:$base", null) == id
    }

    private fun idServidor(copia: String): String? = runCatching {
        JSONObject(JSONObject(copia).getString(CREDENCIALES)).getJSONArray("Servers").getJSONObject(0)
            .takeIf { it.optString("AccessToken").isNotEmpty() }?.getString("Id")
    }.getOrNull()

    private fun guardar(webView: WebView, base: String) {
        webView.evaluateJavascript("location.origin + '\\n' + JSON.stringify(Object.assign({}, localStorage))") { bruto ->
            val texto = runCatching { JSONTokener(bruto).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
            val pagina = texto.substringBefore('\n').lowercase()
            if (pagina != origen(base)) return@evaluateJavascript
            val copia = texto.substringAfter('\n')
            val id = idServidor(copia)
            if (id == null) {
                // Sesión cerrada: no guardar nada que permita recuperarla
                if (prefs.getString(ORIGEN, null) == base) prefs.edit().remove(COPIA).remove(ORIGEN).apply()
                return@evaluateJavascript
            }
            prefs.edit().putString(COPIA, copia).putString(ORIGEN, base).apply()
            Direcciones.recordar(base, id)
        }
    }

    private const val CREDENCIALES = "jellyfin_credentials"
    private const val CONEXION_MANUAL = 2
}
