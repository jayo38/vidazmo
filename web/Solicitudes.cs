using System.Collections.Concurrent;
using System.Globalization;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Common.Api;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>Configuración del módulo propio de solicitudes (Seerr). No sale a la web porque lleva claves.</summary>
public class AjustesSolicitudes
{
    public bool Activo { get; set; }

    public string Url { get; set; } = string.Empty;

    public string Clave { get; set; } = string.Empty;

    /// <summary>Nombres de cuentas de recomendaciones separados por comas (para filtrarlas aparte de los usuarios).</summary>
    public string CuentasRecomendaciones { get; set; } = string.Empty;

    /// <summary>Secreto que debe enviar Seerr en el webhook (cabecera X-Vidazmo-Secret o Authorization: Bearer).</summary>
    public string SecretoWebhook { get; set; } = string.Empty;

    /// <summary>Minutos de espera antes de avisar de películas normales pendientes (por si un script las autoaprueba).</summary>
    public int MinutosEsperaPeliculas { get; set; } = 12;
}

public record PedidoAjustesSolicitudes(
    bool Activo,
    string? Url,
    string? Clave,
    string? CuentasRecomendaciones,
    string? SecretoWebhook,
    int? MinutosEsperaPeliculas);

public record PedidoCrearSolicitud(
    string? Tipo,
    int MediaId,
    bool Is4k,
    int? ServerId,
    int? ProfileId,
    string? RootFolder,
    int[]? Seasons);

public record PedidoAprobarSolicitud(
    string? Tipo,
    bool Is4k,
    int? ServerId,
    int? ProfileId,
    string? RootFolder,
    int[]? Seasons);

public sealed class AvisoWebhook
{
    public int Id { get; init; }
    public string Titulo { get; init; } = string.Empty;
    public string Tipo { get; init; } = "movie";
    public string Solicitante { get; init; } = string.Empty;
    public bool Is4k { get; init; }
    public DateTimeOffset RecibidoEn { get; init; }
    public DateTimeOffset CreadaEn { get; init; }
}

/// <summary>Estado en memoria: avisos recibidos por webhook y caché ligera de títulos de Seerr.</summary>
public sealed class EstadoSolicitudes
{
    public ConcurrentDictionary<int, AvisoWebhook> Webhooks { get; } = new();

    public ConcurrentDictionary<string, (DateTimeOffset Cuando, string Titulo, string Anio, string Poster)> CacheTitulos { get; } = new();

    public ConcurrentDictionary<string, (DateTimeOffset Cuando, string Idioma)> CacheIdiomaOriginal { get; } = new();

    public void RegistrarWebhook(AvisoWebhook aviso)
    {
        if (aviso.Id <= 0)
        {
            return;
        }

        Webhooks[aviso.Id] = aviso;
        // Limpieza ligera si crece mucho
        if (Webhooks.Count > 200)
        {
            var limite = DateTimeOffset.UtcNow.AddDays(-7);
            foreach (var par in Webhooks)
            {
                if (par.Value.RecibidoEn < limite)
                {
                    Webhooks.TryRemove(par.Key, out _);
                }
            }
        }
    }

    public void QuitarWebhook(int id) => Webhooks.TryRemove(id, out _);
}

/// <summary>
/// Solicitudes propias conectadas a Seerr (Overseerr/Jellyseerr).
/// Los usuarios normales pueden buscar, pedir y ver solicitudes; aprobar, rechazar, pendientes para avisos y ajustes son solo para administradores.
/// </summary>
[ApiController]
[Route("Vidazmo/Solicitudes")]
public class SolicitudesController(
    IUserManager usuarios,
    ILibraryManager biblioteca,
    EstadoSolicitudes estado,
    ILogger<SolicitudesController> logger) : ControllerBase
{
    private static readonly HttpClient Cliente = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false,
        UseProxy = false,
        ConnectTimeout = TimeSpan.FromSeconds(5),
        PooledConnectionLifetime = TimeSpan.FromMinutes(2)
    })
    {
        Timeout = TimeSpan.FromSeconds(25)
    };

    private static AjustesSolicitudes Guardado => Complemento.Instancia!.Configuration.Solicitudes;

    /// <summary>Estado rápido para la barra lateral: si está activo, si el usuario es admin y cuántas pendientes hay.</summary>
    [HttpGet("Estado")]
    [Authorize]
    public Task<IActionResult> Estado(CancellationToken cancelar) => HacerUsuario(async (u, esAdmin) =>
    {
        var cfg = Guardado;
        if (!cfg.Activo || cfg.Url.Length == 0 || cfg.Clave.Length == 0)
        {
            return Ok(new { activo = false, esAdmin, pendientes = 0 });
        }

        var pendientes = 0;
        if (esAdmin)
        {
            try
            {
                var doc = await Pedir(HttpMethod.Get, "request/count", null, cancelar).ConfigureAwait(false);
                pendientes = Entero(doc, "pending") ?? 0;
            }
            catch (Pega)
            {
                pendientes = 0;
            }
        }

        return Ok(new { activo = true, esAdmin, pendientes });
    });

    /// <summary>Idioma original (ISO 639-1) de una película o serie en Jellyfin consultando Seerr (cacheado 24 h).</summary>
    [HttpGet("IdiomaOriginal")]
    [Authorize]
    public Task<IActionResult> IdiomaOriginal([FromQuery] Guid itemId, CancellationToken cancelar) => HacerUsuario(async (_, _) =>
    {
        var cfg = Guardado;
        if (!cfg.Activo || cfg.Url.Length == 0 || cfg.Clave.Length == 0 || itemId == Guid.Empty)
        {
            return Ok(new { idioma = string.Empty });
        }

        var item = biblioteca.GetItemById(itemId);
        if (item is MediaBrowser.Controller.Entities.TV.Episode ep && ep.Series is not null)
        {
            item = ep.Series;
        }
        else if (item is MediaBrowser.Controller.Entities.TV.Season sn && sn.Series is not null)
        {
            item = sn.Series;
        }

        var tipo = item switch
        {
            MediaBrowser.Controller.Entities.Movies.Movie => "movie",
            MediaBrowser.Controller.Entities.TV.Series => "tv",
            _ => string.Empty
        };
        if (tipo.Length == 0)
        {
            return Ok(new { idioma = string.Empty });
        }

        var tmdbTxt = item!.GetProviderId(MediaBrowser.Model.Entities.MetadataProvider.Tmdb);
        if (!int.TryParse(tmdbTxt, NumberStyles.None, CultureInfo.InvariantCulture, out var tmdbId) || tmdbId <= 0)
        {
            return Ok(new { idioma = string.Empty });
        }

        var clave = $"{tipo}:{tmdbId}";
        if (estado.CacheIdiomaOriginal.TryGetValue(clave, out var cached) && DateTimeOffset.UtcNow - cached.Cuando < TimeSpan.FromHours(24))
        {
            return Ok(new { idioma = cached.Idioma });
        }

        try
        {
            var det = await Pedir(HttpMethod.Get, $"{tipo}/{tmdbId.ToString(CultureInfo.InvariantCulture)}", null, cancelar).ConfigureAwait(false);
            var idioma = Texto(det, "originalLanguage").Trim().ToLowerInvariant();
            estado.CacheIdiomaOriginal[clave] = (DateTimeOffset.UtcNow, idioma);
            return Ok(new { idioma });
        }
        catch (Pega)
        {
            return Ok(new { idioma = string.Empty });
        }
    });

    /// <summary>Ajustes de Solicitudes (solo admin, sin devolver las claves reales).</summary>
    [HttpGet("Ajustes")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public Task<IActionResult> VerAjustes(CancellationToken cancelar) => HacerAdmin(async () =>
    {
        var cfg = Guardado;
        string? error = null;
        var conectado = false;
        if (cfg.Url.Length > 0 && cfg.Clave.Length > 0)
        {
            try
            {
                await Pedir(HttpMethod.Get, "status", null, cancelar).ConfigureAwait(false);
                conectado = true;
            }
            catch (Pega e)
            {
                error = e.Message;
            }
        }

        return Ok(new
        {
            activo = cfg.Activo,
            url = cfg.Url,
            tieneClave = cfg.Clave.Length > 0,
            cuentasRecomendaciones = cfg.CuentasRecomendaciones,
            tieneSecreto = cfg.SecretoWebhook.Length > 0,
            minutosEsperaPeliculas = cfg.MinutosEsperaPeliculas,
            conectado,
            error
        });
    });

    /// <summary>Guardar ajustes de Solicitudes (solo admin).</summary>
    [HttpPost("Ajustes")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public Task<IActionResult> GuardarAjustes([FromBody] PedidoAjustesSolicitudes pedido) => HacerAdmin(() =>
    {
        var antes = Guardado;
        var url = (pedido.Url ?? antes.Url).Trim().TrimEnd('/');
        if (url.Length > 0 && !(Uri.TryCreate(url, UriKind.Absolute, out var u) && (u.Scheme == Uri.UriSchemeHttp || u.Scheme == Uri.UriSchemeHttps)))
        {
            throw new Pega(StatusCodes.Status400BadRequest, "La dirección tiene que empezar por http:// o https://");
        }

        // Si cambia la dirección, no se reutiliza la clave anterior para no mandarla a otro sitio
        var clave = pedido.Clave is not null
            ? pedido.Clave.Trim()
            : (url == antes.Url ? antes.Clave : string.Empty);

        var secreto = pedido.SecretoWebhook is not null
            ? pedido.SecretoWebhook.Trim()
            : antes.SecretoWebhook;

        var espera = pedido.MinutosEsperaPeliculas ?? antes.MinutosEsperaPeliculas;
        if (espera < 0 || espera > 120)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "La espera de películas debe estar entre 0 y 120 minutos");
        }

        var nuevo = new AjustesSolicitudes
        {
            Activo = pedido.Activo,
            Url = url,
            Clave = clave,
            CuentasRecomendaciones = (pedido.CuentasRecomendaciones ?? antes.CuentasRecomendaciones).Trim(),
            SecretoWebhook = secreto,
            MinutosEsperaPeliculas = espera
        };

        Complemento.Instancia!.Configuration.Solicitudes = nuevo;
        Complemento.Instancia.SaveConfiguration();
        return Task.FromResult<IActionResult>(NoContent());
    });

    /// <summary>Buscar películas y series en Seerr.</summary>
    [HttpGet("Buscar")]
    [Authorize]
    public Task<IActionResult> Buscar([FromQuery] string? q, [FromQuery] int page = 1, CancellationToken cancelar = default) => HacerUsuario(async (_, _) =>
    {
        ExigirActivo();
        var consulta = (q ?? string.Empty).Trim();
        if (consulta.Length == 0)
        {
            return Ok(new { resultados = Array.Empty<object>(), pagina = 1, paginas = 1 });
        }

        var pag = Math.Max(1, page);
        var ruta = $"search?query={Uri.EscapeDataString(consulta)}&page={pag.ToString(CultureInfo.InvariantCulture)}&language=es";
        var doc = await Pedir(HttpMethod.Get, ruta, null, cancelar).ConfigureAwait(false);
        var lista = new List<object>();

        if (doc.TryGetProperty("results", out var res) && res.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in res.EnumerateArray())
            {
                var tipo = Texto(item, "mediaType");
                if (tipo is not ("movie" or "tv" or "person"))
                {
                    continue;
                }

                var id = Entero(item, "id") ?? 0;
                if (id <= 0)
                {
                    continue;
                }

                if (tipo == "person")
                {
                    var nombre = Texto(item, "name");
                    if (nombre.Length == 0)
                    {
                        continue;
                    }

                    var conocidos = new List<string>();
                    if (item.TryGetProperty("knownFor", out var kf) && kf.ValueKind == JsonValueKind.Array)
                    {
                        foreach (var k in kf.EnumerateArray())
                        {
                            var kt = Texto(k, "title");
                            if (kt.Length == 0)
                            {
                                kt = Texto(k, "name");
                            }

                            if (kt.Length > 0)
                            {
                                conocidos.Add(kt);
                            }
                        }
                    }

                    lista.Add(new
                    {
                        id,
                        tipo = "person",
                        titulo = nombre,
                        anio = string.Empty,
                        poster = PosterUrl(Texto(item, "profilePath")),
                        sinopsis = conocidos.Count > 0 ? string.Join(", ", conocidos.Take(3)) : Texto(item, "knownForDepartment"),
                        estadoMedia = 0
                    });
                    continue;
                }

                var titulo = tipo == "movie" ? Texto(item, "title") : Texto(item, "name");
                if (titulo.Length == 0)
                {
                    titulo = Texto(item, "originalTitle");
                }

                if (titulo.Length == 0)
                {
                    titulo = Texto(item, "originalName");
                }

                var fecha = tipo == "movie" ? Texto(item, "releaseDate") : Texto(item, "firstAirDate");
                var anio = fecha.Length >= 4 ? fecha[..4] : string.Empty;
                var poster = PosterUrl(Texto(item, "posterPath"));
                var sinopsis = Texto(item, "overview");
                var estadoMedia = 0;
                if (item.TryGetProperty("mediaInfo", out var mi) && mi.ValueKind == JsonValueKind.Object)
                {
                    estadoMedia = Entero(mi, "status") ?? 0;
                }

                lista.Add(new
                {
                    id,
                    tipo,
                    titulo,
                    anio,
                    poster,
                    sinopsis,
                    estadoMedia
                });
            }
        }

        var paginas = Entero(doc, "totalPages") ?? 1;
        return Ok(new { resultados = lista, pagina = pag, paginas });
    });

    /// <summary>Detalle y filmografía de una persona/actor en Seerr, cruzando con la biblioteca local de Jellyfin.</summary>
    [HttpGet("Persona/{id:int}")]
    [Authorize]
    public Task<IActionResult> Persona(int id, CancellationToken cancelar = default) => HacerUsuario(async (_, _) =>
    {
        ExigirActivo();
        if (id <= 0)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "Persona no válida");
        }

        var tareaPersona = Pedir(HttpMethod.Get, $"person/{id.ToString(CultureInfo.InvariantCulture)}?language=es", null, cancelar);
        var tareaCreditos = Pedir(HttpMethod.Get, $"person/{id.ToString(CultureInfo.InvariantCulture)}/combined_credits?language=es", null, cancelar);
        await Task.WhenAll(tareaPersona, tareaCreditos).ConfigureAwait(false);

        var persona = await tareaPersona.ConfigureAwait(false);
        var creditosDoc = await tareaCreditos.ConfigureAwait(false);

        var enBiblioteca = MapaBibliotecaTmdb();
        var vistos = new Dictionary<(string Tipo, int TmdbId), CreditoPersona>();

        void ProcesarLista(string campo, bool esReparto)
        {
            if (!creditosDoc.TryGetProperty(campo, out var arr) || arr.ValueKind != JsonValueKind.Array)
            {
                return;
            }

            foreach (var c in arr.EnumerateArray())
            {
                var tipo = Texto(c, "mediaType");
                if (tipo is not ("movie" or "tv"))
                {
                    continue;
                }

                var cid = Entero(c, "id") ?? 0;
                if (cid <= 0)
                {
                    continue;
                }

                var titulo = tipo == "movie" ? Texto(c, "title") : Texto(c, "name");
                if (titulo.Length == 0)
                {
                    titulo = tipo == "movie" ? Texto(c, "originalTitle") : Texto(c, "originalName");
                }

                if (titulo.Length == 0)
                {
                    continue;
                }

                var fecha = tipo == "movie" ? Texto(c, "releaseDate") : Texto(c, "firstAirDate");
                var anio = fecha.Length >= 4 ? fecha[..4] : string.Empty;
                var poster = PosterUrl(Texto(c, "posterPath"));
                var papel = esReparto ? Texto(c, "character") : Texto(c, "job");
                var popularidad = DecimalNum(c, "popularity") ?? 0;
                var estadoMedia = 0;
                if (c.TryGetProperty("mediaInfo", out var mi) && mi.ValueKind == JsonValueKind.Object)
                {
                    estadoMedia = Entero(mi, "status") ?? 0;
                }

                enBiblioteca.TryGetValue((tipo, cid), out var jfId);
                var clave = (tipo, cid);
                if (vistos.TryGetValue(clave, out var previo))
                {
                    if (previo.Personaje.Length == 0 && papel.Length > 0)
                    {
                        vistos[clave] = previo with { Personaje = papel };
                    }

                    continue;
                }

                vistos[clave] = new CreditoPersona(
                    cid,
                    tipo,
                    titulo,
                    anio,
                    fecha,
                    poster,
                    papel,
                    popularidad,
                    jfId != Guid.Empty ? 5 : estadoMedia,
                    jfId != Guid.Empty ? jfId.ToString("N") : string.Empty);
            }
        }

        ProcesarLista("cast", true);
        ProcesarLista("crew", false);

        var ordenados = vistos.Values
            .OrderByDescending(x => x.Popularidad)
            .ThenByDescending(x => x.Fecha, StringComparer.Ordinal)
            .Take(80)
            .ToList();

        return Ok(new
        {
            id,
            nombre = Texto(persona, "name"),
            foto = PosterUrl(Texto(persona, "profilePath")),
            biografia = Texto(persona, "biography"),
            nacimiento = Texto(persona, "birthday"),
            lugar = Texto(persona, "placeOfBirth"),
            departamento = Texto(persona, "knownForDepartment"),
            creditos = ordenados
        });
    });

    /// <summary>Opciones para pedir o aprobar un título: servidores, perfiles de calidad, carpetas raíz y temporadas (en series).</summary>
    [HttpGet("Opciones")]
    [Authorize]
    public Task<IActionResult> Opciones([FromQuery] string tipo, [FromQuery] int mediaId, CancellationToken cancelar) => HacerUsuario(async (_, esAdmin) =>
    {
        ExigirActivo();
        if (tipo is not ("movie" or "tv") || mediaId <= 0)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "Falta el tipo o el identificador del título");
        }

        var servicio = tipo == "movie" ? "radarr" : "sonarr";
        var tareaServidores = CargarServidores(servicio, esAdmin, cancelar);
        var tareaDetalle = Pedir(HttpMethod.Get, $"{tipo}/{mediaId.ToString(CultureInfo.InvariantCulture)}?language=es", null, cancelar);

        await Task.WhenAll(tareaServidores, tareaDetalle).ConfigureAwait(false);
        var servidores = await tareaServidores.ConfigureAwait(false);
        var detalle = await tareaDetalle.ConfigureAwait(false);

        var titulo = tipo == "movie" ? Texto(detalle, "title") : Texto(detalle, "name");
        var fecha = tipo == "movie" ? Texto(detalle, "releaseDate") : Texto(detalle, "firstAirDate");
        var anio = fecha.Length >= 4 ? fecha[..4] : string.Empty;
        var poster = PosterUrl(Texto(detalle, "posterPath"));
        var sinopsis = Texto(detalle, "overview");

        var temporadas = new List<object>();
        if (tipo == "tv" && detalle.TryGetProperty("seasons", out var temps) && temps.ValueKind == JsonValueKind.Array)
        {
            foreach (var t in temps.EnumerateArray())
            {
                var num = Entero(t, "seasonNumber") ?? -1;
                if (num <= 0)
                {
                    continue;
                }

                temporadas.Add(new
                {
                    numero = num,
                    nombre = Texto(t, "name") is { Length: > 0 } n ? n : $"Temporada {num}",
                    episodios = Entero(t, "episodeCount") ?? 0,
                    fecha = Texto(t, "airDate")
                });
            }
        }

        return Ok(new
        {
            id = mediaId,
            tipo,
            titulo,
            anio,
            poster,
            sinopsis,
            servidores,
            temporadas
        });
    });

    /// <summary>Crear una nueva solicitud en Seerr.</summary>
    [HttpPost("Pedir")]
    [Authorize]
    public Task<IActionResult> PedirTitulo([FromBody] PedidoCrearSolicitud pedido, CancellationToken cancelar) => HacerUsuario(async (u, esAdmin) =>
    {
        ExigirActivo();
        if (pedido.Tipo is not ("movie" or "tv") || pedido.MediaId <= 0)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "Falta el título que quieres pedir");
        }

        var seerrUserId = await BuscarUsuarioSeerr(u.Id, u.Username, cancelar).ConfigureAwait(false);

        var cuerpo = new Dictionary<string, object?>
        {
            ["mediaType"] = pedido.Tipo,
            ["mediaId"] = pedido.MediaId,
            ["is4k"] = pedido.Is4k
        };
        if (pedido.ServerId.HasValue)
        {
            cuerpo["serverId"] = pedido.ServerId.Value;
        }

        if (pedido.ProfileId.HasValue)
        {
            cuerpo["profileId"] = pedido.ProfileId.Value;
        }

        if (esAdmin && !string.IsNullOrWhiteSpace(pedido.RootFolder))
        {
            cuerpo["rootFolder"] = pedido.RootFolder.Trim();
        }

        if (pedido.Tipo == "tv")
        {
            if (pedido.Seasons is { Length: > 0 })
            {
                cuerpo["seasons"] = pedido.Seasons;
            }
            else
            {
                cuerpo["seasons"] = "all";
            }
        }

        if (seerrUserId.HasValue)
        {
            cuerpo["userId"] = seerrUserId.Value;
        }

        var res = await Pedir(HttpMethod.Post, "request", cuerpo, cancelar).ConfigureAwait(false);
        var id = Entero(res, "id") ?? 0;
        var st = Entero(res, "status") ?? 1;
        logger.LogInformation("Vidazmo: solicitud creada ({Tipo} {MediaId}) por {Usuario}, id={Id}, estado={Estado}", pedido.Tipo, pedido.MediaId, u.Username, id, st);
        return Ok(new { id, estado = st });
    });

    /// <summary>Listar solicitudes con estado, progreso de descarga y marca de recomendación.</summary>
    [HttpGet("Lista")]
    [Authorize]
    public Task<IActionResult> Lista([FromQuery] string filtro = "all", [FromQuery] int limite = 100, CancellationToken cancelar = default) => HacerUsuario(async (_, esAdmin) =>
    {
        ExigirActivo();
        var take = Math.Clamp(limite, 1, 200);
        var filterParam = filtro switch
        {
            "pending" => "pending",
            "approved" => "approved",
            "processing" => "processing",
            "available" => "available",
            "declined" => "declined",
            _ => "all"
        };

        var doc = await Pedir(HttpMethod.Get, $"request?take={take.ToString(CultureInfo.InvariantCulture)}&skip=0&sort=added&filter={filterParam}", null, cancelar).ConfigureAwait(false);
        var cuentasRec = ParsearCuentasRecomendaciones(Guardado.CuentasRecomendaciones);
        var items = new List<SolicitudItem>();

        if (doc.TryGetProperty("results", out var res) && res.ValueKind == JsonValueKind.Array)
        {
            var pendientesTitulo = new List<(string Tipo, int TmdbId)>();
            var brutos = new List<(JsonElement Elem, string Tipo, int TmdbId)>();

            foreach (var r in res.EnumerateArray())
            {
                var tipo = Texto(r, "type");
                var tmdbId = 0;
                if (r.TryGetProperty("media", out var media) && media.ValueKind == JsonValueKind.Object)
                {
                    tmdbId = Entero(media, "tmdbId") ?? 0;
                    if (tipo.Length == 0)
                    {
                        tipo = Texto(media, "mediaType");
                    }
                }

                brutos.Add((r, tipo, tmdbId));
                var claveCache = $"{tipo}:{tmdbId}";
                if (tmdbId > 0 && tipo is ("movie" or "tv") && !TieneTituloEnMedia(r) && !CacheValida(claveCache))
                {
                    pendientesTitulo.Add((tipo, tmdbId));
                }
            }

            // Enriquecemos títulos en paralelo (máximo 6 a la vez) para que la lista siempre salga con nombre y póster
            if (pendientesTitulo.Count > 0)
            {
                using var semaforo = new SemaphoreSlim(6);
                var tareas = pendientesTitulo.Distinct().Take(30).Select(async par =>
                {
                    await semaforo.WaitAsync(cancelar).ConfigureAwait(false);
                    try
                    {
                        await CargarTituloEnCache(par.Tipo, par.TmdbId, cancelar).ConfigureAwait(false);
                    }
                    finally
                    {
                        semaforo.Release();
                    }
                });
                await Task.WhenAll(tareas).ConfigureAwait(false);
            }

            foreach (var (r, tipo, tmdbId) in brutos)
            {
                items.Add(ConstruirItem(r, tipo, tmdbId, cuentasRec));
            }
        }

        var pendientesTotal = items.Count(x => x.Estado == 1);
        var pendientesUsuarios = items.Count(x => x.Estado == 1 && !x.EsRecomendacion);
        var pendientesRec = items.Count(x => x.Estado == 1 && x.EsRecomendacion);

        return Ok(new
        {
            esAdmin,
            pendientesTotal,
            pendientesUsuarios,
            pendientesRecomendaciones = pendientesRec,
            solicitudes = items
        });
    });

    /// <summary>Aprobar una solicitud (solo admin), aplicando disco/carpeta, perfil de calidad y temporadas.</summary>
    [HttpPost("{id:int}/Aprobar")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public Task<IActionResult> Aprobar(int id, [FromBody] PedidoAprobarSolicitud? pedido, CancellationToken cancelar) => HacerAdmin(async () =>
    {
        ExigirActivo();
        if (id <= 0)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "Solicitud no válida");
        }

        if (pedido is not null && (pedido.ServerId.HasValue || pedido.ProfileId.HasValue || !string.IsNullOrWhiteSpace(pedido.RootFolder) || pedido.Seasons is { Length: > 0 }))
        {
            var actualizar = new Dictionary<string, object?>
            {
                ["mediaType"] = pedido.Tipo ?? "movie",
                ["is4k"] = pedido.Is4k
            };
            if (pedido.ServerId.HasValue)
            {
                actualizar["serverId"] = pedido.ServerId.Value;
            }

            if (pedido.ProfileId.HasValue)
            {
                actualizar["profileId"] = pedido.ProfileId.Value;
            }

            if (!string.IsNullOrWhiteSpace(pedido.RootFolder))
            {
                actualizar["rootFolder"] = pedido.RootFolder.Trim();
            }

            if (pedido.Tipo == "tv" && pedido.Seasons is { Length: > 0 })
            {
                actualizar["seasons"] = pedido.Seasons;
            }

            await Pedir(HttpMethod.Put, $"request/{id.ToString(CultureInfo.InvariantCulture)}", actualizar, cancelar).ConfigureAwait(false);
        }

        await Pedir(HttpMethod.Post, $"request/{id.ToString(CultureInfo.InvariantCulture)}/approve", null, cancelar).ConfigureAwait(false);
        estado.QuitarWebhook(id);
        logger.LogInformation("Vidazmo: solicitud {Id} aprobada", id);
        return Ok(new { id, aprobada = true });
    });

    /// <summary>Rechazar una solicitud (solo admin).</summary>
    [HttpPost("{id:int}/Rechazar")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public Task<IActionResult> Rechazar(int id, CancellationToken cancelar) => HacerAdmin(async () =>
    {
        ExigirActivo();
        if (id <= 0)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "Solicitud no válida");
        }

        await Pedir(HttpMethod.Post, $"request/{id.ToString(CultureInfo.InvariantCulture)}/decline", null, cancelar).ConfigureAwait(false);
        estado.QuitarWebhook(id);
        logger.LogInformation("Vidazmo: solicitud {Id} rechazada", id);
        return Ok(new { id, rechazada = true });
    });

    /// <summary>
    /// Webhook local para que Seerr avise de solicitudes pendientes.
    /// Protegido por SecretoWebhook (cabecera X-Vidazmo-Secret, Authorization: Bearer o query ?secret=).
    /// </summary>
    [HttpPost("Webhook")]
    [AllowAnonymous]
    public async Task<IActionResult> Webhook(CancellationToken cancelar)
    {
        var cfg = Guardado;
        if (!cfg.Activo || cfg.SecretoWebhook.Length == 0)
        {
            return NotFound(new { error = "Webhook de solicitudes desactivado" });
        }

        var enviado = Request.Headers["X-Vidazmo-Secret"].FirstOrDefault();
        if (string.IsNullOrEmpty(enviado))
        {
            var auth = Request.Headers.Authorization.FirstOrDefault();
            if (!string.IsNullOrEmpty(auth) && auth.StartsWith("Bearer ", StringComparison.OrdinalIgnoreCase))
            {
                enviado = auth["Bearer ".Length..].Trim();
            }
        }

        if (string.IsNullOrEmpty(enviado))
        {
            enviado = Request.Query["secret"].FirstOrDefault();
        }

        if (!SecretoValido(enviado, cfg.SecretoWebhook))
        {
            logger.LogWarning("Vidazmo: webhook de solicitudes rechazado por secreto incorrecto");
            return Unauthorized(new { error = "Secreto no válido" });
        }

        JsonElement cuerpo;
        try
        {
            cuerpo = await JsonSerializer.DeserializeAsync<JsonElement>(Request.Body, cancellationToken: cancelar).ConfigureAwait(false);
        }
        catch (JsonException)
        {
            return BadRequest(new { error = "JSON no válido" });
        }

        var tipoEvento = Texto(cuerpo, "notification_type");
        var reqId = 0;
        var solicitante = string.Empty;
        var creadaEn = DateTimeOffset.UtcNow;

        if (cuerpo.TryGetProperty("request", out var req) && req.ValueKind == JsonValueKind.Object)
        {
            reqId = Entero(req, "request_id") ?? Entero(req, "id") ?? 0;
            solicitante = Texto(req, "requestedBy_username");
            if (solicitante.Length == 0)
            {
                solicitante = Texto(req, "requestedBy_email");
            }
        }

        if (reqId <= 0)
        {
            reqId = Entero(cuerpo, "request_id") ?? Entero(cuerpo, "id") ?? 0;
        }

        var titulo = Texto(cuerpo, "subject");
        var tipoMedia = "movie";
        var is4k = false;
        if (cuerpo.TryGetProperty("media", out var media) && media.ValueKind == JsonValueKind.Object)
        {
            var mt = Texto(media, "media_type");
            if (mt is "movie" or "tv")
            {
                tipoMedia = mt;
            }

            if (media.TryGetProperty("is4k", out var v4k) && v4k.ValueKind is JsonValueKind.True or JsonValueKind.False)
            {
                is4k = v4k.GetBoolean();
            }
        }

        if (tipoEvento is "MEDIA_APPROVED" or "MEDIA_DECLINED" or "MEDIA_AVAILABLE" or "MEDIA_AUTO_APPROVED")
        {
            if (reqId > 0)
            {
                estado.QuitarWebhook(reqId);
            }

            return Ok(new { ok = true, quitado = reqId });
        }

        if (reqId > 0)
        {
            if (DateTimeOffset.TryParse(Texto(cuerpo, "createdAt"), CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var dt))
            {
                creadaEn = dt;
            }

            estado.RegistrarWebhook(new AvisoWebhook
            {
                Id = reqId,
                Titulo = titulo.Length > 0 ? titulo : $"Solicitud #{reqId}",
                Tipo = tipoMedia,
                Solicitante = solicitante.Length > 0 ? solicitante : "Usuario",
                Is4k = is4k,
                RecibidoEn = DateTimeOffset.UtcNow,
                CreadaEn = creadaEn
            });
            logger.LogInformation("Vidazmo: webhook solicitud pendiente id={Id} ({Tipo}, 4K={Is4k})", reqId, tipoMedia, is4k);
        }

        return Ok(new { ok = true, id = reqId });
    }

    /// <summary>
    /// Consulta de solicitudes pendientes listas para notificar al móvil (solo administradores).
    /// Aplica el filtro de espera en películas normales (series, 4K y cuentas de recomendaciones entran al instante).
    /// </summary>
    [HttpGet("Pendientes")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public Task<IActionResult> Pendientes(CancellationToken cancelar) => HacerAdmin(async () =>
    {
        var cfg = Guardado;
        if (!cfg.Activo || cfg.Url.Length == 0 || cfg.Clave.Length == 0)
        {
            return Ok(new { activo = false, pendientes = Array.Empty<object>() });
        }

        var cuentasRec = ParsearCuentasRecomendaciones(cfg.CuentasRecomendaciones);
        var ahora = DateTimeOffset.UtcNow;
        var espera = TimeSpan.FromMinutes(Math.Max(0, cfg.MinutosEsperaPeliculas));
        var resultado = new Dictionary<int, object>();

        // 1) Preguntamos a Seerr por las pendientes reales
        try
        {
            var doc = await Pedir(HttpMethod.Get, "request?take=50&skip=0&sort=added&filter=pending", null, cancelar).ConfigureAwait(false);
            if (doc.TryGetProperty("results", out var res) && res.ValueKind == JsonValueKind.Array)
            {
                foreach (var r in res.EnumerateArray())
                {
                    var tipo = Texto(r, "type");
                    var tmdbId = r.TryGetProperty("media", out var m) && m.ValueKind == JsonValueKind.Object ? Entero(m, "tmdbId") ?? 0 : 0;
                    if (tmdbId > 0 && tipo is ("movie" or "tv") && !TieneTituloEnMedia(r) && !CacheValida($"{tipo}:{tmdbId}"))
                    {
                        await CargarTituloEnCache(tipo, tmdbId, cancelar).ConfigureAwait(false);
                    }

                    var item = ConstruirItem(r, tipo, tmdbId, cuentasRec);
                    if (item.Estado != 1)
                    {
                        continue;
                    }

                    var instantaneo = item.Tipo != "movie" || item.Is4k || item.EsRecomendacion;
                    var fechaRef = DateTimeOffset.TryParse(item.CreadaEn, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out var dt) ? dt : ahora;
                    if (!instantaneo && ahora - fechaRef < espera)
                    {
                        continue;
                    }

                    resultado[item.Id] = new
                    {
                        id = item.Id,
                        titulo = item.Titulo,
                        tipo = item.Tipo,
                        solicitante = item.Solicitante,
                        esRecomendacion = item.EsRecomendacion,
                        is4k = item.Is4k,
                        creadaEn = item.CreadaEn
                    };
                }
            }
        }
        catch (Pega e)
        {
            logger.LogWarning("Vidazmo: no se ha podido consultar pendientes en Seerr ({Error}); usando webhooks", e.Message);
            // Si Seerr no responde un momento, usamos lo que llegó por webhook
            foreach (var w in estado.Webhooks.Values)
            {
                var esRec = EsCuentaRecomendacion(w.Solicitante, cuentasRec);
                var instantaneo = w.Tipo != "movie" || w.Is4k || esRec;
                if (!instantaneo && ahora - w.CreadaEn < espera)
                {
                    continue;
                }

                resultado[w.Id] = new
                {
                    id = w.Id,
                    titulo = w.Titulo,
                    tipo = w.Tipo,
                    solicitante = w.Solicitante,
                    esRecomendacion = esRec,
                    is4k = w.Is4k,
                    creadaEn = w.CreadaEn.ToString("O")
                };
            }
        }

        var lista = resultado.OrderBy(p => p.Key).Select(p => p.Value).ToList();
        return Ok(new { activo = true, pendientes = lista });
    });

    private async Task<List<object>> CargarServidores(string servicio, bool incluirCarpetas, CancellationToken cancelar)
    {
        var lista = await Pedir(HttpMethod.Get, $"service/{servicio}", null, cancelar).ConfigureAwait(false);
        var salida = new List<object>();
        if (lista.ValueKind != JsonValueKind.Array)
        {
            return salida;
        }

        foreach (var s in lista.EnumerateArray())
        {
            var sid = Entero(s, "id") ?? -1;
            if (sid < 0)
            {
                continue;
            }

            var nombre = Texto(s, "name");
            var is4k = s.TryGetProperty("is4k", out var v4) && v4.ValueKind == JsonValueKind.True;
            var esDefault = s.TryGetProperty("isDefault", out var vd) && vd.ValueKind == JsonValueKind.True;
            var perfilDefecto = Entero(s, "activeProfileId");
            var carpetaDefecto = Texto(s, "activeDirectory");

            var perfiles = new List<object>();
            var carpetas = new List<object>();

            try
            {
                var det = await Pedir(HttpMethod.Get, $"service/{servicio}/{sid.ToString(CultureInfo.InvariantCulture)}", null, cancelar).ConfigureAwait(false);
                if (det.TryGetProperty("profiles", out var ps) && ps.ValueKind == JsonValueKind.Array)
                {
                    foreach (var p in ps.EnumerateArray())
                    {
                        var pid = Entero(p, "id") ?? -1;
                        if (pid >= 0)
                        {
                            perfiles.Add(new { id = pid, nombre = Texto(p, "name") });
                        }
                    }
                }

                if (incluirCarpetas && det.TryGetProperty("rootFolder", out var rfs) && rfs.ValueKind == JsonValueKind.Array)
                {
                    foreach (var rf in rfs.EnumerateArray())
                    {
                        var ruta = Texto(rf, "path");
                        if (ruta.Length > 0)
                        {
                            carpetas.Add(new { id = Entero(rf, "id") ?? 0, ruta, libre = Numero(rf, "freeSpace") });
                        }
                    }
                }
            }
            catch (Pega)
            {
                // Si falla el detalle de un servidor secundario, no bloqueamos el resto
            }

            salida.Add(new
            {
                id = sid,
                nombre = nombre.Length > 0 ? nombre : $"{servicio} #{sid}",
                is4k,
                porDefecto = esDefault,
                perfilDefecto,
                carpetaDefecto = incluirCarpetas ? carpetaDefecto : string.Empty,
                perfiles,
                carpetas
            });
        }

        return salida;
    }

    private async Task<int?> BuscarUsuarioSeerr(Guid jellyfinId, string username, CancellationToken cancelar)
    {
        try
        {
            var doc = await Pedir(HttpMethod.Get, "user?take=200", null, cancelar).ConfigureAwait(false);
            if (!doc.TryGetProperty("results", out var res) || res.ValueKind != JsonValueKind.Array)
            {
                return null;
            }

            var jfSinGuiones = jellyfinId.ToString("N");
            var jfConGuiones = jellyfinId.ToString("D");

            foreach (var u in res.EnumerateArray())
            {
                var jid = Texto(u, "jellyfinUserId");
                if (jid.Equals(jfSinGuiones, StringComparison.OrdinalIgnoreCase) || jid.Equals(jfConGuiones, StringComparison.OrdinalIgnoreCase))
                {
                    return Entero(u, "id");
                }
            }

            foreach (var u in res.EnumerateArray())
            {
                var un = Texto(u, "jellyfinUsername");
                if (un.Length == 0)
                {
                    un = Texto(u, "username");
                }

                if (un.Length == 0)
                {
                    un = Texto(u, "displayName");
                }

                if (un.Equals(username, StringComparison.OrdinalIgnoreCase))
                {
                    return Entero(u, "id");
                }
            }
        }
        catch (Pega)
        {
            // Si no se puede mapear, Seerr usará el usuario dueño de la clave API
        }

        return null;
    }

    private bool CacheValida(string clave)
        => estado.CacheTitulos.TryGetValue(clave, out var v) && DateTimeOffset.UtcNow - v.Cuando < TimeSpan.FromMinutes(15);

    private async Task CargarTituloEnCache(string tipo, int tmdbId, CancellationToken cancelar)
    {
        var clave = $"{tipo}:{tmdbId}";
        if (CacheValida(clave))
        {
            return;
        }

        try
        {
            var det = await Pedir(HttpMethod.Get, $"{tipo}/{tmdbId.ToString(CultureInfo.InvariantCulture)}?language=es", null, cancelar).ConfigureAwait(false);
            var titulo = tipo == "movie" ? Texto(det, "title") : Texto(det, "name");
            var fecha = tipo == "movie" ? Texto(det, "releaseDate") : Texto(det, "firstAirDate");
            var anio = fecha.Length >= 4 ? fecha[..4] : string.Empty;
            var poster = PosterUrl(Texto(det, "posterPath"));
            estado.CacheTitulos[clave] = (DateTimeOffset.UtcNow, titulo, anio, poster);
        }
        catch (Pega)
        {
            // Si no responde, dejamos sin caché
        }
    }

    private static bool TieneTituloEnMedia(JsonElement r)
        => r.TryGetProperty("media", out var m) && m.ValueKind == JsonValueKind.Object
            && (Texto(m, "title").Length > 0 || Texto(m, "name").Length > 0);

    private SolicitudItem ConstruirItem(JsonElement r, string tipo, int tmdbId, HashSet<string> cuentasRec)
    {
        var id = Entero(r, "id") ?? 0;
        var st = Entero(r, "status") ?? 1;
        var is4k = r.TryGetProperty("is4k", out var v4k) && v4k.ValueKind == JsonValueKind.True;
        var creadaEn = Texto(r, "createdAt");
        var serverId = Entero(r, "serverId");
        var profileId = Entero(r, "profileId");
        var rootFolder = Texto(r, "rootFolder");

        var solicitante = string.Empty;
        var solicitanteUsuario = string.Empty;
        if (r.TryGetProperty("requestedBy", out var rb) && rb.ValueKind == JsonValueKind.Object)
        {
            solicitante = Texto(rb, "displayName");
            solicitanteUsuario = Texto(rb, "jellyfinUsername");
            if (solicitanteUsuario.Length == 0)
            {
                solicitanteUsuario = Texto(rb, "username");
            }

            if (solicitante.Length == 0)
            {
                solicitante = solicitanteUsuario.Length > 0 ? solicitanteUsuario : Texto(rb, "email");
            }
        }

        if (solicitante.Length == 0)
        {
            solicitante = "Usuario";
        }

        var esRec = EsCuentaRecomendacion(solicitante, cuentasRec) || EsCuentaRecomendacion(solicitanteUsuario, cuentasRec);

        var titulo = string.Empty;
        var anio = string.Empty;
        var poster = string.Empty;
        var estadoMedia = 0;
        double? progreso = null;
        string? tiempoRestante = null;

        if (r.TryGetProperty("media", out var media) && media.ValueKind == JsonValueKind.Object)
        {
            estadoMedia = Entero(media, "status") ?? 0;
            titulo = tipo == "movie" ? Texto(media, "title") : Texto(media, "name");
            var fecha = tipo == "movie" ? Texto(media, "releaseDate") : Texto(media, "firstAirDate");
            anio = fecha.Length >= 4 ? fecha[..4] : string.Empty;
            poster = PosterUrl(Texto(media, "posterPath"));

            var dlKey = is4k ? "downloadStatus4k" : "downloadStatus";
            if (media.TryGetProperty(dlKey, out var dls) && dls.ValueKind == JsonValueKind.Array && dls.GetArrayLength() > 0)
            {
                var dl = dls[0];
                var size = Numero(dl, "size") ?? 0;
                var left = Numero(dl, "sizeLeft") ?? 0;
                if (size > 0)
                {
                    progreso = Math.Clamp(Math.Round((size - left) * 100.0 / size, 1), 0, 100);
                }

                var tr = Texto(dl, "timeLeft");
                if (tr.Length > 0)
                {
                    tiempoRestante = tr;
                }
            }
        }

        if (titulo.Length == 0 && estado.CacheTitulos.TryGetValue($"{tipo}:{tmdbId}", out var cached))
        {
            titulo = cached.Titulo;
            if (anio.Length == 0)
            {
                anio = cached.Anio;
            }

            if (poster.Length == 0)
            {
                poster = cached.Poster;
            }
        }

        if (titulo.Length == 0)
        {
            titulo = $"#{tmdbId}";
        }

        var temporadas = new List<int>();
        if (r.TryGetProperty("seasons", out var ss) && ss.ValueKind == JsonValueKind.Array)
        {
            foreach (var s in ss.EnumerateArray())
            {
                var n = Entero(s, "seasonNumber");
                if (n.HasValue && n.Value > 0)
                {
                    temporadas.Add(n.Value);
                }
            }
        }

        return new SolicitudItem(
            id,
            tmdbId,
            tipo.Length > 0 ? tipo : "movie",
            titulo,
            anio,
            poster,
            st,
            estadoMedia,
            is4k,
            solicitante,
            esRec,
            creadaEn,
            serverId,
            profileId,
            rootFolder,
            [.. temporadas],
            progreso,
            tiempoRestante);
    }

    private static void ExigirActivo()
    {
        if (!Guardado.Activo)
        {
            throw new Pega(StatusCodes.Status404NotFound, "Solicitudes propias está apagado en Administrador");
        }
    }

    private async Task<JsonElement> Pedir(HttpMethod metodo, string ruta, object? cuerpo, CancellationToken cancelar)
    {
        var cfg = Guardado;
        if (cfg.Url.Length == 0 || cfg.Clave.Length == 0)
        {
            throw new Pega(StatusCodes.Status503ServiceUnavailable, "Falta la dirección o la clave de Seerr");
        }

        try
        {
            for (var intento = 0; ; intento++)
            {
                try
                {
                    using var pedido = new HttpRequestMessage(metodo, cfg.Url + "/api/v1/" + ruta)
                    {
                        Content = cuerpo is null ? null : new StringContent(JsonSerializer.Serialize(cuerpo), Encoding.UTF8, "application/json")
                    };
                    pedido.Headers.TryAddWithoutValidation("X-Api-Key", cfg.Clave);
                    using var respuesta = await Cliente.SendAsync(pedido, cancelar).ConfigureAwait(false);
                    if (!respuesta.IsSuccessStatusCode)
                    {
                        var codigo = (int)respuesta.StatusCode;
                        logger.LogWarning("Vidazmo: Seerr responde {Codigo} en {Ruta}", codigo, ruta);
                        if (codigo is 401 or 403)
                        {
                            throw new Pega(StatusCodes.Status502BadGateway, "La clave de Seerr no vale");
                        }

                        if (codigo == 409)
                        {
                            throw new Pega(StatusCodes.Status409Conflict, "Ya existe una solicitud para ese título");
                        }

                        throw new Pega(StatusCodes.Status502BadGateway, "Seerr no ha podido completar la operación");
                    }

                    if (respuesta.StatusCode == System.Net.HttpStatusCode.NoContent)
                    {
                        return default;
                    }

                    var texto = await respuesta.Content.ReadAsStringAsync(cancelar).ConfigureAwait(false);
                    if (string.IsNullOrWhiteSpace(texto))
                    {
                        return default;
                    }

                    return JsonSerializer.Deserialize<JsonElement>(texto);
                }
                catch (HttpRequestException) when (metodo == HttpMethod.Get && intento == 0)
                {
                    // Un reintento en GET si una conexión reutilizada se cerró justo al pedir
                }
            }
        }
        catch (Exception e) when (e is HttpRequestException or JsonException || (e is TaskCanceledException && !cancelar.IsCancellationRequested))
        {
            logger.LogWarning(e, "Vidazmo: Seerr no responde");
            throw new Pega(StatusCodes.Status503ServiceUnavailable, "Seerr no responde. Prueba en un rato");
        }
    }

    private async Task<IActionResult> HacerUsuario(Func<Jellyfin.Database.Implementations.Entities.User, bool, Task<IActionResult>> cosa)
    {
        if (!Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) || id == Guid.Empty)
        {
            return Error(StatusCodes.Status401Unauthorized, "Inicia sesión para usar Solicitudes");
        }

        var u = usuarios.GetUserById(id);
        if (u is null)
        {
            return Error(StatusCodes.Status401Unauthorized, "Sesión no válida");
        }

        var esAdmin = u.HasPermission(PermissionKind.IsAdministrator);
        try
        {
            return await cosa(u, esAdmin).ConfigureAwait(false);
        }
        catch (Pega e)
        {
            return Error(e.Codigo, e.Message);
        }
    }

    private async Task<IActionResult> HacerAdmin(Func<Task<IActionResult>> cosa)
    {
        if (!Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) || id == Guid.Empty
            || usuarios.GetUserById(id)?.HasPermission(PermissionKind.IsAdministrator) != true)
        {
            return Error(StatusCodes.Status403Forbidden, "Solo para administradores");
        }

        try
        {
            return await cosa().ConfigureAwait(false);
        }
        catch (Pega e)
        {
            return Error(e.Codigo, e.Message);
        }
    }

    private static bool SecretoValido(string? enviado, string esperado)
    {
        if (string.IsNullOrEmpty(enviado) || string.IsNullOrEmpty(esperado))
        {
            return false;
        }

        var a = Encoding.UTF8.GetBytes(enviado);
        var b = Encoding.UTF8.GetBytes(esperado);
        return a.Length == b.Length && CryptographicOperations.FixedTimeEquals(a, b);
    }

    private static HashSet<string> ParsearCuentasRecomendaciones(string? texto)
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        if (string.IsNullOrWhiteSpace(texto))
        {
            return set;
        }

        foreach (var parte in texto.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            if (parte.Length > 0)
            {
                set.Add(parte);
            }
        }

        return set;
    }

    private static bool EsCuentaRecomendacion(string? nombre, HashSet<string> cuentas)
        => !string.IsNullOrWhiteSpace(nombre) && cuentas.Contains(nombre.Trim());

    private static string PosterUrl(string path)
        => string.IsNullOrEmpty(path) ? string.Empty
            : path.StartsWith("http", StringComparison.OrdinalIgnoreCase) ? path
            : "https://image.tmdb.org/t/p/w300" + (path.StartsWith('/') ? path : "/" + path);

    private static string Texto(JsonElement e, string campo)
        => e.ValueKind == JsonValueKind.Object && e.TryGetProperty(campo, out var v) && v.ValueKind == JsonValueKind.String
            ? v.GetString() ?? string.Empty
            : string.Empty;

    private static int? Entero(JsonElement e, string campo)
    {
        if (e.ValueKind != JsonValueKind.Object || !e.TryGetProperty(campo, out var v))
        {
            return null;
        }

        if (v.ValueKind == JsonValueKind.Number && v.TryGetInt32(out var n))
        {
            return n;
        }

        if (v.ValueKind == JsonValueKind.String && int.TryParse(v.GetString(), NumberStyles.Integer, CultureInfo.InvariantCulture, out var s))
        {
            return s;
        }

        return null;
    }

    private static long? Numero(JsonElement e, string campo)
        => e.ValueKind == JsonValueKind.Object && e.TryGetProperty(campo, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetInt64(out var n)
            ? n
            : null;

    private static double? DecimalNum(JsonElement e, string campo)
        => e.ValueKind == JsonValueKind.Object && e.TryGetProperty(campo, out var v) && v.ValueKind == JsonValueKind.Number && v.TryGetDouble(out var n)
            ? n
            : null;

    private Dictionary<(string Tipo, int TmdbId), Guid> MapaBibliotecaTmdb()
    {
        var mapa = new Dictionary<(string Tipo, int TmdbId), Guid>();
        try
        {
            var items = biblioteca.GetItemList(new MediaBrowser.Controller.Entities.InternalItemsQuery
            {
                IncludeItemTypes = [Jellyfin.Data.Enums.BaseItemKind.Movie, Jellyfin.Data.Enums.BaseItemKind.Series],
                Recursive = true
            });
            foreach (var it in items)
            {
                var tipo = it is MediaBrowser.Controller.Entities.Movies.Movie ? "movie" : "tv";
                var tmdb = it.GetProviderId(MediaBrowser.Model.Entities.MetadataProvider.Tmdb);
                if (int.TryParse(tmdb, NumberStyles.None, CultureInfo.InvariantCulture, out var num) && num > 0)
                {
                    mapa.TryAdd((tipo, num), it.Id);
                }
            }
        }
        catch (Exception e)
        {
            logger.LogDebug(e, "Vidazmo: no se pudo cruzar la filmografía con la biblioteca");
        }

        return mapa;
    }

    public record CreditoPersona(
        [property: JsonPropertyName("id")] int Id,
        [property: JsonPropertyName("tipo")] string Tipo,
        [property: JsonPropertyName("titulo")] string Titulo,
        [property: JsonPropertyName("anio")] string Anio,
        [property: JsonPropertyName("fecha")] string Fecha,
        [property: JsonPropertyName("poster")] string Poster,
        [property: JsonPropertyName("personaje")] string Personaje,
        [property: JsonPropertyName("popularidad")] double Popularidad,
        [property: JsonPropertyName("estadoMedia")] int EstadoMedia,
        [property: JsonPropertyName("jellyfinId")] string JellyfinId);

    private static ObjectResult Error(int codigo, string texto)
        => new(new Dictionary<string, string> { ["error"] = texto }) { StatusCode = codigo };

    public record SolicitudItem(
        [property: JsonPropertyName("id")] int Id,
        [property: JsonPropertyName("mediaId")] int MediaId,
        [property: JsonPropertyName("tipo")] string Tipo,
        [property: JsonPropertyName("titulo")] string Titulo,
        [property: JsonPropertyName("anio")] string Anio,
        [property: JsonPropertyName("poster")] string Poster,
        [property: JsonPropertyName("estado")] int Estado,
        [property: JsonPropertyName("estadoMedia")] int EstadoMedia,
        [property: JsonPropertyName("is4k")] bool Is4k,
        [property: JsonPropertyName("solicitante")] string Solicitante,
        [property: JsonPropertyName("esRecomendacion")] bool EsRecomendacion,
        [property: JsonPropertyName("creadaEn")] string CreadaEn,
        [property: JsonPropertyName("serverId")] int? ServerId,
        [property: JsonPropertyName("profileId")] int? ProfileId,
        [property: JsonPropertyName("rootFolder")] string RootFolder,
        [property: JsonPropertyName("temporadas")] int[] Temporadas,
        [property: JsonPropertyName("progreso")] double? Progreso,
        [property: JsonPropertyName("tiempoRestante")] string? TiempoRestante);

    private sealed class Pega(int codigo, string texto) : Exception(texto)
    {
        public int Codigo => codigo;
    }
}
