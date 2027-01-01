package io.github.jayo38.vidazmo.tv

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.leanback.widget.OnChildViewHolderSelectedListener
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

private data class BibliotecaInfo(val id: String, val nombre: String, val tipo: String)

private data class Fila(val id: String, val titulo: String, val forma: String, val cosas: List<Tarjeta>)

private const val HERO = "hero"

private data class InicioDatos(val filas: List<Fila>, val bibliotecas: List<BibliotecaInfo>, val foto: String)

private fun leerInicio(json: String): InicioDatos {
    val r = JSONObject(json)
    val u = r.optJSONObject("usuario")
    if (u != null) {
        if (u.texto("nombre").isNotEmpty()) Servidor.nombreUsuario = u.texto("nombre")
        Servidor.esAdmin = u.optBoolean("esAdmin", Servidor.esAdmin)
    }
    val portadas = r.optJSONArray("portadas").objetos().map(::Tarjeta).ifEmpty { listOfNotNull(r.optJSONObject("destacada")?.let(::Tarjeta)) }
    val filas = r.optJSONArray("filas").objetos().map { f ->
        Fila(f.getString("id"), f.texto("titulo"), f.texto("forma", "cartel"), f.optJSONArray("cosas").objetos().map(::Tarjeta))
    }
    val bibliotecas = r.optJSONArray("bibliotecas").objetos().map { BibliotecaInfo(it.getString("id").replace("-", ""), it.texto("nombre"), it.texto("tipo")) }
    return InicioDatos(listOfNotNull(Fila(HERO, "", HERO, portadas).takeIf { portadas.isNotEmpty() }) + filas, bibliotecas, u?.texto("imagen").orEmpty())
}

class InicioActivity : Pantalla() {
    private val filas = Filas()
    private var pidiendo: Job? = null
    private var rotarHero: Job? = null
    private var abriendo = false
    private var tonoAplicado = ""
    private var bibliotecas: List<BibliotecaInfo>? = null
    private var foto = ""
    private var solicitudes = false
    private var pendientes = 0

    private val lista get() = findViewById<VerticalGridView>(R.id.filas)
    private val barra get() = findViewById<View>(R.id.barra)
    private val secciones get() = findViewById<LinearLayout>(R.id.secciones)
    private val arranque = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Servidor.dentro) return salir()
        setContentView(R.layout.inicio)
        prepararLista()
        prepararBarra()
        runCatching { leerInicio(Servidor.inicio) }.onSuccess(::poner)
        if (!actualizacionComprobada) {
            actualizacionComprobada = true
            comprobarActualizacion(aMano = false)
        }
    }

    override fun onStart() {
        super.onStart()
        abriendo = false
        if (!Servidor.dentro) return salir()
        if (tonoAplicado != Tema.tonoId) {
            if (tonoAplicado.isNotEmpty()) lista.adapter = filas // las tarjetas ya hechas llevan el tono viejo
            tonoAplicado = Tema.tonoId
        }
        pedir()
    }

    override fun onStop() {
        pidiendo?.cancel()
        rotarHero?.cancel()
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (lista.selectedPosition > 0 || barra.hasFocus()) {
            lista.scrollToPosition(0)
            lista.requestFocus()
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

    private fun prepararLista() {
        lista.adapter = filas
        lista.itemAnimator = null
        // La fila elegida, hacia la mitad de la pantalla: se ve entera y asoma la siguiente
        lista.windowAlignment = VerticalGridView.WINDOW_ALIGN_LOW_EDGE
        lista.windowAlignmentOffsetPercent = 42f
        lista.addOnChildViewHolderSelectedListener(object : OnChildViewHolderSelectedListener() {
            override fun onChildViewHolderSelected(parent: RecyclerView, child: RecyclerView.ViewHolder?, position: Int, subposition: Int) {
                val y = if (position <= 0) 0f else -dp(60).toFloat()
                if (barra.translationY != y) if (Equipo.ligero(this@InicioActivity)) barra.translationY = y else barra.animate().translationY(y).setDuration(160).start()
            }
        })
    }

    private fun poner(datos: InicioDatos) {
        val primera = filas.itemCount == 0
        filas.submitList(datos.filas) {
            if (primera && datos.filas.isNotEmpty()) {
                lista.requestFocus()
                Log.i(TAG, "inicio a la vista en ${SystemClock.elapsedRealtime() - arranque} ms")
            }
        }
        // Solo si cambian: rehacer la barra le quitaría el foco
        if (bibliotecas != datos.bibliotecas) {
            bibliotecas = datos.bibliotecas
            pintarSecciones(datos.bibliotecas)
        }
        if (foto != datos.foto) {
            foto = datos.foto
            pintarYo()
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
                    poner(leerInicio(json))
                    if (json != Servidor.inicio) Servidor.inicio = json
                    aviso(null)
                    try {
                        Servidor.ajustes = Servidor.objeto("GET", "Vidazmo/Tv/Configuracion?modelo=" + Uri.encode(Build.MODEL))
                        val s = Servidor.objeto("GET", "Vidazmo/Solicitudes/Estado")
                        solicitudes = s.optBoolean("activo", false)
                        pendientes = s.optInt("pendientes", 0)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Sin esto el inicio funciona igual
                    }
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

    // ---- Barra de arriba ----

    private val bajar = View.OnKeyListener { _, tecla, e ->
        (tecla == KeyEvent.KEYCODE_DPAD_DOWN && e.action == KeyEvent.ACTION_DOWN).also { if (it) lista.requestFocus() }
    }

    private fun prepararBarra() {
        pintarSecciones(emptyList())
        pintarYo()
        findViewById<View>(R.id.buscar).apply {
            setOnClickListener { startActivity(Intent(context, BuscarActivity::class.java)) }
            setOnKeyListener(bajar)
        }
        findViewById<View>(R.id.yo).apply {
            foreground = Tema.marcoFoco(context, 21)
            setOnClickListener { abrirPanel() }
            setOnKeyListener(bajar)
        }
    }

    private fun pintarSecciones(bibliotecas: List<BibliotecaInfo>) {
        secciones.removeAllViews()
        seccion(getString(R.string.inicio), R.drawable.ic_inicio) { lista.requestFocus() }.isSelected = true
        for (b in bibliotecas) {
            seccion(b.nombre, if (b.tipo.equals("movies", true)) R.drawable.ic_peliculas else R.drawable.ic_series) {
                startActivity(Intent(this, BibliotecaActivity::class.java).putExtra("id", b.id).putExtra("nombre", b.nombre))
            }
        }
    }

    private fun seccion(nombre: String, icono: Int, alPulsar: () -> Unit) = boton(nombre, icono, alPulsar).apply {
        setBackgroundResource(R.drawable.nav)
        setTextColor(getColorStateList(R.color.nav_texto))
        compoundDrawableTintList = getColorStateList(R.color.nav_texto)
        textSize = 14f
        setPadding(dp(12), 0, dp(14), 0)
        layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { marginEnd = dp(4) }
        setOnKeyListener(bajar)
        secciones.addView(this)
    }

    private fun pintarYo() = findViewById<FrameLayout>(R.id.yo).run {
        removeAllViews()
        addView(cara(Servidor.nombreUsuario, foto), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
    }

    private fun abrirPanel() = Panel(this, Servidor.nombreUsuario.ifEmpty { getString(R.string.perfil) }, cara = cara(Servidor.nombreUsuario, foto)).apply {
        fila(getString(R.string.ajustes), R.drawable.ic_ajustes) { startActivity(Intent(this@InicioActivity, AjustesActivity::class.java)) }
        fila(getString(R.string.cambiar_perfil), R.drawable.ic_perfil) { startActivity(Intent(this@InicioActivity, AjustesActivity::class.java).putExtra("perfiles", true)) }
        fila(getString(R.string.comprobar), R.drawable.ic_actualizar) { comprobarActualizacion(aMano = true) }
        if (solicitudes) {
            val cuantas = if (pendientes > 0) " ($pendientes)" else ""
            fila(getString(R.string.solicitudes) + cuantas, R.drawable.ic_solicitudes) { startActivity(Intent(this@InicioActivity, SolicitudesActivity::class.java)) }
        }
    }.ver()

    // ---- Abrir ----

    private fun reproducir(t: Tarjeta) {
        if (abriendo) return
        abriendo = true
        tareas.launch {
            try {
                val que = if (t.tipo == "Series") {
                    val c = Servidor.capitulo(t.id) ?: throw IOException()
                    t.copy(id = c.getString("Id"), detalle = Servidor.nombreCapitulo(c), posicion = c.optJSONObject("UserData")?.optLong("PlaybackPositionTicks") ?: 0)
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
                avisar(R.string.nada)
            }
        }
    }

    // ---- Filas ----

    private inner class Filas : ListAdapter<Fila, RecyclerView.ViewHolder>(Igual { it.id }) {
        override fun getItemViewType(position: Int) = if (getItem(position).id == HERO) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val v = LayoutInflater.from(this@InicioActivity).inflate(if (viewType == 0) R.layout.destacada else R.layout.fila, parent, false)
            return if (viewType == 0) HuecoPortada(v) else HuecoFila(v)
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val f = getItem(position)
            when (h) {
                is HuecoPortada -> h.poner(f.cosas)
                is HuecoFila -> h.fila.poner(f.titulo, f.cosas, f.forma) { if (f.id == "viendo") reproducir(it) else abrirFicha(it) }
            }
        }
    }

    private inner class HuecoFila(v: View) : RecyclerView.ViewHolder(v) {
        val fila = FilaVista(this@InicioActivity, v)
    }

    private inner class HuecoPortada(v: View) : RecyclerView.ViewHolder(v) {
        private var portadas: List<Tarjeta> = emptyList()
        private var indice = 0
        private val ver = v.findViewById<TextView>(R.id.ver)
        private val info = v.findViewById<TextView>(R.id.info)

        init {
            // Hacia los lados, al llegar al borde de los botones, se pasa de portada
            ver.setOnKeyListener { _, tecla, e -> mando(tecla, e, KeyEvent.KEYCODE_DPAD_LEFT, -1) }
            info.setOnKeyListener { _, tecla, e -> mando(tecla, e, KeyEvent.KEYCODE_DPAD_RIGHT, 1) }
        }

        private fun mando(tecla: Int, e: KeyEvent, lado: Int, paso: Int): Boolean {
            if (e.action != KeyEvent.ACTION_DOWN) return false
            when (tecla) {
                lado -> if (portadas.size > 1) {
                    pasar(paso)
                    rotar()
                }
                KeyEvent.KEYCODE_DPAD_UP -> secciones.getChildAt(0).requestFocus()
                else -> return false
            }
            return true
        }

        fun poner(nuevas: List<Tarjeta>) {
            portadas = nuevas
            if (indice >= portadas.size) indice = 0
            mostrar()
            rotar()
        }

        private fun pasar(paso: Int) {
            indice = (indice + paso + portadas.size) % portadas.size
            mostrar()
        }

        private fun rotar() {
            rotarHero?.cancel()
            if (portadas.size > 1) rotarHero = tareas.launch {
                while (true) {
                    delay(9_000)
                    // Con el foco en los botones no: cambiaría lo que se va a pulsar
                    if (lista.selectedPosition <= 0 && !itemView.hasFocus()) pasar(1)
                }
            }
        }

        private fun mostrar() {
            val t = portadas.getOrNull(indice) ?: return
            itemView.findViewById<ImageView>(R.id.fondo).poner(t.imagen, if (Equipo.ligero(this@InicioActivity)) 640 else 1280)
            val logo = itemView.findViewById<ImageView>(R.id.logo)
            val titulo = itemView.findViewById<TextView>(R.id.titulo)
            logo.visibility = if (t.logo.isNotEmpty()) View.VISIBLE else View.GONE
            titulo.visibility = if (t.logo.isNotEmpty()) View.GONE else View.VISIBLE
            logo.poner(t.logo, 480)
            titulo.text = t.titulo
            itemView.findViewById<TextView>(R.id.detalle).text = t.detalle
            itemView.findViewById<TextView>(R.id.sinopsis).text = t.sinopsis
            ver.setText(if (t.progreso > 0) R.string.continuar else R.string.ver)
            ver.setOnClickListener { reproducir(t) }
            info.setOnClickListener { abrirFicha(t) }

            val puntos = itemView.findViewById<LinearLayout>(R.id.indicadores)
            puntos.removeAllViews()
            if (portadas.size > 1) for (i in portadas.indices) {
                puntos.addView(
                    View(this@InicioActivity).apply {
                        background = GradientDrawable().apply {
                            setColor(if (i == indice) Tema.acento else Color.parseColor("#55FFFFFF"))
                            cornerRadius = dp(2).toFloat()
                        }
                    },
                    LinearLayout.LayoutParams(dp(if (i == indice) 24 else 14), dp(3)).apply { marginEnd = dp(5) },
                )
            }
        }
    }

    private companion object {
        var actualizacionComprobada = false
    }
}
