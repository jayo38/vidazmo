using System.Net;
using System.Reflection;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Http;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Cambia al vuelo lo que sirve la web de Jellyfin, sin tocar sus archivos. Si algo falla se envía el original.
/// </summary>
public partial class Intermediario(RequestDelegate next, Tele tele, Movil movil, ILogger<Intermediario> logger)
{
    // El rediseño: cada nombre es un .js y un .css
    private static readonly string[] Rediseno = ["inicio", "filas", "bibliotecas", "ficha"];

    private const int MaximoBytes = 20_000_000;

    private static readonly Dictionary<string, byte[]> Archivos = Cargar();
    private static readonly string Version = typeof(Intermediario).Assembly.GetName().Version!.ToString();

    // Los nombres llevan una huella que cambia en cada versión: banner-light.b113d4d1c6c07fcb73f0.png
    [GeneratedRegex(@"/web/(?:favicons/)?(icon-transparent|banner-light|banner-dark|favicon|notificationicon|touchicon\d*)(?:\.[0-9a-f]{8,})?\.(png|ico)$", RegexOptions.IgnoreCase)]
    private static partial Regex Imagen();

    [GeneratedRegex(@"/web/(vidazmo\.(?:js|css)|papelera\.js|mando\.js|actualizar\.js|recargar\.js|usuarios\.js|administrar\.js|perfil\.(?:js|css)|solicitudes\.(?:js|css)|ajustes\.js|buscar\.js|(?:inicio|filas|bibliotecas|ficha)\.(?:js|css))$", RegexOptions.IgnoreCase)]
    private static partial Regex Propio();

    // La página que abre el Chromecast
    [GeneratedRegex(@"/Vidazmo/Receptor/([a-z0-9_.-]+)$", RegexOptions.IgnoreCase)]
    private static partial Regex Receptor();

    // El código que da Google: ocho cifras y letras
    [GeneratedRegex("^[0-9A-F]{8}$")]
    private static partial Regex Codigo();

    [GeneratedRegex(@"/web/(?:index\.html)?$", RegexOptions.IgnoreCase)]
    private static partial Regex Portada();

    [GeneratedRegex(@"/Items/[^/]+/PlaybackInfo$", RegexOptions.IgnoreCase)]
    private static partial Regex Reproducir();

    [GeneratedRegex(@"/Sessions/Playing(?:/Progress)?$", RegexOptions.IgnoreCase)]
    private static partial Regex Aviso();

    [GeneratedRegex(@"/Videos/[^/]+/master\.m3u8$", RegexOptions.IgnoreCase)]
    private static partial Regex Lista();

    [GeneratedRegex(@"/Videos/[^/]+/hls1/[^/]+/(?:-1|\d+)\.[a-z0-9]+$", RegexOptions.IgnoreCase)]
    private static partial Regex Trozo();

    // Lo que no se debe cortar con un reinicio
    [GeneratedRegex(@"/(?:Videos|Audio|LiveTv)/|/(?:Download|File)$|/Vidazmo/Papelera/Restaurar$", RegexOptions.IgnoreCase)]
    private static partial Regex Ocupa();

    [GeneratedRegex(@"/web/manifest\.json$", RegexOptions.IgnoreCase)]
    private static partial Regex Manifiesto();

    [GeneratedRegex(@"/web/config\.json$", RegexOptions.IgnoreCase)]
    private static partial Regex Configuracion();

    // Los textos de cada idioma van en su archivo: es-json.a88be5075063eb0230fe.chunk.js
    [GeneratedRegex(@"/web/[a-z0-9_-]+-json\.[0-9a-f]+\.chunk\.js$", RegexOptions.IgnoreCase)]
    private static partial Regex Textos();

    [GeneratedRegex(@"/Videos/[^/]+/[^/]+/Subtitles/\d+/(?:\d+/)?Stream\.js$", RegexOptions.IgnoreCase)]
    private static partial Regex Subtitulo();

    [GeneratedRegex(@"/System/+Restart/*$", RegexOptions.IgnoreCase)]
    private static partial Regex Reinicio();

    // Redes locales privadas y Tailscale: se permite reiniciar desde casa o por Tailscale, nunca desde internet público
    private static readonly IPNetwork Tailscale = IPNetwork.Parse("100.64.0.0/10");
    private static readonly IPNetwork[] RedesLocales =
    [
        IPNetwork.Parse("10.0.0.0/8"),
        IPNetwork.Parse("172.16.0.0/12"),
        IPNetwork.Parse("192.168.0.0/16"),
        IPNetwork.Parse("fc00::/7"),
        IPNetwork.Parse("fe80::/10")
    ];

    /// <summary>
    /// Solo permite reiniciar desde red local privada o desde Tailscale (además Jellyfin exige administrador).
    /// Se mira quién conecta de verdad, no cabeceras de proxy.
    /// </summary>
    internal static bool PorTailscale(IPAddress? ip)
    {
        if (ip is { IsIPv4MappedToIPv6: true })
        {
            ip = ip.MapToIPv4();
        }

        if (ip is null)
        {
            return false;
        }

        if (IPAddress.IsLoopback(ip) || Tailscale.Contains(ip))
        {
            return true;
        }

        foreach (var red in RedesLocales)
        {
            if (red.Contains(ip))
            {
                return true;
            }
        }

        return false;
    }

    public async Task InvokeAsync(HttpContext context)
    {
        var ruta = context.Request.Path.Value ?? string.Empty;
        if (Reinicio().IsMatch(ruta) && !PorTailscale(context.Connection.RemoteIpAddress))
        {
            logger.LogWarning("Vidazmo: solo se puede reiniciar desde red local o Tailscale");
            context.Response.StatusCode = StatusCodes.Status403Forbidden;
            return;
        }

        if (HttpMethods.IsGet(context.Request.Method) || HttpMethods.IsHead(context.Request.Method))
        {
            var propio = Propio().Match(ruta);
            var imagen = Imagen().Match(ruta);
            var nombre = propio.Success ? propio.Groups[1].Value.ToLowerInvariant()
                : imagen.Success ? $"{imagen.Groups[1].Value}.{imagen.Groups[2].Value}".ToLowerInvariant()
                : null;
            if (Receptor().Match(ruta) is { Success: true } receptor)
            {
                nombre = receptor.Groups[1].Value.Equals("logo.png", StringComparison.OrdinalIgnoreCase) ? "banner-light.png" : "receptor/" + receptor.Groups[1].Value;
            }

            if (nombre is not null && Archivos.TryGetValue(nombre, out var datos))
            {
                await EnviarArchivo(context, nombre, datos).ConfigureAwait(false);
                return;
            }
        }

        if (HttpMethods.IsGet(context.Request.Method))
        {
            Func<string, string>? cambio = Portada().IsMatch(ruta) ? CambiarPortada
                : Manifiesto().IsMatch(ruta) ? CambiarManifiesto
                : Configuracion().IsMatch(ruta) ? CambiarConfiguracion
                : Textos().IsMatch(ruta) ? CambiarTextos
                : Subtitulo().IsMatch(ruta) ? Subtitulos.Unir
                : null;
            if (cambio is not null)
            {
                await Transformar(context, cambio, Textos().IsMatch(ruta)).ConfigureAwait(false);
                return;
            }
        }

        if (HttpMethods.IsPost(context.Request.Method) && Reproducir().IsMatch(ruta) && Tele.EsTele(context.Request))
        {
            await PrepararTele(context).ConfigureAwait(false);
            return;
        }

        if (HttpMethods.IsPost(context.Request.Method) && Reproducir().IsMatch(ruta) && Movil.Es(context.Request))
        {
            Func<string, string> respuesta = r => r;
            await CambiarPedido(context, c =>
            {
                (var cuerpo, respuesta) = movil.Pedido(context.Request, c);
                return cuerpo;
            }).ConfigureAwait(false);
            await Transformar(context, respuesta, false).ConfigureAwait(false);
            return;
        }

        if (HttpMethods.IsPost(context.Request.Method) && Aviso().IsMatch(ruta) && Movil.Es(context.Request))
        {
            await CambiarPedido(context, movil.Aviso).ConfigureAwait(false);
        }

        if (HttpMethods.IsGet(context.Request.Method) && Lista().IsMatch(ruta))
        {
            var sesion = context.Request.Query["PlaySessionId"].ToString();
            await Transformar(context, l => tele.Lista(l, sesion), false).ConfigureAwait(false);
            return;
        }

        if (!Ocupa().IsMatch(ruta))
        {
            await next(context).ConfigureAwait(false);
            return;
        }

        Actualizacion.Empieza();
        try
        {
            if (!Trozo().IsMatch(ruta))
            {
                if (movil.Buscar(context.Request) is { } envio)
                {
                    if (envio.Cortado)
                    {
                        // La app da error y vuelve a pedir el vídeo, ya convertido
                        context.Response.StatusCode = StatusCodes.Status404NotFound;
                        return;
                    }

                    await envio.Enviar(context, next).ConfigureAwait(false);
                    return;
                }

                await next(context).ConfigureAwait(false);
                return;
            }

            var sesion = context.Request.Query["PlaySessionId"].ToString();
            if (!tele.Cabe(sesion))
            {
                context.Response.StatusCode = StatusCodes.Status404NotFound;
                return;
            }

            if (ruta.EndsWith("/-1.mp4", StringComparison.OrdinalIgnoreCase))
            {
                await tele.EsperarTrozo(sesion, context.RequestAborted).ConfigureAwait(false);
                await next(context).ConfigureAwait(false);
                return;
            }

            using (tele.Pide(sesion))
            {
                await next(context).ConfigureAwait(false);
            }

            if (context.Response.StatusCode is StatusCodes.Status200OK or StatusCodes.Status206PartialContent)
            {
                await tele.Servido(sesion).ConfigureAwait(false);
            }
        }
        finally
        {
            Actualizacion.Termina();
        }
    }

    private async Task PrepararTele(HttpContext context)
    {
        long? medido = null;
        using var original = new MemoryStream();
        await context.Request.Body.CopyToAsync(original, context.RequestAborted).ConfigureAwait(false);
        var datos = original.ToArray();
        try
        {
            (var cuerpo, medido) = Tele.Pedido(Encoding.UTF8.GetString(datos));
            datos = Encoding.UTF8.GetBytes(cuerpo);
        }
#pragma warning disable CA1031 // Si no se entiende, se deja como lo ha pedido
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: petición de la tele sin cambios");
        }

        using var nuevo = new MemoryStream(datos);
        context.Request.Body = nuevo;
        context.Request.ContentLength = datos.Length;
        await Transformar(
            context,
            r => tele.Respuesta(r, medido),
            false).ConfigureAwait(false);
    }

    /// <summary>Cambia lo que ha pedido la app antes de que lo lea Jellyfin.</summary>
    private async Task CambiarPedido(HttpContext context, Func<string, string> cambio)
    {
        using var original = new MemoryStream();
        await context.Request.Body.CopyToAsync(original, context.RequestAborted).ConfigureAwait(false);
        var datos = original.ToArray();
        try
        {
            datos = Encoding.UTF8.GetBytes(cambio(Encoding.UTF8.GetString(datos)));
        }
#pragma warning disable CA1031 // Si no se entiende, se deja como lo ha pedido
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: petición de la app sin cambios");
        }

        context.Request.Body = new MemoryStream(datos);
        context.Request.ContentLength = datos.Length;
    }

    internal static string CambiarPortada(string html)
    {
        if (html.Contains("vidazmo.js", StringComparison.Ordinal))
        {
            return html;
        }

        var fin = html.IndexOf("</head>", StringComparison.OrdinalIgnoreCase);
        if (fin < 0)
        {
            return html;
        }

        // Va delante: vidazmo.js lo mira nada más cargar
        var extra = (Complemento.Instancia?.Configuration.ReceptorTele is { } codigo && Codigo().IsMatch(codigo) ? $"<script>window.vidazmoReceptor='{codigo}'</script>" : string.Empty)
            + $"<link rel=\"stylesheet\" href=\"vidazmo.css?v={Version}\"><script src=\"vidazmo.js?v={Version}\"></script><script src=\"papelera.js?v={Version}\"></script><script src=\"mando.js?v={Version}\"></script><script src=\"actualizar.js?v={Version}\"></script><script src=\"recargar.js?v={Version}\"></script><script src=\"usuarios.js?v={Version}\"></script><script src=\"administrar.js?v={Version}\"></script><link rel=\"stylesheet\" href=\"perfil.css?v={Version}\"><script src=\"perfil.js?v={Version}\"></script><link rel=\"stylesheet\" href=\"solicitudes.css?v={Version}\"><script src=\"solicitudes.js?v={Version}\"></script><script src=\"ajustes.js?v={Version}\"></script><script src=\"buscar.js?v={Version}\"></script>"
            + (Complemento.Instancia?.Configuration.InicioPropio == false ? string.Empty : string.Concat(Rediseno.Select(n => $"<link rel=\"stylesheet\" href=\"{n}.css?v={Version}\"><script src=\"{n}.js?v={Version}\"></script>")))
            // Si el mando no llega, la web sigue cargando los demás complementos
            + "<script>window.vidazmoMando=window.vidazmoMando||function(){return Promise.resolve(function(){this.id=this.name=this.type='vidazmo-mando'})}</script>";
        return html.Insert(fin, extra)
            .Replace("<title>Jellyfin</title>", "<title>Vidazmo</title>", StringComparison.Ordinal)
            .Replace("name=\"application-name\" content=\"Jellyfin\"", "name=\"application-name\" content=\"Vidazmo\"", StringComparison.Ordinal);
    }

    private static string CambiarManifiesto(string json) => json
        .Replace("name\": \"Jellyfin\"", "name\": \"Vidazmo\"", StringComparison.Ordinal)
        .Replace("name\":\"Jellyfin\"", "name\":\"Vidazmo\"", StringComparison.Ordinal);

    /// <summary>La web carga los complementos de esta lista y les pasa su reproductor: así el mando no toca archivos de Jellyfin.</summary>
    internal static string CambiarConfiguracion(string json)
    {
        var raiz = JsonNode.Parse(json);
        if (raiz?["plugins"] is not JsonArray complementos)
        {
            return json;
        }

        complementos.Add("vidazmoMando");
        return raiz.ToJsonString();
    }

    private static string CambiarTextos(string js) => js.Replace("Jellyfin", "Vidazmo", StringComparison.Ordinal);

    private static async Task EnviarArchivo(HttpContext context, string nombre, byte[] datos)
    {
        var respuesta = context.Response;
        respuesta.ContentType = Path.GetExtension(nombre) switch
        {
            ".js" => "text/javascript; charset=utf-8",
            ".css" => "text/css; charset=utf-8",
            ".ico" => "image/x-icon",
            ".svg" => "image/svg+xml",
            ".html" => "text/html; charset=utf-8",
            _ => "image/png"
        };
        respuesta.ContentLength = datos.Length;
        respuesta.Headers.CacheControl = nombre.EndsWith(".html", StringComparison.Ordinal) ? "no-cache" : "public, max-age=86400";
        if (HttpMethods.IsGet(context.Request.Method))
        {
            await respuesta.Body.WriteAsync(datos, context.RequestAborted).ConfigureAwait(false);
        }
    }

    private async Task Transformar(HttpContext context, Func<string, string> cambio, bool guardar)
    {
        // Sin comprimir y entero, para poder cambiarlo
        context.Request.Headers.Remove("Accept-Encoding");
        context.Request.Headers.Remove("If-None-Match");
        context.Request.Headers.Remove("If-Modified-Since");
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

        var datos = copia.ToArray();
        if (context.Response.StatusCode == StatusCodes.Status200OK && datos.Length is > 0 and < MaximoBytes
            && string.IsNullOrEmpty(context.Response.Headers.ContentEncoding))
        {
            try
            {
                datos = Encoding.UTF8.GetBytes(cambio(Encoding.UTF8.GetString(datos)));
                if (!context.Response.HasStarted)
                {
                    context.Response.ContentLength = datos.Length;
                    context.Response.Headers.Remove("ETag");
                    context.Response.Headers.Remove("Last-Modified");
                    if (guardar)
                    {
                        context.Response.Headers.CacheControl = "public, max-age=86400";
                    }
                }
            }
#pragma warning disable CA1031 // Pase lo que pase, la web oficial tiene que seguir funcionando
            catch (Exception e)
#pragma warning restore CA1031
            {
                logger.LogWarning(e, "Vidazmo: se envía el original");
            }
        }

        if (datos.Length > 0)
        {
            await salida.WriteAsync(datos, context.RequestAborted).ConfigureAwait(false);
        }
    }

    private static Dictionary<string, byte[]> Cargar()
    {
        var a = Assembly.GetExecutingAssembly();
        return a.GetManifestResourceNames().ToDictionary(n => n, n =>
        {
            using var s = a.GetManifestResourceStream(n)!;
            using var m = new MemoryStream();
            s.CopyTo(m);
            // La página de la tele pide sus archivos con la versión, para no quedarse con los de antes
            return n == "receptor/index.html"
                ? Encoding.UTF8.GetBytes(Encoding.UTF8.GetString(m.ToArray()).Replace("{version}", a.GetName().Version!.ToString(), StringComparison.Ordinal))
                : m.ToArray();
        }, StringComparer.OrdinalIgnoreCase);
    }
}
