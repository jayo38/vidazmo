package io.github.jayo38.vidazmo

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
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
import org.jellyfin.mobile.R

/** Panel del reproductor: a la derecha con el móvil tumbado y abajo con el móvil de pie. */
@Suppress("MagicNumber")
class Panel(contexto: Context, titulo: CharSequence) : Dialog(contexto, android.R.style.Theme_Translucent_NoTitleBar) {
    val cuerpo = LinearLayout(contexto).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true // que un toque aquí no lo cierre
    }
    private val marco = object : FrameLayout(contexto) {
        override fun onConfigurationChanged(nueva: Configuration) = colocar(nueva)
    }

    init {
        cuerpo.addView(
            TextView(contexto).apply {
                text = titulo
                setTextColor(Color.WHITE)
                textSize = 18f
                setPadding(dp(20), dp(18), dp(20), dp(10))
                ViewCompat.setAccessibilityHeading(this, true)
            },
        )
        marco.setBackgroundColor(Color.parseColor("#66000000"))
        marco.setOnClickListener { dismiss() }
        marco.addView(cuerpo)
        setContentView(marco)
        colocar(contexto.resources.configuration)
        window?.let { WindowCompat.setDecorFitsSystemWindows(it, false) }
        ViewCompat.setOnApplyWindowInsetsListener(marco) { _, todo ->
            val borde = todo.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            cuerpo.setPadding(0, if (tumbado(contexto.resources.configuration)) borde.top else 0, borde.right, borde.bottom)
            todo
        }
    }

    private fun tumbado(c: Configuration) = c.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun colocar(c: Configuration) {
        val lado = tumbado(c)
        val r = dp(18).toFloat()
        cuerpo.background = GradientDrawable().apply {
            setColor(Color.parseColor("#F2141519"))
            cornerRadii = if (lado) floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r) else floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
        cuerpo.layoutParams =
            if (lado) FrameLayout.LayoutParams(dp(360), MATCH_PARENT, Gravity.END)
            else FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { topMargin = dp(120) }
    }

    /** Sin coger el foco hasta estar abierta: si no, Android vuelve a sacar las barras encima del vídeo. */
    override fun show() {
        val ventana = window ?: return super.show()
        ventana.addFlags(FLAG_NOT_FOCUSABLE)
        super.show()
        if (tumbado(context.resources.configuration)) {
            WindowCompat.getInsetsController(ventana, ventana.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        ventana.clearFlags(FLAG_NOT_FOCUSABLE)
    }

    fun fila(texto: CharSequence, valor: CharSequence?, marcada: Boolean?, alPulsar: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(54)
        setPadding(dp(20), dp(8), dp(20), dp(8))
        isFocusable = true
        setBackgroundResource(TypedValue().also { context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
        marcada?.let {
            isSelected = it
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.vidazmo_ic_hecho)
                    visibility = if (it) View.VISIBLE else View.INVISIBLE
                },
                LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) },
            )
        }
        addView(
            TextView(context).apply {
                text = texto
                setTextColor(Color.WHITE)
                textSize = 16f
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        valor?.let {
            addView(
                TextView(context).apply {
                    text = it
                    setTextColor(Color.parseColor("#A0A0A0"))
                    textSize = 14f
                },
            )
        }
        setOnClickListener {
            dismiss()
            alPulsar()
        }
    }

    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()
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
        val panel = Panel(contexto, contexto.getString(titulo))
        val lista = LinearLayout(contexto).apply { orientation = LinearLayout.VERTICAL }
        menu.forEach { opcion ->
            lista.addView(panel.fila(opcion.title ?: "", null, opcion.isChecked) { alElegir?.onMenuItemClick(opcion) })
        }
        panel.cuerpo.addView(ScrollView(contexto).apply { addView(lista) })
        panel.setOnDismissListener { alCerrar?.onDismiss(this) }
        panel.show()
    }

    /** Lo que hay puesto, para enseñarlo en los tres puntos. */
    val puesto: CharSequence? get() = (0 until menu.size()).map(menu::getItem).firstOrNull { it.isChecked }?.title
}
