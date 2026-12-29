using System.Globalization;
using System.Net;
using System.Net.Http.Headers;
using MediaBrowser.Common.Api;
using MediaBrowser.Common.Updates;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.Tasks;
using MediaBrowser.Model.Updates;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Instala las versiones nuevas de este complemento y reinicia Jellyfin cuando nadie lo usa, que es cuando entran.
/// Solo mira Vidazmo: los demás complementos los actualiza Jellyfin como siempre.
/// </summary>
public sealed class Actualizacion(
    IInstallationManager instalador,
    ISystemManager sistema,
    ISessionManager sesiones,
    ITaskManager tareas,
    ILibraryManager biblioteca,
    ILogger<Actualizacion> logger) : BackgroundService
{
    // Cada minuto se pregunta si el catálogo ha cambiado. Una vez por hora se mira entero, por si la pregunta fallase
    private const int PasosEntreConsultas = 60;

    // Cada minuto; la variable es solo para poder probarlo deprisa
    private static readonly TimeSpan Paso = TimeSpan.FromSeconds(
        int.TryParse(Environment.GetEnvironmentVariable("VIDAZMO_PASO_SEGUNDOS"), CultureInfo.InvariantCulture, out var s) && s > 0 ? s : 60);

    private static readonly HttpClient Cliente = new() { Timeout = TimeSpan.FromSeconds(20) };

    private static readonly Version Actual = typeof(Actualizacion).Assembly.GetName().Version!;

    // Al entrar en la web también se mira, pero no más a menudo que esto
    private static readonly TimeSpan Descanso = 2 * Paso;

    private static int _enCurso;

    private readonly SemaphoreSlim _turno = new(1, 1);

    private InstallationInfo? _paquete;

    private DateTime _mirado = DateTime.MinValue;

    private string? _catalogo;

    private EntityTagHeaderValue? _huella;

    public static Version Puesta => Actual;

    /// <summary>Vídeos, descargas y restauraciones que se están sirviendo ahora.</summary>
    public static void Empieza() => Interlocked.Increment(ref _enCurso);

    public static void Termina() => Interlocked.Decrement(ref _enCurso);

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        DateTime? pendienteDesde = null;
        var repasos = 0;
        for (var paso = 0; !stoppingToken.IsCancellationRequested; paso++)
        {
            try
            {
                await Task.Delay(Paso, stoppingToken).ConfigureAwait(false);
                var complemento = Complemento.Instancia;
                if (complemento is null || !complemento.Configuration.ActualizarSolo)
                {
                    continue;
                }

                if (await Preguntar(stoppingToken).ConfigureAwait(false) == true)
                {
                    // Los servidores de GitHub no cambian todos a la vez: Jellyfin puede recibir aún el catálogo viejo
                    repasos = 6;
                }

                if (paso % PasosEntreConsultas == 0 || repasos > 0)
                {
                    repasos = await Mirar(true, stoppingToken).ConfigureAwait(false) is null ? repasos - 1 : 0;
                }

                // También la que se haya visto al entrar en la web y se haya dejado para luego
                var nueva = await Descargar(stoppingToken).ConfigureAwait(false);

                // Una vez por versión: si no llegase a entrar, no se reinicia sin parar
                if (nueva is null || complemento.Configuration.ReiniciadoPara == nueva.ToString())
                {
                    continue;
                }

                if (pendienteDesde is null)
                {
                    pendienteDesde = DateTime.UtcNow;
                    logger.LogInformation("Vidazmo: la versión {Nueva} está descargada; entra cuando nadie esté viendo nada", nueva);
                }

                if (!Libre(DateTime.UtcNow - pendienteDesde.Value))
                {
                    continue;
                }

                Reiniciar(nueva);
                return;
            }
            catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested)
            {
                return;
            }
#pragma warning disable CA1031 // Un fallo aquí no puede parar Jellyfin; se vuelve a intentar
            catch (Exception e)
#pragma warning restore CA1031
            {
                logger.LogWarning(e, "Vidazmo: no se ha podido actualizar");
            }
        }
    }

    /// <summary>
    /// Si el catálogo de Vidazmo es otro que la última vez; null si no contesta. Solo pregunta por ese, no por los de otros complementos,
    /// y con la huella: si no ha cambiado, GitHub contesta sin enviar nada. GitHub tarda hasta 5 minutos en enseñarlo.
    /// </summary>
    public async Task<bool?> Preguntar(CancellationToken cancelar)
    {
        try
        {
            if (_catalogo is null)
            {
                var id = Complemento.Instancia!.Id;
                _catalogo = (await instalador.GetAvailablePackages(cancelar).ConfigureAwait(false))
                    .Where(p => p.Id == id)
                    .SelectMany(p => p.Versions)
                    .Select(v => v.RepositoryUrl)
                    .FirstOrDefault(u => !string.IsNullOrEmpty(u));
                if (_catalogo is null)
                {
                    return null;
                }
            }

            using var pregunta = new HttpRequestMessage(HttpMethod.Get, _catalogo);
            pregunta.Headers.UserAgent.ParseAdd("Jellyfin-Plugin");
            if (_huella is not null)
            {
                pregunta.Headers.IfNoneMatch.Add(_huella);
            }

            using var respuesta = await Cliente.SendAsync(pregunta, HttpCompletionOption.ResponseHeadersRead, cancelar).ConfigureAwait(false);
            if (respuesta.StatusCode is not (HttpStatusCode.OK or HttpStatusCode.NotModified))
            {
                return null;
            }

            if (respuesta.StatusCode == HttpStatusCode.NotModified || respuesta.Headers.ETag is not { } huella || huella.Equals(_huella))
            {
                return false;
            }

            _huella = huella;
            return true;
        }
        catch (Exception e) when (e is HttpRequestException or OperationCanceledException && !cancelar.IsCancellationRequested)
        {
            logger.LogDebug(e, "Vidazmo: no se ha podido preguntar por el catálogo");
            return null;
        }
    }

    /// <summary>La versión nueva que hay, descargada o no. Null si ya está la última.</summary>
    public async Task<Version?> Mirar(bool ya, CancellationToken cancelar)
    {
        await _turno.WaitAsync(cancelar).ConfigureAwait(false);
        try
        {
            var id = Complemento.Instancia!.Id;
            if (Instalada(id) is { } lista)
            {
                return lista;
            }

            if (ya || DateTime.UtcNow - _mirado > Descanso)
            {
                _mirado = DateTime.UtcNow;
                var disponibles = await instalador.GetAvailablePluginUpdates(cancelar).ConfigureAwait(false);
                // Si falla internet no llega ninguna: se conserva la que ya se había visto
                _paquete = disponibles.Where(p => p.Id == id && p.Version > Actual).MaxBy(p => p.Version) ?? _paquete;
            }

            return _paquete?.Version;
        }
        finally
        {
            _turno.Release();
        }
    }

    /// <summary>Descarga la versión nueva que se haya visto. No entra hasta reiniciar.</summary>
    public async Task<Version?> Descargar(CancellationToken cancelar)
    {
        await _turno.WaitAsync(cancelar).ConfigureAwait(false);
        try
        {
            var id = Complemento.Instancia!.Id;
            if (Instalada(id) is null && _paquete is { } paquete)
            {
                await instalador.InstallPackage(paquete, cancelar).ConfigureAwait(false);
            }

            return Instalada(id);
        }
        finally
        {
            _turno.Release();
        }
    }

    public void Reiniciar(Version nueva)
    {
        var complemento = Complemento.Instancia!;
        complemento.Configuration.ReiniciadoPara = nueva.ToString();
        complemento.SaveConfiguration();
        logger.LogInformation("Vidazmo: se reinicia Jellyfin para pasar de {Actual} a {Nueva}", Actual, nueva);
        sistema.Restart();
    }

    /// <summary>Si alguien está viendo o descargando algo que un reinicio cortaría.</summary>
    public bool Ocupado => Volatile.Read(ref _enCurso) > 0 || sesiones.Sessions.Any(s => s.NowPlayingItem is not null);

    /// <summary>La versión ya descargada que espera un reinicio, la haya bajado este servicio o Jellyfin.</summary>
    private Version? Instalada(Guid id) => instalador.CompletedInstallations
        .Where(p => p.Id == id && p.Version > Actual)
        .Max(p => p.Version);

    private bool Libre(TimeSpan espera)
    {
        if (Ocupado
            || biblioteca.IsScanRunning
            || tareas.ScheduledTasks.Any(t => t.State != TaskState.Idle))
        {
            return false;
        }

        // Mejor si nadie está navegando, pero pasados 5 minutos basta con que no se esté viendo nada: son unos segundos
        var limite = DateTime.UtcNow - Paso;
        return espera > 5 * Paso || !sesiones.Sessions.Any(s => s.LastActivityDate > limite);
    }
}

/// <summary>La versión puesta, para que las páginas abiertas sepan que tienen que recargarse. Sin sesión: con ella contaría como alguien usando Jellyfin.</summary>
[ApiController]
[AllowAnonymous]
[Route("Vidazmo/Version")]
public class VersionController : ControllerBase
{
    [HttpGet]
    public IActionResult Mirar() => Ok(new { version = Actualizacion.Puesta.ToString() });
}

/// <summary>El aviso de versión nueva de la web. Solo para administradores.</summary>
[ApiController]
[Authorize(Policy = Policies.RequiresElevation)]
[Route("Vidazmo/Actualizacion")]
public class ActualizacionController(Actualizacion actualizacion, ILogger<ActualizacionController> logger) : ControllerBase
{
    [HttpGet]
    public async Task<IActionResult> Mirar([FromQuery] bool ya, CancellationToken cancelar)
    {
        // Jellyfin no distingue «no hay nada nuevo» de «no hay internet»: con el botón se pregunta aparte
        var contesta = !ya || await actualizacion.Preguntar(cancelar).ConfigureAwait(false) is not null;
        var nueva = await actualizacion.Mirar(ya, cancelar).ConfigureAwait(false);
        return Ok(new Dictionary<string, object?>
        {
            ["actual"] = Actualizacion.Puesta.ToString(),
            ["nueva"] = nueva?.ToString(),
            ["contesta"] = contesta,
            ["ocupado"] = actualizacion.Ocupado
        });
    }

    /// <summary>Descarga la versión nueva y reinicia. Con alguien viendo algo responde 409, salvo que se pida igualmente.</summary>
    [HttpPost]
    public async Task<IActionResult> Actualizar([FromQuery] bool igualmente)
    {
        try
        {
            // Aunque se cierre la página, se termina
            using var limite = new CancellationTokenSource(TimeSpan.FromMinutes(2));
            await actualizacion.Mirar(false, limite.Token).ConfigureAwait(false);
            if (!igualmente && actualizacion.Ocupado)
            {
                return Conflict();
            }

            if (await actualizacion.Descargar(limite.Token).ConfigureAwait(false) is not { } nueva)
            {
                return NotFound();
            }

            // Después de contestar
            Response.OnCompleted(() =>
            {
                actualizacion.Reiniciar(nueva);
                return Task.CompletedTask;
            });
            return Accepted();
        }
#pragma warning disable CA1031 // Internet puede fallar de muchas maneras; en la web se avisa
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: no se ha podido actualizar");
            return StatusCode(StatusCodes.Status502BadGateway);
        }
    }
}
