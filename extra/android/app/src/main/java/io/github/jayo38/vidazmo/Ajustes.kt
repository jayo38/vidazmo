package io.github.jayo38.vidazmo

import android.content.Context
import android.content.SharedPreferences
import android.text.InputType
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import de.Maxr1998.modernpreferences.PreferenceScreen
import de.Maxr1998.modernpreferences.helpers.categoryHeader
import de.Maxr1998.modernpreferences.helpers.checkBox
import de.Maxr1998.modernpreferences.helpers.editText
import de.Maxr1998.modernpreferences.helpers.onClick
import de.Maxr1998.modernpreferences.helpers.pref
import de.Maxr1998.modernpreferences.helpers.singleChoice
import de.Maxr1998.modernpreferences.preferences.choice.SelectionItem
import io.github.jayo38.vidazmo.Actualizaciones.Estado
import kotlinx.coroutines.launch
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

    private val context: Context by inject()
    private val prefs: SharedPreferences
        get() = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)

    /** Direcciones en orden de preferencia: local, Tailscale y pública. */
    val direcciones: List<String>
        get() = listOf(DIRECCION_LOCAL, DIRECCION_TAILSCALE, DIRECCION_PUBLICA)
            .mapNotNull { clave -> prefs.getString(clave, null)?.let(::normalizar) }
            .distinct()

    val estiloSubtitulos: String
        get() = prefs.getString(SUBTITULOS_ESTILO, null) ?: ESTILO_SOMBRA

    /** Altura de la letra respecto a la del vídeo. */
    @Suppress("MagicNumber")
    val tamanoSubtitulos: Float
        get() = when (prefs.getString(SUBTITULOS_TAMANO, null)) {
            "pequeno" -> 0.043f
            "grande" -> 0.066f
            "muy_grande" -> 0.082f
            else -> 0.053f
        }

    val calidadAutomatica: Boolean
        get() = prefs.getBoolean(CALIDAD_AUTOMATICA, true)

    val avisarActualizaciones: Boolean
        get() = prefs.getBoolean(AVISAR_ACTUALIZACIONES, true)

    val actualizarSola: Boolean
        get() = prefs.getBoolean(ACTUALIZAR_SOLA, true)

    val actualizarConDatos: Boolean
        get() = prefs.getBoolean(ACTUALIZAR_CON_DATOS, true)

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
    fun anadir(pantalla: PreferenceScreen.Builder) = with(pantalla) {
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
                SelectionItem("grande", R.string.vidazmo_tam_grande, R.string.vidazmo_vacio),
                SelectionItem("muy_grande", R.string.vidazmo_tam_muy_grande, R.string.vidazmo_vacio),
            ),
        ) {
            titleRes = R.string.vidazmo_sub_tamano
            initialSelection = TAMANO_MEDIO
        }
        for ((clave, titulo) in listOf(
            DIRECCION_LOCAL to R.string.vidazmo_dir_local,
            DIRECCION_TAILSCALE to R.string.vidazmo_dir_tailscale,
            DIRECCION_PUBLICA to R.string.vidazmo_dir_publica,
        )) {
            editText(clave) {
                titleRes = titulo
                summaryRes = R.string.vidazmo_dir_resumen
                textInputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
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
                val activity = fragment.requireActivity() as MainActivity
                when (val estado = Actualizaciones.estado.value) {
                    is Estado.Disponible, is Estado.Descargando, is Estado.Descargada -> VentanaActualizacion.abrir(activity)
                    is Estado.Error -> when (estado.version) {
                        null -> Actualizaciones.buscar(activity, aMano = true)
                        else -> VentanaActualizacion.abrir(activity)
                    }
                    else -> Actualizaciones.buscar(activity, aMano = true)
                }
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
