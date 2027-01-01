package io.github.jayo38.vidazmo

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import de.Maxr1998.modernpreferences.PreferenceScreen
import de.Maxr1998.modernpreferences.helpers.categoryHeader
import de.Maxr1998.modernpreferences.helpers.checkBox
import de.Maxr1998.modernpreferences.helpers.onClick
import de.Maxr1998.modernpreferences.helpers.pref
import de.Maxr1998.modernpreferences.helpers.singleChoice
import de.Maxr1998.modernpreferences.preferences.choice.SelectionItem
import io.github.jayo38.vidazmo.Actualizaciones.Estado
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jellyfin.mobile.BuildConfig
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Ajustes propios de Vidazmo. Se guardan junto a los de la app. */
object Ajustes : KoinComponent {
    private const val DIRECCION_LOCAL = "vidazmo_direccion_local"
    private const val DIRECCION_TAILSCALE = "vidazmo_direccion_tailscale"
    private const val DIRECCION_PUBLICA = "vidazmo_direccion_publica"
    private const val SUBTITULOS_ESTILO = "vidazmo_subtitulos_estilo"
    private const val SUBTITULOS_TAMANO = "vidazmo_subtitulos_tamano"
    private const val CALIDAD_AUTOMATICA = "vidazmo_calidad_automatica"
    private const val AVISAR_ACTUALIZACIONES = "vidazmo_avisar_actualizaciones"
    private const val ACTUALIZAR_SOLA = "vidazmo_actualizar_sola"
    private const val ACTUALIZAR_CON_DATOS = "vidazmo_actualizar_con_datos"

    const val ESTILO_SOMBRA = "sombra"
    const val ESTILO_CONTORNO = "contorno"
    const val ESTILO_SISTEMA = "sistema"
    private const val TAMANO_MEDIO = "medio"
    private const val TAMANO_GRANDE = "grande"

    private val context: Context by inject()
    private val prefs: SharedPreferences
        get() = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

    fun alCambiar(aviso: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(aviso)

    /** Direcciones en orden de preferencia: local, Tailscale y pública. */
    val direcciones: List<String>
        get() = huecos.mapNotNull(::normalizar).distinct()

    private val CLAVES = listOf(DIRECCION_LOCAL, DIRECCION_TAILSCALE, DIRECCION_PUBLICA)

    /** Las tres, tal como se escribieron; vacías las que no se usan. */
    var huecos: List<String>
        get() = CLAVES.map { prefs.getString(it, null).orEmpty() }
        set(valor) = prefs.edit { CLAVES.zip(valor).forEach { (clave, texto) -> putString(clave, texto.trim()) } }

    val estiloSubtitulos: String
        get() = prefs.getString(SUBTITULOS_ESTILO, null) ?: ESTILO_SOMBRA

    /** Altura de la letra respecto a la del vídeo. */
    @Suppress("MagicNumber")
    val tamanoSubtitulos: Float
        get() = when (prefs.getString(SUBTITULOS_TAMANO, null)) {
            "pequeno" -> 0.043f
            TAMANO_MEDIO -> 0.053f
            "muy_grande" -> 0.082f
            else -> 0.066f
        }

    val calidadAutomatica: Boolean
        get() = prefs.getBoolean(CALIDAD_AUTOMATICA, true)

    val avisarActualizaciones: Boolean
        get() = prefs.getBoolean(AVISAR_ACTUALIZACIONES, true)

    val actualizarSola: Boolean
        get() = prefs.getBoolean(ACTUALIZAR_SOLA, true)

    val actualizarConDatos: Boolean
        get() = prefs.getBoolean(ACTUALIZAR_CON_DATOS, true)

    /** Vacía también vale: ninguna dirección es obligatoria. */
    fun bienEscrita(texto: String): Boolean =
        normalizar(texto)?.let { d -> d.toHttpUrlOrNull()?.host?.let { '.' in it || ':' in it || it == "localhost" || d.startsWith("http://") } ?: false } ?: true

    /** Completa lo que falte: http:// para IP o puerto, https:// para un dominio. */
    fun normalizar(texto: String): String? {
        val limpia = texto.trim().trimEnd('/')
        return when {
            limpia.isEmpty() -> null
            "://" in limpia -> limpia
            Regex("""^[\d.]+(:\d+)?(/.*)?$|^[^/]+:\d+(/.*)?$""").matches(limpia) -> "http://$limpia"
            else -> "https://$limpia"
        }
    }

    /** Añade el apartado de Vidazmo a la pantalla de ajustes de la app. */
    fun anadir(pantalla: PreferenceScreen.Builder, fragment: Fragment) = with(pantalla) {
        categoryHeader("vidazmo") { titleRes = R.string.vidazmo_ajustes }
        checkBox(CALIDAD_AUTOMATICA) {
            titleRes = R.string.vidazmo_calidad_titulo
            summaryRes = R.string.vidazmo_calidad_resumen
            defaultValue = true
        }
        singleChoice(
            SUBTITULOS_ESTILO,
            listOf(
                SelectionItem(ESTILO_SOMBRA, R.string.vidazmo_sub_sombra, R.string.vidazmo_sub_sombra_resumen),
                SelectionItem(ESTILO_CONTORNO, R.string.vidazmo_sub_contorno, R.string.vidazmo_sub_contorno_resumen),
                SelectionItem(ESTILO_SISTEMA, R.string.vidazmo_sub_sistema, R.string.vidazmo_sub_sistema_resumen),
            ),
        ) {
            titleRes = R.string.vidazmo_sub_estilo
            initialSelection = ESTILO_SOMBRA
        }
        singleChoice(
            SUBTITULOS_TAMANO,
            listOf(
                SelectionItem("pequeno", R.string.vidazmo_tam_pequeno, R.string.vidazmo_vacio),
                SelectionItem(TAMANO_MEDIO, R.string.vidazmo_tam_medio, R.string.vidazmo_vacio),
                SelectionItem(TAMANO_GRANDE, R.string.vidazmo_tam_grande, R.string.vidazmo_vacio),
                SelectionItem("muy_grande", R.string.vidazmo_tam_muy_grande, R.string.vidazmo_vacio),
            ),
        ) {
            titleRes = R.string.vidazmo_sub_tamano
            initialSelection = TAMANO_GRANDE
        }
        pref("vidazmo_direcciones") {
            titleRes = R.string.vidazmo_dir_titulo
            summaryRes = R.string.vidazmo_dir_resumen
            onClick {
                DireccionesFragment.abrir(fragment.requireActivity())
                false
            }
        }
    }

    /** Al final de los ajustes: versión instalada y actualizaciones. */
    fun anadirVersion(pantalla: PreferenceScreen.Builder, fragment: Fragment) = with(pantalla) {
        categoryHeader("vidazmo_version") { titleRes = R.string.vidazmo_act_apartado }
        pref("vidazmo_acerca") {
            title = "Vidazmo V${BuildConfig.VERSION_NAME}"
            summaryRes = R.string.vidazmo_acerca
        }
        val comprobar = pref("vidazmo_comprobar") {
            titleRes = R.string.vidazmo_act_comprobar
            onClick {
                Actualizaciones.comprobar(fragment.requireActivity() as MainActivity)
                false
            }
        }
        checkBox(AVISAR_ACTUALIZACIONES) {
            titleRes = R.string.vidazmo_act_avisar
            summaryRes = R.string.vidazmo_act_avisar_resumen
            defaultValue = true
        }
        checkBox(ACTUALIZAR_SOLA) {
            titleRes = R.string.vidazmo_act_sola
            summaryRes = R.string.vidazmo_act_sola_resumen
            defaultValue = true
        }
        checkBox(ACTUALIZAR_CON_DATOS) {
            titleRes = R.string.vidazmo_act_datos
            summaryRes = R.string.vidazmo_act_datos_resumen
            defaultValue = true
        }
        fragment.lifecycleScope.launch {
            Actualizaciones.estado.collect { estado ->
                comprobar.summary = resumen(estado)
                comprobar.requestRebind()
            }
        }
    }

    /** La pantalla de ajustes de Jellyfin con el aspecto de los Ajustes de Vidazmo: fondo negro y tarjetas. */
    fun vestir(barra: View, lista: RecyclerView) {
        barra.setBackgroundColor(Color.BLACK)
        (lista.parent as View).setBackgroundColor(Color.BLACK)
        val borde = (MARGEN_DP * lista.resources.displayMetrics.density).toInt()
        lista.setPadding(borde, 0, borde, borde * 2)
        lista.clipToPadding = false
        lista.addItemDecoration(Tarjetas(borde * RADIO))
        lista.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    // El hueco del icono, sin icono, solo estrecha la letra
                    view.findViewById<View>(de.Maxr1998.modernpreferences.R.id.map_icon_frame)?.isVisible =
                        view.findViewById<ImageView>(android.R.id.icon)?.drawable != null
                    if (esTitulo(view)) {
                        view.findViewById<TextView>(android.R.id.title)?.apply {
                            setTextColor(Color.WHITE)
                            textSize = TITULO_SP
                        }
                    }
                }

                override fun onChildViewDetachedFromWindow(view: View) = Unit
            },
        )
    }

    private fun esTitulo(fila: View) = fila.findViewById<View>(android.R.id.summary) == null

    /** Una tarjeta redondeada detrás de las filas de cada apartado. */
    private class Tarjetas(private val radio: Float) : RecyclerView.ItemDecoration() {
        private val pintura = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TARJETA }

        override fun onDraw(c: Canvas, lista: RecyclerView, estado: RecyclerView.State) {
            val filas = lista.children.sortedBy { it.top }.toList()
            var i = 0
            while (i < filas.size) {
                if (esTitulo(filas[i])) { i++; continue }
                val primera = i
                while (i < filas.size && !esTitulo(filas[i])) i++
                // Si el apartado sigue fuera de la pantalla, sin esquina en ese lado
                val arriba = if (primera == 0 && lista.canScrollVertically(-1)) -radio else filas[primera].top.toFloat()
                val abajo = if (i == filas.size && lista.canScrollVertically(1)) lista.height + radio else filas[i - 1].bottom.toFloat()
                c.drawRoundRect(lista.paddingLeft.toFloat(), arriba, (lista.width - lista.paddingRight).toFloat(), abajo, radio, radio, pintura)
            }
        }
    }

    private const val MARGEN_DP = 12
    private const val RADIO = 1.4f
    private const val TITULO_SP = 17f
    private const val TARJETA = 0xFF1A1A20.toInt()

    private fun resumen(estado: Estado): String = when (estado) {
        Estado.SinComprobar -> context.getString(R.string.vidazmo_act_sin_comprobar)
        Estado.Buscando -> context.getString(R.string.vidazmo_act_buscando)
        Estado.AlDia -> context.getString(R.string.vidazmo_act_al_dia)
        is Estado.Disponible -> context.getString(R.string.vidazmo_act_disponible, estado.version.numero)
        is Estado.Descargando ->
            context.getString(R.string.vidazmo_act_progreso, estado.version.numero, estado.porcentaje)
        is Estado.Descargada -> context.getString(R.string.vidazmo_act_sin_instalar, estado.version.numero)
        is Estado.Error -> context.getString(
            if (estado.version == null) R.string.vidazmo_act_error_busqueda else R.string.vidazmo_act_error_descarga,
        )
    }
}
