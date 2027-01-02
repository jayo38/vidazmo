using System.Globalization;
using System.Net.Http.Json;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Common.Api;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Movies;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;
using Proveedor = MediaBrowser.Model.Entities.MetadataProvider;

namespace Vidazmo.Web;

/// <summary>Lo de un servicio: Radarr (películas) o Sonarr (series).</summary>
public class ServicioMover
{
    public string Url { get; set; } = string.Empty;

    /// <summary>No sale nunca a la web: ver <see cref="Ajustes.Mover"/>.</summary>
    public string Clave { get; set; } = string.Empty;

    /// <summary>Carpeta del botón rápido. Vacía: no sale ese botón.</summary>
    public string Carpeta { get; set; } = string.Empty;

    /// <summary>A dónde manda el botón rápido el anime. Solo series. Vacía: con las demás.</summary>
    public string CarpetaAnime { get; set; } = string.Empty;
}

public class AjustesMover
{
    public bool Activo { get; set; }

    /// <summary>Cómo se llama la carpeta en el botón rápido. Vacío: el nombre de la carpeta.</summary>
    public string Nombre { get; set; } = string.Empty;

    public ServicioMover Radarr { get; set; } = new();

    public ServicioMover Sonarr { get; set; } = new();
}

/// <summary>Lo que manda la pantalla de ajustes. Sin clave (null) se queda la que había.</summary>
public record PedidoServicio(string? Url, string? Clave, string? Carpeta, string? CarpetaAnime);

public record PedidoAjustesMover(bool Activo, string? Nombre, PedidoServicio? Radarr, PedidoServicio? Sonarr);

/// <summary>Sin carpeta (null), a la del botón rápido.</summary>
public record PedidoMover(string? Carpeta);

/// <summary>
/// Mover una película o serie a otra carpeta. Lo hace Radarr o Sonarr, para que sepan dónde está y no la den por borrada:
/// aquí no se toca ningún archivo. Solo administradores; Jellyfin lo comprueba en cada petición.
/// </summary>
[ApiController]
[Authorize(Policy = Policies.RequiresElevation)]
[Route("Vidazmo/Mover")]
public class MoverController(IUserManager usuarios, ILibraryManager biblioteca, ILogger<MoverController> logger) : ControllerBase
{
    private static readonly HttpClient Cliente = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false,
        UseProxy = false,
        ConnectTimeout = TimeSpan.FromSeconds(5)
    })
    {
        Timeout = TimeSpan.FromSeconds(30)
    };

    private static AjustesMover Guardado => Complemento.Instancia!.Configuration.Mover;

    /// <summary>Para el menú de los 3 puntos: qué se puede mover y cómo se llama el botón rápido. No pregunta a Radarr ni a Sonarr.</summary>
    [HttpGet]
    public Task<IActionResult> Botones() => Hacer(() =>
    {
        object De(ServicioMover s) => new
        {
            hay = Guardado.Activo && s.Url.Length > 0 && s.Clave.Length > 0,
            carpeta = s.Carpeta,
            nombre = Corto(s.Carpeta)
        };
        return Task.FromResult<IActionResult>(Ok(new { radarr = De(Guardado.Radarr), sonarr = De(Guardado.Sonarr) }));
    });

    /// <summary>A dónde se puede mover una película o serie, y dónde está.</summary>
    [HttpGet("{id:guid}")]
    public Task<IActionResult> Opciones(Guid id, CancellationToken cancelar) => Hacer(async () =>
    {
        var (cual, servicio, encontrado) = await Buscar(id, cancelar).ConfigureAwait(false);
        var carpetas = await Carpetas(servicio, cancelar).ConfigureAwait(false);
        var actual = Texto(encontrado, "rootFolderPath");
        return Ok(new { titulo = cual.Name, actual, carpetas });
    });

    [HttpPost("{id:guid}")]
    public Task<IActionResult> Mover(Guid id, [FromBody] PedidoMover pedido) => Hacer(async () =>
    {
        // Aunque se cierre la pantalla, lo empezado se termina
        var cancelar = CancellationToken.None;
        var (cual, servicio, encontrado) = await Buscar(id, cancelar).ConfigureAwait(false);
        var carpetas = await Carpetas(servicio, cancelar).ConfigureAwait(false);
        // Solo a una carpeta que ya esté en Radarr o Sonarr, escrita como la tienen ellos
        var pedida = pedido.Carpeta ?? (servicio.CarpetaAnime.Length > 0 && EsAnime(encontrado) ? servicio.CarpetaAnime : servicio.Carpeta);
        var destino = carpetas.FirstOrDefault(c => Misma(c.Ruta, pedida))
            ?? throw new Pega(StatusCodes.Status400BadRequest, "Esa carpeta no está en " + Nombre(servicio));
        var origen = carpetas.FirstOrDefault(c => Misma(c.Ruta, Texto(encontrado, "rootFolderPath")));
        if (origen == destino)
        {
            throw new Pega(StatusCodes.Status409Conflict, "Ya está en esa carpeta");
        }

        if (!destino.Disponible)
        {
            throw new Pega(StatusCodes.Status409Conflict, "Esa carpeta no está disponible ahora. Mira si el disco está conectado");
        }

        var ocupa = Ocupa(encontrado);
        // Con el mismo espacio libre es el mismo disco: no hace falta sitio
        if (destino.Libre is { } libre && libre < ocupa && origen?.Libre != libre)
        {
            throw new Pega(StatusCodes.Status409Conflict, "No cabe en esa carpeta: no queda sitio en el disco");
        }

        var numero = encontrado.GetProperty("id").GetInt32();
        var (ruta, cuerpo) = cual is Movie
            ? ("movie/editor", (object)new { movieIds = new[] { numero }, rootFolderPath = destino.Ruta, moveFiles = true })
            : ("series/editor", new { seriesIds = new[] { numero }, rootFolderPath = destino.Ruta, moveFiles = true });
        await Pedir(servicio, HttpMethod.Put, ruta, cuerpo, cancelar).ConfigureAwait(false);
        logger.LogInformation("Vidazmo: {Titulo} se mueve a {Carpeta}", cual.Name, destino.Ruta);
        return Ok(new { titulo = cual.Name, carpeta = Corto(destino.Ruta) });
    });

    /// <summary>Los ajustes, sin las claves: solo si están puestas.</summary>
    [HttpGet("Ajustes")]
    public Task<IActionResult> Ver(CancellationToken cancelar) => Hacer(async () =>
    {
        var m = Guardado;
        var radarr = Estado(m.Radarr, cancelar);
        var sonarr = Estado(m.Sonarr, cancelar);
        return Ok(new { activo = m.Activo, nombre = m.Nombre, radarr = await radarr.ConfigureAwait(false), sonarr = await sonarr.ConfigureAwait(false) });
    });

    [HttpPost("Ajustes")]
    public Task<IActionResult> Guardar([FromBody] PedidoAjustesMover pedido) => Hacer(() =>
    {
        var nuevo = new AjustesMover
        {
            Activo = pedido.Activo,
            Nombre = (pedido.Nombre ?? string.Empty).Trim(),
            Radarr = Juntar(Guardado.Radarr, pedido.Radarr),
            Sonarr = Juntar(Guardado.Sonarr, pedido.Sonarr)
        };
        if (nuevo.Nombre.Length > 40)
        {
            throw new Pega(StatusCodes.Status400BadRequest, "El nombre del botón es demasiado largo");
        }

        Complemento.Instancia!.Configuration.Mover = nuevo;
        Complemento.Instancia.SaveConfiguration();
        return Task.FromResult<IActionResult>(NoContent());
    });

    private static ServicioMover Juntar(ServicioMover antes, PedidoServicio? pedido)
    {
        if (pedido is null)
        {
            return antes;
        }

        var url = (pedido.Url ?? antes.Url).Trim().TrimEnd('/');
        if (url.Length > 0 && !(Uri.TryCreate(url, UriKind.Absolute, out var u) && (u.Scheme == Uri.UriSchemeHttp || u.Scheme == Uri.UriSchemeHttps)))
        {
            throw new Pega(StatusCodes.Status400BadRequest, "La dirección tiene que empezar por http:// o https://");
        }

        // Con otra dirección hay que volver a poner la clave: si no, se mandaría la guardada a un sitio que no es el suyo
        var clave = pedido.Clave?.Trim() ?? (url == antes.Url ? antes.Clave : string.Empty);
        return new ServicioMover { Url = url, Clave = clave, Carpeta = (pedido.Carpeta ?? antes.Carpeta).Trim(), CarpetaAnime = (pedido.CarpetaAnime ?? antes.CarpetaAnime).Trim() };
    }

    private async Task<object> Estado(ServicioMover servicio, CancellationToken cancelar)
    {
        IReadOnlyList<Carpeta> carpetas = [];
        string? error = null;
        if (servicio.Url.Length > 0)
        {
            try
            {
                carpetas = await Carpetas(servicio, cancelar).ConfigureAwait(false);
            }
            catch (Pega e)
            {
                error = e.Message;
            }
        }

        return new { url = servicio.Url, tieneClave = servicio.Clave.Length > 0, carpeta = servicio.Carpeta, carpetaAnime = servicio.CarpetaAnime, carpetas, error };
    }

    private async Task<(BaseItem Cual, ServicioMover Servicio, JsonElement Encontrado)> Buscar(Guid id, CancellationToken cancelar)
    {
        if (!Guardado.Activo)
        {
            throw new Pega(StatusCodes.Status404NotFound, "Mover está apagado en los ajustes de Vidazmo");
        }

        var cual = biblioteca.GetItemById(id);
        cual = cual switch { Episode e => e.Series, Season s => s.Series, _ => cual };
        var (servicio, proveedor, ruta) = cual switch
        {
            Movie => (Guardado.Radarr, Proveedor.Tmdb, "movie?tmdbId="),
            Series => (Guardado.Sonarr, Proveedor.Tvdb, "series?tvdbId="),
            _ => throw new Pega(StatusCodes.Status404NotFound, "Solo se pueden mover películas y series")
        };
        if (!int.TryParse(cual.GetProviderId(proveedor), NumberStyles.None, CultureInfo.InvariantCulture, out var numero))
        {
            throw new Pega(StatusCodes.Status404NotFound, "Jellyfin no sabe qué título es. Corrige sus datos y prueba otra vez");
        }

        var lista = await Pedir(servicio, HttpMethod.Get, ruta + numero.ToString(CultureInfo.InvariantCulture), null, cancelar).ConfigureAwait(false);
        return lista.ValueKind == JsonValueKind.Array && lista.GetArrayLength() == 1
            ? (cual, servicio, lista[0])
            : throw new Pega(StatusCodes.Status404NotFound, "No está en " + Nombre(servicio));
    }

    private async Task<IReadOnlyList<Carpeta>> Carpetas(ServicioMover servicio, CancellationToken cancelar)
        => [.. (await Pedir(servicio, HttpMethod.Get, "rootfolder", null, cancelar).ConfigureAwait(false)).EnumerateArray()
            .Select(c => new Carpeta(Texto(c, "path"), Numero(c, "freeSpace"), !c.TryGetProperty("accessible", out var a) || a.GetBoolean()))];

    private async Task<JsonElement> Pedir(ServicioMover servicio, HttpMethod metodo, string ruta, object? cuerpo, CancellationToken cancelar)
    {
        var quien = Nombre(servicio);
        if (servicio.Url.Length == 0 || servicio.Clave.Length == 0)
        {
            throw new Pega(StatusCodes.Status503ServiceUnavailable, $"Falta la dirección o la clave de {quien}");
        }

        try
        {
            // Como texto: así va con el tamaño puesto, y no por trozos
            using var pedido = new HttpRequestMessage(metodo, servicio.Url + "/api/v3/" + ruta)
            {
                Content = cuerpo is null ? null : new StringContent(JsonSerializer.Serialize(cuerpo), Encoding.UTF8, "application/json")
            };
            pedido.Headers.TryAddWithoutValidation("X-Api-Key", servicio.Clave);
            using var respuesta = await Cliente.SendAsync(pedido, cancelar).ConfigureAwait(false);
            if (!respuesta.IsSuccessStatusCode)
            {
                logger.LogWarning("Vidazmo: {Servicio} responde {Codigo}", quien, (int)respuesta.StatusCode);
                throw new Pega(StatusCodes.Status502BadGateway, (int)respuesta.StatusCode is 401 or 403 ? $"La clave de {quien} no vale" : $"{quien} no ha podido hacerlo");
            }

            return await respuesta.Content.ReadFromJsonAsync<JsonElement>(cancelar).ConfigureAwait(false);
        }
        catch (Exception e) when (e is HttpRequestException or JsonException || (e is TaskCanceledException && !cancelar.IsCancellationRequested))
        {
            logger.LogWarning(e, "Vidazmo: {Servicio} no responde", quien);
            throw new Pega(StatusCodes.Status503ServiceUnavailable, $"{quien} no responde. Prueba en un rato");
        }
    }

    private async Task<IActionResult> Hacer(Func<Task<IActionResult>> cosa)
    {
        // Las claves de API pasan por administradores: se quedan fuera, aquí hace falta una persona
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

    private static string Nombre(ServicioMover servicio) => servicio == Guardado.Sonarr ? "Sonarr" : "Radarr";

    private static string Texto(JsonElement e, string campo) => e.TryGetProperty(campo, out var v) ? v.GetString() ?? string.Empty : string.Empty;

    private static long? Numero(JsonElement e, string campo) => e.TryGetProperty(campo, out var v) && v.ValueKind == JsonValueKind.Number ? v.GetInt64() : null;

    // Radarr lo da suelto; Sonarr, dentro de sus números
    private static long Ocupa(JsonElement e) => Numero(e, "sizeOnDisk") ?? (e.TryGetProperty("statistics", out var s) ? Numero(s, "sizeOnDisk") : null) ?? 0;

    // Por el tipo de serie o por el género: el tipo lo elige quien la añade y a veces se queda en el normal
    private static bool EsAnime(JsonElement e) => Texto(e, "seriesType") == "anime"
        || (e.TryGetProperty("genres", out var g) && g.ValueKind == JsonValueKind.Array && g.EnumerateArray().Any(x => x.GetString() == "Anime"));

    private static bool Misma(string una, string? otra) => !string.IsNullOrEmpty(otra) && una.TrimEnd('/', '\\') == otra.TrimEnd('/', '\\');

    /// <summary>El nombre que se enseña de una carpeta: el puesto en los ajustes si es la rápida, o el suyo.</summary>
    private static string Corto(string ruta) => Guardado.Nombre.Length > 0 && (Misma(ruta, Guardado.Radarr.Carpeta) || Misma(ruta, Guardado.Sonarr.Carpeta) || Misma(ruta, Guardado.Sonarr.CarpetaAnime))
        ? Guardado.Nombre
        : ruta.TrimEnd('/', '\\').Split('/', '\\')[^1];

    private static ObjectResult Error(int codigo, string texto)
        => new(new Dictionary<string, string> { ["error"] = texto }) { StatusCode = codigo };

    public record Carpeta(
        [property: JsonPropertyName("ruta")] string Ruta,
        [property: JsonPropertyName("libre")] long? Libre,
        [property: JsonPropertyName("disponible")] bool Disponible);

    private sealed class Pega(int codigo, string texto) : Exception(texto)
    {
        public int Codigo => codigo;
    }
}
