using System.Collections.Concurrent;
using System.Globalization;
using System.Text;
using System.Text.Json.Nodes;
using MediaBrowser.Common.Configuration;
using MediaBrowser.Common.Plugins;
using MediaBrowser.Controller.Configuration;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.MediaEncoding;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.Configuration;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Session;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.WebUtilities;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Calidad automática en el Chromecast. Se le ofrecen a la vez la imagen original y varias convertidas, y su reproductor
/// cambia solo entre ellas, sin pararse y aunque el móvil esté apagado. Solo se convierte la que pide.
/// </summary>
public sealed class Tele(ITranscodeManager conversiones, ISessionManager sesiones, IServerConfigurationManager ajustes, IPluginManager complementos, ILogger<Tele> logger) : IHostedService
{
    private const int Audio = 200_000;
    private const int MaximoConvertido = 20_000_000;
    private const double Separacion = 0.75;
    private const int TrozosParaCambiar = 3;

    // Con una wifi que va y viene, la tele sube en cuanto mejora y recae: cada cambio es otra conversión y puede pararse.
    // Tras bajar se la deja abajo un rato, y el doble con cada recaída
    private static readonly TimeSpan Reposo = TimeSpan.FromSeconds(40);
    private static readonly TimeSpan ReposoMaximo = TimeSpan.FromMinutes(5);

    // Después de una caída se sube de una en una. La calidad con la que empezó la caída no se vuelve a probar en un buen
    // rato, y el doble con cada fallo: si no, al acabar el reposo la tele saltaba a la más alta y recaía a los segundos
    private static readonly TimeSpan EntreSubidas = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan MismaCaida = TimeSpan.FromSeconds(30);
    private static readonly TimeSpan Descarte = TimeSpan.FromMinutes(5);
    private static readonly TimeSpan DescarteMaximo = TimeSpan.FromMinutes(20);

    // Si lleva este tiempo sin recibir nada, mejor cualquier calidad que ninguna
    private static readonly TimeSpan Atascada = TimeSpan.FromSeconds(15);

    // La tele supone 10 Mb/s hasta que mide; por encima de esto empezaría en una convertida aun con buena conexión
    private const int MaximoAlEmpezar = 9_300_000;

    // La tele descuenta un 20 % al medir, y si mide al conectar y al empezar a la vez solo ve la mitad. Se prefiere empezar
    // en el original: si no cabe, baja sobre la marcha, y subir desde una convertida cuesta mucho más
    private const double MargenAlEmpezar = 0.85;

    private static readonly Guid Tope = Guid.Parse("b7d0c1e4-5a3f-4c58-9e0b-2f6d8a417c33");

    private const string App = "la app";

    // Cada trozo se ve sin el anterior. Sin decírselo, el reproductor de Android solo cambia de calidad si le sobra vídeo
    // guardado, y en una conexión mala se queda parado en la alta
    private const string Sueltos = "#EXT-X-INDEPENDENT-SEGMENTS";

    // Entre 2 y 3 Mb/s Jellyfin no reduce la imagen, y a 4 sí: se vería peor cuanto más alto
    private const int Hasta720 = 3_000_000;

    private static readonly int[] Escalones = [10_000_000, 6_000_000, 4_000_000, 2_500_000, 1_500_000, 700_000];

    // Con estos motivos la imagen no se convierte, solo cambia el envase o el sonido
    private static readonly HashSet<string> SinConvertir = new(StringComparer.OrdinalIgnoreCase)
    {
        "ContainerNotSupported", "DirectPlayError", "StreamCountExceedsLimit", "SecondaryAudioNotSupported", "AudioIsExternal",
        "AudioCodecNotSupported", "AudioChannelsNotSupported", "AudioProfileNotSupported", "AudioSampleRateNotSupported",
        "AudioBitDepthNotSupported", "AudioBitrateNotSupported", "UnknownAudioStreamInfo", "SubtitleCodecNotSupported"
    };

    // Con estos, la tele puede con el original y lo que falta es conexión
    private static readonly HashSet<string> PorConexion = new(StringComparer.OrdinalIgnoreCase) { "ContainerBitrateExceedsLimit", "VideoBitrateNotSupported" };

    private readonly ConcurrentDictionary<string, Emision> _emisiones = new(StringComparer.OrdinalIgnoreCase);

    public Task StartAsync(CancellationToken cancellationToken)
    {
        sesiones.PlaybackProgress += AlAvanzar;
        sesiones.PlaybackStopped += AlParar;
        return Task.CompletedTask;
    }

    public Task StopAsync(CancellationToken cancellationToken)
    {
        sesiones.PlaybackProgress -= AlAvanzar;
        sesiones.PlaybackStopped -= AlParar;
        return Task.CompletedTask;
    }

    public static bool EsTele(HttpRequest pedido)
        => Complemento.Instancia?.Configuration.CalidadEnTele == true
            && pedido.Headers.Authorization.ToString().Contains("Client=\"Chromecast\"", StringComparison.OrdinalIgnoreCase);

    /// <summary>La tele cuenta lo que ha medido (null si la calidad se ha elegido a mano). Se deja margen: el original solo si cabe dos veces.</summary>
    public static (string Cuerpo, long? Medido) Pedido(string cuerpo)
    {
        var raiz = JsonNode.Parse(cuerpo)!.AsObject();
        // El receptor de Jellyfin manda a veces la posición con decimales (325607060.00000006) y el servidor la rechaza:
        // el cambio de audio o de calidad no hacía nada
        if (raiz["StartTimeTicks"] is JsonValue inicio && !inicio.TryGetValue<long>(out _) && inicio.TryGetValue<double>(out var posicion)
            && posicion is >= 0 and < 1e17)
        {
            raiz["StartTimeTicks"] = (long)Math.Round(posicion);
        }

        var medido = Numero(raiz, "MaxStreamingBitrate");
        // Lo que se elige en los ajustes es redondo; lo medido, no
        var fijada = medido is null || medido % 1000 == 0;
        if (!fijada)
        {
            Mitad(raiz, "MaxStreamingBitrate");
            if (raiz["DeviceProfile"] is JsonObject perfil)
            {
                Mitad(perfil, "MaxStreamingBitrate");
                Mitad(perfil, "MaxStaticBitrate");
            }
        }

        return (raiz.ToJsonString(), fijada ? null : medido);
    }

    /// <summary>Apunta lo que va a ver la tele, si hay que convertir la imagen, y devuelve la respuesta para ella.</summary>
    public string Respuesta(string cuerpo, long? medido)
    {
        var fijada = medido is null;
        var raiz = JsonNode.Parse(cuerpo);
        var sesion = (string?)raiz?["PlaySessionId"];
        if (sesion is null || raiz!["MediaSources"] is not JsonArray { Count: > 0 } fuentes || fuentes[0] is not JsonObject fuente
            || (string?)fuente["TranscodingUrl"] is not { } url || !url.Contains("/master.m3u8", StringComparison.OrdinalIgnoreCase)
            || (bool?)fuente["IsInfiniteStream"] == true)
        {
            return cuerpo;
        }

        var datos = QueryHelpers.ParseQuery(url[url.IndexOf('?', StringComparison.Ordinal)..]);
        var motivos = datos.GetValueOrDefault("TranscodeReasons").ToString().Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        var pegados = string.Equals(datos.GetValueOrDefault("SubtitleMethod"), "Encode", StringComparison.OrdinalIgnoreCase);
        if (!int.TryParse(datos.GetValueOrDefault("VideoBitrate"), CultureInfo.InvariantCulture, out var pedido))
        {
            return cuerpo;
        }

        var dispositivo = datos.GetValueOrDefault("DeviceId").ToString();
        var video = (fuente["MediaStreams"] as JsonArray)?.FirstOrDefault(s => (string?)s?["Type"] == "Video") as JsonObject;
        var descartado = motivos.Any(PorConexion.Contains);
        if (!pegados && motivos.All(m => SinConvertir.Contains(m) || PorConexion.Contains(m)))
        {
            // Con la calidad elegida a mano no se toca
            if (!fijada && video is not null && Mezclable(video, datos.GetValueOrDefault("SegmentContainer").ToString()) is { } codec
                && (Numero(video, "BitRate") ?? Numero(fuente, "Bitrate")) is > 0 and < int.MaxValue / 2 and { } imagen)
            {
                int[] todas = [(int)imagen, .. Escalones.Where(e => e <= imagen * Separacion)];
                if (descartado && todas.Length > 1)
                {
                    // Jellyfin ya había descartado el original por la conexión: se le deja copiarlo
                    datos["VideoCodec"] = codec;
                    datos["VideoBitrate"] = (imagen * 2).ToString(CultureInfo.InvariantCulture);
                    datos["TranscodeReasons"] = "ContainerNotSupported";
                    fuente["TranscodingUrl"] = QueryHelpers.AddQueryString(url[..url.IndexOf('?', StringComparison.Ordinal)], datos);
                }

                Apuntar(sesion, dispositivo, todas, codec, medido < imagen * MargenAlEmpezar);
                return descartado && todas.Length > 1 ? raiz.ToJsonString() : cuerpo;
            }

            if (!descartado)
            {
                return cuerpo;
            }
        }

        var calidades = Calidades(pedido, fijada, video, fuente);
        if (calidades.Length < 2)
        {
            return cuerpo;
        }

        Apuntar(sesion, dispositivo, calidades, null, false);

        // Tienen que ser trozos mp4: con ts, el reproductor de la tele (Shaka 4.15) da por distintas las calidades que aún
        // no ha abierto y se queda siempre en la primera. H.264 con AAC lo admiten todas
        var ruta = url[..url.IndexOf('?', StringComparison.Ordinal)];
        foreach (var (clave, valor) in new[] { ("SegmentContainer", "mp4"), ("VideoCodec", "h264"), ("AudioCodec", "aac") })
        {
            datos[clave] = valor;
        }

        fuente["TranscodingUrl"] = QueryHelpers.AddQueryString(ruta, datos);
        fuente["TranscodingContainer"] = "mp4";
        return raiz.ToJsonString();
    }

    /// <summary>
    /// Lo mismo para la app oficial de Android (<see cref="Movil"/>), solo si se convierte la imagen. Su reproductor sí cambia
    /// con trozos ts, así que la respuesta no se toca. <paramref name="limite"/> es lo que cabe en su conexión,
    /// <paramref name="caida"/>, si viene de pararse con el original, y <paramref name="tv"/>, si es Vidazmo TV.
    /// </summary>
    public void ApuntarMovil(string sesion, JsonObject fuente, long limite, bool caida, bool tv = false)
    {
        if ((string?)fuente["TranscodingUrl"] is not { } url || !url.Contains("/master.m3u8?", StringComparison.OrdinalIgnoreCase))
        {
            return;
        }

        var datos = QueryHelpers.ParseQuery(url[url.IndexOf('?', StringComparison.Ordinal)..]);
        var motivos = datos.GetValueOrDefault("TranscodeReasons").ToString().Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
        var subtitulos = datos.GetValueOrDefault("SubtitleMethod").ToString();
        if (!int.TryParse(datos.GetValueOrDefault("VideoBitrate"), CultureInfo.InvariantCulture, out var pedido)
            || subtitulos.Equals("Hls", StringComparison.OrdinalIgnoreCase)
            || (!subtitulos.Equals("Encode", StringComparison.OrdinalIgnoreCase) && motivos.All(SinConvertir.Contains)))
        {
            return;
        }

        var video = (fuente["MediaStreams"] as JsonArray)?.FirstOrDefault(s => (string?)s?["Type"] == "Video") as JsonObject;
        var calidades = Calidades(pedido, false, video, fuente);
        var primera = Array.FindIndex(calidades, c => c + Audio <= limite);
        Apuntar(sesion, datos.GetValueOrDefault("DeviceId").ToString(), calidades, null, false, App, primera < 0 ? calidades.Length - 1 : primera);
        if (!_emisiones.TryGetValue(sesion, out var emision))
        {
            return;
        }

        emision.Reducir = tv;
        if (caida)
        {
            // El reproductor aún recuerda la velocidad de antes y empezaría demasiado alto
            lock (emision)
            {
                emision.Actual = emision.Primera;
                emision.Recibido = emision.Cambio = emision.UltimaBajada = DateTime.UtcNow;
                emision.Espera = Reposo;
                emision.SinSubirHasta = emision.Recibido + Reposo;
            }
        }
    }

    private static int[] Calidades(int pedido, bool fijada, JsonObject? video, JsonObject fuente)
    {
        var original = (video is null ? null : Numero(video, "BitRate")) ?? Numero(fuente, "Bitrate") ?? pedido;
        var tope = fijada ? pedido : (int)Math.Max(pedido, Math.Min(original, MaximoConvertido));
        // Anunciar más de lo que tiene el original solo confunde. Los códecs modernos ocupan la mitad
        tope = (int)Math.Min(tope, Math.Max((string?)video?["Codec"] == "h264" ? original : original * 2, Escalones[^1]));
        return [tope, .. Escalones.Where(e => e <= tope * Separacion)];
    }

    /// <summary>
    /// El códec con el que convertir para poder alternar con el original, o null si no se puede. Tiene que ser el mismo:
    /// la tele no mezcla códecs. Tampoco HDR con imagen convertida, que no lo sería.
    /// </summary>
    private string? Mezclable(JsonObject video, string envase)
    {
        var codec = (string?)video["Codec"];
        if (!envase.Equals("mp4", StringComparison.OrdinalIgnoreCase) || (string?)video["VideoRange"] != "SDR")
        {
            return null;
        }

        var opciones = ajustes.GetConfiguration<EncodingOptions>("encoding");
        return codec == "h264" || (codec == "hevc" && opciones.AllowHevcEncoding && opciones.HardwareAccelerationType != HardwareAccelerationType.none)
            ? codec
            : null;
    }

    private void Apuntar(string sesion, string dispositivo, int[] calidades, string? codec, bool justa, string quien = "la tele", int primera = 0)
    {
        foreach (var vieja in _emisiones.Where(e => e.Value.Dispositivo == dispositivo || e.Value.Visto < DateTime.UtcNow.AddHours(-12)).ToList())
        {
            Olvidar(vieja.Key);
        }

        if (calidades.Length > 1)
        {
            _emisiones[sesion] = new Emision(dispositivo, calidades, codec) { Justa = justa, Quien = quien, Primera = primera };
            logger.LogInformation("Vidazmo: {Quien} puede elegir entre {Numero} calidades, hasta {Tope} b/s{Original}", quien, calidades.Length, calidades[0], codec is null ? string.Empty : " (original)");
        }
    }

    /// <summary>
    /// Falso si la tele quiere subir demasiado pronto, o si está con el original y ya hay demasiadas conversiones. Con el
    /// error, su reproductor aparta esa calidad medio minuto y sigue con las demás. El límite lo pone el complemento Tope, si está.
    /// </summary>
    public bool Cabe(string sesion)
    {
        if (Buscar(sesion) is not var (_, emision, numero))
        {
            return true;
        }

        lock (emision)
        {
            var ahora = DateTime.UtcNow;
            if (numero < emision.Actual && ahora - emision.Recibido < Atascada && !PuedeSubir(emision, numero, ahora))
            {
                return false;
            }
        }

        if (emision.Codec is null || numero == 0 || emision.Actual > 0 || HayHueco(emision.Dispositivo))
        {
            return true;
        }

        logger.LogInformation("Vidazmo: no caben más conversiones; la tele sigue con el original");
        return false;
    }

    /// <summary>Si cabe otra conversión, según el límite del complemento Tope. Sin él, siempre.</summary>
    public bool HayHueco(string dispositivo)
    {
        if (complementos.GetPlugin(Tope)?.Instance is not IHasPluginConfiguration { Configuration: { } configuracion }
            || configuracion.GetType().GetProperty("Conversiones")?.GetValue(configuracion) is not int limite)
        {
            return true;
        }

        return sesiones.Sessions
            .Where(s => s.DeviceId != dispositivo && s.NowPlayingItem is not null && s.TranscodingInfo is { IsVideoDirect: false })
            .Select(s => s.DeviceId).Distinct().Count() < limite;
    }

    /// <summary>Mientras no haya caído ninguna vez, sube como quiera: así llega pronto al original con buena conexión.</summary>
    private static bool PuedeSubir(Emision emision, int numero, DateTime ahora)
        => emision.UltimaBajada == default
            || (ahora >= emision.SinSubirHasta
                && ahora - emision.Cambio >= EntreSubidas
                && numero == emision.Actual - 1
                && ahora >= emision.Descartada[numero]);

    /// <summary>De una sola calidad a varias. Lo demás de la lista (subtítulos, miniaturas) se queda igual.</summary>
    public string Lista(string lista, string sesion)
    {
        if (!_emisiones.TryGetValue(sesion, out var emision))
        {
            return lista;
        }

        var lineas = lista.ReplaceLineEndings("\n").Split('\n');
        var i = Array.FindIndex(lineas, l => l.StartsWith("#EXT-X-STREAM-INF:", StringComparison.Ordinal));
        if (i < 0 || i + 1 >= lineas.Length || !lineas[i + 1].StartsWith("main.m3u8?", StringComparison.Ordinal))
        {
            return lista;
        }

        var consulta = QueryHelpers.ParseQuery(lineas[i + 1]["main.m3u8".Length..]);
        var ficha = string.Join(',', Atributos(lineas[i]["#EXT-X-STREAM-INF:".Length..])
            .Where(a => !a.StartsWith("BANDWIDTH=", StringComparison.Ordinal) && !a.StartsWith("AVERAGE-BANDWIDTH=", StringComparison.Ordinal)));
        var salida = new StringBuilder().AppendJoin('\n', lineas[..i]).Append('\n');
        if (emision.Quien == App && !lista.Contains(Sueltos, StringComparison.Ordinal))
        {
            salida.Append(Sueltos).Append('\n');
        }

        // El reproductor de Android empieza por la primera de la lista
        foreach (var n in Enumerable.Range(0, emision.Calidades.Length).OrderBy(n => n == emision.Primera ? 0 : 1))
        {
            var ancho = (n == 0 && emision.Codec is not null ? Anunciado(emision) : emision.Calidades[n] + Audio).ToString(CultureInfo.InvariantCulture);
            if (n == 0 && emision.Codec is not null)
            {
                salida.Append(CultureInfo.InvariantCulture, $"#EXT-X-STREAM-INF:BANDWIDTH={ancho},AVERAGE-BANDWIDTH={ancho}")
                    .Append(ficha.Length > 0 ? "," + ficha : string.Empty).Append('\n')
                    .Append(lineas[i + 1]).Append('\n');
                continue;
            }

            if (emision.Codec is not null)
            {
                consulta["VideoCodec"] = emision.Codec;
            }

            consulta["VideoBitrate"] = emision.Calidades[n].ToString(CultureInfo.InvariantCulture);
            // Cada calidad es una conversión aparte: el servidor la distingue por la sesión
            consulta["PlaySessionId"] = Nombre(sesion, n);
            // Copiar la imagen original cortaría los trozos en otros sitios y no encajarían
            consulta["AllowVideoStreamCopy"] = "false";
            if (emision.Reducir)
            {
                if (emision.Calidades[n] <= Hasta720)
                {
                    consulta["MaxWidth"] = "1280";
                }
                else
                {
                    consulta.Remove("MaxWidth");
                }
            }

            salida.Append(CultureInfo.InvariantCulture, $"#EXT-X-STREAM-INF:BANDWIDTH={ancho},AVERAGE-BANDWIDTH={ancho}")
                .Append(ficha.Length > 0 ? "," + ficha : string.Empty).Append('\n')
                .Append(QueryHelpers.AddQueryString("main.m3u8", consulta)).Append('\n');
        }

        // Otras calidades que ya viniesen se quitan: son de la misma imagen
        for (var j = i + 2; j < lineas.Length; j++)
        {
            if (lineas[j].StartsWith("#EXT-X-STREAM-INF:", StringComparison.Ordinal))
            {
                j++;
                continue;
            }

            salida.Append(lineas[j]).Append('\n');
        }

        return salida.ToString().TrimEnd('\n') + "\n";
    }

    /// <summary>La tele pide un trozo: al cerrarlo, la conversión ya ha arrancado y ha dejado escrita su cabecera.</summary>
    public IDisposable? Pide(string sesion)
    {
        if (Buscar(sesion) is not var (_, emision, numero))
        {
            return null;
        }

        var arranque = emision.Arranques[numero];
        arranque.Pedido.TrySetResult();
        return arranque;
    }

    /// <summary>
    /// La cabecera de una calidad se pide a la vez que su primer trozo. Suelta, arrancaría otra conversión desde el
    /// principio del vídeo, y la tele tomaría esa espera por mala conexión. Se deja pasar cuando el trozo ya está.
    /// </summary>
    public async Task EsperarTrozo(string sesion, CancellationToken cancelacion)
    {
        if (Buscar(sesion) is not var (_, emision, numero))
        {
            return;
        }

        var arranque = emision.Arranques[numero];
        try
        {
            await arranque.Pedido.Task.WaitAsync(TimeSpan.FromMilliseconds(700), cancelacion).ConfigureAwait(false);
            await arranque.Servido.Task.WaitAsync(TimeSpan.FromSeconds(20), cancelacion).ConfigureAwait(false);
        }
        catch (TimeoutException)
        {
            // La pide sola: que arranque como siempre
        }
    }

    /// <summary>
    /// La tele ha recibido un trozo de esta calidad. Con varios seguidos, las demás conversiones sobran; antes no,
    /// porque a veces vuelve a la anterior y tendría que esperar a que arrancase otra vez.
    /// </summary>
    public async Task Servido(string sesion)
    {
        if (Buscar(sesion) is not var (principal, emision, numero))
        {
            return;
        }

        emision.Visto = DateTime.UtcNow;
        Contar(emision, numero);
        lock (emision)
        {
            emision.Recibido = emision.Visto;
            if (emision.Actual != numero)
            {
                if (emision.Actual >= 0 && numero > emision.Actual)
                {
                    Frenar(emision);
                    Descartar(emision);
                }

                logger.LogInformation("Vidazmo: {Quien} pasa a {Calidad} b/s", emision.Quien, emision.Calidades[numero]);
                emision.Actual = numero;
                emision.Cambio = emision.Recibido;
                emision.Seguidos = 0;
            }

            if (++emision.Seguidos != TrozosParaCambiar)
            {
                return;
            }
        }

        await Parar(principal, emision, numero).ConfigureAwait(false);
        Contar(emision, numero);
    }

    /// <summary>La tele acaba de bajar. Varias bajadas seguidas son la misma caída y no alargan más la espera.</summary>
    private static void Frenar(Emision emision)
    {
        var ahora = emision.Recibido;
        if (ahora >= emision.SinSubirHasta)
        {
            var recae = ahora - emision.SinSubirHasta < ReposoMaximo;
            emision.Espera = recae ? TimeSpan.FromTicks(Math.Min(emision.Espera.Ticks * 2, ReposoMaximo.Ticks)) : Reposo;
        }

        emision.SinSubirHasta = ahora + emision.Espera;
    }

    /// <summary>Aparta la calidad que no ha cabido. Las de paso en la misma caída no: puede que sí quepan.</summary>
    private static void Descartar(Emision emision)
    {
        var ahora = emision.Recibido;
        if (ahora - emision.UltimaBajada > MismaCaida)
        {
            var mala = emision.Actual;
            // Si había aguantado bien un buen rato, no cuenta lo de antes
            var veces = ahora - emision.Cambio > Descarte ? 0 : emision.Fallos[mala];
            emision.Fallos[mala] = veces + 1;
            emision.Descartada[mala] = ahora + TimeSpan.FromTicks(Math.Min(Descarte.Ticks << Math.Min(veces, 4), DescarteMaximo.Ticks));
        }

        emision.UltimaBajada = ahora;
    }

    /// <summary>Al parar una conversión, Jellyfin olvida que hay otra: se le recuerda, para que el panel y Tope la cuenten.</summary>
    private void Contar(Emision emision, int numero)
    {
        var original = numero == 0 && emision.Codec is not null;
        if (sesiones.Sessions.Any(s => s.DeviceId == emision.Dispositivo && s.TranscodingInfo?.IsVideoDirect != original))
        {
            sesiones.ReportTranscodingInfo(emision.Dispositivo, new TranscodingInfo
            {
                Bitrate = emision.Calidades[numero],
                Container = "mp4",
                IsVideoDirect = original,
                VideoCodec = emision.Codec ?? "h264"
            });
        }
    }

    /// <summary>
    /// El original tiene escenas que ocupan más que su media: se anuncia algo mayor para bajar antes de que se pare.
    /// Si al medir la conexión iba justa, más todavía: se empieza en una convertida y solo se sube al original si sobra.
    /// </summary>
    private static int Anunciado(Emision emision)
    {
        var original = emision.Calidades[0];
        return emision.Justa
            ? Math.Max((int)(original * 1.2), MaximoAlEmpezar + 300_000)
            : Math.Max(original + Audio, Math.Min((int)(original * 1.2), MaximoAlEmpezar));
    }

    /// <summary>La conversión que está usando ahora, que es la que conoce Jellyfin; la misma sesión si no hay varias.</summary>
    public string EnUso(string sesion)
        => _emisiones.TryGetValue(sesion, out var emision) && emision.Actual > 0 ? Nombre(sesion, emision.Actual) : sesion;

    private static string Nombre(string sesion, int numero) => numero == 0 ? sesion : $"{sesion}v{numero.ToString(CultureInfo.InvariantCulture)}";

    private (string Principal, Emision Emision, int Numero)? Buscar(string sesion)
    {
        if (_emisiones.TryGetValue(sesion, out var emision))
        {
            return (sesion, emision, 0);
        }

        var corte = sesion.LastIndexOf('v');
        return corte > 0 && _emisiones.TryGetValue(sesion[..corte], out emision)
            && int.TryParse(sesion.AsSpan(corte + 1), CultureInfo.InvariantCulture, out var n) && n > 0 && n < emision.Calidades.Length
            ? (sesion[..corte], emision, n)
            : null;
    }

    private async Task Parar(string principal, Emision emision, int menos)
    {
        for (var n = 0; n < emision.Calidades.Length; n++)
        {
            if (n != menos)
            {
                emision.Arranques[n] = new Arranque();
                await conversiones.KillTranscodingJobs(emision.Dispositivo, Nombre(principal, n), _ => true).ConfigureAwait(false);
            }
        }
    }

    private void AlAvanzar(object? sender, PlaybackProgressEventArgs e)
    {
        // La tele solo da señales de la sesión principal; sin esto, en pausa se perdería la conversión
        if (e.PlaySessionId is { Length: > 0 } sesion && _emisiones.TryGetValue(sesion, out var emision) && emision.Actual > 0)
        {
            emision.Visto = DateTime.UtcNow;
            conversiones.PingTranscodingJob(Nombre(sesion, emision.Actual), e.IsPaused);
        }
    }

    private void AlParar(object? sender, PlaybackStopEventArgs e)
    {
        if (e.PlaySessionId is { Length: > 0 } sesion)
        {
            Olvidar(sesion);
        }
    }

    private void Olvidar(string sesion)
    {
        if (_emisiones.TryRemove(sesion, out var emision))
        {
            _ = Task.Run(async () =>
            {
                try
                {
                    await Parar(sesion, emision, -1).ConfigureAwait(false);
                }
#pragma warning disable CA1031 // Si falla, Jellyfin las para solo al minuto
                catch (Exception e)
#pragma warning restore CA1031
                {
                    logger.LogWarning(e, "Vidazmo: no se han podido parar las conversiones de la tele");
                }
            });
        }
    }

    /// <summary>Separa por comas, sin romper las que van entre comillas.</summary>
    private static IEnumerable<string> Atributos(string texto)
    {
        var (inicio, dentro) = (0, false);
        for (var i = 0; i <= texto.Length; i++)
        {
            if (i == texto.Length || (texto[i] == ',' && !dentro))
            {
                yield return texto[inicio..i];
                inicio = i + 1;
            }
            else if (texto[i] == '"')
            {
                dentro = !dentro;
            }
        }
    }

    internal static long? Numero(JsonObject o, string clave)
        => o.FirstOrDefault(p => p.Key.Equals(clave, StringComparison.OrdinalIgnoreCase)).Value is JsonValue v && v.TryGetValue<long>(out var n) ? n : null;

    private static void Mitad(JsonObject o, string clave)
    {
        var nombre = o.FirstOrDefault(p => p.Key.Equals(clave, StringComparison.OrdinalIgnoreCase)).Key;
        if (nombre is not null && Numero(o, nombre) is { } n)
        {
            o[nombre] = n / 2;
        }
    }

    private sealed class Emision(string dispositivo, int[] calidades, string? codec)
    {
        public int Actual = -1;

        public int Seguidos;

        public DateTime Recibido;

        public DateTime SinSubirHasta;

        public TimeSpan Espera;

        public DateTime Cambio;

        public DateTime UltimaBajada;

        public string Dispositivo { get; } = dispositivo;

        public bool Justa { get; init; }

        public string Quien { get; init; } = "la tele";

        public int Primera { get; init; }

        public bool Reducir { get; set; }

        /// <summary>Si la primera calidad es el original sin convertir, el códec que comparten todas.</summary>
        public string? Codec { get; } = codec;

        public int[] Calidades { get; } = calidades;

        public DateTime[] Descartada { get; } = new DateTime[calidades.Length];

        public int[] Fallos { get; } = new int[calidades.Length];

        public Arranque[] Arranques { get; } = [.. calidades.Select(_ => new Arranque())];

        public DateTime Visto { get; set; } = DateTime.UtcNow;
    }

    private sealed class Arranque : IDisposable
    {
        public TaskCompletionSource Pedido { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

        public TaskCompletionSource Servido { get; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

        public void Dispose() => Servido.TrySetResult();
    }
}

/// <summary>La dirección con la que la tele llega al servidor, para cuando el móvil usa una privada (Tailscale).</summary>
[ApiController]
[Authorize]
[Route("Vidazmo/Tele")]
public class TeleController : ControllerBase
{
    [HttpGet]
    public IActionResult Direccion() => Ok(new Dictionary<string, string> { ["direccion"] = Complemento.Instancia?.Configuration.DireccionTele ?? string.Empty });
}
