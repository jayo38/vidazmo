using System.Globalization;
using System.Text.Json;
using System.Text.RegularExpressions;
using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Common.Api;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.TV;
using MediaBrowser.Model.Dto;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Library;
using MediaBrowser.Model.Querying;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;

namespace Vidazmo.Web;

/// <summary>Corrección para un modelo de aparato. Lo que no se pone lo decide la app.</summary>
public class AjustesTv
{
    /// <summary>Como lo dice el aparato («H96 Max»), sin distinguir mayúsculas.</summary>
    public string Modelo { get; set; } = string.Empty;

    /// <summary>Imágenes pequeñas y sin animaciones. Sin valor: solo si tiene poca memoria.</summary>
    public bool? Ligero { get; set; }

    /// <summary>Vídeo guardado por delante, en MB. Cero: según la memoria.</summary>
    public int ReservaMb { get; set; }

    /// <summary>Códecs que el aparato dice abrir pero abre mal (hevc, vp9, av1).</summary>
    public string[] SinCodecs { get; set; } = [];
}

public sealed record TarjetaTv(
    Guid Id,
    string Tipo,
    string Titulo,
    string Detalle,
    string? Imagen,
    double Progreso,
    long Posicion,
    string? Logo = null,
    string? Sinopsis = null,
    string? Etiqueta = null,
    Guid? SerieId = null,
    double? Nota = null,
    int? Anio = null);

public sealed record FilaTv(string Id, string Titulo, string Forma, IReadOnlyList<TarjetaTv> Cosas);

public sealed record BibliotecaTv(Guid Id, string Nombre, string Tipo);

/// <summary>Lo que Vidazmo TV pide al servidor, aparte de lo normal de Jellyfin.</summary>
[ApiController]
[Authorize]
[Route("Vidazmo/Tv")]
public partial class TvController(
    IUserManager usuarios,
    ILibraryManager biblioteca,
    IUserViewManager vistas,
    ITVSeriesManager series,
    IDtoService fichas) : ControllerBase
{
    private const int MaximoFila = 20;
    private const int MinimoFila = 3;
    private const int MaximoEquipos = 50;

    private static readonly BaseItemKind[] Titulos = [BaseItemKind.Movie, BaseItemKind.Series];
    private static readonly JsonSerializerOptions Formato = new(JsonSerializerDefaults.Web);
    private static readonly Lock Cerrojo = new();

    private static string Archivo => Path.Combine(Complemento.Instancia!.DataFolderPath, "equipos_tv.json");

    /// <summary>La pantalla de inicio entera: portadas del hero, bibliotecas, usuario y filas ya ordenadas.</summary>
    [HttpGet("Inicio")]
    public IActionResult Inicio()
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        Response.Headers.CacheControl = "no-store";
        var viendo = Buscar(usuario, new InternalItemsQuery(usuario)
        {
            IncludeItemTypes = [BaseItemKind.Movie, BaseItemKind.Episode],
            IsResumable = true,
            OrderBy = [(ItemSortBy.DatePlayed, SortOrder.Descending)],
            Limit = MaximoFila
        });
        var siguientes = Fichas(usuario, series.GetNextUp(
            new NextUpQuery { User = usuario, Limit = MaximoFila, EnableResumable = false },
            new DtoOptions(false)).Items);

        // Unimos «Seguir viendo» y «A continuación» en una sola fila sin duplicar series
        var seriesEnCurso = viendo
            .Where(x => x.Type == BaseItemKind.Episode && x.SeriesId is { } sid && sid != Guid.Empty)
            .Select(x => x.SeriesId!.Value)
            .ToHashSet();
        var idsEnCurso = viendo.Select(x => x.Id).ToHashSet();
        var unificada = new List<TarjetaTv>(viendo.Count + siguientes.Count);
        foreach (var v in viendo)
        {
            unificada.Add(Tarjeta(v, true));
        }

        foreach (var s in siguientes)
        {
            if (idsEnCurso.Contains(s.Id))
            {
                continue;
            }

            if (s.SeriesId is { } sid && seriesEnCurso.Contains(sid))
            {
                continue;
            }

            unificada.Add(Tarjeta(s, true) with { Etiqueta = "A continuación" });
        }

        var mejores = Buscar(usuario, Mejores(usuario, 16)).Where(x => x.CommunityRating > 0).ToList();
        var recientesHero = Buscar(usuario, new InternalItemsQuery(usuario)
        {
            IncludeItemTypes = Titulos,
            IsPlayed = false,
            OrderBy = [(ItemSortBy.DateCreated, SortOrder.Descending)],
            Limit = 12
        });

        var visto = Buscar(usuario, new InternalItemsQuery(usuario)
        {
            IncludeItemTypes = Titulos,
            OrderBy = [(ItemSortBy.DatePlayed, SortOrder.Descending)],
            Limit = 8
        }).FirstOrDefault(x => x.UserData is { } u && (u.Played || u.LastPlayedDate is not null) && x.Genres?.Length > 0);

        List<BaseItemDto> porque = [];
        if (visto is not null)
        {
            var consulta = Mejores(usuario, MaximoFila);
            consulta.Genres = visto.Genres.Take(3).ToArray();
            consulta.IsPlayed = false;
            consulta.ExcludeItemIds = [visto.Id];
            porque = Buscar(usuario, consulta);
        }

        // Hasta 5 portadas para el hero: 2 recién añadidas + 3 mejor valoradas sin ver, con fondo y sinopsis
        static bool ValeHero(BaseItemDto x)
            => x.UserData?.Played != true && x.BackdropImageTags?.Length > 0 && !string.IsNullOrWhiteSpace(x.Overview);

        var portadasDtos = recientesHero.Where(ValeHero).Take(2)
            .Concat(porque.Where(ValeHero))
            .Concat(mejores.Where(ValeHero))
            .DistinctBy(x => x.Id)
            .Take(5)
            .ToList();

        var portadas = portadasDtos.Select(x => Tarjeta(x, true) with
        {
            Imagen = Imagen(x.Id, "Backdrop/0", x.BackdropImageTags![0]),
            Logo = x.ImageTags?.TryGetValue(ImageType.Logo, out var logo) == true ? Imagen(x.Id, "Logo", logo) : null,
            Sinopsis = x.Overview
        }).ToList();

        var bibliotecasLista = new List<BibliotecaTv>();
        List<FilaTv> filas = [];
        if (unificada.Count > 0)
        {
            filas.Add(new FilaTv("viendo", "Seguir viendo", "ancha", unificada.Take(MaximoFila).ToList()));
        }

        foreach (var vista in vistas.GetUserViews(new UserViewQuery { User = usuario })
            .Where(v => v is ICollectionFolder { CollectionType: CollectionType.movies or CollectionType.tvshows or null }))
        {
            var tipoBib = (vista as ICollectionFolder)?.CollectionType?.ToString() ?? "mixed";
            bibliotecasLista.Add(new BibliotecaTv(vista.Id, vista.Name ?? "Biblioteca", tipoBib));

            var nuevos = vistas.GetLatestItems(
                new LatestItemsQuery { User = usuario, ParentId = vista.Id, Limit = MaximoFila, IncludeItemTypes = [], GroupItems = true },
                new DtoOptions(false));
            filas.Add(Fila("nuevo-" + vista.Id.ToString("N"), "Nuevo en " + vista.Name, false, Fichas(usuario, [.. nuevos
                .Select(g => g.Item1 ?? g.Item2.FirstOrDefault())
                .Select(x => x is Episode e ? e.Series : x)
                .OfType<BaseItem>()
                .DistinctBy(x => x.Id)]), 1));
        }

        if (mejores.Count >= MinimoFila)
        {
            filas.Add(new FilaTv("top", "Top 10 de tu servidor", "top", [.. mejores.Take(10).Select(x => Tarjeta(x, false))]));
        }

        if (visto is not null)
        {
            filas.Add(Fila("porque", "Porque viste " + visto.Name, false, porque, MinimoFila));
        }

        var esAdmin = User.IsInRole("Administrator");
        var imagenUsuario = string.IsNullOrEmpty(usuario.ProfileImage?.Path) ? null : $"Users/{usuario.Id:N}/Images/Primary?quality=80";

        return new JsonResult(new
        {
            usuario = new
            {
                id = usuario.Id,
                nombre = usuario.Username,
                esAdmin,
                imagen = imagenUsuario
            },
            bibliotecas = bibliotecasLista,
            portadas,
            destacada = portadas.FirstOrDefault(),
            filas = filas.Where(f => f.Cosas.Count > 0)
        }, Formato);
    }

    /// <summary>Contenido de una biblioteca concreta (Películas, Series, Anime…) con ordenación.</summary>
    [HttpGet("Biblioteca/{id:guid}")]
    public IActionResult Biblioteca(Guid id, [FromQuery] string orden = "reciente", [FromQuery] int inicio = 0, [FromQuery] int limite = 60)
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        var padre = biblioteca.GetItemById(id);
        if (padre is null)
        {
            return NotFound();
        }

        var take = Math.Clamp(limite, 1, 120);
        var skip = Math.Max(0, inicio);
        (ItemSortBy, SortOrder)[] orderBy = orden switch
        {
            "titulo" => [(ItemSortBy.SortName, SortOrder.Ascending)],
            "nota" => [(ItemSortBy.CommunityRating, SortOrder.Descending), (ItemSortBy.SortName, SortOrder.Ascending)],
            "anio" => [(ItemSortBy.ProductionYear, SortOrder.Descending), (ItemSortBy.SortName, SortOrder.Ascending)],
            _ => [(ItemSortBy.DateCreated, SortOrder.Descending), (ItemSortBy.SortName, SortOrder.Ascending)]
        };

        var consulta = new InternalItemsQuery(usuario)
        {
            ParentId = id,
            IncludeItemTypes = Titulos,
            Recursive = true,
            IsVirtualItem = false,
            CollapseBoxSetItems = false,
            OrderBy = orderBy,
            StartIndex = skip,
            Limit = take,
            DtoOptions = new DtoOptions(false)
        };

        var resultado = biblioteca.GetItemsResult(consulta);
        var dtos = Fichas(usuario, resultado.Items);

        return new JsonResult(new
        {
            id,
            nombre = padre.Name,
            total = resultado.TotalRecordCount,
            cosas = dtos.Select(x => Tarjeta(x, false))
        }, Formato);
    }

    /// <summary>Ficha completa de una película, serie o episodio en una sola petición.</summary>
    [HttpGet("Ficha/{id:guid}")]
    public IActionResult Ficha(Guid id)
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        var item = biblioteca.GetItemById(id);
        if (item is null)
        {
            return NotFound();
        }

        // Si se abre un episodio desde «Seguir viendo», mostramos la ficha de la serie apuntando a ese episodio
        Episode? episodioObjetivo = item as Episode;
        if (episodioObjetivo is not null && episodioObjetivo.Series is { } seriePadre)
        {
            item = seriePadre;
        }

        var opcionesFicha = new DtoOptions(false)
        {
            Fields = [ItemFields.Overview, ItemFields.Genres, ItemFields.People, ItemFields.MediaSources, ItemFields.RemoteTrailers, ItemFields.Tags, ItemFields.OriginalTitle],
            EnableImages = true,
            EnableUserData = true,
            ImageTypeLimit = 1
        };
        var dto = fichas.GetBaseItemDto(item, opcionesFicha, usuario);

        // Qué reproducir al pulsar el botón principal
        BaseItemDto? dtoReproducir = dto;
        if (item is Series)
        {
            if (episodioObjetivo is not null)
            {
                dtoReproducir = fichas.GetBaseItemDto(episodioObjetivo, opcionesFicha, usuario);
            }
            else
            {
                var next = series.GetNextUp(
                    new NextUpQuery { User = usuario, SeriesId = item.Id, Limit = 1, EnableResumable = true },
                    opcionesFicha).Items.FirstOrDefault();
                if (next is not null)
                {
                    dtoReproducir = fichas.GetBaseItemDto(next, opcionesFicha, usuario);
                }
                else
                {
                    var primero = biblioteca.GetItemList(new InternalItemsQuery(usuario)
                    {
                        AncestorIds = [item.Id],
                        IncludeItemTypes = [BaseItemKind.Episode],
                        Recursive = true,
                        IsVirtualItem = false,
                        OrderBy = [(ItemSortBy.ParentIndexNumber, SortOrder.Ascending), (ItemSortBy.IndexNumber, SortOrder.Ascending)],
                        Limit = 1
                    }).FirstOrDefault();
                    if (primero is not null)
                    {
                        dtoReproducir = fichas.GetBaseItemDto(primero, opcionesFicha, usuario);
                    }
                }
            }
        }

        // Temporadas y episodios (si es serie)
        var temporadasLista = new List<object>();
        if (item is Series)
        {
            var temporadas = biblioteca.GetItemList(new InternalItemsQuery(usuario)
            {
                ParentId = item.Id,
                IncludeItemTypes = [BaseItemKind.Season],
                IsVirtualItem = false,
                OrderBy = [(ItemSortBy.IndexNumber, SortOrder.Ascending)]
            });

            var todosEpisodios = biblioteca.GetItemList(new InternalItemsQuery(usuario)
            {
                AncestorIds = [item.Id],
                IncludeItemTypes = [BaseItemKind.Episode],
                Recursive = true,
                IsVirtualItem = false,
                OrderBy = [(ItemSortBy.ParentIndexNumber, SortOrder.Ascending), (ItemSortBy.IndexNumber, SortOrder.Ascending)]
            });
            var dtosEpisodios = Fichas(usuario, todosEpisodios);

            foreach (var temp in temporadas)
            {
                var numTemp = temp.IndexNumber ?? 0;
                var epsTemp = dtosEpisodios
                    .Where(e => e.SeasonId == temp.Id || (e.ParentIndexNumber == numTemp && e.SeasonId is null))
                    .Select(e =>
                    {
                        var pos = e.UserData?.PlaybackPositionTicks ?? 0;
                        var dur = e.RunTimeTicks ?? 0;
                        return new
                        {
                            id = e.Id,
                            numero = e.IndexNumber ?? 0,
                            temporada = e.ParentIndexNumber ?? numTemp,
                            titulo = e.Name ?? string.Empty,
                            sinopsis = e.Overview ?? string.Empty,
                            imagen = Ancha(e),
                            duracionMin = dur > 0 ? (int)Math.Round(dur / 600_000_000.0) : 0,
                            progreso = dur > 0 ? Math.Round(Math.Clamp((double)pos / dur, 0, 1), 3) : 0,
                            posicion = pos,
                            visto = e.UserData?.Played == true
                        };
                    })
                    .ToList();

                if (epsTemp.Count > 0)
                {
                    temporadasLista.Add(new
                    {
                        id = temp.Id,
                        numero = numTemp,
                        nombre = temp.Name ?? $"Temporada {numTemp}",
                        episodios = epsTemp
                    });
                }
            }
        }

        // Tráiler (YouTube remoto o local)
        var trailerUrl = dto.RemoteTrailers?.FirstOrDefault(t => !string.IsNullOrWhiteSpace(t.Url))?.Url;

        // Pistas de audio y subtítulos del elemento a reproducir
        var pistasAudio = new List<object>();
        var pistasSubs = new List<object>();
        var mediaSource = dtoReproducir?.MediaSources?.FirstOrDefault();
        if (mediaSource?.MediaStreams is { } streams)
        {
            var audioStreams = streams.Where(s => s.Type == MediaStreamType.Audio).ToList();
            for (var i = 0; i < audioStreams.Count; i++)
            {
                var s = audioStreams[i];
                var idioma = s.Language ?? string.Empty;
                var tituloPista = s.DisplayTitle ?? s.Title ?? (idioma.Length > 0 ? idioma.ToUpperInvariant() : $"Pista {i + 1}");
                var esVo = i == 0 && !idioma.StartsWith("es", StringComparison.OrdinalIgnoreCase) && !idioma.StartsWith("spa", StringComparison.OrdinalIgnoreCase);
                pistasAudio.Add(new
                {
                    indice = s.Index,
                    idioma,
                    titulo = tituloPista,
                    codec = s.Codec ?? string.Empty,
                    canales = s.Channels ?? 0,
                    predeterminado = s.IsDefault,
                    esVo
                });
            }

            foreach (var s in streams.Where(s => s.Type == MediaStreamType.Subtitle))
            {
                pistasSubs.Add(new
                {
                    indice = s.Index,
                    idioma = s.Language ?? string.Empty,
                    titulo = s.DisplayTitle ?? s.Title ?? (s.Language ?? "Subtítulos"),
                    forzado = s.IsForced,
                    predeterminado = s.IsDefault,
                    codec = s.Codec ?? string.Empty
                });
            }
        }

        // Reparto
        var reparto = (dto.People ?? [])
            .Where(p => p.Type is PersonKind.Actor or PersonKind.Director)
            .Take(14)
            .Select(p => new
            {
                id = p.Id,
                nombre = p.Name ?? string.Empty,
                papel = p.Role ?? (p.Type == PersonKind.Director ? "Dirección" : string.Empty),
                imagen = string.IsNullOrEmpty(p.PrimaryImageTag) ? null : Imagen(p.Id, "Primary", p.PrimaryImageTag)
            })
            .ToList();

        // Similares por género
        List<TarjetaTv> similares = [];
        if (dto.Genres is { Length: > 0 })
        {
            var consultaSim = Mejores(usuario, 12);
            consultaSim.Genres = dto.Genres.Take(2).ToArray();
            consultaSim.ExcludeItemIds = [dto.Id];
            consultaSim.IncludeItemTypes = [dto.Type];
            similares = [.. Buscar(usuario, consultaSim).Select(x => Tarjeta(x, false))];
        }

        var posRep = dtoReproducir?.UserData?.PlaybackPositionTicks ?? 0;
        var durRep = dtoReproducir?.RunTimeTicks ?? dto.RunTimeTicks ?? 0;
        var detalleRep = dtoReproducir is not null && dtoReproducir.Type == BaseItemKind.Episode
            ? (dtoReproducir.ParentIndexNumber is { } t && dtoReproducir.IndexNumber is { } e ? $"T{t} E{e} · {dtoReproducir.Name}" : dtoReproducir.Name ?? string.Empty)
            : (dto.ProductionYear?.ToString(CultureInfo.InvariantCulture) ?? string.Empty);

        return new JsonResult(new
        {
            id = dto.Id,
            tipo = dto.Type.ToString(),
            titulo = dto.Name ?? string.Empty,
            anio = dto.ProductionYear,
            nota = dto.CommunityRating,
            clasificacion = dto.OfficialRating ?? string.Empty,
            duracionMin = durRep > 0 ? (int)Math.Round(durRep / 600_000_000.0) : 0,
            sinopsis = dto.Overview ?? string.Empty,
            generos = dto.Genres ?? [],
            fondo = dto.BackdropImageTags?.Length > 0 ? Imagen(dto.Id, "Backdrop/0", dto.BackdropImageTags[0]) : Ancha(dto),
            poster = Cartel(dto),
            logo = dto.ImageTags?.TryGetValue(ImageType.Logo, out var logoTag) == true ? Imagen(dto.Id, "Logo", logoTag) : null,
            visto = dto.UserData?.Played == true,
            progreso = durRep > 0 ? Math.Round(Math.Clamp((double)posRep / durRep, 0, 1), 3) : 0,
            posicion = posRep,
            reproducir = dtoReproducir is null ? null : new
            {
                id = dtoReproducir.Id,
                titulo = dto.Name ?? string.Empty,
                detalle = detalleRep,
                posicion = posRep
            },
            trailerUrl,
            temporadas = temporadasLista,
            reparto,
            similares,
            pistasAudio,
            pistasSubtitulos = pistasSubs
        }, Formato);
    }

    /// <summary>Búsqueda local rápida: películas, series y personas.</summary>
    [HttpGet("Buscar")]
    public IActionResult BuscarLocal([FromQuery] string? q)
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        var texto = (q ?? string.Empty).Trim();
        if (texto.Length < 2)
        {
            return new JsonResult(new { titulos = Array.Empty<object>(), actores = Array.Empty<object>() }, Formato);
        }

        var titulos = Buscar(usuario, new InternalItemsQuery(usuario)
        {
            SearchTerm = texto,
            IncludeItemTypes = Titulos,
            Limit = 24
        }).Select(x => Tarjeta(x, false)).ToList();

        var personas = biblioteca.GetItemList(new InternalItemsQuery(usuario)
        {
            SearchTerm = texto,
            IncludeItemTypes = [BaseItemKind.Person],
            Recursive = true,
            Limit = 12
        });
        var dtosPersonas = Fichas(usuario, personas).Select(p => new
        {
            id = p.Id,
            nombre = p.Name ?? string.Empty,
            imagen = Cartel(p)
        }).ToList();

        return new JsonResult(new { titulos, actores = dtosPersonas }, Formato);
    }

    /// <summary>Filmografía local de un actor o director.</summary>
    [HttpGet("Actor/{id:guid}")]
    public IActionResult Actor(Guid id)
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        var persona = biblioteca.GetItemById(id);
        if (persona is null)
        {
            return NotFound();
        }

        var titulos = Buscar(usuario, new InternalItemsQuery(usuario)
        {
            PersonIds = [id],
            IncludeItemTypes = Titulos,
            OrderBy = [(ItemSortBy.ProductionYear, SortOrder.Descending)],
            Limit = 40
        }).Select(x => Tarjeta(x, false)).ToList();

        return new JsonResult(new
        {
            id = persona.Id,
            nombre = persona.Name ?? string.Empty,
            titulos
        }, Formato);
    }

    /// <summary>Los ajustes para ese modelo. Nulo o cero: lo decide la app.</summary>
    [HttpGet("Configuracion")]
    public IActionResult Configuracion([FromQuery] string? modelo)
    {
        var suyo = Complemento.Instancia!.Configuration.TvModelos
            .FirstOrDefault(m => m.Modelo.Length > 0 && m.Modelo.Equals(modelo?.Trim(), StringComparison.OrdinalIgnoreCase));
        return Ok(new
        {
            ligero = suyo?.Ligero,
            reservaMb = Math.Clamp(suyo?.ReservaMb ?? 0, 0, 200),
            sinCodecs = suyo?.SinCodecs ?? []
        });
    }

    /// <summary>Guarda cómo es el aparato, uno por modelo. Solo entra lo que está en <see cref="EquipoTv"/>, y recortado.</summary>
    [HttpPost("Equipo")]
    [RequestSizeLimit(16 * 1024)]
    public IActionResult Equipo([FromBody] EquipoTv equipo)
    {
        if (equipo.Limpio() is not { } limpio)
        {
            return BadRequest();
        }

        lock (Cerrojo)
        {
            var equipos = Leer();
            equipos.RemoveAll(e => e.Marca == limpio.Marca && e.Modelo == limpio.Modelo);
            equipos.Insert(0, limpio);
            Directory.CreateDirectory(Path.GetDirectoryName(Archivo)!);
            System.IO.File.WriteAllText(Archivo + ".nuevo", JsonSerializer.Serialize(equipos.Take(MaximoEquipos), Formato));
            System.IO.File.Move(Archivo + ".nuevo", Archivo, true);
        }

        return NoContent();
    }

    [HttpGet("Equipo")]
    [Authorize(Policy = Policies.RequiresElevation)]
    public IActionResult Equipos()
    {
        lock (Cerrojo)
        {
            return new JsonResult(Leer(), Formato);
        }
    }

    private static List<EquipoTv> Leer()
    {
        try
        {
            return System.IO.File.Exists(Archivo) ? JsonSerializer.Deserialize<List<EquipoTv>>(System.IO.File.ReadAllText(Archivo), Formato) ?? [] : [];
        }
        catch (JsonException)
        {
            // Solo es información que los aparatos pueden volver a enviar
            return [];
        }
    }

    private User? Quien()
        => Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) && id != Guid.Empty ? usuarios.GetUserById(id) : null;

    private static InternalItemsQuery Mejores(User usuario, int limite) => new(usuario)
    {
        IncludeItemTypes = Titulos,
        ImageTypes = [ImageType.Primary],
        MinCommunityRating = 1,
        OrderBy = [(ItemSortBy.CommunityRating, SortOrder.Descending), (ItemSortBy.SortName, SortOrder.Ascending)],
        Limit = limite
    };

    private List<BaseItemDto> Buscar(User usuario, InternalItemsQuery consulta)
    {
        consulta.Recursive = true;
        consulta.IsVirtualItem = false;
        consulta.CollapseBoxSetItems = false;
        consulta.DtoOptions = new DtoOptions(false);
        return Fichas(usuario, biblioteca.GetItemList(consulta));
    }

    private List<BaseItemDto> Fichas(User usuario, IReadOnlyList<BaseItem> cosas)
        => [.. fichas.GetBaseItemDtos(
            cosas,
            new DtoOptions(false) { Fields = [ItemFields.Overview, ItemFields.Genres], EnableImages = true, EnableUserData = true, ImageTypeLimit = 1 },
            usuario)];

    private static FilaTv Fila(string id, string titulo, bool ancha, IEnumerable<BaseItemDto> cosas, int minimo)
    {
        var tarjetas = cosas.Select(x => Tarjeta(x, ancha)).ToList();
        return new FilaTv(id, titulo, ancha ? "ancha" : "cartel", tarjetas.Count >= minimo ? tarjetas : []);
    }

    private static TarjetaTv Tarjeta(BaseItemDto x, bool ancha)
    {
        var episodio = x.Type == BaseItemKind.Episode;
        var numero = episodio && x.IndexNumber is { } e && x.ParentIndexNumber is { } t ? (t > 0 ? $"T{t} E{e}" : $"Especial {e}") : string.Empty;
        string[] detalle = episodio
            ? [numero, x.Name ?? string.Empty]
            : [x.CommunityRating > 0 ? FormattableString.Invariant($"★ {x.CommunityRating:0.0}") : string.Empty, x.Type == BaseItemKind.Series ? "Serie" : "Película", x.ProductionYear?.ToString(CultureInfo.InvariantCulture) ?? string.Empty];
        var posicion = x.UserData?.PlaybackPositionTicks ?? 0;
        return new TarjetaTv(
            x.Id,
            x.Type.ToString(),
            (episodio ? x.SeriesName : x.Name) ?? string.Empty,
            string.Join(" · ", detalle.Where(d => d.Length > 0)),
            ancha ? Ancha(x) : Cartel(x),
            x.RunTimeTicks > 0 ? Math.Round(Math.Clamp((double)posicion / x.RunTimeTicks.Value, 0, 1), 3) : 0,
            posicion,
            SerieId: episodio ? x.SeriesId : null,
            Nota: x.CommunityRating > 0 ? Math.Round(x.CommunityRating.Value, 1) : null,
            Anio: x.ProductionYear);
    }

    private static string? Cartel(BaseItemDto x)
        => x.ImageTags?.TryGetValue(ImageType.Primary, out var tag) == true ? Imagen(x.Id, "Primary", tag) : null;

    private static string? Ancha(BaseItemDto x)
        => x.Type == BaseItemKind.Episode && Cartel(x) is { } suya ? suya
            : x.ImageTags?.TryGetValue(ImageType.Thumb, out var tag) == true ? Imagen(x.Id, "Thumb", tag)
            : x.BackdropImageTags?.Length > 0 ? Imagen(x.Id, "Backdrop/0", x.BackdropImageTags[0])
            : x.ParentBackdropItemId is { } padre && x.ParentBackdropImageTags?.Length > 0 ? Imagen(padre, "Backdrop/0", x.ParentBackdropImageTags[0])
            : Cartel(x);

    /// <summary>La app le añade el tamaño que necesita.</summary>
    private static string Imagen(Guid id, string tipo, string tag) => $"Items/{id:N}/Images/{tipo}?tag={tag}&quality=80";

    /// <summary>Lo que se guarda de un aparato. Nada que diga de quién es: ni serie, ni MAC, ni IP, ni red, ni cuenta.</summary>
    public sealed partial record EquipoTv
    {
        public string? Marca { get; init; }

        public string? Modelo { get; init; }

        public string? Android { get; init; }

        public string? WebView { get; init; }

        public string? Procesador { get; init; }

        public int RamMb { get; init; }

        public int MemoriaAppMb { get; init; }

        public string? Resolucion { get; init; }

        public string? Hdr { get; init; }

        public string? Wifi { get; init; }

        public string? App { get; init; }

        public string[]? Codecs { get; init; }

        [GeneratedRegex(@"[^\p{L}\p{N} ._,()/+:@×-]")]
        private static partial Regex Raro();

        /// <summary>Recortado y sin caracteres raros, o null si no dice ni el modelo.</summary>
        internal EquipoTv? Limpio() => Texto(Modelo) is not { Length: > 0 } modelo ? null : new EquipoTv
        {
            Marca = Texto(Marca),
            Modelo = modelo,
            Android = Texto(Android),
            WebView = Texto(WebView),
            Procesador = Texto(Procesador),
            RamMb = Math.Clamp(RamMb, 0, 1_000_000),
            MemoriaAppMb = Math.Clamp(MemoriaAppMb, 0, 1_000_000),
            Resolucion = Texto(Resolucion),
            Hdr = Texto(Hdr),
            Wifi = Texto(Wifi),
            App = Texto(App),
            Codecs = [.. (Codecs ?? []).Take(40).Select(Texto).Where(c => c.Length > 0)]
        };

        private static string Texto(string? t)
        {
            var limpio = Raro().Replace(t ?? string.Empty, string.Empty).Trim();
            return limpio.Length > 80 ? limpio[..80] : limpio;
        }
    }
}
