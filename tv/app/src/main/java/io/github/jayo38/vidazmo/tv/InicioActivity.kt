package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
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
    val etiqueta: String = "",
    val serieId: String = "",
    val nota: Double = 0.0,
) {
    constructor(j: JSONObject) : this(
        j.getString("id").replace("-", ""),
        j.optString("tipo"),
        j.optString("titulo"),
        j.optString("detalle"),
        j.optString("imagen"),
        j.optDouble("progreso", 0.0),
        j.optLong("posicion"),
        j.optString("logo"),
        j.optString("sinopsis"),
        j.optString("etiqueta"),
        j.optString("serieId").replace("-", ""),
        j.optDouble("nota", 0.0),
    )
}

data class BibliotecaInfo(val id: String, val nombre: String, val tipo: String)

data class Fila(val id: String, val titulo: String, val forma: String, val cosas: List<Tarjeta>)

private const val HERO = "hero"

private fun JSONArray?.objetos(): List<JSONObject> = this?.let { a -> (0 until a.length()).map(a::getJSONObject) }.orEmpty()

private data class InicioDatos(
    val filas: List<Fila>,
    val bibliotecas: List<BibliotecaInfo>,
)

private fun leerInicio(json: String): InicioDatos {
    val r = JSONObject(json)
    r.optJSONObject("usuario")?.let { u ->
        if (u.optString("nombre").isNotEmpty()) Servidor.nombreUsuario = u.optString("nombre")
        Servidor.esAdmin = u.optBoolean("esAdmin", Servidor.esAdmin)
    }
    val portadas = r.optJSONArray("portadas").objetos().map(::Tarjeta).ifEmpty {
        listOfNotNull(r.optJSONObject("destacada")?.let(::Tarjeta))
    }
    val hero = if (portadas.isNotEmpty()) Fila(HERO, "", "hero", portadas) else null
    val filas = r.optJSONArray("filas").objetos().map { f ->
        Fila(
            f.getString("id"),
            f.optString("titulo"),
            f.optString("forma", "cartel"),
            f.optJSONArray("cosas").objetos().map(::Tarjeta),
        )
    }
    val bibliotecas = r.optJSONArray("bibliotecas").objetos().map { b ->
        BibliotecaInfo(b.getString("id").replace("-", ""), b.optString("nombre"), b.optString("tipo"))
    }
    return InicioDatos(listOfNotNull(hero) + filas, bibliotecas)
}

class InicioActivity : Activity() {
    private val tareas = MainScope()
    private val filas = Filas()
    private var pidiendo: Job? = null
    private var rotarHero: Job? = null
    private var abriendo = false
    private var railExpandido = false
    private var tonoAplicado = ""
    private var bibliotecas: List<BibliotecaInfo> = emptyList()
    private var seerrActivo = false
    private var pendientesSeerr = 0

    private val lista get() = findViewById<VerticalGridView>(R.id.filas)
    private val rail get() = findViewById<LinearLayout>(R.id.rail)
    private val ligero by lazy { Equipo.ligero(this) }
    private val arranque = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Servidor.dentro) return salir()
        setContentView(R.layout.inicio)
        tonoAplicado = Tema.tonoId
        lista.adapter = filas
        lista.itemAnimator = null
        lista.windowAlignment = VerticalGridView.WINDOW_ALIGN_LOW_EDGE
        lista.windowAlignmentOffsetPercent = 45f
        pintarRail()
        runCatching { leerInicio(Servidor.inicio) }.onSuccess {
            bibliotecas = it.bibliotecas
            pintarRail()
            poner(it.filas)
        }
        if (!actualizacionComprobada) {
            actualizacionComprobada = true
            comprobarActualizacionSilenciosa()
        }
    }

    override fun onStart() {
        super.onStart()
        abriendo = false
        if (!Servidor.dentro) return salir()
        if (tonoAplicado != Tema.tonoId) {
            tonoAplicado = Tema.tonoId
            pintarRail()
            filas.notifyDataSetChanged()
        }
        pedir()
    }

    override fun onStop() {
        pidiendo?.cancel()
        rotarHero?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (railExpandido) {
            expandirRail(false)
            lista.requestFocus()
        } else if (lista.selectedPosition > 0) {
            lista.scrollToPosition(0)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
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
                    val datos = leerInicio(json)
                    bibliotecas = datos.bibliotecas
                    poner(datos.filas)
                    if (json != Servidor.inicio) Servidor.inicio = json
                    aviso(null)
                    runCatching {
                        Servidor.ajustes = Servidor.objeto("GET", "Vidazmo/Tv/Configuracion?modelo=" + android.net.Uri.encode(android.os.Build.MODEL))
                    }
                    runCatching {
                        val est = Servidor.objeto("GET", "Vidazmo/Solicitudes/Estado")
                        seerrActivo = est.optBoolean("activo", false)
                        pendientesSeerr = est.optInt("pendientes", 0)
                    }
                    pintarRail()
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

    // ---- Rail lateral izquierdo con cruceta ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun expandirRail(si: Boolean) {
        if (railExpandido == si) return
        railExpandido = si
        rail.layoutParams = rail.layoutParams.apply { width = dp(if (si) 215 else 60) }
        findViewById<View>(R.id.rail_marca).visibility = if (si) View.VISIBLE else View.GONE
        actualizarEtiquetasRail(findViewById(R.id.rail_items), si)
        actualizarEtiquetasRail(findViewById(R.id.rail_pie), si)
    }

    private fun actualizarEtiquetasRail(contenedor: LinearLayout, visible: Boolean) {
        for (i in 0 until contenedor.childCount) {
            val row = contenedor.getChildAt(i) as? LinearLayout ?: continue
            row.findViewWithTag<View>("etiqueta")?.visibility = if (visible) View.VISIBLE else View.GONE
            row.findViewWithTag<View>("badge")?.visibility = if (visible && row.findViewWithTag<TextView>("badge")?.text?.isNotEmpty() == true) View.VISIBLE else View.GONE
        }
    }

    private fun pintarRail() {
        val cont = findViewById<LinearLayout>(R.id.rail_items)
        val pie = findViewById<LinearLayout>(R.id.rail_pie)
        cont.removeAllViews()
        pie.removeAllViews()

        cont.addView(crearBotonRail("⌂", getString(R.string.inicio), activo = true) {
            expandirRail(false)
            lista.scrollToPosition(0)
            lista.requestFocus()
        })
        cont.addView(crearBotonRail("⌕", getString(R.string.buscar)) {
            startActivity(Intent(this, BuscarActivity::class.java))
        })
        for (bib in bibliotecas) {
            val icono = when {
                bib.tipo.equals("movies", true) -> "▶"
                bib.tipo.equals("tvshows", true) -> "▤"
                else -> "◈"
            }
            cont.addView(crearBotonRail(icono, bib.nombre) {
                startActivity(
                    Intent(this, BibliotecaActivity::class.java)
                        .putExtra("id", bib.id)
                        .putExtra("nombre", bib.nombre),
                )
            })
        }
        if (seerrActivo) {
            val badge = if (pendientesSeerr > 0) pendientesSeerr.toString() else ""
            cont.addView(crearBotonRail("★", getString(R.string.solicitudes), badge = badge) {
                startActivity(Intent(this, SolicitudesActivity::class.java))
            })
        }

        val nombrePerfil = Servidor.nombreUsuario.ifEmpty { getString(R.string.perfil) }
        val inicial = nombrePerfil.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
        pie.addView(crearBotonRail(inicial, nombrePerfil) {
            startActivity(Intent(this, AjustesActivity::class.java).putExtra("pestana", "perfiles"))
        })
        pie.addView(crearBotonRail("⚙", getString(R.string.ajustes)) {
            startActivity(Intent(this, AjustesActivity::class.java).putExtra("pestana", "ajustes"))
        })

        actualizarEtiquetasRail(cont, railExpandido)
        actualizarEtiquetasRail(pie, railExpandido)
    }

    private fun crearBotonRail(
        icono: String,
        texto: String,
        activo: Boolean = false,
        badge: String = "",
        alPulsar: () -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        background = Tema.itemLista(this@InicioActivity, activo)
        val h = dp(40)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h).apply {
            bottomMargin = dp(4)
        }
        setPadding(dp(8), 0, dp(10), 0)

        val tvIcono = TextView(this@InicioActivity).apply {
            text = icono
            textSize = 17f
            gravity = Gravity.CENTER
            setTextColor(if (activo) Tema.acento else Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        }
        val tvTexto = TextView(this@InicioActivity).apply {
            tag = "etiqueta"
            text = texto
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(if (activo) Color.WHITE else Color.parseColor("#D0D4DC"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
            }
            visibility = if (railExpandido) View.VISIBLE else View.GONE
        }
        addView(tvIcono)
        addView(tvTexto)

        if (badge.isNotEmpty()) {
            addView(TextView(this@InicioActivity).apply {
                tag = "badge"
                text = badge
                textSize = 11f
                setTextColor(Color.BLACK)
                background = Tema.pastillaAcento(this@InicioActivity, 10)
                setPadding(dp(6), dp(1), dp(6), dp(1))
                visibility = if (railExpandido) View.VISIBLE else View.GONE
            })
        }

        setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                expandirRail(true)
            } else {
                // Comprobamos en el siguiente frame si el foco salió del rail entero
                rail.post {
                    if (!rail.hasFocus()) expandirRail(false)
                }
            }
        }
        setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                expandirRail(false)
                lista.requestFocus()
                true
            } else {
                false
            }
        }
        setOnClickListener { alPulsar() }
    }

    // ---- Acciones de tarjetas ----

    private fun abrirFicha(t: Tarjeta) {
        val destinoId = if (t.tipo == "Episode" && t.serieId.isNotEmpty()) t.serieId else t.id
        startActivity(
            Intent(this, FichaActivity::class.java)
                .putExtra("id", destinoId)
                .putExtra("titulo", t.titulo),
        )
    }

    private fun reproducirDirecto(t: Tarjeta) {
        if (abriendo) return
        abriendo = true
        tareas.launch {
            try {
                val que = if (t.tipo == "Series") {
                    val c = Servidor.capitulo(t.id) ?: throw IOException()
                    val numero = if (c.has("ParentIndexNumber")) "T${c.optInt("ParentIndexNumber")} E${c.optInt("IndexNumber")} · " else ""
                    t.copy(
                        id = c.getString("Id"),
                        detalle = numero + c.optString("Name"),
                        posicion = c.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0,
                    )
                } else {
                    t
                }
                startActivity(
                    Intent(this@InicioActivity, ReproductorActivity::class.java)
                        .putExtra("id", que.id)
                        .putExtra("titulo", que.titulo)
                        .putExtra("detalle", que.detalle)
                        .putExtra("posicion", que.posicion / 10_000),
                )
            } catch (_: IOException) {
                abriendo = false
                Toast.makeText(this@InicioActivity, R.string.nada, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun comprobarActualizacionSilenciosa() {
        tareas.launch {
            val nueva = runCatching { ActualizacionTv.buscar() }.getOrNull() ?: return@launch
            if (isFinishing || isDestroyed) return@launch
            AlertDialog.Builder(this@InicioActivity)
                .setTitle(getString(R.string.actualizar_titulo, nueva.tag))
                .setMessage(nueva.notas.ifEmpty { "Hay una versión nueva de Vidazmo TV disponible." })
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.actualizar_ahora) { _, _ ->
                    Toast.makeText(this@InicioActivity, "Descargando ${nueva.tag}…", Toast.LENGTH_LONG).show()
                    tareas.launch {
                        val ok = runCatching { ActualizacionTv.descargarEInstalar(this@InicioActivity, nueva) }.getOrDefault(false)
                        if (!ok) Toast.makeText(this@InicioActivity, R.string.actualizar_permiso, Toast.LENGTH_LONG).show()
                    }
                }
                .show()
        }
    }

    // ---- Listas de filas y tarjetas ----

    private inner class Filas : ListAdapter<Fila, RecyclerView.ViewHolder>(Igual { it.id }) {
        override fun getItemViewType(position: Int) = if (getItem(position).id == HERO) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, tipo: Int): RecyclerView.ViewHolder {
            val v = LayoutInflater.from(parent.context).inflate(if (tipo == 0) R.layout.destacada else R.layout.fila, parent, false)
            return if (tipo == 0) HeroHolder(v) else FilaHolder(v)
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val f = getItem(position)
            when (h) {
                is HeroHolder -> h.poner(f.cosas)
                is FilaHolder -> h.poner(f)
            }
        }
    }

    private inner class HeroHolder(v: View) : RecyclerView.ViewHolder(v) {
        private var portadas: List<Tarjeta> = emptyList()
        private var indice = 0

        fun poner(listaPortadas: List<Tarjeta>) {
            portadas = listaPortadas
            if (indice >= portadas.size) indice = 0
            mostrar()
            programarRotacion()
        }

        private fun programarRotacion() {
            rotarHero?.cancel()
            if (portadas.size <= 1) return
            rotarHero = tareas.launch {
                while (true) {
                    delay(9_000)
                    if (!railExpandido && lista.selectedPosition == 0 && portadas.size > 1) {
                        indice = (indice + 1) % portadas.size
                        mostrar()
                    }
                }
            }
        }

        private fun mostrar() {
            val t = portadas.getOrNull(indice) ?: return
            itemView.findViewById<ImageView>(R.id.fondo).cargar(t.imagen, if (ligero) 640 else 960)
            val logo = itemView.findViewById<ImageView>(R.id.logo)
            val titulo = itemView.findViewById<TextView>(R.id.titulo)
            val conLogo = t.logo.isNotEmpty()
            logo.visibility = if (conLogo) View.VISIBLE else View.GONE
            titulo.visibility = if (conLogo) View.GONE else View.VISIBLE
            if (conLogo) logo.cargar(t.logo, 360) else titulo.text = t.titulo
            itemView.findViewById<TextView>(R.id.detalle).text = t.detalle
            itemView.findViewById<TextView>(R.id.sinopsis).text = t.sinopsis

            val btnVer = itemView.findViewById<TextView>(R.id.ver)
            btnVer.setText(if (t.progreso > 0) R.string.continuar else R.string.ver)
            btnVer.background = Tema.botonBlanco(this@InicioActivity)
            btnVer.setOnClickListener { reproducirDirecto(t) }
            btnVer.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    findViewById<LinearLayout>(R.id.rail_items).getChildAt(0)?.requestFocus()
                    true
                } else false
            }

            val btnInfo = itemView.findViewById<TextView>(R.id.info)
            btnInfo.background = Tema.botonOscuro(this@InicioActivity)
            btnInfo.setOnClickListener { abrirFicha(t) }

            val prev = itemView.findViewById<TextView>(R.id.hero_prev)
            val next = itemView.findViewById<TextView>(R.id.hero_next)
            val varias = portadas.size > 1
            prev.visibility = if (varias) View.VISIBLE else View.GONE
            next.visibility = if (varias) View.VISIBLE else View.GONE
            prev.background = Tema.botonOscuro(this@InicioActivity)
            next.background = Tema.botonOscuro(this@InicioActivity)
            prev.setOnClickListener {
                indice = (indice - 1 + portadas.size) % portadas.size
                mostrar()
                programarRotacion()
            }
            next.setOnClickListener {
                indice = (indice + 1) % portadas.size
                mostrar()
                programarRotacion()
            }

            val ind = itemView.findViewById<LinearLayout>(R.id.indicadores)
            ind.removeAllViews()
            if (varias) {
                for (i in portadas.indices) {
                    val activo = i == indice
                    ind.addView(View(this@InicioActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(if (activo) 28 else 14), dp(4)).apply {
                            marginEnd = dp(6)
                        }
                        background = GradientDrawable().apply {
                            setColor(if (activo) Tema.acento else Color.parseColor("#55FFFFFF"))
                            cornerRadius = dp(2).toFloat()
                        }
                    })
                }
            }
        }
    }

    private inner class FilaHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val titulo = v.findViewById<TextView>(R.id.titulo)
        private val tarjetas = v.findViewById<HorizontalGridView>(R.id.cosas).apply {
            itemAnimator = null
            setHorizontalSpacing(dp(14))
        }
        private val datos = Tarjetas()
        private var forma = "cartel"
        private var esViendo = false

        init {
            tarjetas.adapter = datos
        }

        fun poner(f: Fila) {
            titulo.text = f.titulo
            forma = f.forma
            esViendo = f.id == "viendo"
            val altoFila = resources.getDimensionPixelSize(if (f.forma == "ancha") R.dimen.fila_ancha else R.dimen.fila_cartel)
            if (tarjetas.layoutParams.height != altoFila) {
                tarjetas.layoutParams = tarjetas.layoutParams.apply { height = altoFila }
            }
            datos.submitList(f.cosas)
        }

        private inner class Tarjetas : ListAdapter<Tarjeta, TarjetaHolder>(Igual { it.id }) {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                TarjetaHolder(LayoutInflater.from(parent.context).inflate(R.layout.tarjeta, parent, false))

            override fun onBindViewHolder(h: TarjetaHolder, position: Int) =
                h.poner(getItem(position), forma, esViendo, position)
        }
    }

    private inner class TarjetaHolder(v: View) : RecyclerView.ViewHolder(v) {
        private val marco = v.findViewById<View>(R.id.marco)
        private val imagen = v.findViewById<ImageView>(R.id.imagen)
        private val etiqueta = v.findViewById<TextView>(R.id.etiqueta)
        private val nota = v.findViewById<TextView>(R.id.nota)
        private val progreso = v.findViewById<ProgressBar>(R.id.progreso)
        private val puesto = v.findViewById<TextView>(R.id.puesto)
        private val titulo = v.findViewById<TextView>(R.id.titulo)
        private val detalle = v.findViewById<TextView>(R.id.detalle)

        fun poner(t: Tarjeta, forma: String, esViendo: Boolean, pos: Int) {
            val ancha = forma == "ancha"
            val esTop = forma == "top"
            val ancho = dp(if (ancha) 232 else 128)
            val alto = dp(if (ancha) 130 else 188)
            itemView.layoutParams = RecyclerView.LayoutParams(ancho, ViewGroup.LayoutParams.WRAP_CONTENT)
            marco.layoutParams = marco.layoutParams.apply { height = alto }
            marco.foreground = Tema.marcoFoco(this@InicioActivity)

            imagen.cargar(t.imagen, if (ligero) 220 else if (ancha) 380 else 260)

            etiqueta.visibility = if (t.etiqueta.isNotEmpty()) View.VISIBLE else View.GONE
            if (t.etiqueta.isNotEmpty()) {
                etiqueta.text = t.etiqueta
                etiqueta.background = Tema.pastillaAcento(this@InicioActivity, 4)
            }

            nota.visibility = if (!ancha && t.nota > 0) View.VISIBLE else View.GONE
            if (!ancha && t.nota > 0) nota.text = "★ ${t.nota}"

            progreso.visibility = if (t.progreso > 0) View.VISIBLE else View.GONE
            if (t.progreso > 0) {
                progreso.progressDrawable = Tema.barraProgreso(this@InicioActivity)
                progreso.progress = (t.progreso * 1000).toInt()
            }

            puesto.visibility = if (esTop) View.VISIBLE else View.GONE
            if (esTop) {
                puesto.text = (pos + 1).toString()
                puesto.setTextColor(Tema.acento)
            }

            titulo.text = t.titulo
            detalle.text = t.detalle

            itemView.setOnFocusChangeListener { v, si ->
                if (!ligero) {
                    val s = if (si) 1.04f else 1f
                    v.scaleX = s
                    v.scaleY = s
                }
            }
            itemView.setOnKeyListener { _, keyCode, event ->
                if (pos == 0 && event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                    findViewById<LinearLayout>(R.id.rail_items).getChildAt(0)?.requestFocus()
                    true
                } else {
                    false
                }
            }
            itemView.setOnClickListener {
                if (esViendo) reproducirDirecto(t) else abrirFicha(t)
            }
        }
    }

    private fun ImageView.cargar(ruta: String, ancho: Int) {
        if (ruta.isEmpty()) setImageDrawable(null) else load(Servidor.imagenUrl(ruta, ancho))
    }

    private class Igual<T : Any>(private val clave: (T) -> String) : DiffUtil.ItemCallback<T>() {
        override fun areItemsTheSame(a: T, b: T) = clave(a) == clave(b)
        override fun areContentsTheSame(a: T, b: T) = a == b
    }

    private companion object {
        const val TAG = "VidazmoTV"
        var actualizacionComprobada = false
    }
}
