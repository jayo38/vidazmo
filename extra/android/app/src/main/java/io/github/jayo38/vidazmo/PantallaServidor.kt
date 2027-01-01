package io.github.jayo38.vidazmo

import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.material.TextField
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.jellyfin.mobile.MainViewModel
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.events.ActivityEvent
import org.jellyfin.mobile.events.ActivityEventHandler
import org.jellyfin.mobile.setup.ConnectionHelper
import org.jellyfin.mobile.ui.state.CheckUrlState
import org.koin.compose.koinInject

internal val CAJA = Color(0xFF1A1A20)
internal val BORDE = Color(0xFF34343D)
internal val GRIS = Color(0xFFA9A9B4)
internal val ROJO = Color(0xFFFF8A8A)

private data class Conocido(val nombre: String, val direccion: String, val enRed: Boolean)

/**
 * Dónde está el servidor. Hace lo mismo que la pantalla de Jellyfin, pero los servidores encontrados
 * y los ya usados salen a la vista, sin otro paso.
 */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun PantallaServidor(
    mainViewModel: MainViewModel,
    sinConexion: Boolean,
    api: ApiClientController = koinInject(),
    conexion: ConnectionHelper = koinInject(),
    eventos: ActivityEventHandler = koinInject(),
) {
    val tareas = rememberCoroutineScope()
    val teclado = LocalSoftwareKeyboardController.current
    var direccion by rememberSaveable { mutableStateOf("") }
    var estado by remember { mutableStateOf<CheckUrlState>(CheckUrlState.Unchecked) }
    var falloAlAbrir by rememberSaveable { mutableStateOf(sinConexion) }
    var hayDescargas by remember { mutableStateOf(false) }
    val conocidos = remember { mutableStateListOf<Conocido>() }
    val probando = estado is CheckUrlState.Pending

    LaunchedEffect(Unit) {
        val guardado = api.loadSavedServer()
        if (direccion.isEmpty() && guardado != null) direccion = guardado.hostname
        hayDescargas = Servidores.hayDescargas()
    }
    LaunchedEffect(Unit) {
        api.loadPreviouslyUsedServers().mapTo(conocidos) { Conocido(it.hostname, it.hostname, false) }
        conexion.discoverServersAsFlow().collect { s ->
            val direccionEnRed = s.address
            conocidos.removeAll { it.direccion == direccionEnRed }
            conocidos.add(0, Conocido(s.name, direccionEnRed, true))
        }
    }

    fun conectar() {
        if (probando || direccion.isBlank()) return
        teclado?.hide()
        falloAlAbrir = false
        estado = CheckUrlState.Pending
        tareas.launch {
            val r = conexion.checkServerUrl(direccion.trim())
            estado = r
            if (r is CheckUrlState.Success) mainViewModel.switchServer(r.address)
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        remember { Portada.archivo() }?.let {
            AsyncImage(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Color(0xC4000000)))
        }
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            Image(painterResource(R.drawable.app_logo), contentDescription = null, modifier = Modifier.height(76.dp))
            Spacer(Modifier.height(36.dp))
            Text(
                stringResource(R.string.vidazmo_servidor_titulo),
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.vidazmo_servidor_explica),
                color = GRIS,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))

            val fallo = falloAlAbrir || estado is CheckUrlState.Error
            CampoDireccion(
                texto = direccion,
                fallo = fallo,
                activo = !probando,
                alCambiar = {
                    direccion = it
                    falloAlAbrir = false
                    estado = CheckUrlState.Unchecked
                },
                alEnviar = ::conectar,
            )
            AnimatedVisibility(visible = fallo) {
                Text(
                    stringResource(R.string.vidazmo_servidor_fallo),
                    color = ROJO,
                    fontSize = 14.sp,
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            BotonConectar(activo = direccion.isNotBlank(), probando = probando, alTocar = ::conectar)

            if (conocidos.isNotEmpty()) {
                Spacer(Modifier.height(36.dp))
                Text(
                    stringResource(R.string.vidazmo_servidor_conocidos),
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 12.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    conocidos.forEach { c ->
                        TarjetaServidor(c, activo = !probando) {
                            direccion = c.direccion
                            conectar()
                        }
                    }
                }
            }
            val actividad = LocalActivity.current as? FragmentActivity
            if (actividad != null) {
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = { DireccionesFragment.abrir(actividad) }) {
                    Icon(Icons.Outlined.Language, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.vidazmo_dir_titulo), color = Color.White, fontSize = 15.sp)
                }
            }
            if (hayDescargas) {
                Spacer(Modifier.height(20.dp))
                TextButton(onClick = { eventos.emit(ActivityEvent.OpenDownloads) }) {
                    Icon(Icons.Outlined.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.view_downloads), color = Color.White, fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
internal fun CampoDireccion(
    texto: String,
    fallo: Boolean,
    activo: Boolean,
    alCambiar: (String) -> Unit,
    alEnviar: () -> Unit,
) {
    val forma = RoundedCornerShape(28.dp)
    TextField(
        value = texto,
        onValueChange = alCambiar,
        enabled = activo,
        singleLine = true,
        shape = forma,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.dp, if (fallo) ROJO else BORDE, forma),
        placeholder = { Text(stringResource(R.string.vidazmo_servidor_ejemplo), color = GRIS, maxLines = 1) },
        leadingIcon = {
            Icon(Icons.Outlined.Language, contentDescription = null, tint = GRIS, modifier = Modifier.padding(start = 6.dp))
        },
        trailingIcon = if (texto.isEmpty() || !activo) {
            null
        } else {
            {
                IconButton(onClick = { alCambiar("") }) {
                    Icon(Icons.Outlined.Close, stringResource(R.string.vidazmo_servidor_borrar), tint = GRIS)
                }
            }
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { alEnviar() }),
        colors = TextFieldDefaults.textFieldColors(
            textColor = Color.White,
            disabledTextColor = GRIS,
            backgroundColor = CAJA,
            cursorColor = Color.White,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
    )
}

@Composable
private fun BotonConectar(activo: Boolean, probando: Boolean, alTocar: () -> Unit) {
    Button(
        onClick = alTocar,
        enabled = activo && !probando,
        shape = CircleShape,
        elevation = null,
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
        colors = ButtonDefaults.buttonColors(
            backgroundColor = Color.White,
            contentColor = Color.Black,
            disabledBackgroundColor = if (probando) Color.White else CAJA,
            disabledContentColor = if (probando) Color.Black else GRIS,
        ),
    ) {
        if (probando) {
            CircularProgressIndicator(color = Color.Black, strokeWidth = 2.5.dp, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
        }
        Text(
            stringResource(if (probando) R.string.vidazmo_servidor_probando else R.string.connect_button_text),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun TarjetaServidor(servidor: Conocido, activo: Boolean, alTocar: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CAJA)
            .clickable(enabled = activo, onClick = alTocar)
            .padding(14.dp),
    ) {
        val dibujo: ImageVector = if (servidor.enRed) Icons.Outlined.Wifi else Icons.Outlined.History
        Box(Modifier.size(42.dp).background(BORDE, CircleShape), contentAlignment = Alignment.Center) {
            Icon(dibujo, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                servidor.nombre.removePrefix("https://").removePrefix("http://").trimEnd('/'),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(if (servidor.enRed) R.string.vidazmo_servidor_en_red else R.string.vidazmo_servidor_usado),
                color = GRIS,
                fontSize = 13.5.sp,
            )
        }
    }
}
