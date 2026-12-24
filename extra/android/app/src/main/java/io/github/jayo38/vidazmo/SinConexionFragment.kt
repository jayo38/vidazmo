package io.github.jayo38.vidazmo

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Button
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.jellyfin.mobile.R
import org.jellyfin.mobile.ui.ComposeFragment
import org.jellyfin.mobile.ui.screens.downloads.DownloadsScreen
import org.jellyfin.mobile.utils.extensions.addFragment
import org.jellyfin.mobile.utils.extensions.requireMainActivity

/** La pantalla de Descargas de la app con un botón para volver a intentar la conexión. */
class SinConexionFragment : ComposeFragment() {
    @Composable
    override fun Content() {
        var probando by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                DownloadsScreen(
                    onBackPressed = {
                        if (isAdded && !parentFragmentManager.isStateSaved) parentFragmentManager.popBackStackImmediate()
                    },
                )
            }
            Button(
                onClick = {
                    probando = true
                    lifecycleScope.launch {
                        reintentar()
                        probando = false
                    }
                },
                enabled = !probando,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            ) {
                Text(stringResource(R.string.vidazmo_reintentar))
            }
        }
    }

    private suspend fun reintentar() {
        val guardado = Servidores.guardado() ?: return
        Direcciones.resolver(guardado)
        if (!isAdded || parentFragmentManager.isStateSaved) return
        if (Direcciones.sinRespuesta) {
            Toast.makeText(requireContext(), R.string.vidazmo_sigue_sin_conexion, Toast.LENGTH_SHORT).show()
            return
        }
        val activity = requireMainActivity()
        parentFragmentManager.popBackStackImmediate()
        activity.lifecycleScope.launch { activity.mainViewModel.switchServer(guardado.hostname) }
    }

    companion object {
        /** Tras un error de conexión: si de verdad no responde nadie y hay descargas, las abre. */
        fun abrirSiProcede(origen: Fragment) {
            val activity = origen.requireMainActivity()
            activity.lifecycleScope.launch {
                val guardado = Servidores.guardado() ?: return@launch
                Direcciones.resolver(guardado)
                val fragmentos = activity.supportFragmentManager
                if (!Direcciones.sinRespuesta || !Servidores.hayDescargas() || fragmentos.isStateSaved) return@launch
                if (fragmentos.fragments.none { it is SinConexionFragment }) fragmentos.addFragment<SinConexionFragment>()
            }
        }
    }
}
