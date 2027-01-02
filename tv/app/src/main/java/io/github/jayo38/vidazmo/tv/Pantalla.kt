package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** El texto de un campo. Con [JSONObject.optString], un campo vacío del servidor sale como la palabra «null». */
fun JSONObject.texto(campo: String, sin: String = ""): String = if (isNull(campo)) sin else optString(campo, sin)

fun JSONArray?.objetos(): List<JSONObject> = this?.let { a -> (0 until a.length()).map(a::getJSONObject) }.orEmpty()

private val CODECS = mapOf("ac3" to "Dolby Digital", "eac3" to "Dolby Digital+", "truehd" to "Dolby TrueHD", "dts" to "DTS", "pgssub" to "PGS", "subrip" to "SRT")
private val VO = Regex("""(^|[^\p{L}])(VO|Original)($|[^\p{L}])""")

/** Como en el móvil: «Japonés (VO)», lo que la distingue y el formato, una línea cada cosa (las coloca [Panel.fila]). */
fun nombrePista(s: JSONObject, sin: String): String {
    val entero = s.texto("DisplayTitle")
    val codigo = s.texto("Language")
    val idioma = Locale.forLanguageTag(codigo).getDisplayLanguage(Locale.forLanguageTag("es"))
        .takeUnless { codigo.isEmpty() || it.equals(codigo, true) || codigo.lowercase(Locale.ROOT) in setOf("und", "mis", "mul", "zxx") }
        ?.replaceFirstChar(Char::uppercase)
        ?: return entero.ifEmpty { s.texto("Title").ifEmpty { codigo.uppercase(Locale.ROOT).ifEmpty { sin } } }
    val audio = s.texto("Type") == "Audio"
    val detalle = listOfNotNull(
        s.texto("Title").trim().takeUnless { it.isEmpty() || it.equals(idioma, true) },
        "Forzados".takeIf { s.optBoolean("IsForced") },
        "Para sordos".takeIf { s.optBoolean("IsHearingImpaired") },
        s.texto("ChannelLayout").replace("stereo", "estéreo").takeIf { audio && it.isNotEmpty() },
    ).joinToString(" · ")
    val formato = s.texto("Codec").let { CODECS[it.lowercase(Locale.ROOT)] ?: it.uppercase(Locale.ROOT) }
    val vo = if (audio && (s.optBoolean("IsOriginal") || VO.containsMatchIn(entero))) " (VO)" else ""
    return "$idioma$vo\n$detalle\n$formato"
}

/** Lo común a todas las pantallas: mismas medidas en cualquier tele, tareas que se paran al cerrar y actualizaciones. */
abstract class Pantalla : Activity() {
    protected val tareas = MainScope()

    // Cada aparato dice una densidad distinta, y los baratos la dicen mal: todo salía gigante o cortado.
    // Aquí la pantalla mide siempre 960x540 dp, que es para lo que están hechos los diseños.
    override fun attachBaseContext(base: Context) {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        base.applicationContext.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        val escala = minOf(maxOf(m.widthPixels, m.heightPixels) / 960f, minOf(m.widthPixels, m.heightPixels) / 540f)
        applyOverrideConfiguration(Configuration().apply {
            densityDpi = (escala * DisplayMetrics.DENSITY_DEFAULT).toInt()
            fontScale = base.resources.configuration.fontScale.coerceAtMost(LETRA_MAXIMA)
        })
        super.attachBaseContext(base) // después: una vez puesto, ya no deja cambiar las medidas
    }

    override fun onStart() {
        super.onStart()
        // Hay teles que se comen los bordes de la imagen
        val m = resources.displayMetrics
        val x = m.widthPixels * Tema.margen / 100
        val y = m.heightPixels * Tema.margen / 100
        findViewById<View>(android.R.id.content).setPadding(x, y, x, y)
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Los aparatos que no son Android TV de verdad tienen barra de botones, y tapa la app
        if (hasFocus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
    }

    // A los lados solo se va a algo que esté a la misma altura. Android, si no hay nada, salta a otra fila
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val lado = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return super.onKeyDown(keyCode, event)
        }
        val aqui = currentFocus
        if (aqui != null && aqui.parent !is RecyclerView) {
            val a = Rect().also(aqui::getGlobalVisibleRect)
            val b = Rect()
            val otro = aqui.focusSearch(lado)
            if (otro == null || !otro.getGlobalVisibleRect(b) || b.top >= a.bottom || b.bottom <= a.top) return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun avisar(texto: String) = Toast.makeText(this, texto, Toast.LENGTH_LONG).show()

    fun avisar(texto: Int) = avisar(getString(texto))

    fun abrirFicha(t: Tarjeta) = startActivity(
        Intent(this, FichaActivity::class.java)
            .putExtra("id", if (t.tipo == "Episode" && t.serieId.isNotEmpty()) t.serieId else t.id)
            .putExtra("titulo", t.titulo),
    )

    /** La foto de una persona o, si no tiene, su inicial en un círculo. */
    fun cara(nombre: String, foto: String, letra: Float = 18f) = FrameLayout(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#1565C0"))
        }
        clipToOutline = true
        addView(TextView(context).apply {
            text = nombre.take(1).uppercase()
            textSize = letra
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        })
        if (foto.isNotEmpty()) addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            poner(foto, 180)
        })
    }

    /** Botón de una fila de opciones. Con [View.isSelected] se marca el elegido. */
    fun boton(texto: String, icono: Int = 0, alPulsar: () -> Unit) = TextView(this, null, 0, R.style.Boton).apply {
        text = texto
        setCompoundDrawablesRelativeWithIntrinsicBounds(icono, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) }
        setOnClickListener { alPulsar() }
    }

    fun rotulo(texto: String) = TextView(this).apply {
        text = texto.uppercase()
        textSize = 11.5f
        letterSpacing = 0.09f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#7C8294"))
        setPadding(dp(12), dp(16), dp(12), dp(6))
    }

    /** El aspecto de todas las pantallas que no llevan portada: logo, título y, debajo, lo que se le ponga. */
    protected fun cabecera(titulo: String): Pair<LinearLayout, LinearLayout> {
        val arriba = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(40), 0, dp(40), 0)
            addView(ImageView(context).apply { setImageResource(R.drawable.icono) }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) })
            addView(
                TextView(context).apply {
                    text = titulo
                    textSize = 24f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(0, dp(24), 0, 0)
            addView(arriba)
        }
        return raiz to arriba
    }

    /** Sube o baja hasta que la sección con el foco se ve entera, con su título. */
    protected fun seguirFoco(scroll: ScrollView, secciones: ViewGroup) {
        scroll.viewTreeObserver.addOnGlobalFocusChangeListener { _, nuevo ->
            var v: View? = nuevo
            while (v != null && v.parent !== secciones) v = v.parent as? View
            val seccion = v ?: return@addOnGlobalFocusChangeListener
            scroll.post {
                val y = if (secciones.indexOfChild(seccion) == 0) 0 else seccion.top - dp(20)
                if (Equipo.ligero(this)) scroll.scrollTo(0, y) else scroll.smoothScrollTo(0, y)
            }
        }
    }

    /** Busca una versión nueva y, si la hay, pregunta. Sin [aMano] no dice nada cuando no hay. */
    fun comprobarActualizacion(aMano: Boolean) {
        if (aMano) avisar(R.string.comprobando)
        tareas.launch {
            val nueva = try {
                ActualizacionTv.buscar()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (aMano) avisar(R.string.actualizar_error)
                return@launch
            }
            if (nueva == null) {
                if (aMano) avisar(getString(R.string.actualizar_al_dia, BuildConfig.VERSION_NAME))
                return@launch
            }
            if (isFinishing || isDestroyed) return@launch
            Panel(this@Pantalla, getString(R.string.actualizar_titulo, nueva.tag)).apply {
                if (nueva.notas.isNotEmpty()) texto(nueva.notas)
                fila(getString(R.string.actualizar_ahora), R.drawable.ic_actualizar) { actualizar(nueva) }
                fila(getString(R.string.cancelar)) {}
                ver()
            }
        }
    }

    private fun actualizar(nueva: ActualizacionTv.VersionTv) {
        // Son minutos con mala wifi: el aviso se repite para que no parezca que no hace nada
        val aviso = tareas.launch {
            while (true) {
                avisar(getString(R.string.descargando, nueva.tag))
                delay(4_000)
            }
        }
        tareas.launch {
            try {
                if (!ActualizacionTv.descargarEInstalar(this@Pantalla, nueva)) avisar(R.string.actualizar_permiso)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                avisar(R.string.actualizar_error)
            } finally {
                aviso.cancel()
            }
        }
    }

    private companion object {
        const val LETRA_MAXIMA = 1.3f
    }
}

/** Tarjeta que entra por la derecha. Hace de menú, de lista para elegir y de pregunta. */
class Panel(private val a: Pantalla, titulo: String, detalle: String = "", cara: View? = null) {
    private val dialogo = Dialog(a, R.style.Panel)
    private val caja = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(a.dp(10), a.dp(18), a.dp(10), a.dp(10))
    }
    private var primero: View? = null

    init {
        caja.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(10), 0, a.dp(10), a.dp(12))
            cara?.let { addView(it, LinearLayout.LayoutParams(a.dp(48), a.dp(48)).apply { marginEnd = a.dp(13) }) }
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(linea(titulo, 20f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD })
                if (detalle.isNotEmpty()) addView(linea(detalle, 13f, GRIS))
            })
        })
    }

    private fun linea(texto: String, tamano: Float, color: Int) = TextView(a).apply {
        text = texto
        textSize = tamano
        setTextColor(color)
    }

    fun rotulo(texto: String) = caja.addView(a.rotulo(texto))

    fun texto(texto: String) = caja.addView(linea(texto, 14f, GRIS).apply { setPadding(a.dp(10), 0, a.dp(10), a.dp(14)) })

    fun vista(v: View, alto: Int) = caja.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, alto).apply { bottomMargin = a.dp(14) })

    private fun letra(v: LinearLayout, texto: String, tamano: Float, color: Int) = linea(texto, tamano, 0).apply {
        setTextColor(a.getColorStateList(color))
        isDuplicateParentStateEnabled = true
        v.addView(this)
    }

    private fun dibujo(v: LinearLayout, cual: Int) = v.addView(
        ImageView(a).apply {
            setImageResource(cual)
            imageTintList = a.getColorStateList(R.color.boton_texto)
            isDuplicateParentStateEnabled = true
        },
        LinearLayout.LayoutParams(a.dp(22), a.dp(22)).apply { if (v.childCount == 0) marginEnd = a.dp(14) else marginStart = a.dp(12) },
    )

    /** [texto] trae hasta tres líneas: el nombre, lo que lo distingue (debajo) y una etiqueta corta (a la derecha). Con [marcada], además lleva el foco al abrir. */
    fun fila(texto: String, icono: Int = 0, marcada: Boolean = false, alPulsar: () -> Unit) {
        val partes = texto.split("\n")
        val v = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.fila_panel)
            minimumHeight = a.dp(46)
            setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6))
            isFocusable = true
            isSelected = marcada
            contentDescription = partes.filter { it.isNotEmpty() }.joinToString(", ")
            if (icono != 0) dibujo(this, icono)
            addView(
                LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    isDuplicateParentStateEnabled = true
                    letra(this, partes[0], 15f, R.color.boton_texto).maxLines = 2
                    partes.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { letra(this, it, 12.5f, R.color.detalle_texto).maxLines = 2 }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            partes.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let {
                letra(this, it, 11f, R.color.detalle_texto).apply {
                    setBackgroundResource(R.drawable.ficha_formato)
                    setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2))
                }
            }
            if (marcada) dibujo(this, R.drawable.ic_visto)
            setOnClickListener {
                dialogo.dismiss()
                alPulsar()
            }
        }
        if (primero == null || marcada) primero = v
        caja.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = a.dp(2) })
    }

    fun cerrar() = dialogo.dismiss()

    fun ver(alCerrar: () -> Unit = {}) {
        // Hay teles que se comen los bordes: la tarjeta también se aparta
        val m = a.resources.displayMetrics
        val x = a.dp(16) + m.widthPixels * Tema.margen / 100
        val y = a.dp(16) + m.heightPixels * Tema.margen / 100
        dialogo.setContentView(FrameLayout(a).apply {
            addView(
                ScrollView(a).apply {
                    setBackgroundResource(R.drawable.panel)
                    clipToOutline = true
                    isVerticalScrollBarEnabled = false
                    isFocusable = false // en Android nuevo se quedaba con el foco y la primera pulsación se perdía
                    addView(caja)
                },
                FrameLayout.LayoutParams(a.dp(330), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL).apply { setMargins(0, y, x, y) },
            )
        })
        dialogo.setOnDismissListener { alCerrar() }
        dialogo.window?.apply {
            setGravity(Gravity.END)
            setLayout(a.dp(330) + x, ViewGroup.LayoutParams.MATCH_PARENT)
            setDimAmount(0.45f)
            addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            if (Equipo.ligero(a)) setWindowAnimations(0)
        }
        dialogo.show()
        primero?.requestFocus()
        primero?.post { primero?.requestFocus() }
    }

    companion object {
        private val GRIS = Color.parseColor("#B4BAC4")

        /** Lista para elegir una cosa. */
        fun elegir(a: Pantalla, titulo: String, opciones: List<String>, elegida: Int, alCerrar: () -> Unit = {}, alElegir: (Int) -> Unit) =
            Panel(a, titulo).apply { opciones.forEachIndexed { i, o -> fila(o, marcada = i == elegida) { alElegir(i) } } }.ver(alCerrar)
    }
}
