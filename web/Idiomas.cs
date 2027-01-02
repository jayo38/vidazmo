using System.Collections.Concurrent;
using System.Reflection;
using System.Text.Json;
using Jellyfin.Database.Implementations.Entities;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.MediaInfo;
using MediaBrowser.Model.Dto;
using MediaBrowser.Model.Entities;
using MediaBrowser.Model.Globalization;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Con qué audio empieza cada vídeo, en todas las apps: el que se eligió a mano en esa serie; si no, el idioma del usuario; si no,
/// la versión original. Jellyfin solo lo recuerda capítulo a capítulo, y si falta el idioma coge la pista que marque el archivo.
/// </summary>
public sealed class Idiomas(ILocalizationManager localizacion, ILogger<Idiomas> logger)
{
    private const string Original = "OriginalLanguage";
    private const int MaximoServidos = 500;

    private readonly Lock _cerrojo = new();
    private readonly ConcurrentDictionary<(Guid Usuario, string Fuente), Servido> _servidos = new();
    private Dictionary<string, Eleccion>? _elegidos;

    private static string Archivo => Path.Combine(Complemento.Instancia!.DataFolderPath, "idiomas.json");

    /// <summary>Jellyfin elige con sus reglas; aquí solo se le dice en qué idioma, y él saca también los subtítulos que tocan.</summary>
    public void Poner(IMediaSourceManager jellyfin, BaseItem? item, MediaSourceInfo? fuente, User? usuario, bool paraVer)
    {
        if (item is not Video || fuente?.MediaStreams is null || usuario is null || Complemento.Instancia?.Configuration.IdiomaPorSerie != true)
        {
            return;
        }

        try
        {
            var audios = fuente.MediaStreams.Where(s => s.Type == MediaStreamType.Audio).ToList();
            var original = IdiomaOriginal(item);
            foreach (var a in audios)
            {
                a.IsOriginal = a.IsOriginal || Igual(a.Language, original);
                a.LocalizedOriginal = "VO";
            }

            if (audios.Count > 1)
            {
                Elegir(jellyfin, item, fuente, usuario, audios, original);
            }

            if (paraVer && item is Episode && fuente.Id is { } id)
            {
                // shortcut: se vacía entero al llenarse, solo se pierde aprender de lo que se esté viendo en ese momento
                if (_servidos.Count > MaximoServidos)
                {
                    _servidos.Clear();
                }

                _servidos[(usuario.Id, id)] = new Servido(audios, fuente.DefaultAudioStreamIndex);
            }
        }
#pragma warning disable CA1031 // Un fallo aquí no puede dejar sin reproducir: se queda lo que haya elegido Jellyfin
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: no se ha podido elegir el idioma");
        }
    }

    private void Elegir(IMediaSourceManager jellyfin, BaseItem item, MediaSourceInfo fuente, User usuario, List<MediaStream> audios, string? original)
    {
        var elegido = item is Episode e ? Elegido(usuario.Id, e.SeriesId) : null;
        var suyo = usuario.AudioLanguagePreference;
        if (elegido is null && string.IsNullOrEmpty(suyo))
        {
            return;
        }

        var idioma = new[] { elegido?.Idioma, suyo == Original ? null : suyo, original }.FirstOrDefault(i => audios.Any(a => Igual(a.Language, i)));
        if (idioma is null)
        {
            return;
        }

        var deLaSerie = idioma == elegido?.Idioma;
        // Jellyfin va sumando motivos. Si quedara el de antes («la que marque el archivo»), al mirar qué admite el aparato volvería a ella
        fuente.DefaultAudioIndexSource = AudioIndexSource.None;
        jellyfin.SetDefaultAudioAndSubtitleStreamIndices(item, fuente, new User(usuario.Username, usuario.AuthenticationProviderId, usuario.PasswordResetProviderId)
        {
            Id = usuario.Id,
            InternalId = usuario.InternalId,
            AudioLanguagePreference = idioma,
            PlayDefaultAudioTrack = false,
            RememberAudioSelections = usuario.RememberAudioSelections && !deLaSerie,
            SubtitleMode = usuario.SubtitleMode,
            SubtitleLanguagePreference = usuario.SubtitleLanguagePreference,
            RememberSubtitleSelections = usuario.RememberSubtitleSelections
        });

        // Dos pistas del mismo idioma (castellano y latino): la que se llame igual
        if (deLaSerie && audios.Find(a => Igual(a.Language, idioma) && a.Title == elegido!.Titulo) is { } misma)
        {
            fuente.DefaultAudioStreamIndex = misma.Index;
            fuente.DefaultAudioIndexSource = AudioIndexSource.User;
        }
    }

    /// <summary>Lo que se está oyendo. Si no es lo que se le dio, es que lo han cambiado a mano.</summary>
    public void Aprender(Guid usuario, Guid serie, string? fuente, int? indice)
    {
        if (indice is null || fuente is null || serie == Guid.Empty || !_servidos.TryGetValue((usuario, fuente), out var servido) || servido.Indice == indice)
        {
            return;
        }

        var antes = servido.Audios.Find(a => a.Index == servido.Indice);
        servido.Indice = indice;
        if (servido.Audios.Find(a => a.Index == indice) is not { Language.Length: > 0 } ahora || (antes?.Language == ahora.Language && antes.Title == ahora.Title))
        {
            return;
        }

        lock (_cerrojo)
        {
            Leer()[$"{usuario:N}:{serie:N}"] = new Eleccion(ahora.Language, ahora.Title);
            Directory.CreateDirectory(Path.GetDirectoryName(Archivo)!);
            File.WriteAllText(Archivo + ".nuevo", JsonSerializer.Serialize(_elegidos));
            File.Move(Archivo + ".nuevo", Archivo, true);
        }
    }

    public void Olvidar(Guid usuario, string? fuente) => _servidos.TryRemove((usuario, fuente ?? string.Empty), out _);

    private Eleccion? Elegido(Guid usuario, Guid serie)
    {
        lock (_cerrojo)
        {
            return Leer().GetValueOrDefault($"{usuario:N}:{serie:N}");
        }
    }

    private Dictionary<string, Eleccion> Leer()
    {
        if (_elegidos is null)
        {
            try
            {
                _elegidos = File.Exists(Archivo) ? JsonSerializer.Deserialize<Dictionary<string, Eleccion>>(File.ReadAllText(Archivo)) : null;
            }
            catch (JsonException e)
            {
                logger.LogWarning(e, "Vidazmo: no se entienden los idiomas guardados, se empieza de cero");
            }
        }

        return _elegidos ??= [];
    }

    private static string? IdiomaOriginal(BaseItem item)
    {
        // Lo escaneado antes de Jellyfin 12 no lo lleva hasta que se actualicen sus datos
        var generos = (item as Episode)?.Series?.Genres ?? item.Genres;
        return item.GetInheritedOriginalLanguage() is { Length: > 0 } o ? o : generos.Contains("Anime", StringComparer.OrdinalIgnoreCase) ? "jpn" : null;
    }

    /// <summary>«es», «spa» y «es-ES» son lo mismo.</summary>
    private bool Igual(string? a, string? b)
        => !string.IsNullOrEmpty(a) && !string.IsNullOrEmpty(b)
            && (a.Equals(b, StringComparison.OrdinalIgnoreCase) || (Codigo(a) is { } x && x == Codigo(b)));

    private string? Codigo(string idioma) => localizacion.FindLanguageInfo(idioma)?.ThreeLetterISOLanguageName;

    private sealed record Eleccion(string Idioma, string? Titulo);

    private sealed record Servido(List<MediaStream> Audios, int? Indice)
    {
        public int? Indice { get; set; } = Indice;
    }
}

/// <summary>Mira qué audio dice cada app que está poniendo.</summary>
public sealed class OidoIdiomas(ISessionManager sesiones, Idiomas idiomas, ILogger<OidoIdiomas> logger) : IHostedService
{
    public Task StartAsync(CancellationToken cancellationToken)
    {
        sesiones.PlaybackStart += AlVer;
        sesiones.PlaybackProgress += AlVer;
        sesiones.PlaybackStopped += AlParar;
        return Task.CompletedTask;
    }

    public Task StopAsync(CancellationToken cancellationToken)
    {
        sesiones.PlaybackStart -= AlVer;
        sesiones.PlaybackProgress -= AlVer;
        sesiones.PlaybackStopped -= AlParar;
        return Task.CompletedTask;
    }

    private void AlVer(object? sender, PlaybackProgressEventArgs e)
    {
        if (e.Item is not Episode capitulo || e.Session is not { } sesion)
        {
            return;
        }

        try
        {
            idiomas.Aprender(sesion.UserId, capitulo.SeriesId, e.MediaSourceId, sesion.PlayState?.AudioStreamIndex);
        }
        catch (Exception x) when (x is IOException or UnauthorizedAccessException)
        {
            logger.LogWarning(x, "Vidazmo: no se ha podido guardar el idioma de la serie");
        }
    }

    private void AlParar(object? sender, PlaybackStopEventArgs e) => idiomas.Olvidar(e.Session?.UserId ?? Guid.Empty, e.MediaSourceId);
}

/// <summary>
/// Se pone delante del servicio de Jellyfin que elige las pistas. Es un proxy y no una clase con todos sus métodos para que
/// una versión de Jellyfin que le añada alguno no impida arrancar el servidor.
/// </summary>
public class PistasConIdioma : DispatchProxy
{
    private IMediaSourceManager _jellyfin = null!;
    private Idiomas _idiomas = null!;

    public static void Registrar(IServiceCollection servicios)
    {
        if (servicios.LastOrDefault(s => s.ServiceType == typeof(IMediaSourceManager)) is not { ImplementationType: { } real } suyo)
        {
            return;
        }

        servicios.Remove(suyo);
        servicios.AddSingleton(real);
        servicios.AddSingleton<Idiomas>();
        servicios.AddHostedService<OidoIdiomas>();
        servicios.AddSingleton(s =>
        {
            var delante = Create<IMediaSourceManager, PistasConIdioma>();
            ((PistasConIdioma)(object)delante)._jellyfin = (IMediaSourceManager)s.GetRequiredService(real);
            ((PistasConIdioma)(object)delante)._idiomas = s.GetRequiredService<Idiomas>();
            return delante;
        });
    }

    protected override object? Invoke(MethodInfo? targetMethod, object?[]? args)
    {
        var sale = targetMethod!.Invoke(_jellyfin, BindingFlags.DoNotWrapExceptions, null, args, null);
        return (targetMethod.Name, sale) switch
        {
            (nameof(IMediaSourceManager.GetStaticMediaSources), IReadOnlyList<MediaSourceInfo> l) => Todas(l, args![0], args[2], false),
            (nameof(IMediaSourceManager.GetPlaybackMediaSources), Task<IReadOnlyList<MediaSourceInfo>> t) => ParaVer(t, args![0], args[1]),
            _ => sale
        };
    }

    private async Task<IReadOnlyList<MediaSourceInfo>> ParaVer(Task<IReadOnlyList<MediaSourceInfo>> lista, object? item, object? usuario)
        => Todas(await lista.ConfigureAwait(false), item, usuario, true);

    private IReadOnlyList<MediaSourceInfo> Todas(IReadOnlyList<MediaSourceInfo> lista, object? item, object? usuario, bool paraVer)
    {
        foreach (var fuente in lista)
        {
            _idiomas.Poner(_jellyfin, item as BaseItem, fuente, usuario as User, paraVer);
        }

        return lista;
    }
}
