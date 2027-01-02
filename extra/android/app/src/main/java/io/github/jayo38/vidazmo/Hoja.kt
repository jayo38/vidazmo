package io.github.jayo38.vidazmo

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.forEach
import androidx.core.view.isVisible
import org.jellyfin.mobile.R

/** Tarjeta del reproductor: a la derecha con el móvil tumbado y abajo con el móvil de pie. */
@Suppress("MagicNumber")
class Panel(contexto: Context, titulo: CharSequence) : Dialog(contexto, android.R.style.Theme_Translucent_NoTitleBar) {
    val cuerpo = LinearLayout(contexto).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true // que un toque aquí no lo cierre
        setPadding(dp(8), dp(6), dp(8), dp(8))
        background = fondo("#F2141519", 20)
        clipToOutline = true
    }
    private val flecha = boton(R.drawable.vidazmo_ic_volver, R.string.vidazmo_des_volver)
    private val cabecera = TextView(contexto).apply {
        text = titulo
        setTextColor(Color.WHITE)
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), 0, dp(8), 0)
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val marco = object : FrameLayout(contexto) {
        override fun onConfigurationChanged(nueva: Configuration) = colocar(nueva)
    }

    init {
        flecha.isVisible = false
        cuerpo.addView(
            LinearLayout(contexto).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(flecha, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(cabecera, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(
                    boton(R.drawable.vidazmo_ic_cerrar, R.string.vidazmo_cerrar_barra).apply { setOnClickListener { dismiss() } },
                    LinearLayout.LayoutParams(dp(48), dp(48)),
                )
            },
        )
        marco.setBackgroundColor(Color.parseColor("#4D000000"))
        marco.setOnClickListener { dismiss() }
        marco.addView(cuerpo)
        setContentView(marco)
        colocar(contexto.resources.configuration)
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        ViewCompat.setOnApplyWindowInsetsListener(marco) { _, todo ->
            val borde = todo.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            marco.setPadding(borde.left, borde.top, borde.right, borde.bottom)
            todo
        }
    }

    private fun tumbado(c: Configuration) = c.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun colocar(c: Configuration) {
        cuerpo.layoutParams =
            if (tumbado(c)) FrameLayout.LayoutParams(dp(340), WRAP_CONTENT, Gravity.END or Gravity.CENTER_VERTICAL).apply { setMargins(0, dp(12), dp(12), dp(12)) }
            else FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(dp(8), dp(120), dp(8), dp(8)) }
    }

    /** Sin coger el foco hasta estar abierta: si no, Android vuelve a sacar las barras encima del vídeo. */
    override fun show() {
        val ventana = window ?: return super.show()
        ventana.addFlags(FLAG_NOT_FOCUSABLE)
        super.show()
        val lado = tumbado(context.resources.configuration)
        if (lado) {
            WindowCompat.getInsetsController(ventana, ventana.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        ventana.clearFlags(FLAG_NOT_FOCUSABLE)
        cuerpo.alpha = 0f
        if (lado) cuerpo.translationX = dp(32).toFloat() else cuerpo.translationY = dp(32).toFloat()
        cuerpo.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(180)
    }

    /** Cambia lo que enseña, sin cerrarse. Con [alVolver] sale la flecha de atrás. */
    fun poner(titulo: CharSequence, filas: List<View>, alVolver: (() -> Unit)? = null) {
        cabecera.text = titulo
        flecha.isVisible = alVolver != null
        cabecera.setPadding(if (alVolver != null) 0 else dp(12), 0, dp(8), 0)
        flecha.setOnClickListener { alVolver?.invoke() }
        cuerpo.removeViews(1, cuerpo.childCount - 1)
        val lista = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        filas.forEach { lista.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) }) }
        val rollo = ScrollView(context).apply { addView(lista) }
        cuerpo.addView(rollo)
        filas.firstOrNull { it.isSelected }?.let { puesta -> rollo.post { rollo.scrollTo(0, puesta.top - dp(56)) } }
    }

    /** [texto] trae hasta tres líneas: el nombre, lo que lo distingue (debajo, en gris) y una etiqueta corta (a la derecha). */
    fun fila(texto: CharSequence, marcada: Boolean, icono: Int? = null, valor: CharSequence? = null, alPulsar: () -> Unit) = LinearLayout(context).apply {
        val partes = texto.split("\n")
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        isFocusable = true
        isSelected = marcada
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), fondo(if (marcada) "#299EC9FF" else "#00000000", 12), fondo("#FFFFFF", 12))
        icono?.let { addView(dibujo(it, Color.WHITE), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) }) }
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(letra(partes[0], 15f, Color.WHITE))
                partes.getOrNull(1)?.takeIf { it.isNotEmpty() }?.let { addView(letra(it, 12.5f, GRIS)) }
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        partes.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let {
            addView(
                letra(it, 11f, GRIS).apply {
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = fondo("#1AFFFFFF", 5)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) },
            )
        }
        valor?.let { addView(letra(it, 13.5f, GRIS), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) }) }
        if (valor != null) addView(dibujo(R.drawable.vidazmo_ic_ir, GRIS), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(4) })
        if (marcada) addView(dibujo(R.drawable.vidazmo_ic_hecho, AZUL), LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(10) })
        setOnClickListener { alPulsar() }
    }

    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    private fun fondo(color: String, radio: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(radio).toFloat()
    }

    private fun letra(texto: CharSequence, tamano: Float, color: Int) = TextView(context).apply {
        text = texto
        textSize = tamano
        setTextColor(color)
    }

    private fun dibujo(cual: Int, color: Int) = ImageView(context).apply {
        setImageResource(cual)
        imageTintList = ColorStateList.valueOf(color)
    }

    private fun boton(cual: Int, dice: Int) = dibujo(cual, Color.WHITE).apply {
        contentDescription = context.getString(dice)
        scaleType = ImageView.ScaleType.CENTER
        isFocusable = true
        background = RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33FFFFFF")), null, fondo("#FFFFFF", 24))
    }

    private companion object {
        val GRIS = Color.parseColor("#A0A0A0")
        val AZUL = Color.parseColor("#9EC9FF")
    }
}

/** Un menú de Android de toda la vida, pero enseñado en un [Panel]. Así el código de Jellyfin que lo usa no cambia. */
class Hoja(private val contexto: Context, ancla: View, private val titulo: Int) : PopupMenu(contexto, ancla) {
    private var alElegir: OnMenuItemClickListener? = null
    private var alCerrar: OnDismissListener? = null

    override fun setOnMenuItemClickListener(listener: OnMenuItemClickListener?) {
        alElegir = listener
    }

    override fun setOnDismissListener(listener: OnDismissListener?) {
        alCerrar = listener
    }

    override fun show() {
        val panel = Panel(contexto, "")
        pintar(panel)
        panel.setOnDismissListener { alCerrar?.onDismiss(this) }
        panel.show()
    }

    fun pintar(panel: Panel, alVolver: (() -> Unit)? = null) {
        val filas = mutableListOf<View>()
        menu.forEach { opcion ->
            filas += panel.fila(opcion.title ?: "", opcion.isChecked) {
                panel.dismiss()
                alElegir?.onMenuItemClick(opcion)
            }
        }
        panel.poner(contexto.getString(titulo), filas, alVolver)
    }

    /** Lo que hay puesto, para enseñarlo en los tres puntos. */
    val puesto: CharSequence? get() = (0 until menu.size()).map(menu::getItem).firstOrNull { it.isChecked }?.title?.lines()?.first()
}
