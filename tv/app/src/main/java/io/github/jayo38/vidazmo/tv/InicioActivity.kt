package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Tarjeta(
    val id: String,
    val tipo: String,
    val titulo: String,
    val detalle: String,
    val imagen: String,
    val progreso: Double,
    val posicion: Long,
    val logo: String,
    val sinopsis: String,
) {
    constructor(j: JSONObject) : this(
        j.getString("id").replace("-", ""), j.optString("tipo"), j.optString("titulo"), j.optString("detalle"), j.optString("imagen"),
        j.optDouble("progreso", 0.0), j.optLong("posicion"), j.optString("logo"), j.optString("sinopsis"),
    )
}

data class Fila(val id: String, val titulo: String, val ancha: Boolean, val cosas: List<Tarjeta>)

private const val DESTACADA = "destacada"
private const val BOTONES = "botones"

private fun JSONArray?.objetos(): List<JSONObject> = this?.let { a -> (0 until a.length()).map(a::getJSONObject) }.orEmpty()

private fun leer(json: String): List<Fila> {
    val r = JSONObject(json)
    val destacada = r.optJSONObject(DESTACADA)?.let { Fila(DESTACADA, "", true, listOf(Tarjeta(it))) }
    val filas = r.optJSONArray("filas").objetos().map { f ->
        Fila(f.getString("id"), f.optString("titulo"), f.optString("forma") == "ancha", f.optJSONArray("cosas").objetos().map(::Tarjeta))
    }
    return listOfNotNull(destacada) + filas + Fila(BOTONES, "", false, emptyList())
}

class InicioActivity : Activity() {
    private val tareas = MainScope()
    private val filas = Filas()
    private var pidiendo: Job? = null
    private var abriendo = false
    private val lista get() = findViewById<VerticalGridView>(R.id.filas)
    private val ligero by lazy { Equipo.ligero(this) }
    private val arranque = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Servidor.dentro) return salir()
        setContentView(R.layout.inicio)
        lista.adapter = filas
        lista.itemAnimator = null
        // La fila con el foco, siempre a la misma altura: la vista no tiene que buscarla
        lista.windowAlignment = VerticalGridView.WINDOW_ALIGN_LOW_EDGE
        lista.windowAlignmentOffsetPercent = 45f
        runCatching { leer(Servidor.inicio) }.onSuccess { poner(it) }
    }

    override fun onStart() {
        super.onStart()
        abriendo = false
        if (Servidor.dentro) pedir()
    }

    override fun onStop() {
        pidiendo?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    /** Atrás sube primero arriba del todo, y desde ahí sale. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (lista.selectedPosition > 0) lista.scrollToPosition(0) else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun salir() {
        startActivity(Intent(this, EntradaActivity::class.java))
        finish()
    }

    private fun aviso(texto: Int?) {
        val v = findViewById<TextView>(R.id.aviso)
        v.visibility = if (texto == null) View.GONE else View.VISIBLE
        texto?.let(v::setText)
    }

    private fun poner(nuevas: List<Fila>) {
        val primera = filas.itemCount == 0
        filas.submitList(nuevas) {
            if (primera) {
                lista.requestFocus()
                Log.i(TAG, "inicio a la vista en ${SystemClock.elapsedRealtime() - arranque} ms")
            }
        }
    }

    private fun pedir() {
        pidiendo?.cancel()
        pidiendo = tareas.launch {
            if (filas.itemCount == 0) aviso(R.string.cargando)
            Avisos.esperar()
            while (true) {
                try {
                    val json = Servidor.pedir("GET", "Vidazmo/Tv/Inicio")
                    poner(leer(json))
                    if (json != Servidor.inicio) Servidor.inicio = json
                    aviso(null)
                    Servidor.ajustes = Servidor.objeto("GET", "Vidazmo/Tv/Configuracion?modelo=" + android.net.Uri.encode(android.os.Build.MODEL))
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Rechazo) {
                    if (e.codigo == 401) {
                        Servidor.olvidar()
                        return@launch salir()
                    }
                    aviso(if (e.codigo == 404) R.string.sin_complemento else R.string.sin_conexion)
                } catch (_: IOException) {
                    aviso(R.string.sin_conexion)
                }
                delay(5_000)
            }
        }
    }

    private fun abrir(t: Tarjeta) {
        if (abriendo) return
        abriendo = true
        tareas.launch {
            try {
                val que = if (t.tipo == "Series") {
                    val c = Servidor.capitulo(t.id) ?: throw IOException()
                    val numero = if (c.has("ParentIndexNumber")) "T${c.optInt("ParentIndexNumber")} E${c.optInt("IndexNumber")} · " else ""
                    t.copy(id = c.getString("Id"), detalle = numero + c.optString("Name"), posicion = c.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0)
                } else t
                startActivity(
                    Intent(this@InicioActivity, ReproductorActivity::class.java)
                        .putExtra("id", que.id).putExtra("titulo", que.titulo).putExtra("detalle", que.detalle).putExtra("posicion", que.posicion / 10_000),
                )
            } catch (_: IOException) {
                abriendo = false
                Toast.makeText(this@InicioActivity, R.string.nada, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun enviarInfo() {
        val info = Equipo.info(this)
        val texto = info.keys().asSequence().joinToString("\n") { k -> "$k: " + (info.optJSONArray(k)?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: info.get(k)) }
        AlertDialog.Builder(this).setTitle(R.string.enviar_info).setMessage(texto).setNegativeButton(R.string.cancelar, null)
            .setPositiveButton(R.string.enviar) { _, _ ->
                tareas.launch {
                    val ok = runCatching { Servidor.pedir("POST", "Vidazmo/Tv/Equipo", info) }.isSuccess
                    Toast.makeText(this@InicioActivity, if (ok) R.string.enviada else R.string.no_enviada, Toast.LENGTH_LONG).show()
                }
            }.show()
    }

    private fun cerrarSesion() {
        AlertDialog.Builder(this).setTitle(R.string.salir).setMessage(R.string.salir_pregunta).setNegativeButton(R.string.cancelar, null)
            .setPositiveButton(R.string.salir) { _, _ ->
                tareas.launch {
                    runCatching { Servidor.pedir("POST", "Sessions/Logout") }
                    Servidor.olvidar()
                    salir()
                }
            }.show()
    }

    private fun imagen(v: ImageView, ruta: String, ancho: Int) =
        v.load(if (ruta.isEmpty()) null else "${Servidor.direccion}/$ruta&maxWidth=${if (ligero) ancho * 2 / 3 else ancho}") {
            listener(onError = { _, e -> Log.w(TAG, "imagen: ${e.throwable}") })
        }

    private class Caja(v: View) : RecyclerView.ViewHolder(v) {
        fun texto(id: Int): TextView = itemView.findViewById(id)
    }

    private fun infla(padre: ViewGroup, id: Int) = Caja(LayoutInflater.from(padre.context).inflate(id, padre, false))

    private inner class Filas : ListAdapter<Fila, Caja>(object : DiffUtil.ItemCallback<Fila>() {
        override fun areItemsTheSame(a: Fila, b: Fila) = a.id == b.id
        override fun areContentsTheSame(a: Fila, b: Fila) = a == b
        override fun getChangePayload(a: Fila, b: Fila) = b
    }) {
        private val tarjetas = RecyclerView.RecycledViewPool().apply {
            setMaxRecycledViews(0, 16)
            setMaxRecycledViews(1, 16)
        }

        // Por dónde iba cada fila, para encontrarla igual al volver a ella
        private val sitios = mutableMapOf<String, Int>()

        override fun getItemViewType(position: Int) = when (getItem(position).id) {
            DESTACADA -> 0
            BOTONES -> 1
            else -> 2
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Caja = when (viewType) {
            0 -> infla(parent, R.layout.destacada)
            1 -> infla(parent, R.layout.botones).also {
                it.texto(R.id.info).setOnClickListener { enviarInfo() }
                it.texto(R.id.salir).setOnClickListener { cerrarSesion() }
            }
            else -> infla(parent, R.layout.fila).also {
                val tira = it.itemView.findViewById<HorizontalGridView>(R.id.cosas)
                tira.setRecycledViewPool(tarjetas)
                tira.adapter = Tarjetas()
                tira.itemAnimator = null
                tira.horizontalSpacing = (14 * parent.resources.displayMetrics.density).toInt()
            }
        }

        override fun onBindViewHolder(holder: Caja, position: Int) {
            val f = getItem(position)
            when (getItemViewType(position)) {
                0 -> destacada(holder, f.cosas.first())
                2 -> {
                    holder.texto(R.id.titulo).text = f.titulo
                    val tira = holder.itemView.findViewById<HorizontalGridView>(R.id.cosas)
                    val misma = tira.tag == f.id
                    tira.tag = f.id
                    // Otra fila en la misma vista: sin comparar con lo que había
                    val suyas = tira.adapter as Tarjetas
                    if (!misma) suyas.submitList(null)
                    suyas.ancha = f.ancha
                    // Alto fijo: el sistema no tiene que medir las tarjetas para colocar las filas
                    tira.layoutParams.height = resources.getDimensionPixelSize(if (f.ancha) R.dimen.fila_ancha else R.dimen.fila_cartel)
                    suyas.submitList(f.cosas) { if (!misma) tira.selectedPosition = sitios[f.id] ?: 0 }
                }
            }
        }

        override fun onViewRecycled(holder: Caja) {
            val tira = holder.itemView.findViewById<HorizontalGridView>(R.id.cosas) ?: return
            (tira.tag as? String)?.let { sitios[it] = tira.selectedPosition.coerceAtLeast(0) }
        }

        private fun destacada(h: Caja, t: Tarjeta) {
            val logo = h.itemView.findViewById<ImageView>(R.id.logo)
            imagen(h.itemView.findViewById(R.id.fondo), t.imagen, 1104)
            imagen(logo, t.logo, 520)
            logo.visibility = if (t.logo.isEmpty()) View.GONE else View.VISIBLE
            logo.contentDescription = t.titulo
            h.texto(R.id.titulo).text = t.titulo
            h.texto(R.id.titulo).visibility = if (t.logo.isEmpty()) View.VISIBLE else View.GONE
            h.texto(R.id.detalle).text = t.detalle
            h.texto(R.id.sinopsis).text = t.sinopsis
            h.texto(R.id.ver).setText(if (t.posicion > 0) R.string.continuar else R.string.ver)
            h.texto(R.id.ver).setOnClickListener { abrir(t) }
        }
    }

    private inner class Tarjetas : ListAdapter<Tarjeta, Caja>(object : DiffUtil.ItemCallback<Tarjeta>() {
        override fun areItemsTheSame(a: Tarjeta, b: Tarjeta) = a.id == b.id
        override fun areContentsTheSame(a: Tarjeta, b: Tarjeta) = a == b
        override fun getChangePayload(a: Tarjeta, b: Tarjeta) = b
    }) {
        var ancha = false

        override fun getItemViewType(position: Int) = if (ancha) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = infla(parent, R.layout.tarjeta).also { h ->
            val dp = parent.resources.displayMetrics.density
            val marco = h.itemView.findViewById<View>(R.id.marco)
            h.itemView.layoutParams.width = ((if (viewType == 1) 206 else 112) * dp).toInt()
            marco.layoutParams.height = ((if (viewType == 1) 116 else 168) * dp).toInt()
            marco.clipToOutline = !ligero
            h.itemView.setOnFocusChangeListener { v, tiene ->
                val escala = if (tiene) 1.05f else 1f
                if (ligero) return@setOnFocusChangeListener
                v.animate().scaleX(escala).scaleY(escala).setDuration(120).start()
            }
            h.itemView.setOnClickListener { h.bindingAdapterPosition.takeIf { it >= 0 }?.let { abrir(getItem(it)) } }
        }

        override fun onBindViewHolder(holder: Caja, position: Int) {
            val t = getItem(position)
            imagen(holder.itemView.findViewById(R.id.imagen), t.imagen, if (ancha) 420 else 240)
            holder.texto(R.id.titulo).text = t.titulo
            holder.texto(R.id.detalle).text = t.detalle
            holder.itemView.contentDescription = "${t.titulo}, ${t.detalle}"
            val progreso = holder.itemView.findViewById<ProgressBar>(R.id.progreso)
            progreso.visibility = if (t.progreso > 0) View.VISIBLE else View.GONE
            progreso.progress = (t.progreso * 1000).toInt()
        }
    }
}
