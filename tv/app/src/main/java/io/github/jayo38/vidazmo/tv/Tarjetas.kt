package io.github.jayo38.vidazmo.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.leanback.widget.HorizontalGridView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import org.json.JSONObject

data class Tarjeta(
    val id: String,
    val tipo: String,
    val titulo: String,
    val detalle: String,
    val imagen: String,
    val progreso: Double = 0.0,
    val posicion: Long = 0,
    val logo: String = "",
    val sinopsis: String = "",
    val etiqueta: String = "",
    val serieId: String = "",
) {
    constructor(j: JSONObject) : this(
        j.getString("id").replace("-", ""),
        j.texto("tipo"),
        j.texto("titulo"),
        j.texto("detalle"),
        j.texto("imagen"),
        j.optDouble("progreso", 0.0),
        j.optLong("posicion"),
        j.texto("logo"),
        j.texto("sinopsis"),
        j.texto("etiqueta"),
        j.texto("serieId").replace("-", ""),
    )
}

fun ImageView.poner(ruta: String, ancho: Int) {
    if (ruta.isNotEmpty()) load(Servidor.imagenUrl(ruta, ancho)) else {
        dispose()
        setImageDrawable(null)
    }
}

class Igual<T : Any>(private val clave: (T) -> String) : DiffUtil.ItemCallback<T>() {
    override fun areItemsTheSame(a: T, b: T) = clave(a) == clave(b)
    override fun areContentsTheSame(a: T, b: T) = a == b
}

/** Las tarjetas de todas las pantallas. [forma]: «ancha», «cartel», «top» (cartel con el puesto) o «persona». */
class Tarjetas(private val a: Pantalla, private val forma: String, private val alPulsar: (Tarjeta) -> Unit) :
    ListAdapter<Tarjeta, Tarjetas.Hueco>(Igual { it.id }) {

    class Hueco(v: View) : RecyclerView.ViewHolder(v) {
        val marco: View = v.findViewById(R.id.marco)
        val imagen: ImageView = v.findViewById(R.id.imagen)
        val etiqueta: TextView = v.findViewById(R.id.etiqueta)
        val progreso: ProgressBar = v.findViewById(R.id.progreso)
        val puesto: TextView = v.findViewById(R.id.puesto)
        val titulo: TextView = v.findViewById(R.id.titulo)
        val detalle: TextView = v.findViewById(R.id.detalle)
    }

    private val ancho = a.dp(when (forma) { "ancha" -> 212; "persona" -> 96; else -> ANCHO_CARTEL })
    private val alto = a.dp(when (forma) { "ancha" -> 119; "persona" -> 128; else -> 195 })

    /** Para cargar más cuando se acerca el final. */
    var alFinal: () -> Unit = {}

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Hueco {
        val v = LayoutInflater.from(a).inflate(R.layout.tarjeta, parent, false)
        v.layoutParams = RecyclerView.LayoutParams(ancho, ViewGroup.LayoutParams.WRAP_CONTENT)
        val h = Hueco(v)
        h.marco.layoutParams = h.marco.layoutParams.apply { height = alto }
        h.marco.foreground = Tema.marcoFoco(a)
        h.marco.clipToOutline = true
        h.progreso.progressDrawable = Tema.barraProgreso(a)
        h.puesto.visibility = if (forma == "top") View.VISIBLE else View.GONE
        h.puesto.setTextColor(Tema.acento)
        if (!Equipo.ligero(a)) v.setOnFocusChangeListener { _, si -> v.animate().scaleX(if (si) 1.05f else 1f).scaleY(if (si) 1.05f else 1f).setDuration(120).start() }
        return h
    }

    override fun onBindViewHolder(h: Hueco, position: Int) {
        val t = getItem(position)
        h.imagen.poner(t.imagen, if (Equipo.ligero(a)) 220 else a.dp(if (forma == "ancha") 212 else ANCHO_CARTEL))
        h.etiqueta.visibility = if (t.etiqueta.isNotEmpty()) View.VISIBLE else View.GONE
        h.etiqueta.text = t.etiqueta
        h.progreso.visibility = if (t.progreso > 0) View.VISIBLE else View.GONE
        h.progreso.progress = (t.progreso * 1000).toInt()
        h.puesto.text = (position + 1).toString()
        h.titulo.text = t.titulo
        h.detalle.text = t.detalle
        h.itemView.contentDescription = listOf(t.titulo, t.detalle, t.etiqueta).filter { it.isNotEmpty() }.joinToString(", ")
        h.itemView.setOnClickListener { alPulsar(t) }
        if (position >= itemCount - 12) h.itemView.post { alFinal() }
    }

    /** Lo que ocupa una tarjeta de verdad, con su texto y la letra de este aparato. */
    fun altura(parent: ViewGroup): Int {
        val h = onCreateViewHolder(parent, 0)
        h.titulo.text = "Áj"
        h.detalle.text = "Áj"
        h.itemView.measure(View.MeasureSpec.makeMeasureSpec(ancho, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        return h.itemView.measuredHeight
    }

    companion object {
        const val ANCHO_CARTEL = 130
    }
}

/** Una fila con su título (fila.xml). */
class FilaVista(private val a: Pantalla, val vista: View) {
    val lista: HorizontalGridView = vista.findViewById(R.id.cosas)
    private val titulo: TextView = vista.findViewById(R.id.titulo_fila)
    private var tarjetas: Tarjetas? = null
    private var forma = ""
    private var alPulsar: (Tarjeta) -> Unit = {}

    init {
        lista.itemAnimator = null
        lista.setHorizontalSpacing(a.dp(14))
    }

    fun poner(nombre: String, cosas: List<Tarjeta>, laForma: String, pulsar: (Tarjeta) -> Unit) {
        titulo.text = nombre
        titulo.visibility = if (nombre.isEmpty()) View.GONE else View.VISIBLE
        vista.visibility = if (cosas.isEmpty()) View.GONE else View.VISIBLE
        alPulsar = pulsar
        if (forma != laForma) {
            forma = laForma
            val nuevas = Tarjetas(a, laForma) { alPulsar(it) }
            tarjetas = nuevas
            lista.adapter = nuevas
            lista.layoutParams = lista.layoutParams.apply { height = nuevas.altura(lista) + lista.paddingTop + lista.paddingBottom }
        }
        tarjetas?.submitList(cosas)
    }
}

/** «T1 E3 · Nombre», de un episodio de la ficha del servidor. */
fun nombreEpisodio(e: JSONObject) = "T${e.optInt("temporada")} E${e.optInt("numero")} · ${e.texto("titulo")}"

/** Las temporadas de una serie y los episodios de la elegida (temporadas.xml). En la ficha y dentro del reproductor. */
class TemporadasVista(private val a: Pantalla, val vista: View) {
    val episodios = FilaVista(a, vista.findViewById(R.id.episodios))
    private var temporada = -1

    /** Se abre por la temporada y el episodio [actual], que puede llevar una [etiqueta]. */
    fun poner(temporadas: List<JSONObject>, actual: String, etiqueta: String = "", alPulsar: (JSONObject) -> Unit) {
        vista.visibility = if (temporadas.isEmpty()) View.GONE else View.VISIBLE
        if (temporadas.isEmpty()) return
        fun es(e: JSONObject) = e.texto("id").replace("-", "") == actual.replace("-", "")
        val porTemporada = temporadas.map { it.optJSONArray("episodios").objetos() }
        val primera = temporada !in temporadas.indices
        if (primera) temporada = porTemporada.indexOfFirst { eps -> eps.any(::es) }.coerceAtLeast(0)

        val botones = vista.findViewById<LinearLayout>(R.id.temporadas)
        fun elegir(cual: Int) {
            temporada = cual
            for (i in 0 until botones.childCount) botones.getChildAt(i).isSelected = i == cual
            val eps = porTemporada[cual]
            episodios.poner("", eps.map { e ->
                val dura = e.optInt("duracionMin", 0)
                Tarjeta(
                    e.getString("id").replace("-", ""), "Episode", "${e.optInt("numero")}. ${e.texto("titulo")}",
                    listOf(if (dura > 0) "$dura min" else "", if (e.optBoolean("visto")) a.getString(R.string.visto) else "").filter { it.isNotEmpty() }.joinToString(" · "),
                    e.texto("imagen"), e.optDouble("progreso", 0.0), e.optLong("posicion"), etiqueta = if (es(e)) etiqueta else "",
                )
            }, "ancha") { t -> alPulsar(eps.first { it.getString("id").replace("-", "") == t.id }) }
        }
        if (botones.childCount != temporadas.size) {
            botones.removeAllViews()
            temporadas.forEachIndexed { i, t -> botones.addView(a.boton(t.texto("nombre")) { elegir(i); episodios.lista.scrollToPosition(0) }) }
        }
        elegir(temporada)
        if (primera) episodios.lista.scrollToPosition(porTemporada[temporada].indexOfFirst(::es).coerceAtLeast(0))
    }
}
