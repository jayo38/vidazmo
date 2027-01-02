package io.github.jayo38.vidazmo.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.AttributeSet
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi

/** Los subtítulos de texto, con el mismo aspecto que en la app del móvil (extra/…/Subtitulos.kt): letra blanca y sombra, sin fondo. */
@OptIn(UnstableApi::class)
class SubtitulosView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private var frases: List<Cue> = emptyList()
    private val pincel = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** Hueco de abajo para los mandos, en píxeles. */
    var subir = 0
        set(v) {
            field = v
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun mostrar(nuevas: List<Cue>) {
        frases = nuevas.filter { !it.text.isNullOrBlank() }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (frases.isEmpty() || width == 0) return
        val ancho = width.toFloat()
        val alto = height.toFloat()
        pincel.textSize = alto * Tema.letraSubs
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
                    frase.sinSitio() -> alto - maxOf(margen, subir.toFloat()) - capa.height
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
                canvas.translate(x, sitio.top)
                pintar(canvas, capa)
                canvas.restore()
            }
        }
    }

    private fun pintar(canvas: Canvas, capa: StaticLayout) {
        val letra = pincel.textSize
        // Varias sombras difuminadas con la forma de la letra, de más ancha a más ceñida
        pincel.color = Color.WHITE
        for ((radio, caida) in listOf(0.30f to 0.04f, 0.16f to 0.04f, 0.07f to 0.03f)) {
            pincel.setShadowLayer(letra * radio, 0f, letra * caida, Color.BLACK)
            capa.draw(canvas)
        }
        pincel.clearShadowLayer()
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

    private companion object {
        const val ABAJO = 0.85f
        const val MITAD = 0.5f
    }
}
