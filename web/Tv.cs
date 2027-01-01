using System.Text.Json;
using System.Text.RegularExpressions;
using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Common.Api;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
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
    string? Sinopsis = null);

public sealed record FilaTv(string Id, string Titulo, string Forma, IReadOnlyList<TarjetaTv> Cosas);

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

    /// <summary>La pantalla de inicio entera: la destacada y las filas, ya ordenadas y con sus textos.</summary>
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
        var mejores = Buscar(usuario, Mejores(usuario, 12)).Where(x => x.CommunityRating > 0).ToList();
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

        // La misma elección que web/filas.js: sin ver, con fondo y sinopsis, y a ser posible que no encabece el Top 10
        var candidatas = porque.Concat(mejores)
            .Where(x => x.UserData?.Played != true && x.BackdropImageTags?.Length > 0 && !string.IsNullOrWhiteSpace(x.Overview))
            .ToList();
        var destacada = candidatas.Find(x => !mejores.Take(3).Any(m => m.Id == x.Id)) ?? candidatas.FirstOrDefault();

        List<FilaTv> filas =
        [
            Fila("viendo", "Seguir viendo", true, viendo, 1),
            Fila("siguientes", "A continuación", true, siguientes, 1)
        ];
        foreach (var vista in vistas.GetUserViews(new UserViewQuery { User = usuario })
            .Where(v => v is ICollectionFolder { CollectionType: CollectionType.movies or CollectionType.tvshows or null }))
        {
            var nuevos = vistas.GetLatestItems(
                new LatestItemsQuery { User = usuario, ParentId = vista.Id, Limit = MaximoFila, IncludeItemTypes = [], GroupItems = true },
                new DtoOptions(false));
            // De un grupo de capítulos se enseña la serie
            filas.Add(Fila("nuevo-" + vista.Id.ToString("N"), "Nuevo en " + vista.Name, false, Fichas(usuario, [.. nuevos
                .Select(g => g.Item1 ?? g.Item2.FirstOrDefault())
                .Select(x => x is MediaBrowser.Controller.Entities.TV.Episode e ? e.Series : x)
                .OfType<BaseItem>()
                .DistinctBy(x => x.Id)]), 1));
        }

        filas.Add(Fila("top", "Top 10 de tu servidor", false, mejores.Take(10), MinimoFila));
        if (visto is not null)
        {
            filas.Add(Fila("porque", "Porque viste " + visto.Name, false, porque, MinimoFila));
        }

        // Con sus opciones: Jellyfin escribe los nombres en mayúscula
        return new JsonResult(new
        {
            destacada = destacada is null ? null : Tarjeta(destacada, true) with
            {
                Imagen = Imagen(destacada.Id, "Backdrop/0", destacada.BackdropImageTags[0]),
                Logo = destacada.ImageTags?.TryGetValue(ImageType.Logo, out var logo) == true ? Imagen(destacada.Id, "Logo", logo) : null,
                Sinopsis = destacada.Overview
            },
            filas = filas.Where(f => f.Cosas.Count > 0)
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
            : [x.CommunityRating > 0 ? FormattableString.Invariant($"★ {x.CommunityRating:0.0}") : string.Empty, x.Type == BaseItemKind.Series ? "Serie" : "Película", x.ProductionYear?.ToString(System.Globalization.CultureInfo.InvariantCulture) ?? string.Empty];
        var posicion = x.UserData?.PlaybackPositionTicks ?? 0;
        return new TarjetaTv(
            x.Id,
            x.Type.ToString(),
            (episodio ? x.SeriesName : x.Name) ?? string.Empty,
            string.Join(" · ", detalle.Where(d => d.Length > 0)),
            ancha ? Ancha(x) : Cartel(x),
            x.RunTimeTicks > 0 ? Math.Round(Math.Clamp((double)posicion / x.RunTimeTicks.Value, 0, 1), 3) : 0,
            posicion);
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
