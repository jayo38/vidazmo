package io.github.jayo38.vidazmo

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.text.Layout
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.ui.PlayerView
import org.jellyfin.mobile.R
import java.util.Locale

/** Dibuja los subtítulos de texto con el estilo de Vidazmo. Los de imagen (PGS) los sigue pintando el reproductor. */
object Subtitulos {
    private const val PASO_MS = 100L
    private const val PASO_LARGO_MS = 1_000L
    private const val MAXIMO_MS = 60_000L

    /** Cuánto más tarde salen los subtítulos. Lo lee el hilo del reproductor. */
    @Volatile var desfaseMs = 0L
        private set
    private var deQue: Any? = null

    /** Cada vídeo empieza sin desplazar. Con el mismo (al cambiar de calidad, por ejemplo) se conserva. */
    fun nuevoVideo(id: Any?) {
        if (id != deQue) desfaseMs = 0
        deQue = id
    }

    /** La barra de arriba para adelantarlos o atrasarlos mientras se ven. */
    @Suppress("MagicNumber")
    fun desplazar(marco: FrameLayout) {
        marco.findViewById<View>(R.id.vidazmo_desplazar)?.let(marco::removeView)
        val contexto = marco.context
        fun dp(v: Int) = (v * contexto.resources.displayMetrics.density).toInt()
        val valor = TextView(contexto).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            gravity = Gravity.CENTER
            minWidth = dp(72)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun mover(ms: Long) {
            desfaseMs = (desfaseMs + ms).coerceIn(-MAXIMO_MS, MAXIMO_MS)
            valor.text = contexto.getString(R.string.vidazmo_segundos, String.format(Locale.getDefault(), if (desfaseMs == 0L) "%.1f" else "%+.1f", desfaseMs / 1000.0))
        }
        val barra = LinearLayout(contexto).apply {
            id = R.id.vidazmo_desplazar
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true // que un toque aquí no llegue al vídeo
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6101318"))
                cornerRadius = dp(12).toFloat()
            }
        }
        fun boton(texto: String, dice: Int, alPulsar: () -> Unit) = barra.addView(
            TextView(contexto).apply {
                text = texto
                contentDescription = contexto.getString(dice)
                setTextColor(Color.WHITE)
                textSize = 20f
                gravity = Gravity.CENTER
                isFocusable = true
                setOnClickListener { alPulsar() }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        boton("«", R.string.vidazmo_antes_largo) { mover(-PASO_LARGO_MS) }
        boton("‹", R.string.vidazmo_antes) { mover(-PASO_MS) }
        barra.addView(valor)
        boton("›", R.string.vidazmo_despues) { mover(PASO_MS) }
        boton("»", R.string.vidazmo_despues_largo) { mover(PASO_LARGO_MS) }
        boton("✕", R.string.vidazmo_cerrar_barra) { marco.removeView(barra) }
        mover(0)
        val justo = FrameLayout.LayoutParams.WRAP_CONTENT
        marco.addView(barra, FrameLayout.LayoutParams(justo, justo, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(64) })
    }

    fun conectar(playerView: PlayerView, player: Player?) {
        val original = playerView.subtitleView ?: return
        val marco = original.parent as? ViewGroup ?: return
        if (player == null || Ajustes.estiloSubtitulos == Ajustes.ESTILO_SISTEMA) return

        val vista = marco.findViewById<SubtitulosView>(R.id.vidazmo_subtitulos)
            ?: SubtitulosView(playerView.context).also { nueva ->
                nueva.id = R.id.vidazmo_subtitulos
                val igual = ViewGroup.LayoutParams.MATCH_PARENT
                marco.addView(nueva, marco.indexOfChild(original) + 1, ViewGroup.LayoutParams(igual, igual))
            }

        fun mostrar(grupo: CueGroup) {
            val (deImagen, deTexto) = grupo.cues.partition { it.bitmap != null }
            original.setCues(deImagen)
            vista.mostrar(deTexto)
        }
        player.addListener(
            object : Player.Listener {
                override fun onCues(cueGroup: CueGroup) = mostrar(cueGroup)
            },
        )
        mostrar(player.currentCues)
    }
}

/** Las salidas de fábrica, con el reloj de los subtítulos adelantado o atrasado. */
class SalidasDesfasadas(context: Context) : DefaultRenderersFactory(context) {
    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val antes = out.size
        super.buildTextRenderers(context, output, outputLooper, extensionRendererMode, out)
        for (i in antes until out.size) {
            out[i] = object : ForwardingRenderer(out[i]) {
                override fun render(positionUs: Long, elapsedRealtimeUs: Long) =
                    super.render(positionUs - Subtitulos.desfaseMs * 1_000, elapsedRealtimeUs)
            }
        }
    }
}

class SubtitulosView(context: Context) : View(context) {
    private var frases: List<Cue> = emptyList()
    private val pincel = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val visible = Rect()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun mostrar(nuevas: List<Cue>) {
        frases = nuevas.filter { !it.text.isNullOrBlank() }
        invalidate()
    }

    @Suppress("MagicNumber")
    override fun onDraw(canvas: Canvas) {
        if (frases.isEmpty() || !getLocalVisibleRect(visible) || visible.isEmpty) return
        val ancho = visible.width().toFloat()
        val alto = visible.height().toFloat()
        val minimo = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
        pincel.textSize = maxOf(alto * Ajustes.tamanoSubtitulos, minOf(minimo, alto * 0.09f))
        val anchoTexto = (ancho * 0.9f).toInt().coerceAtLeast(1)
        val margen = alto * 0.06f

        val (arriba, abajo) = frases.partition { it.estaArriba() }
        val ocupados = mutableListOf<RectF>()
        // Abajo se colocan de la última a la primera, para que se lean en orden
        for ((lista, haciaAbajo) in listOf(arriba to true, abajo.asReversed() to false)) {
            for (frase in lista) {
                val texto = limpiar(frase.text!!)
                val capa = capa(texto, anchoTexto, frase.textAlignment ?: Layout.Alignment.ALIGN_CENTER)
                val y = when {
                    frase.sinSitio() -> alto - margen - capa.height
                    else -> {
                        val linea = frase.line * alto
                        when (frase.lineAnchor) {
                            Cue.ANCHOR_TYPE_END -> linea - capa.height
                            Cue.ANCHOR_TYPE_MIDDLE -> linea - capa.height / 2f
                            else -> linea
                        }
                    }
                }.coerceIn(0f, maxOf(0f, alto - capa.height))
                val x = when {
                    frase.position == Cue.DIMEN_UNSET -> (ancho - anchoTexto) / 2f
                    else -> {
                        val punto = frase.position * ancho
                        val real = capa.anchoReal()
                        val izquierda = when (frase.positionAnchor) {
                            Cue.ANCHOR_TYPE_END -> punto - real
                            Cue.ANCHOR_TYPE_MIDDLE -> punto - real / 2f
                            else -> punto
                        }.coerceIn(0f, maxOf(0f, ancho - real))
                        izquierda - capa.margenIzquierdo()
                    }
                }
                val sitio = RectF(
                    x + capa.margenIzquierdo(),
                    y,
                    x + capa.margenIzquierdo() + capa.anchoReal(),
                    y + capa.height,
                )
                ocupados.sortBy { if (haciaAbajo) it.top else -it.bottom }
                for (otro in ocupados) {
                    if (!RectF.intersects(otro, sitio)) continue
                    sitio.offset(0f, if (haciaAbajo) otro.bottom - sitio.top else otro.top - sitio.bottom)
                }
                ocupados += sitio

                canvas.save()
                canvas.translate(visible.left + x, visible.top + sitio.top)
                pintar(canvas, texto, capa, anchoTexto)
                canvas.restore()
            }
        }
    }

    @Suppress("MagicNumber")
    private fun pintar(canvas: Canvas, texto: CharSequence, capa: StaticLayout, anchoTexto: Int) {
        val letra = pincel.textSize
        if (Ajustes.estiloSubtitulos == Ajustes.ESTILO_CONTORNO) {
            pincel.style = Paint.Style.STROKE
            pincel.strokeJoin = Paint.Join.ROUND
            pincel.strokeWidth = letra * 0.14f
            pincel.color = Color.BLACK
            capa(sinColor(texto), anchoTexto, capa.alignment).draw(canvas)
            pincel.style = Paint.Style.FILL
        } else {
            // Varias sombras difuminadas con la forma de la letra, de más ancha a más ceñida
            pincel.color = Color.WHITE
            for ((radio, caida) in listOf(0.30f to 0.04f, 0.16f to 0.04f, 0.07f to 0.03f)) {
                pincel.setShadowLayer(letra * radio, 0f, letra * caida, Color.BLACK)
                capa.draw(canvas)
            }
            pincel.clearShadowLayer()
        }
        pincel.color = Color.WHITE
        capa.draw(canvas)
    }

    @Suppress("DEPRECATION")
    private fun capa(texto: CharSequence, ancho: Int, alineado: Layout.Alignment) =
        StaticLayout(texto, pincel, ancho, alineado, 1f, 0f, false)

    private fun StaticLayout.anchoReal() = (0 until lineCount).maxOf { getLineWidth(it) }
    private fun StaticLayout.margenIzquierdo() = (0 until lineCount).minOf { getLineLeft(it) }

    private fun Cue.sinSitio() = line == Cue.DIMEN_UNSET || lineType != Cue.LINE_TYPE_FRACTION || line > ABAJO
    private fun Cue.estaArriba() = !sinSitio() && line < MITAD

    /** Quita fondos y tamaños que traiga el archivo; respeta cursiva, negrita y color. */
    private fun limpiar(texto: CharSequence): CharSequence = SpannableString(texto.trim()).apply {
        for (tipo in listOf(BackgroundColorSpan::class.java, AbsoluteSizeSpan::class.java, RelativeSizeSpan::class.java)) {
            getSpans(0, length, tipo).forEach(::removeSpan)
        }
    }

    private fun sinColor(texto: CharSequence): CharSequence = SpannableString(texto).apply {
        getSpans(0, length, ForegroundColorSpan::class.java).forEach(::removeSpan)
    }

    private companion object {
        const val ABAJO = 0.85f
        const val MITAD = 0.5f
    }
}
