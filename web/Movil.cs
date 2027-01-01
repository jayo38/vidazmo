using System.Collections.Concurrent;
using System.Net;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using Microsoft.AspNetCore.Http;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Calidad automática en la app oficial de Jellyfin para Android. Si el servidor convierte, se le ofrecen varias calidades,
/// como a la tele. Si ve el original y no llega a tiempo, se corta el envío: la app vuelve a pedir el vídeo ella sola y
/// entonces se le da convertido. Vidazmo TV va igual, pero dice de verdad lo que da su conexión.
/// </summary>
public sealed partial class Movil(Tele tele, ISessionManager sesiones, IUserManager usuarios, ILogger<Movil> logger) : IHostedService
{
    private const int Minimo = 700_000;
    private const double Margen = 0.7;
    private const long SinDato = 2_500_000;

    // Desde aquí es "sin límite", no una calidad elegida: en casa la web pone 140 Mb/s
    private const long SinLimite = 120_000_000;

    private static readonly TimeSpan Muestra = TimeSpan.FromSeconds(1);

    // Una parada suelta tiene que durar esto; la segunda en poco rato, menos
    private static readonly TimeSpan Parada = TimeSpan.FromSeconds(6);
    private static readonly TimeSpan ParadaSeguida = TimeSpan.FromSeconds(2);
    private static readonly TimeSpan Seguidas = TimeSpan.FromMinutes(2);

    // La app guarda unos 50 s de vídeo. Se calcula lo que le queda con lo enviado y lo visto; por el camino siempre hay
    // unos MB que aún no le han llegado, así que nunca sale cero
    private const double Llena = 60;
    private const double Vacia = 25;

    // El cálculo usa lo que ocupa el vídeo de media: pasado un rato se desvía, y hace falta otra señal
    private static readonly TimeSpan Fiable = TimeSpan.FromMinutes(3);

    // Cuánto dura lo aprendido: para el mismo vídeo (al cambiar de audio se vuelve a pedir) y para los demás
    private static readonly TimeSpan MismoVideo = TimeSpan.FromHours(4);
    private static readonly TimeSpan OtroVideo = TimeSpan.FromMinutes(10);

    private readonly ConcurrentDictionary<string, Envio> _envios = new(StringComparer.OrdinalIgnoreCase);
    private readonly ConcurrentDictionary<string, Rebaja> _rebajas = new(StringComparer.OrdinalIgnoreCase);
    private CancellationTokenSource? _fin;

    [GeneratedRegex(@"\b(Client|Version|DeviceId)=""([^""]*)""", RegexOptions.IgnoreCase)]
    private static partial Regex Dato();

    [GeneratedRegex(@"/Items/([^/]+)/PlaybackInfo$", RegexOptions.IgnoreCase)]
    private static partial Regex Video();

    public Task StartAsync(CancellationToken cancellationToken)
    {
        _fin = new CancellationTokenSource();
        sesiones.PlaybackStart += AlAvanzar;
        sesiones.PlaybackProgress += AlAvanzar;
        sesiones.PlaybackStopped += AlParar;
        _ = Vigilar(_fin.Token);
        return Task.CompletedTask;
    }

    public Task StopAsync(CancellationToken cancellationToken)
    {
        sesiones.PlaybackStart -= AlAvanzar;
        sesiones.PlaybackProgress -= AlAvanzar;
        sesiones.PlaybackStopped -= AlParar;
        _fin?.Cancel();
        return Task.CompletedTask;
    }

    /// <summary>
    /// El reproductor de la app oficial. Vidazmo se presenta con el mismo nombre, pero su versión es un número suelto (4, no
    /// 2.7.3) y ya cambia de calidad ella sola. Lo que pide la web que va dentro de la app llega como navegador (Mozilla).
    /// </summary>
    public static bool Es(HttpRequest pedido)
        => EsTv(pedido) || (Complemento.Instancia?.Configuration.CalidadEnApp == true
            && !pedido.Headers.UserAgent.ToString().StartsWith("Mozilla", StringComparison.OrdinalIgnoreCase)
            && Cabecera(pedido, "Client") == "Jellyfin for Android"
            && Cabecera(pedido, "Version").Contains('.', StringComparison.Ordinal));

    /// <summary>La app propia para teles (codigo/tv).</summary>
    private static bool EsTv(HttpRequest pedido)
        => Complemento.Instancia?.Configuration.CalidadEnTele == true && Cabecera(pedido, "Client") == "Vidazmo TV";

    /// <summary>Prepara lo que pide la app y devuelve cómo tratar la respuesta.</summary>
    public (string Cuerpo, Func<string, string> Respuesta) Pedido(HttpRequest pedido, string cuerpo)
    {
        var dispositivo = Cabecera(pedido, "DeviceId");
        var video = Video().Match(pedido.Path.Value ?? string.Empty).Groups[1].Value.Replace("-", string.Empty, StringComparison.Ordinal);
        var raiz = JsonNode.Parse(cuerpo)!.AsObject();
        var limite = Tele.Numero(raiz, "MaxStreamingBitrate") ?? SinLimite;

        // Lo que se elige en los ajustes es redondo; lo medido, no
        if (dispositivo.Length == 0 || (limite < SinLimite && limite % 1000 == 0))
        {
            return (cuerpo, r => r);
        }

        foreach (var viejo in _envios.Where(e => e.Value.Dispositivo == dispositivo).ToList())
        {
            _envios.TryRemove(viejo.Key, out _);
        }

        var arranque = limite;
        if (EsTv(pedido))
        {
            // El original, solo si cabe dos veces. Convertido se empieza con holgura, pero no en la mitad
            arranque = (long)(limite * Margen);
            limite /= 2;
            cuerpo = ConLimite(raiz, limite);
        }

        if (_rebajas.TryGetValue(dispositivo, out var rebaja))
        {
            if (DateTime.UtcNow - rebaja.Desde > (rebaja.Video == video ? MismoVideo : OtroVideo))
            {
                _rebajas.TryRemove(dispositivo, out _);
            }
            else
            {
                arranque = Math.Min(arranque, rebaja.Limite);
                if (rebaja.Limite < limite)
                {
                    limite = rebaja.Limite;
                    cuerpo = ConLimite(raiz, limite);
                }
            }
        }

        // La primera vez que se pide después del corte
        var caida = rebaja is { Nueva: true } && rebaja.Video == video;
        if (caida)
        {
            rebaja!.Nueva = false;
        }

        var tv = EsTv(pedido);
        return (cuerpo, r => Respuesta(r, dispositivo, video, arranque, caida, tv));
    }

    private static string ConLimite(JsonObject raiz, long limite)
    {
        raiz[raiz.FirstOrDefault(p => p.Key.Equals("MaxStreamingBitrate", StringComparison.OrdinalIgnoreCase)).Key ?? "MaxStreamingBitrate"] = limite;
        return raiz.ToJsonString();
    }

    private string Respuesta(string cuerpo, string dispositivo, string video, long limite, bool caida, bool tv)
    {
        var raiz = JsonNode.Parse(cuerpo);
        if ((string?)raiz?["PlaySessionId"] is not { } sesion || raiz["MediaSources"] is not JsonArray { Count: > 0 } fuentes
            || fuentes[0] is not JsonObject fuente || (bool?)fuente["IsInfiniteStream"] == true)
        {
            return cuerpo;
        }

        if ((bool?)fuente["SupportsDirectPlay"] != true)
        {
            tele.ApuntarMovil(sesion, fuente, limite, caida, tv);
        }
        else if (fuentes.Count == 1 && (string?)fuente["Protocol"] == "File" && Tele.Numero(fuente, "Bitrate") is > Minimo and { } ancho)
        {
            _envios[sesion] = new Envio(dispositivo, video, ancho);
        }

        return cuerpo;
    }

    /// <summary>
    /// La app avisa de lo que ve con el nombre de la primera conversión. Al cambiar de calidad esa ya no existe y Jellyfin
    /// diría que está viendo el original: se le pone la que usa, para que el panel no mienta y Tope la cuente.
    /// </summary>
    public string Aviso(string cuerpo)
    {
        var raiz = JsonNode.Parse(cuerpo)!.AsObject();
        if ((string?)raiz["PlaySessionId"] is not { } sesion || tele.EnUso(sesion) is not { } otra || otra == sesion)
        {
            return cuerpo;
        }

        raiz["PlaySessionId"] = otra;
        return raiz.ToJsonString();
    }

    /// <summary>El envío del original que hay que vigilar, o null si no es de la app.</summary>
    public Envio? Buscar(HttpRequest pedido)
        => !_envios.IsEmpty && pedido.Query["static"].ToString().Equals("true", StringComparison.OrdinalIgnoreCase)
            && _envios.TryGetValue(pedido.Query["PlaySessionId"].ToString(), out var envio) ? envio : null;

    private void AlAvanzar(object? sender, PlaybackProgressEventArgs e)
    {
        if (e.PlaySessionId is not { Length: > 0 } sesion || !_envios.TryGetValue(sesion, out var envio))
        {
            return;
        }

        lock (envio)
        {
            envio.Usuario = e.Session?.UserId ?? Guid.Empty;
            envio.Visto = DateTime.UtcNow;
            if (e.PlaybackPositionTicks is { } ticks)
            {
                var posicion = TimeSpan.FromTicks(ticks).TotalSeconds;
                envio.Guardado = Math.Max(0, envio.Guardado - Math.Max(0, posicion - envio.Posicion));
                envio.Posicion = posicion;
            }

            // La app dice "en pausa" tanto si la han pausado como si está cargando
            if (!e.IsPaused)
            {
                if (envio.Espera is { } desde && envio.Visto - desde > ParadaSeguida && envio.Guardado < Vacia)
                {
                    // Se ha recuperado, pero iba justa: a la próxima se espera menos
                    envio.UltimaParada = envio.Visto;
                }

                envio.Espera = null;
            }
            else if (envio.Espera is null)
            {
                envio.Espera = envio.Visto;
                envio.Enviado = 0;
                envio.Pide = false;
            }
        }
    }

    private void AlParar(object? sender, PlaybackStopEventArgs e)
    {
        if (e.PlaySessionId is { Length: > 0 } sesion)
        {
            _envios.TryRemove(sesion, out _);
        }
    }

    private async Task Vigilar(CancellationToken fin)
    {
        using var reloj = new PeriodicTimer(Muestra);
        try
        {
            while (await reloj.WaitForNextTickAsync(fin).ConfigureAwait(false))
            {
                foreach (var (sesion, envio) in _envios)
                {
                    try
                    {
                        Mirar(sesion, envio);
                    }
#pragma warning disable CA1031 // Un fallo aquí no puede dejar sin vigilar a los demás
                    catch (Exception e)
#pragma warning restore CA1031
                    {
                        logger.LogWarning(e, "Vidazmo: no se ha podido mirar un envío");
                        _envios.TryRemove(sesion, out _);
                    }
                }
            }
        }
        catch (OperationCanceledException)
        {
            // Se apaga Jellyfin
        }
    }

    private void Mirar(string sesion, Envio envio)
    {
        var ahora = DateTime.UtcNow;
        long ritmo;
        lock (envio)
        {
            var bytes = envio.Recoger();
            envio.Guardado = Math.Min(Llena, envio.Guardado + (bytes * 8.0 / envio.Ancho));
            if (ahora - envio.Visto > TimeSpan.FromHours(12))
            {
                _envios.TryRemove(sesion, out _);
                return;
            }

            if (envio.Espera is not { } desde || envio.Cortado)
            {
                return;
            }

            // Si la han pausado con la carga hecha, a los dos segundos ya no pide nada
            var espera = ahora - desde;
            envio.Enviado += bytes;
            envio.Pide |= bytes > 0 && espera > ParadaSeguida + Muestra;
            var seguida = ahora - envio.UltimaParada < Seguidas;
            if (envio.Guardado >= Vacia || espera < (seguida ? ParadaSeguida : Parada) || !(envio.Pide || seguida || ahora - envio.Abierto < Fiable))
            {
                return;
            }

            // Lo enviado sale a golpes: si no ha salido nada, no se sabe. Se empieza en algo prudente y la app baja si hace falta
            ritmo = envio.Enviado > 0 ? (long)(envio.Enviado * 8 / espera.TotalSeconds) : SinDato;
        }

        if (!PuedeConvertir(envio.Usuario) || !tele.HayHueco(envio.Dispositivo))
        {
            return;
        }

        var limite = Math.Max((long)(Math.Min(ritmo, envio.Ancho) * Margen), Minimo);
        _rebajas[envio.Dispositivo] = new Rebaja(envio.Video, limite, ahora);
        logger.LogInformation("Vidazmo: el original no llega a tiempo a la app ({Ritmo} de {Ancho} b/s); se le dará convertido a {Limite} b/s", ritmo, envio.Ancho, limite);
        envio.Cortar();
    }

    private bool PuedeConvertir(Guid usuario)
        => usuario != Guid.Empty && usuarios.GetUserById(usuario)?.HasPermission(PermissionKind.EnableVideoPlaybackTranscoding) == true;

    private static string Cabecera(HttpRequest pedido, string nombre)
        => Dato().Matches(pedido.Headers.Authorization.ToString()).FirstOrDefault(m => m.Groups[1].Value.Equals(nombre, StringComparison.OrdinalIgnoreCase)) is { } m
            ? WebUtility.UrlDecode(m.Groups[2].Value)
            : string.Empty;

    private sealed record Rebaja(string Video, long Limite, DateTime Desde)
    {
        public bool Nueva { get; set; } = true;
    }

    /// <summary>Un vídeo original que se está enviando a la app.</summary>
    public sealed class Envio(string dispositivo, string video, long ancho)
    {
        private readonly ConcurrentDictionary<HttpContext, byte> _abiertos = new();
        private long _bytes;

        internal DateTime UltimaParada;

        /// <summary>Segundos de vídeo que la app tiene por ver, más o menos.</summary>
        internal double Guardado;

        internal double Posicion;

        /// <summary>Desde cuándo recibe seguido.</summary>
        internal DateTime Abierto;

        /// <summary>Desde cuándo está parada, o null si se está viendo.</summary>
        internal DateTime? Espera;

        internal long Enviado;

        /// <summary>Sigue recibiendo después de un rato parada: es que está cargando.</summary>
        internal bool Pide;

        internal Guid Usuario;

        internal DateTime Visto = DateTime.UtcNow;

        public bool Cortado { get; private set; }

        internal string Dispositivo { get; } = dispositivo;

        internal string Video { get; } = video;

        internal long Ancho { get; } = ancho;

        internal long Recoger() => Interlocked.Exchange(ref _bytes, 0);

        internal void Cortar()
        {
            Cortado = true;
            foreach (var abierto in _abiertos.Keys)
            {
                abierto.Abort();
            }
        }

        /// <summary>Envía como siempre, contando lo que va saliendo.</summary>
        public async Task Enviar(HttpContext context, RequestDelegate next)
        {
            var salida = context.Response.Body;
            await using var contador = new Contador(salida, n => Interlocked.Add(ref _bytes, n));
            _abiertos[context] = 0;
            lock (this)
            {
                // Al empezar o saltar a otra parte, lo que tenía guardado no le sirve
                Recoger();
                Guardado = 0;
                Abierto = DateTime.UtcNow;
            }

            context.Response.Body = contador;
            try
            {
                await next(context).ConfigureAwait(false);
            }
            finally
            {
                context.Response.Body = salida;
                _abiertos.TryRemove(context, out _);
            }
        }
    }

    private sealed class Contador(Stream salida, Action<int> contar) : Stream
    {
        public override bool CanRead => false;

        public override bool CanSeek => false;

        public override bool CanWrite => true;

        public override long Length => throw new NotSupportedException();

        public override long Position { get => throw new NotSupportedException(); set => throw new NotSupportedException(); }

        public override void Flush() => salida.Flush();

        public override Task FlushAsync(CancellationToken cancellationToken) => salida.FlushAsync(cancellationToken);

        public override int Read(byte[] buffer, int offset, int count) => throw new NotSupportedException();

        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();

        public override void SetLength(long value) => throw new NotSupportedException();

        public override void Write(byte[] buffer, int offset, int count)
        {
            salida.Write(buffer, offset, count);
            contar(count);
        }

        public override Task WriteAsync(byte[] buffer, int offset, int count, CancellationToken cancellationToken)
            => WriteAsync(buffer.AsMemory(offset, count), cancellationToken).AsTask();

        public override async ValueTask WriteAsync(ReadOnlyMemory<byte> buffer, CancellationToken cancellationToken = default)
        {
            await salida.WriteAsync(buffer, cancellationToken).ConfigureAwait(false);
            contar(buffer.Length);
        }
    }
}
