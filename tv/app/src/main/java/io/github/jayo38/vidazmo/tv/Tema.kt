package io.github.jayo38.vidazmo.tv

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import androidx.core.content.edit

/** Preferencias visuales y de reproducción de Vidazmo TV, incluido el tono de apoyo configurable. */
object Tema {
    data class Tono(val id: String, val nombre: String, val color: Int)

    val tonos = listOf(
        Tono("azul", "Azul Vidazmo", Color.parseColor("#1FA2F5")),
        Tono("violeta", "Violeta", Color.parseColor("#8B5CF6")),
        Tono("indigo", "Índigo", Color.parseColor("#6366F1")),
        Tono("verde", "Esmeralda", Color.parseColor("#10B981")),
        Tono("rojo", "Rojo", Color.parseColor("#EF4444")),
        Tono("ambar", "Ámbar", Color.parseColor("#F59E0B")),
    )

    private lateinit var prefs: SharedPreferences

    fun empezar(context: Context) {
        prefs = context.getSharedPreferences("tema_tv", Context.MODE_PRIVATE)
    }

    var tonoId: String
        get() = prefs.getString("tono", "azul") ?: "azul"
        set(v) = prefs.edit { putString("tono", v) }

    val acento: Int
        get() = tonos.firstOrNull { it.id == tonoId }?.color ?: Color.parseColor("#1FA2F5")

    val nombreTono: String
        get() = tonos.firstOrNull { it.id == tonoId }?.nombre ?: "Azul Vidazmo"

    /** "vo" | "es" | "auto" */
    var audioPreferido: String
        get() = prefs.getString("audio", "auto") ?: "auto"
        set(v) = prefs.edit { putString("audio", v) }

    /** "auto" | "es" | "forzados" | "off" */
    var subtitulosPreferidos: String
        get() = prefs.getString("subs", "auto") ?: "auto"
        set(v) = prefs.edit { putString("subs", v) }

    /** "normal" | "grande" | "enorme" */
    var tamanoSubs: String
        get() = prefs.getString("tamano_subs", "grande") ?: "grande"
        set(v) = prefs.edit { putString("tamano_subs", v) }

    /** "boton" | "auto" | "off" */
    var saltarIntro: String
        get() = prefs.getString("saltar_intro", "boton") ?: "boton"
        set(v) = prefs.edit { putString("saltar_intro", v) }

    /** Hueco en los bordes, en % de la pantalla, para las teles que los recortan. */
    var margen: Int
        get() = prefs.getInt("margen", 0)
        set(v) = prefs.edit { putInt("margen", v) }

    /** Calidad, red y paradas, en el reproductor. */
    var datosTecnicos: Boolean
        get() = prefs.getBoolean("datos_tecnicos", false)
        set(v) = prefs.edit { putBoolean("datos_tecnicos", v) }

    /** Altura de la letra respecto a la de la pantalla. */
    val letraSubs: Float
        get() = when (tamanoSubs) {
            "normal" -> 0.049f
            "enorme" -> 0.073f
            else -> 0.06f
        }

    private fun dp(context: Context, v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    /** Marco de foco D-pad con el tono de apoyo activo. */
    fun marcoFoco(context: Context, radioDp: Int = 6): Drawable {
        val focused = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            setStroke(dp(context, 4), acento)
            cornerRadius = dp(context, radioDp).toFloat()
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
        }
    }

    /** Barra de progreso horizontal teñida con el tono de apoyo. */
    fun barraProgreso(context: Context): Drawable {
        val r = dp(context, 2).toFloat()
        val bg = GradientDrawable().apply {
            setColor(Color.parseColor("#44FFFFFF"))
            cornerRadius = r
        }
        val sec = ClipDrawable(
            GradientDrawable().apply {
                setColor(Color.parseColor("#66FFFFFF"))
                cornerRadius = r
            },
            Gravity.START,
            ClipDrawable.HORIZONTAL,
        )
        val prog = ClipDrawable(
            GradientDrawable().apply {
                setColor(acento)
                cornerRadius = r
            },
            Gravity.START,
            ClipDrawable.HORIZONTAL,
        )
        return LayerDrawable(arrayOf(bg, sec, prog)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.secondaryProgress)
            setId(2, android.R.id.progress)
        }
    }
}
