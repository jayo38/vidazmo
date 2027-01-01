package io.github.jayo38.vidazmo

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import android.widget.Toast
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.Switch
import androidx.compose.material.SwitchDefaults
import androidx.compose.material.Divider
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.RadioButton
import androidx.compose.material.RadioButtonDefaults
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RadioButtonChecked
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import io.github.jayo38.vidazmo.Descargas.Avance
import io.github.jayo38.vidazmo.Descargas.Estado
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.app.StorageManager
import org.jellyfin.mobile.data.entity.DownloadEntity
import org.jellyfin.mobile.data.entity.DownloadFiles
import org.jellyfin.mobile.downloads.DownloadFileType
import org.jellyfin.mobile.downloads.DownloadMethod
import org.jellyfin.mobile.downloads.DownloadStatus
import org.jellyfin.mobile.downloads.DownloadsViewModel
import org.jellyfin.mobile.ui.screens.downloads.DownloadsEmpty
import org.jellyfin.mobile.ui.screens.downloads.StorageLocationInaccessibleCard
import org.jellyfin.mobile.ui.screens.downloads.StorageLocationNotSetCard
import org.jellyfin.sdk.model.api.BaseItemKind
import org.koin.compose.koinInject

internal val VERDE = Color(0xFF6FD08C)
private val HOJA = Color(0xFF1C1C21)

/** Con menos descargas, filtrar y ordenar estorban más que ayudan. */
private const val MINIMAS_PARA_FILTRAR = 6
private const val ANCHO_CARTEL_DP = 120
private const val CABECERA_DP = 76
private const val MAXIMO_PORTADA = 5
private const val SUBE_PX = 200
private const val COLA_A_LA_VISTA = 3
private const val MINUTO = 60
private val LADO = 14.dp
private const val HORA = 3600

/** Una fila de «Descargadas»: algo suelto o una serie con sus capítulos. */
private class Grupo(val capitulos: List<DownloadFiles>) {
    val primero = capitulos.first().download
    val serie = primero.item.seriesId?.takeIf { primero.item.type == BaseItemKind.EPISODE }
    val nombre = (if (serie != null) primero.item.seriesName else primero.item.name).orEmpty()
    val id = serie ?: primero.itemId
    val clave = id.toString()
    val ocupa = capitulos.sumOf { it.ocupa }
    val reciente = capitulos.maxOf { it.download.createdAt }
}

private fun agrupar(lista: List<DownloadFiles>) = lista
    .groupBy { d -> d.download.item.seriesId?.takeIf { d.download.item.type == BaseItemKind.EPISODE } ?: d.download.itemId }
    .values.map(::Grupo)

private val DownloadFiles.ocupa get() = files.sumOf { it.size }
private val DownloadFiles.hecha get() = download.status == DownloadStatus.DOWNLOADED
private val DownloadFiles.imagen: Uri? get() = files.find { it.type == DownloadFileType.IMAGE_PRIMARY && it.size > 0 }?.uri

private sealed interface Abierta {
    data object AjustesDescargas : Abierta
    data object Filtrar : Abierta
    data object Ordenar : Abierta
    class Opciones(val cual: DownloadFiles) : Abierta
    class OpcionesSerie(val cual: Grupo) : Abierta
    class Borrar(val nombre: String, val cuales: List<DownloadEntity>) : Abierta
}

/** Las descargas del móvil, como una biblioteca: carteles en cuadrícula. Las que están en marcha, arriba y en filas. */
@Suppress("LongMethod", "CyclomaticComplexMethod")
@Composable
fun PantallaDescargas(alVolver: () -> Unit, conAjustes: Boolean = false, vm: DownloadsViewModel = viewModel()) {
    val todas by vm.downloads.collectAsState()
    val carpeta by vm.storageLocation.collectAsState()
    val carpetaBien by vm.storageLocationAccessible.collectAsState()
    var serie by rememberSaveable { mutableStateOf<String?>(null) }
    var filtro by rememberSaveable { mutableIntStateOf(0) }
    var orden by rememberSaveable { mutableIntStateOf(0) }
    var todaLaCola by rememberSaveable { mutableStateOf(false) }
    var abierta by remember { mutableStateOf<Abierta?>(if (conAjustes) Abierta.AjustesDescargas else null) }
    val elegirCarpeta = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.changeStorageLocation(uri)
    }

    val hechas = remember(todas) { agrupar(todas.filter { it.hecha }) }
    val abiertaSerie = agrupar(todas).find { it.serie != null && it.clave == serie }
    // Tres en un móvil de pie, como en las bibliotecas
    val columnas = (LocalConfiguration.current.screenWidthDp / ANCHO_CARTEL_DP).coerceAtLeast(2)
    BackHandler(enabled = abiertaSerie != null) { serie = null }

    val fichas by produceState(emptyMap<String, FichaGuardada>(), todas) {
        value = withContext(Dispatchers.IO) { agrupar(todas).mapNotNull { g -> FichaGuardada.leer(g.id)?.let { g.clave to it } }.toMap() }
    }
    val portada = if (abiertaSerie != null) emptyList() else hechas.filter { fichas[it.clave]?.fondo != null }.sortedByDescending { it.reciente }.take(MAXIMO_PORTADA)
    val lista = rememberLazyListState()
    val bajado by remember { derivedStateOf { lista.firstVisibleItemIndex > 0 || lista.firstVisibleItemScrollOffset > SUBE_PX } }
    val verGrupo = { g: Grupo -> if (g.serie != null) serie = g.clave else vm.openDownload(g.primero) }
    val opcionesGrupo = { g: Grupo -> abierta = if (g.serie != null) Abierta.OpcionesSerie(g) else Abierta.Opciones(g.capitulos.first()) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (todas.isEmpty()) {
            DownloadsEmpty()
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
                state = lista,
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "arriba") {
                    if (portada.isNotEmpty()) {
                        Portada(portada, fichas, verGrupo, opcionesGrupo)
                    } else {
                        Spacer(Modifier.statusBarsPadding().height(CABECERA_DP.dp))
                    }
                }
                if (carpeta == null) {
                    item { StorageLocationNotSetCard(onFix = { elegirCarpeta.launch(null) }, modifier = Modifier.padding(4.dp)) }
                } else if (!carpetaBien) {
                    item { StorageLocationInaccessibleCard(onFix = { elegirCarpeta.launch(null) }, modifier = Modifier.padding(4.dp)) }
                }
                val opciones = { d: DownloadFiles -> abierta = Abierta.Opciones(d) }
                if (abiertaSerie != null) {
                    capitulos(abiertaSerie, vm, opciones)
                } else {
                    val enMarcha = todas.filterNot { it.hecha }.sortedBy { it.download.createdAt }
                    if (enMarcha.isNotEmpty()) {
                        item(key = "bajando") { Apartado(stringResource(R.string.vidazmo_des_bajando)) }
                        // Una serie entera en cola no debe esconder lo ya descargado. Primero, la que baja ahora
                        val primeras = enMarcha.sortedBy { it.download.status != DownloadStatus.DOWNLOADING }
                        items(if (todaLaCola) primeras else primeras.take(COLA_A_LA_VISTA), key = { "b${it.download.id}" }) {
                            FilaDescarga(it, vm, conSerie = true, opciones)
                        }
                        if (enMarcha.size > COLA_A_LA_VISTA) {
                            item(key = "cola") {
                                Box(Modifier.padding(horizontal = LADO, vertical = 6.dp)) {
                                    Boton(
                                        if (todaLaCola) stringResource(R.string.vidazmo_des_ver_menos) else stringResource(R.string.vidazmo_des_ver_cola, enMarcha.size),
                                        CAJA,
                                        Modifier.fillMaxWidth(),
                                    ) { todaLaCola = !todaLaCola }
                                }
                            }
                        }
                    }
                    val variado = hechas.any { it.serie != null } && hechas.any { it.serie == null }
                    val filtrar = hechas.size >= MINIMAS_PARA_FILTRAR
                    if (filtrar) {
                        item(key = "filtros") {
                            Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
                                if (variado) Herramienta(Icons.Outlined.FilterAlt, FILTROS[filtro]) { abierta = Abierta.Filtrar }
                                Herramienta(Icons.Outlined.SortByAlpha, ORDENES[orden]) { abierta = Abierta.Ordenar }
                            }
                        }
                    }
                    val vistas = hechas
                        .filter { !filtrar || !variado || filtro == 0 || (it.serie != null) == (filtro == 2) }
                        .let { lista ->
                            when (if (filtrar) orden else 0) {
                                1 -> lista.sortedBy { it.nombre.lowercase() }
                                2 -> lista.sortedByDescending { it.ocupa }
                                else -> lista.sortedByDescending { it.reciente }
                            }
                        }
                    // Apartados distintos: de un vistazo se sabe qué es película y qué es serie
                    for ((titulo, dibujo, suyas) in listOf(
                        Triple(R.string.vidazmo_des_pelis_hechas, Icons.Outlined.Movie, vistas.filter { it.serie == null }),
                        Triple(R.string.vidazmo_des_series_hechas, Icons.Outlined.Tv, vistas.filter { it.serie != null }),
                    )) {
                        if (suyas.isEmpty()) continue
                        item(key = "titulo$titulo") { Apartado(stringResource(titulo), dibujo) }
                        items(suyas.chunked(columnas), key = { "c" + it.first().clave }) { fila ->
                            Row(Modifier.padding(horizontal = LADO).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                fila.forEach { g ->
                                    Cartel(
                                        g,
                                        fichas[g.clave],
                                        Modifier.weight(1f),
                                        alTocar = { falta -> if (falta) vm.download(g.primero) else verGrupo(g) },
                                        alMas = { opcionesGrupo(g) },
                                    )
                                }
                                repeat(columnas - fila.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    item(key = "sitio") { Sitio(todas.filter { it.hecha }.sumOf { it.ocupa }) }
                }
            }
        }
        Cabecera(
            titulo = abiertaSerie?.nombre ?: stringResource(R.string.downloads),
            fondo = if (bajado || portada.isEmpty()) Color.Black else Color.Transparent,
            alVolver = { if (abiertaSerie != null) serie = null else alVolver() },
            alMas = { abierta = Abierta.AjustesDescargas },
        )
    }

    when (val hoja = abierta) {
        null -> Unit
        Abierta.Filtrar -> HojaElegir(R.string.vidazmo_des_filtrar, FILTROS, filtro, { filtro = it }) { abierta = null }
        Abierta.Ordenar -> HojaElegir(R.string.vidazmo_des_ordenar, ORDENES, orden, { orden = it }) { abierta = null }
        Abierta.AjustesDescargas -> HojaAjustes(
            carpeta = carpeta?.name.orEmpty(),
            todas = todas,
            alCambiarCarpeta = { elegirCarpeta.launch(carpeta?.uri) },
            alCerrar = { abierta = null },
        )
        is Abierta.Opciones -> HojaOpciones(
            hoja.cual,
            fichas[hoja.cual.download.itemId.toString()]?.sinopsis.orEmpty(),
            vm,
            alBorrar = { abierta = Abierta.Borrar(hoja.cual.download.item.name.orEmpty(), listOf(hoja.cual.download)) },
            alCerrar = { abierta = null },
        )
        is Abierta.OpcionesSerie -> Hoja(hoja.cual.nombre, { abierta = null }) {
            Sinopsis(fichas[hoja.cual.clave]?.sinopsis.orEmpty())
            Opcion(Icons.Outlined.Delete, stringResource(R.string.vidazmo_des_borrar_serie)) {
                abierta = Abierta.Borrar(hoja.cual.nombre, hoja.cual.capitulos.map { it.download })
            }
        }
        is Abierta.Borrar -> Hoja(stringResource(R.string.vidazmo_des_borrar_pregunta, hoja.nombre), { abierta = null }) {
            Text(
                stringResource(R.string.vidazmo_des_borrar_explica),
                color = GRIS,
                fontSize = 15.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Boton(stringResource(R.string.vidazmo_des_cancelar), CAJA.copy(red = .2f, green = .2f, blue = .23f), Modifier.weight(1f)) {
                    abierta = null
                }
                Boton(stringResource(R.string.vidazmo_des_borrar_si), Color(0xFFC62828), Modifier.weight(1f)) {
                    hoja.cuales.forEach { vm.removeDownload(it, deleteFiles = true) }
                    abierta = null
                }
            }
        }
    }
}

private val FILTROS = listOf(R.string.vidazmo_des_todo, R.string.vidazmo_des_pelis, R.string.vidazmo_des_series)
private val ORDENES = listOf(R.string.vidazmo_des_recientes, R.string.vidazmo_des_nombre, R.string.vidazmo_des_tamano)

private fun LazyListScope.capitulos(serie: Grupo, vm: DownloadsViewModel, opciones: (DownloadFiles) -> Unit) {
    serie.capitulos.groupBy { it.download.item.parentIndexNumber ?: 0 }.toSortedMap().forEach { (numero, suyos) ->
        item(key = "t$numero") {
            Apartado(
                if (numero == 0) stringResource(R.string.vidazmo_des_especiales) else stringResource(R.string.vidazmo_des_temporada, numero),
            )
        }
        items(suyos.sortedBy { it.download.item.indexNumber ?: 0 }, key = { it.download.id }) {
            FilaDescarga(it, vm, conSerie = false, opciones)
        }
    }
}

@Composable
private fun Cabecera(titulo: String, fondo: Color, alVolver: () -> Unit, alMas: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(fondo).statusBarsPadding().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = alVolver) {
            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.vidazmo_des_volver), tint = Color.White)
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(titulo, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Para no confundirla con las bibliotecas del servidor
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.DownloadDone, contentDescription = null, tint = VERDE, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.vidazmo_des_en_movil), color = VERDE, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp))
            }
        }
        IconButton(onClick = alMas) {
            Icon(Icons.Outlined.MoreVert, stringResource(R.string.vidazmo_des_ajustes), tint = Color.White)
        }
    }
}

@Composable
private fun Apartado(texto: String, dibujo: ImageVector? = null) = Row(
    Modifier.padding(start = LADO, top = 16.dp, bottom = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (dibujo != null) {
        Icon(dibujo, contentDescription = null, tint = VERDE, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(texto, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun Herramienta(dibujo: ImageVector, texto: Int, alTocar: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).clickable(onClick = alTocar).heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(dibujo, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(texto), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** La de las bibliotecas: un título en grande, y se pasa de lado a los demás. */
@Composable
private fun Portada(grupos: List<Grupo>, fichas: Map<String, FichaGuardada>, alVer: (Grupo) -> Unit, alInfo: (Grupo) -> Unit) {
    val paginas = rememberPagerState { grupos.size }
    // Tumbado, sin comerse la pantalla entera
    val alto = (LocalConfiguration.current.screenHeightDp * ALTO_PORTADA).dp
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(paginas) { n ->
            val g = grupos.getOrNull(n) ?: return@HorizontalPager
            val ficha = fichas[g.clave]
            Box(Modifier.fillMaxWidth().heightIn(min = alto), Alignment.BottomCenter) {
                AsyncImage(ficha?.fondo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(0f to Color(0xE6000000), .22f to Color.Transparent, .45f to Color.Transparent, .8f to Color(0xE6000000), 1f to Color.Black),
                    ),
                )
                Column(
                    Modifier.widthIn(max = 560.dp).padding(start = LADO, end = LADO, top = 120.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.padding(bottom = 12.dp).background(VERDE, CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.DownloadDone, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Text(
                            stringResource(if (g.serie != null) R.string.vidazmo_des_serie_hecha else R.string.vidazmo_des_peli_hecha),
                            color = Color.Black,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    if (ficha?.logo != null) {
                        AsyncImage(ficha.logo, g.nombre, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth(.7f).height(96.dp))
                    } else {
                        Text(g.nombre, color = Color.White, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    }
                    Text(
                        listOfNotNull(
                            ficha?.nota?.let { "★ $it" },
                            ficha?.ano,
                            stringResource(if (g.serie != null) R.string.vidazmo_des_serie else R.string.vidazmo_des_peli),
                        ).plus(ficha?.generos.orEmpty()).joinToString(" · "),
                        color = GRIS,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
                    )
                    Text(
                        ficha?.sinopsis.orEmpty(),
                        color = Color.White,
                        fontSize = 14.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BotonPortada(Icons.Filled.PlayArrow, if (g.serie != null) R.string.vidazmo_des_ver_capitulos else R.string.vidazmo_des_ver, Color.White, Color.Black, Modifier.weight(1f)) { alVer(g) }
                        BotonPortada(Icons.Outlined.Info, R.string.vidazmo_des_info, Color(0xFF33363D), Color.White) { alInfo(g) }
                    }
                }
            }
        }
        if (grupos.size > 1) {
            Row(Modifier.padding(top = 16.dp, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(grupos.size) { i ->
                    val esta = i == paginas.currentPage
                    Box(Modifier.size(if (esta) 28.dp else 18.dp, 4.dp).background(if (esta) VERDE else BORDE, CircleShape))
                }
            }
        }
    }
}

private const val ALTO_PORTADA = .68f

@Composable
private fun BotonPortada(dibujo: ImageVector, texto: Int, fondo: Color, letra: Color, modifier: Modifier = Modifier, alTocar: () -> Unit) {
    Button(
        onClick = alTocar,
        shape = RoundedCornerShape(8.dp),
        elevation = null,
        modifier = modifier.heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(backgroundColor = fondo, contentColor = letra),
    ) {
        Icon(dibujo, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(texto), fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

/** La fila de una película o un capítulo, acabado o a medias. */
@Suppress("CyclomaticComplexMethod")
@Composable
private fun FilaDescarga(d: DownloadFiles, vm: DownloadsViewModel, conSerie: Boolean, alMas: (DownloadFiles) -> Unit) {
    val context = LocalContext.current
    val item = d.download.item
    val almacen: StorageManager = koinInject()
    // Lo que hay en el disco se mira aparte: preguntarlo mientras se dibuja daría tirones
    val falta by produceState(false, d) { value = d.hecha && withContext(Dispatchers.IO) { !almacen.verify(d) } }
    val (estado, avance) = comoVa(d)

    val episodio = item.type == BaseItemKind.EPISODE
    val titulo = when {
        episodio && conSerie -> item.seriesName
        episodio && item.indexNumber != null -> "${item.indexNumber}. ${item.name}"
        else -> item.name
    }.orEmpty()
    val que = when {
        episodio && conSerie -> "T${item.parentIndexNumber ?: 0} E${item.indexNumber ?: 0} · ${item.name}"
        episodio -> null
        item.type == BaseItemKind.MOVIE -> listOfNotNull(stringResource(R.string.vidazmo_des_peli), item.productionYear).joinToString(" · ")
        else -> stringResource(R.string.vidazmo_des_otra)
    }
    val tamano = Formatter.formatShortFileSize(context, d.ocupa).takeIf { estado == Estado.HECHA }
    val repetir = { vm.download(d.download) }

    Fila(
        imagen = d.imagen,
        cartel = !episodio,
        titulo = titulo,
        detalle = listOfNotNull(que, tamano).joinToString(" · "),
        hecha = estado == Estado.HECHA && !falta,
        estado = if (falta) stringResource(R.string.vidazmo_des_falta) else textoEstado(d, estado, avance),
        malo = falta || estado == Estado.ERROR,
        parte = avance?.parte?.takeIf { estado != Estado.HECHA },
        alTocar = {
            when {
                falta || estado == Estado.ERROR || estado == Estado.PAUSA -> repetir()
                estado == Estado.HECHA -> vm.openDownload(d.download)
                else -> alMas(d)
            }
        },
        alMas = { alMas(d) },
        boton = when {
            falta || estado == Estado.ERROR -> Triple(Icons.Outlined.Refresh, R.string.vidazmo_des_reintentar, repetir)
            estado == Estado.HECHA -> null
            estado == Estado.PAUSA -> Triple(Icons.Outlined.PlayArrow, R.string.vidazmo_des_reanudar, repetir)
            else -> Triple(Icons.Outlined.Pause, R.string.vidazmo_des_pausar) { vm.pause(d.download) }
        },
        debajo = if (estado != Estado.ESPERA_WIFI) {
            null
        } else {
            { Boton(stringResource(R.string.vidazmo_des_usar_datos), Color.White, letra = Color.Black, alTocar = Descargas::usarDatos) }
        },
    )
}

/** Como los de las bibliotecas: el número de capítulos en la esquina y el título debajo. */
@Composable
private fun Cartel(g: Grupo, ficha: FichaGuardada?, modifier: Modifier, alTocar: (falta: Boolean) -> Unit, alMas: () -> Unit) {
    val context = LocalContext.current
    val almacen: StorageManager = koinInject()
    val falta by produceState(false, g) {
        value = g.serie == null && withContext(Dispatchers.IO) { !almacen.verify(g.capitulos.first()) }
    }
    Column(modifier.combinedClickable(onClick = { alTocar(falta) }, onLongClick = alMas)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(4.dp)).background(CAJA), Alignment.Center) {
            Icon(Icons.Outlined.Movie, contentDescription = null, tint = BORDE, modifier = Modifier.size(36.dp))
            AsyncImage(
                ficha?.cartel ?: g.capitulos.firstNotNullOfOrNull { it.imagen },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Icon(
                if (falta) Icons.Outlined.Refresh else Icons.Outlined.DownloadDone,
                contentDescription = null,
                tint = Color.Black,
                modifier = Modifier.align(Alignment.TopStart).padding(5.dp).size(26.dp).background(if (falta) ROJO else VERDE, CircleShape).padding(4.dp),
            )
            if (g.serie != null) {
                Text(
                    "${g.capitulos.size}",
                    color = Color.White,
                    fontSize = 14.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(Color(0xCC16161A), RoundedCornerShape(5.dp))
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
        Text(
            g.nombre,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (falta) stringResource(R.string.vidazmo_des_falta) else tamano(context, g.ocupa),
                color = if (falta) ROJO else GRIS,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = alMas, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Outlined.MoreVert, stringResource(R.string.vidazmo_des_opciones), tint = GRIS, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun Sinopsis(texto: String) {
    if (texto.isNotEmpty()) Text(texto, color = GRIS, fontSize = 15.sp, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
}

@Composable
private fun HojaElegir(titulo: Int, opciones: List<Int>, elegida: Int, alElegir: (Int) -> Unit, alCerrar: () -> Unit) {
    Hoja(stringResource(titulo), alCerrar) {
        opciones.forEachIndexed { i, texto ->
            Opcion(if (i == elegida) Icons.Outlined.RadioButtonChecked else Icons.Outlined.RadioButtonUnchecked, stringResource(texto)) {
                alElegir(i)
                alCerrar()
            }
        }
    }
}

@Composable
private fun Fila(
    imagen: Any?,
    titulo: String,
    detalle: String,
    hecha: Boolean,
    alTocar: () -> Unit,
    alMas: () -> Unit,
    cartel: Boolean = false,
    estado: String? = null,
    malo: Boolean = false,
    parte: Float? = null,
    boton: Triple<ImageVector, Int, () -> Unit>? = null,
    debajo: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.padding(horizontal = 10.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = alTocar, onLongClick = alMas).padding(vertical = 8.dp, horizontal = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                (if (cartel) Modifier.size(width = 64.dp, height = 96.dp) else Modifier.size(width = 124.dp, height = 70.dp)).clip(RoundedCornerShape(10.dp)).background(CAJA),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Movie, contentDescription = null, tint = BORDE, modifier = Modifier.size(30.dp))
                AsyncImage(imagen, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(titulo, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hecha) {
                        Icon(Icons.Outlined.DownloadDone, contentDescription = null, tint = VERDE, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(detalle, color = GRIS, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (boton != null) {
                IconButton(onClick = boton.third, modifier = Modifier.padding(start = 4.dp).background(CAJA, CircleShape)) {
                    Icon(boton.first, stringResource(boton.second), tint = Color.White)
                }
            }
            IconButton(onClick = alMas) { Icon(Icons.Outlined.MoreVert, stringResource(R.string.vidazmo_des_opciones), tint = GRIS) }
        }
        if (parte != null) {
            LinearProgressIndicator(
                progress = parte,
                color = VERDE,
                backgroundColor = BORDE,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clip(CircleShape),
            )
        }
        if (estado != null) {
            Text(estado, color = if (malo) ROJO else Color.White, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        }
        if (debajo != null) Box(Modifier.padding(top = 8.dp)) { debajo() }
    }
}

@Composable
private fun comoVa(d: DownloadFiles): Pair<Estado, Avance?> {
    val avance by Descargas.avance.collectAsState()
    val red by Descargas.red.collectAsState()
    val metodo by Descargas.metodo.collectAsState()
    val fallo by Descargas.fallo.collectAsState()
    val suyo = avance?.takeIf { it.id == d.download.id }
    val guardado by produceState<Avance?>(null, d) {
        value = if (d.hecha) null else withContext(Dispatchers.IO) { Descargas.guardado(d) }
    }
    return Descargas.estado(d.download.status, suyo != null, red, metodo, fallo) to (suyo ?: guardado)
}

@Composable
private fun textoEstado(d: DownloadFiles, estado: Estado, avance: Avance?): String? {
    val context = LocalContext.current
    val frase = when (estado) {
        Estado.HECHA -> return null
        Estado.ERROR -> return Descargas.motivo(d.download.id)
        Estado.BAJANDO -> null
        Estado.PREPARANDO -> R.string.vidazmo_des_e_preparando
        Estado.COLA -> R.string.vidazmo_des_e_cola
        Estado.SIN_RED -> R.string.vidazmo_des_e_sin_red
        Estado.ESPERA_WIFI -> R.string.vidazmo_des_e_wifi
        Estado.ITINERANCIA -> R.string.vidazmo_des_e_itinerancia
        Estado.SIN_SERVIDOR -> R.string.vidazmo_des_e_servidor
        Estado.PAUSA -> R.string.vidazmo_des_e_pausa
    }
    return listOfNotNull(
        frase?.let { stringResource(it) },
        avance?.let { "${(it.parte * 100).toInt()} %" },
        avance?.let { stringResource(R.string.vidazmo_des_de, tamano(context, it.bajado), tamano(context, it.total)) },
        avance?.segundos?.takeIf { estado == Estado.BAJANDO }?.let { queda(it) },
    ).joinToString(" · ")
}

private fun tamano(context: Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes)

@Composable
private fun queda(segundos: Long): String = when {
    segundos < MINUTO -> stringResource(R.string.vidazmo_des_queda_poco)
    segundos < HORA -> stringResource(R.string.vidazmo_des_quedan_min, (segundos / MINUTO).toInt())
    else -> stringResource(R.string.vidazmo_des_quedan_horas, (segundos / HORA).toInt(), (segundos % HORA / MINUTO).toInt())
}

@Composable
private fun Sitio(ocupan: Long) {
    val context = LocalContext.current
    val libre by produceState(0L, ocupan) {
        // shortcut: mide el almacenamiento del móvil; si se elige una tarjeta SD, el libre no es el suyo
        value = withContext(Dispatchers.IO) { runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L) }
    }
    if (libre > 0) {
        Text(
            stringResource(R.string.vidazmo_des_ocupan, tamano(context, ocupan), tamano(context, libre)),
            color = GRIS,
            fontSize = 14.sp,
            modifier = Modifier.padding(start = LADO, top = 16.dp),
        )
    }
}

/* ---- Hojas desde abajo ---- */

@Composable
internal fun Hoja(titulo: String, alCerrar: () -> Unit, contenido: @Composable () -> Unit) {
    Dialog(onDismissRequest = alCerrar, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().clickable(interactionSource = null, indication = null, onClick = alCerrar), Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(HOJA)
                    .clickable(interactionSource = null, indication = null) { }
                    .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp),
            ) {
                Text(
                    titulo,
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp),
                )
                contenido()
            }
        }
    }
}

@Composable
private fun Opcion(dibujo: ImageVector, texto: String, alTocar: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = alTocar).heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(dibujo, contentDescription = null, tint = Color.White)
        Spacer(Modifier.width(18.dp))
        Text(texto, color = Color.White, fontSize = 16.sp)
    }
}

@Composable
internal fun Boton(texto: String, fondo: Color, modifier: Modifier = Modifier, letra: Color = Color.White, alTocar: () -> Unit) = Button(
    onClick = alTocar,
    shape = CircleShape,
    elevation = null,
    modifier = modifier.heightIn(min = 48.dp),
    colors = ButtonDefaults.buttonColors(backgroundColor = fondo, contentColor = letra),
) { Text(texto, fontSize = 15.sp, fontWeight = FontWeight.Bold) }

@Composable
private fun HojaOpciones(d: DownloadFiles, sinopsis: String, vm: DownloadsViewModel, alBorrar: () -> Unit, alCerrar: () -> Unit) {
    Hoja(d.download.item.name.orEmpty(), alCerrar) {
        Sinopsis(sinopsis)
        when (d.download.status) {
            DownloadStatus.DOWNLOADED -> Opcion(Icons.Outlined.PlayArrow, stringResource(R.string.vidazmo_des_reproducir)) {
                vm.openDownload(d.download)
                alCerrar()
            }
            DownloadStatus.CANCELLED, DownloadStatus.ERROR -> {
                val pausa = d.download.status == DownloadStatus.CANCELLED
                Opcion(
                    if (pausa) Icons.Outlined.Download else Icons.Outlined.Refresh,
                    stringResource(if (pausa) R.string.vidazmo_des_reanudar else R.string.vidazmo_des_reintentar),
                ) {
                    vm.download(d.download)
                    alCerrar()
                }
            }
            else -> Opcion(Icons.Outlined.Pause, stringResource(R.string.vidazmo_des_pausar)) {
                vm.pause(d.download)
                alCerrar()
            }
        }
        Opcion(Icons.Outlined.Delete, stringResource(R.string.vidazmo_des_borrar), alBorrar)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HojaAjustes(
    carpeta: String,
    todas: List<DownloadFiles>,
    alCambiarCarpeta: () -> Unit,
    alCerrar: () -> Unit,
    ajustes: AppPreferences = koinInject(),
) {
    val context = LocalContext.current
    val metodo by Descargas.metodo.collectAsState()
    val calidad by Autodescargas.calidad.collectAsState()
    val autoActivas by Autodescargas.activas.collectAsState()
    val limiteGb by Autodescargas.limiteGb.collectAsState()
    val ejecutando by Autodescargas.ejecutando.collectAsState()
    val autoIds = remember(todas, autoActivas) { Autodescargas.idsAutomaticas() }
    val usadoAuto = remember(todas, autoIds) {
        todas.filter { it.download.itemId.toString() in autoIds }.sumOf { it.ocupa }
    }

    Hoja(stringResource(R.string.vidazmo_des_ajustes), alCerrar) {
        // 1. Calidad predeterminada (Baja / Media / Alta — nunca el original)
        Text(
            stringResource(R.string.vidazmo_des_calidad),
            color = GRIS,
            fontSize = 15.sp,
            modifier = Modifier.padding(start = 20.dp, top = 4.dp),
        )
        listOf(
            Triple(CalidadDescarga.BAJA, R.string.vidazmo_des_calidad_baja, R.string.vidazmo_des_calidad_baja_res),
            Triple(CalidadDescarga.MEDIA, R.string.vidazmo_des_calidad_media, R.string.vidazmo_des_calidad_media_res),
            Triple(CalidadDescarga.ALTA, R.string.vidazmo_des_calidad_alta, R.string.vidazmo_des_calidad_alta_res),
        ).forEach { (preset, titulo, resumen) ->
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { Autodescargas.ponerCalidad(preset) }
                    .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = preset == calidad,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = VERDE, unselectedColor = GRIS),
                )
                Spacer(Modifier.width(18.dp))
                Column {
                    Text(stringResource(titulo), color = Color.White, fontSize = 16.sp)
                    Text(stringResource(resumen), color = GRIS, fontSize = 13.5.sp)
                }
            }
        }

        Divider(color = BORDE, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))

        // 2. Autodescargas tipo Netflix (solo Wi-Fi, tope configurable, limpieza de vistas)
        Row(
            Modifier.fillMaxWidth().clickable { Autodescargas.ponerActivas(!autoActivas) }
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.vidazmo_auto_titulo), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.vidazmo_auto_resumen), color = GRIS, fontSize = 13.5.sp)
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = autoActivas,
                onCheckedChange = { Autodescargas.ponerActivas(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = VERDE,
                    uncheckedThumbColor = GRIS,
                    uncheckedTrackColor = BORDE,
                ),
            )
        }
        if (autoActivas) {
            Text(
                stringResource(R.string.vidazmo_auto_usado, tamano(context, usadoAuto), limiteGb),
                color = VERDE,
                fontSize = 13.5.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
            Text(
                stringResource(R.string.vidazmo_auto_limite),
                color = GRIS,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 20.dp, top = 8.dp, bottom = 6.dp),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Autodescargas.LIMITES_GB.forEach { gb ->
                    val activo = gb == limiteGb
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (activo) VERDE else CAJA)
                            .clickable { Autodescargas.ponerLimiteGb(gb) }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "$gb GB",
                            color = if (activo) Color.Black else Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                Boton(
                    texto = stringResource(if (ejecutando) R.string.vidazmo_auto_ejecutando else R.string.vidazmo_auto_ejecutar),
                    fondo = if (ejecutando) BORDE else VERDE,
                    letra = if (ejecutando) Color.White else Color.Black,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (ejecutando) return@Boton
                    val ok = Autodescargas.ejecutarAhora(context)
                    Toast.makeText(
                        context,
                        context.getString(if (ok) R.string.vidazmo_auto_lanzada else R.string.vidazmo_auto_necesita_wifi),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }

        Divider(color = BORDE, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))

        // 3. Red permitida para descargas manuales
        Text(stringResource(R.string.vidazmo_des_red), color = GRIS, fontSize = 15.sp, modifier = Modifier.padding(start = 20.dp, top = 4.dp))
        listOf(
            Triple(DownloadMethod.WIFI_ONLY, R.string.vidazmo_des_solo_wifi, null),
            Triple(DownloadMethod.MOBILE_DATA, R.string.vidazmo_des_datos, null),
            Triple(DownloadMethod.MOBILE_AND_ROAMING, R.string.vidazmo_des_itinerancia, R.string.vidazmo_des_itinerancia_resumen),
        ).forEach { (cual, texto, resumen) ->
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { ajustes.downloadMethod = cual }
                    .heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = cual == metodo,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = Color.White, unselectedColor = GRIS),
                )
                Spacer(Modifier.width(18.dp))
                Column {
                    Text(stringResource(texto), color = Color.White, fontSize = 16.sp)
                    if (resumen != null) Text(stringResource(resumen), color = GRIS, fontSize = 14.sp)
                }
            }
        }

        Divider(color = BORDE, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))

        // 4. Carpeta de descargas
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Folder, contentDescription = null, tint = Color.White)
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.vidazmo_des_carpeta), color = Color.White, fontSize = 16.sp)
                Text(carpeta, color = GRIS, fontSize = 14.sp)
            }
            Boton(stringResource(R.string.vidazmo_des_cambiar), BORDE, alTocar = alCambiarCarpeta)
        }
    }
}
