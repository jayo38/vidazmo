using System.Collections.Concurrent;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Jellyfin.Data.Enums;
using MediaBrowser.Common.Net;
using MediaBrowser.Controller.Configuration;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Audio;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// El móvil le da a la tele un pase en vez de su sesión. Solo vale para lo que se ha mandado a la tele, y caduca al
/// acabar. La sesión de verdad no sale del servidor: aquí se cambia una cosa por la otra en cada petición.
/// </summary>
public sealed partial class Pases(ILibraryManager biblioteca)
{
    public const string Marca = "vidazmo-pase-";

    // Al cambiar de idioma o de capítulo la tele para y vuelve a empezar: no se retira en el acto
    private static readonly TimeSpan AlAcabar = TimeSpan.FromMinutes(2);
    private static readonly TimeSpan SinUso = TimeSpan.FromMinutes(30);
    private static readonly TimeSpan EnPausa = TimeSpan.FromHours(3);

    private readonly ConcurrentDictionary<string, Pase> _pases = new(StringComparer.Ordinal);

    [GeneratedRegex("^/Items/(?<id>[0-9a-f-]{32,36})$", RegexOptions.IgnoreCase)]
    private static partial Regex Ficha();

    [GeneratedRegex("^/Items/(?<id>[0-9a-f-]{32,36})/PlaybackInfo$", RegexOptions.IgnoreCase)]
    private static partial Regex Abrir();

    [GeneratedRegex("^/(?:Videos|Audio)/(?<id>[0-9a-f-]{32,36})/.+$", RegexOptions.IgnoreCase)]
    private static partial Regex Imagen();

    [GeneratedRegex("^/Shows/(?<id>[0-9a-f-]{32,36})/Episodes$", RegexOptions.IgnoreCase)]
    private static partial Regex Capitulos();

    [GeneratedRegex("^/(?:Items|Songs|Albums|Artists|Playlists)/(?<id>[0-9a-f-]{32,36})/InstantMix$", RegexOptions.IgnoreCase)]
    private static partial Regex Mezcla();

    // Dónde están la intro y los créditos
    [GeneratedRegex("^/MediaSegments/(?<id>[0-9a-f-]{32,36})$", RegexOptions.IgnoreCase)]
    private static partial Regex Trozos();

    [GeneratedRegex("^/Sessions/Playing(?<que>/Progress|/Stopped|/Ping)?$", RegexOptions.IgnoreCase)]
    private static partial Regex Aviso();

    /// <summary>Da un pase nuevo, o añade cosas al que ya tiene la tele. El anterior deja de valer.</summary>
    public string Dar(string sesion, Guid usuario, IEnumerable<Guid> ids, string? anterior, bool sumar)
    {
        Limpiar();
        var viejo = anterior is not null && _pases.TryGetValue(anterior, out var v) && v.Usuario == usuario ? v : null;
        if (sumar && viejo is not null)
        {
            Permitir(viejo, ids);
            viejo.Sesion = sesion;
            viejo.Usado = DateTime.UtcNow;
            return anterior!;
        }

        var nuevo = new Pase(usuario) { Sesion = sesion };
        Permitir(nuevo, ids);
        if (viejo is not null)
        {
            // La tele avisa de por dónde se quedó lo anterior cuando ya tiene el pase nuevo
            foreach (var id in viejo.Vale.Keys)
            {
                nuevo.Antes.TryAdd(id, 0);
            }

            _pases.TryRemove(anterior!, out _);
        }

        var nombre = Marca + Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
        _pases[nombre] = nuevo;
        return nombre;
    }

    public Pase? Buscar(string nombre)
    {
        if (!_pases.TryGetValue(nombre, out var pase))
        {
            return null;
        }

        if (Caducado(pase))
        {
            _pases.TryRemove(nombre, out _);
            return null;
        }

        return pase;
    }

    /// <summary>Lo único que puede pedir la tele. Lo que no esté aquí, no.</summary>
    public static bool Permitido(Pase pase, HttpRequest pedido, string ruta, JsonObject? cuerpo)
    {
        var leer = HttpMethods.IsGet(pedido.Method) || HttpMethods.IsHead(pedido.Method);
        if (leer)
        {
            return Vale(pase, Ficha().Match(ruta)) || Vale(pase, Imagen().Match(ruta)) || Vale(pase, Mezcla().Match(ruta)) || Vale(pase, Trozos().Match(ruta))
                || (Capitulos().Match(ruta) is { Success: true } c && Guid.TryParse(c.Groups["id"].Value, out var serie) && pase.Series.ContainsKey(serie))
                || Es(ruta, "/Playback/BitrateTest") || Es(ruta, "/Users/Me") || (Es(ruta, "/Items") && Busqueda(pase, pedido.Query));
        }

        if (HttpMethods.IsDelete(pedido.Method))
        {
            return Es(ruta, "/Videos/ActiveEncodings");
        }

        if (!HttpMethods.IsPost(pedido.Method))
        {
            return false;
        }

        if (Aviso().Match(ruta) is { Success: true } aviso)
        {
            if (Es(aviso.Groups["que"].Value, "/Ping"))
            {
                return true;
            }

            return Id(cuerpo, "ItemId") is { } id
                && (pase.Vale.ContainsKey(id) || (Es(aviso.Groups["que"].Value, "/Stopped") && pase.Antes.ContainsKey(id)));
        }

        return Vale(pase, Abrir().Match(ruta)) || Es(ruta, "/Sessions/Capabilities/Full")
            || (Es(ruta, "/LiveStreams/Open") && Guid.TryParse(pedido.Query["itemId"], out var canal) && pase.Vale.ContainsKey(canal));
    }

    /// <summary>Apunta por dónde va, para saber cuándo retirarlo.</summary>
    public static void Usar(Pase pase, string ruta, JsonObject? cuerpo)
    {
        pase.Usado = DateTime.UtcNow;
        if (Aviso().Match(ruta) is not { Success: true } aviso || Id(cuerpo, "ItemId") is not { } id || !pase.Vale.ContainsKey(id))
        {
            return;
        }

        if (Es(aviso.Groups["que"].Value, "/Stopped"))
        {
            pase.Fin = DateTime.UtcNow + AlAcabar;
            return;
        }

        pase.Fin = null;
        pase.Pausa = (cuerpo?.FirstOrDefault(p => Es(p.Key, "IsPaused")).Value as JsonValue)?.TryGetValue<bool>(out var b) == true && b;
    }

    /// <summary>Lo que sale de una lista permitida también se puede ver: los capítulos que siguen, las canciones de un disco…</summary>
    public static void Sumar(Pase pase, string respuesta)
    {
        if (JsonNode.Parse(respuesta)?["Items"] is JsonArray lista)
        {
            foreach (var cosa in lista)
            {
                if (cosa is JsonObject o && Id(o, "Id") is { } id)
                {
                    pase.Vale.TryAdd(id, 0);
                }
            }
        }
    }

    public static bool EsLista(string ruta) => Es(ruta, "/Items") || Capitulos().IsMatch(ruta) || Mezcla().IsMatch(ruta);

    private static bool Busqueda(Pase pase, IQueryCollection datos)
    {
        var alguno = false;
        foreach (var clave in new[] { "ids", "parentId", "artistIds" })
        {
            foreach (var trozo in datos[clave].SelectMany(v => (v ?? string.Empty).Split([',', '|'])))
            {
                if (!Guid.TryParse(trozo, out var id) || !pase.Vale.ContainsKey(id))
                {
                    return false;
                }

                alguno = true;
            }
        }

        foreach (var genero in datos["genres"])
        {
            if (genero is null || !pase.Generos.ContainsKey(genero))
            {
                return false;
            }

            alguno = true;
        }

        return alguno;
    }

    private void Permitir(Pase pase, IEnumerable<Guid> ids)
    {
        foreach (var id in ids)
        {
            // Solo lo que esa persona puede ver
            if (biblioteca.GetItemById<BaseItem>(id, pase.Usuario) is not { } cosa)
            {
                continue;
            }

            pase.Vale.TryAdd(id, 0);
            if (cosa is Episode { SeriesId: var serie } && serie != Guid.Empty)
            {
                pase.Series.TryAdd(serie, 0);
            }
            else if (cosa is MusicGenre)
            {
                pase.Generos.TryAdd(cosa.Name, 0);
            }
        }
    }

    private void Limpiar()
    {
        foreach (var (nombre, pase) in _pases)
        {
            if (Caducado(pase))
            {
                _pases.TryRemove(nombre, out _);
            }
        }
    }

    private static bool Caducado(Pase pase)
        => pase.Fin < DateTime.UtcNow || DateTime.UtcNow - pase.Usado > (pase.Pausa ? EnPausa : SinUso);

    private static bool Es(string a, string b) => a.Equals(b, StringComparison.OrdinalIgnoreCase);

    private static bool Vale(Pase pase, Match m) => m.Success && Guid.TryParse(m.Groups["id"].Value, out var id) && pase.Vale.ContainsKey(id);

    private static Guid? Id(JsonObject? o, string clave)
        => o?.FirstOrDefault(p => Es(p.Key, clave)).Value is JsonValue v && v.TryGetValue<string>(out var s) && Guid.TryParse(s, out var id) ? id : null;

    public sealed class Pase(Guid usuario)
    {
        public Guid Usuario { get; } = usuario;

        public required string Sesion { get; set; }

        public ConcurrentDictionary<Guid, byte> Vale { get; } = new();

        public ConcurrentDictionary<Guid, byte> Antes { get; } = new();

        public ConcurrentDictionary<Guid, byte> Series { get; } = new();

        public ConcurrentDictionary<string, byte> Generos { get; } = new(StringComparer.OrdinalIgnoreCase);

        public DateTime Usado { get; set; } = DateTime.UtcNow;

        public DateTime? Fin { get; set; }

        public bool Pausa { get; set; }
    }
}

/// <summary>Va por delante de todo: cambia el pase por la sesión al entrar, y al revés al salir.</summary>
public partial class Portero(RequestDelegate next, Pases pases, IServerConfigurationManager ajustes, ILogger<Portero> logger)
{
    private const int MaximoCuerpo = 1_000_000;

    [GeneratedRegex(Pases.Marca + "[0-9a-f]{64}")]
    private static partial Regex Nombre();

    public async Task InvokeAsync(HttpContext context)
    {
        var pedido = context.Request;
        var nombre = Buscar(pedido);
        if (nombre is null)
        {
            await next(context).ConfigureAwait(false);
            return;
        }

        var ruta = pedido.Path.Value ?? string.Empty;
        var raiz = ajustes.GetNetworkConfiguration().BaseUrl;
        if (raiz is { Length: > 1 } && ruta.StartsWith(raiz + "/", StringComparison.OrdinalIgnoreCase))
        {
            ruta = ruta[raiz.Length..];
        }

        // Al preguntar antes de una petición, el navegador de la tele no manda la clave: aquí solo llegan las de verdad
        var pase = pases.Buscar(nombre);
        if (pase is null)
        {
            Negar(context, StatusCodes.Status401Unauthorized);
            return;
        }

        var cuerpo = HttpMethods.IsPost(pedido.Method) && ruta.StartsWith("/Sessions/Playing", StringComparison.OrdinalIgnoreCase)
            ? await Leer(context).ConfigureAwait(false) : null;
        if (!Pases.Permitido(pase, pedido, ruta, cuerpo))
        {
            if (HttpMethods.IsGet(pedido.Method) && ruta.Equals("/Items", StringComparison.OrdinalIgnoreCase))
            {
                // En reposo, la tele pide una portada cualquiera de fondo: se queda sin ella
                Permitir(context);
                context.Response.ContentType = "application/json; charset=utf-8";
                await context.Response.WriteAsync("{\"Items\":[],\"TotalRecordCount\":0,\"StartIndex\":0}", context.RequestAborted).ConfigureAwait(false);
                return;
            }

            logger.LogWarning("Vidazmo: el pase de la tele no vale para {Metodo} {Ruta}", pedido.Method, ruta.ReplaceLineEndings(string.Empty));
            Negar(context, StatusCodes.Status403Forbidden);
            return;
        }

        Pases.Usar(pase, ruta, cuerpo);
        foreach (var cabecera in new[] { "Authorization", "X-Emby-Authorization", "X-Emby-Token", "X-MediaBrowser-Token" })
        {
            if (pedido.Headers.TryGetValue(cabecera, out var valor))
            {
                pedido.Headers[cabecera] = valor.ToString().Replace(nombre, pase.Sesion, StringComparison.Ordinal);
            }
        }

        if (pedido.QueryString.HasValue)
        {
            pedido.QueryString = new QueryString(pedido.QueryString.Value!.Replace(nombre, pase.Sesion, StringComparison.Ordinal));
        }

        var lista = Pases.EsLista(ruta);
        if (!lista && !ruta.EndsWith(".m3u8", StringComparison.OrdinalIgnoreCase) && !ruta.EndsWith("/PlaybackInfo", StringComparison.OrdinalIgnoreCase)
            && !ruta.Equals("/LiveStreams/Open", StringComparison.OrdinalIgnoreCase) && !ruta.Equals("/Users/Me", StringComparison.OrdinalIgnoreCase)
            && !ruta.StartsWith("/Items/", StringComparison.OrdinalIgnoreCase))
        {
            await next(context).ConfigureAwait(false);
            return;
        }

        await Responder(context, texto =>
        {
            if (lista)
            {
                Pases.Sumar(pase, texto);
            }

            return texto.Replace(pase.Sesion, nombre, StringComparison.Ordinal);
        }).ConfigureAwait(false);
    }

    private static string? Buscar(HttpRequest pedido)
    {
        foreach (var texto in new[] { pedido.Headers.Authorization.ToString(), pedido.QueryString.Value, pedido.Headers["X-Emby-Authorization"].ToString(), pedido.Headers["X-Emby-Token"].ToString(), pedido.Headers["X-MediaBrowser-Token"].ToString() })
        {
            if (texto is not null && texto.Contains(Pases.Marca, StringComparison.Ordinal) && Nombre().Match(texto) is { Success: true } m)
            {
                return m.Value;
            }
        }

        return null;
    }

    private static async Task<JsonObject?> Leer(HttpContext context)
    {
        var pedido = context.Request;
        if (pedido.ContentLength > MaximoCuerpo)
        {
            return null;
        }

        var copia = new MemoryStream();
        context.Response.RegisterForDispose(copia);
        await pedido.Body.CopyToAsync(copia, context.RequestAborted).ConfigureAwait(false);
        copia.Position = 0;
        pedido.Body = copia;
        try
        {
            return copia.Length is > 0 and < MaximoCuerpo ? JsonNode.Parse(copia.ToArray()) as JsonObject : null;
        }
        catch (System.Text.Json.JsonException)
        {
            return null;
        }
    }

    private async Task Responder(HttpContext context, Func<string, string> cambio)
    {
        context.Request.Headers.Remove("Accept-Encoding");
        context.Request.Headers.Remove("Range");
        var salida = context.Response.Body;
        using var copia = new MemoryStream();
        context.Response.Body = copia;
        try
        {
            await next(context).ConfigureAwait(false);
        }
        finally
        {
            context.Response.Body = salida;
        }

        // Aquí, si algo falla, no se envía el original: llevaría la sesión
        var datos = copia.Length == 0 ? [] : Encoding.UTF8.GetBytes(cambio(Encoding.UTF8.GetString(copia.ToArray())));
        if (datos.Length > 0)
        {
            context.Response.ContentLength = datos.Length;
            await salida.WriteAsync(datos, context.RequestAborted).ConfigureAwait(false);
        }
    }

    // Jellyfin aún no ha puesto sus cabeceras, y sin ellas la tele no podría ni leer la respuesta
    private static void Permitir(HttpContext context) => context.Response.Headers.AccessControlAllowOrigin = "*";

    private static void Negar(HttpContext context, int codigo)
    {
        Permitir(context);
        context.Response.StatusCode = codigo;
    }
}

[ApiController]
[Authorize]
[Route("Vidazmo/Tele/Pase")]
public class PasesController(Pases pases) : ControllerBase
{
    public record Peticion(string[]? Ids, string? Anterior, bool Sumar);

    [HttpPost]
    public IActionResult Dar([FromBody] Peticion peticion)
    {
        var sesion = User.FindFirst("Jellyfin-Token")?.Value;
        if (string.IsNullOrEmpty(sesion) || !Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var usuario) || usuario == Guid.Empty)
        {
            return Forbid();
        }

        var ids = (peticion.Ids ?? []).Select(i => Guid.TryParse(i, out var id) ? id : Guid.Empty).Where(i => i != Guid.Empty);
        Response.Headers.CacheControl = "no-store";
        return Ok(new Dictionary<string, string> { ["pase"] = pases.Dar(sesion, usuario, ids, peticion.Anterior, peticion.Sumar) });
    }
}
