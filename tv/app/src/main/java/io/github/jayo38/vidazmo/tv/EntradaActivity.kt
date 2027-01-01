package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

/** Primero la dirección, una sola vez; después, el código que se aprueba en el móvil. */
class EntradaActivity : Activity() {
    private val tareas = MainScope()
    private var codigo: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.entrada)
        if (Servidor.direccion.isEmpty()) pedirDireccion() else pedirCodigo()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun texto(id: Int) = findViewById<TextView>(id)

    private fun pedirDireccion() {
        codigo?.cancel()
        val campo = findViewById<EditText>(R.id.direccion)
        campo.visibility = View.VISIBLE
        campo.setText(Servidor.direccion)
        texto(R.id.codigo).visibility = View.GONE
        texto(R.id.titulo).setText(R.string.direccion_titulo)
        texto(R.id.ayuda).setText(R.string.direccion_ayuda)
        texto(R.id.aviso).text = ""
        texto(R.id.boton).setText(R.string.conectar)
        var buscando = false
        val conectar = {
            if (!buscando) {
                buscando = true
                texto(R.id.aviso).setText(R.string.conectando)
                tareas.launch {
                    val ok = Servidor.buscar(campo.text.toString())
                    buscando = false
                    if (ok) pedirCodigo() else texto(R.id.aviso).setText(R.string.direccion_mal)
                }
            }
        }
        campo.setOnEditorActionListener { _, _, _ -> conectar(); false }
        texto(R.id.boton).setOnClickListener { conectar() }
        campo.requestFocus()
    }

    private fun pedirCodigo() {
        findViewById<View>(R.id.direccion).visibility = View.GONE
        texto(R.id.codigo).visibility = View.VISIBLE
        texto(R.id.titulo).setText(R.string.codigo_titulo)
        texto(R.id.ayuda).setText(R.string.codigo_ayuda)
        texto(R.id.aviso).text = ""
        texto(R.id.boton).setText(R.string.otra_direccion)
        texto(R.id.boton).setOnClickListener { pedirDireccion() }
        texto(R.id.boton).requestFocus()
        codigo?.cancel()
        codigo = tareas.launch {
            var secreto: String? = null
            while (true) {
                try {
                    if (secreto == null) {
                        val r = Servidor.objeto("POST", "QuickConnect/Initiate")
                        secreto = r.getString("Secret")
                        texto(R.id.codigo).text = r.getString("Code")
                    } else if (Servidor.objeto("GET", "QuickConnect/Connect?secret=$secreto").getBoolean("Authenticated")) {
                        Servidor.entrar(Servidor.objeto("POST", "Users/AuthenticateWithQuickConnect", JSONObject().put("Secret", secreto)))
                        startActivity(Intent(this@EntradaActivity, InicioActivity::class.java))
                        finish()
                        return@launch
                    }
                    texto(R.id.aviso).text = ""
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Rechazo) {
                    // Sin secreto: está apagada en el servidor. Con él: el código ha caducado y se pide otro
                    if (secreto == null) {
                        texto(R.id.codigo).text = ""
                        texto(R.id.aviso).setText(R.string.codigo_apagado)
                    }
                    secreto = null
                } catch (_: IOException) {
                    texto(R.id.aviso).setText(R.string.sin_conexion)
                }
                delay(3_000)
            }
        }
    }
}
