using System.Globalization;
using MediaBrowser.Common.Updates;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.Tasks;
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
    // Cada hora: si falla internet, Jellyfin responde como si no hubiera nada nuevo, y con más espera se perdería medio día
    private const int PasosEntreConsultas = 12;

    // Cada 5 minutos; la variable es solo para poder probarlo deprisa
    private static readonly TimeSpan Paso = TimeSpan.FromSeconds(
        int.TryParse(Environment.GetEnvironmentVariable("VIDAZMO_PASO_SEGUNDOS"), CultureInfo.InvariantCulture, out var s) && s > 0 ? s : 300);

    private static readonly Version Actual = typeof(Actualizacion).Assembly.GetName().Version!;

    private static int _enCurso;

    /// <summary>Vídeos, descargas y restauraciones que se están sirviendo ahora.</summary>
    public static void Empieza() => Interlocked.Increment(ref _enCurso);

    public static void Termina() => Interlocked.Decrement(ref _enCurso);

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        DateTime? pendienteDesde = null;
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

                var nueva = Instalada(complemento.Id);
                if (nueva is null && paso % PasosEntreConsultas == 0)
                {
                    var disponibles = await instalador.GetAvailablePluginUpdates(stoppingToken).ConfigureAwait(false);
                    if (disponibles.FirstOrDefault(p => p.Id == complemento.Id) is { } paquete)
                    {
                        await instalador.InstallPackage(paquete, stoppingToken).ConfigureAwait(false);
                        nueva = Instalada(complemento.Id);
                    }
                }

                // Una vez por versión: si no llegase a entrar, no se reinicia sin parar
                if (nueva is null || complemento.Configuration.ReiniciadoPara == nueva.ToString())
                {
                    continue;
                }

                if (pendienteDesde is null)
                {
                    pendienteDesde = DateTime.UtcNow;
                    logger.LogInformation("Vidazmo: la versión {Nueva} está descargada; entra cuando nadie use Jellyfin", nueva);
                }

                if (!Libre(DateTime.UtcNow - pendienteDesde.Value))
                {
                    continue;
                }

                complemento.Configuration.ReiniciadoPara = nueva.ToString();
                complemento.SaveConfiguration();
                logger.LogInformation("Vidazmo: se reinicia Jellyfin para pasar de {Actual} a {Nueva}", Actual, nueva);
                sistema.Restart();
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

    /// <summary>La versión ya descargada que espera un reinicio, la haya bajado este servicio o Jellyfin.</summary>
    private Version? Instalada(Guid id) => instalador.CompletedInstallations
        .Where(p => p.Id == id && p.Version > Actual)
        .Max(p => p.Version);

    private bool Libre(TimeSpan espera)
    {
        if (Volatile.Read(ref _enCurso) > 0
            || sesiones.Sessions.Any(s => s.NowPlayingItem is not null)
            || biblioteca.IsScanRunning
            || tareas.ScheduledTasks.Any(t => t.State != TaskState.Idle))
        {
            return false;
        }

        // Nadie navegando en un rato. Pasado un día basta con que no se esté viendo nada
        var limite = DateTime.UtcNow - (2 * Paso);
        return espera > TimeSpan.FromDays(1) || !sesiones.Sessions.Any(s => s.LastActivityDate > limite);
    }
}
