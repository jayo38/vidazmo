package io.github.jayo38.vidazmo

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import io.github.jayo38.vidazmo.Direcciones.Prueba
import kotlinx.coroutines.delay
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.ComposeFragment
import org.jellyfin.mobile.utils.extensions.addFragment

private const val ESPERA_ESCRIBIR_MS = 700L

private val HUECOS = listOf(
    R.string.vidazmo_dir_local to R.string.vidazmo_dir_local_ayuda,
    R.string.vidazmo_dir_tailscale to R.string.vidazmo_dir_tailscale_ayuda,
    R.string.vidazmo_dir_publica to R.string.vidazmo_dir_publica_ayuda,
)

/** Las tres direcciones del servidor, y si responden ahora. */
class DireccionesFragment : ComposeFragment() {
    private fun volver() {
        if (isAdded && !parentFragmentManager.isStateSaved) parentFragmentManager.popBackStackImmediate()
    }

    @Composable
    override fun Content() {
        val textos = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) {
            mutableStateListOf(*Ajustes.huecos.toTypedArray())
        }
        fun guardar() {
            if (!textos.all(Ajustes::bienEscrita)) {
                Toast.makeText(requireContext(), R.string.vidazmo_dir_mal, Toast.LENGTH_LONG).show()
                return
            }
            Ajustes.huecos = textos
            Toast.makeText(requireContext(), R.string.vidazmo_dir_guardada, Toast.LENGTH_SHORT).show()
            volver()
        }
        Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding().imePadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = ::volver) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.vidazmo_des_volver), tint = Color.White)
                }
                Text(stringResource(R.string.vidazmo_dir_titulo), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text(stringResource(R.string.vidazmo_dir_explica), color = GRIS, fontSize = 15.sp)
                val enUso by produceState<String?>(null) { value = Servidores.guardado()?.let(Direcciones::actual)?.hostname }
                enUso?.let {
                    Text(
                        stringResource(R.string.vidazmo_dir_en_uso, it.substringAfter("://").trimEnd('/')),
                        color = Color.White,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                HUECOS.forEachIndexed { i, (titulo, ayuda) ->
                    Spacer(Modifier.height(22.dp))
                    Text(stringResource(titulo), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(ayuda), color = GRIS, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    CampoDireccion(textos[i], fallo = false, activo = true, alCambiar = { textos[i] = it }, alEnviar = ::guardar)
                    Comprobada(textos[i])
                }
                Spacer(Modifier.height(24.dp))
            }
            Boton(
                stringResource(R.string.vidazmo_dir_guardar),
                Color.White,
                Modifier.fillMaxWidth().padding(20.dp),
                letra = Color.Black,
                alTocar = ::guardar,
            )
        }
    }

    @Composable
    private fun Comprobada(texto: String) {
        val direccion = Ajustes.normalizar(texto) ?: return
        if (!Ajustes.bienEscrita(texto)) {
            Text(stringResource(R.string.vidazmo_dir_mal), color = ROJO, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            return
        }
        var prueba by remember(direccion) { mutableStateOf<Prueba?>(null) }
        LaunchedEffect(direccion) {
            delay(ESPERA_ESCRIBIR_MS)
            prueba = Direcciones.probar(direccion)
        }
        val (dice, color) = when (prueba) {
            null -> R.string.vidazmo_dir_probando to GRIS
            Prueba.BIEN -> R.string.vidazmo_dir_bien to VERDE
            Prueba.NO_RESPONDE -> R.string.vidazmo_dir_no to GRIS
            Prueba.OTRO_SERVIDOR -> R.string.vidazmo_dir_otro to ROJO
        }
        Text(stringResource(dice), color = color, fontSize = 14.sp, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
    }

    companion object {
        fun abrir(activity: FragmentActivity) {
            if (!activity.supportFragmentManager.isStateSaved) activity.supportFragmentManager.addFragment<DireccionesFragment>()
        }
    }
}
