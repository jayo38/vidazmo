using Jellyfin.Data;
using Jellyfin.Data.Events.Users;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Controller.Events;
using MediaBrowser.Controller.Library;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Que todos los administradores puedan borrar y usar la papelera: Jellyfin solo se lo da al primero.
/// Una sola vez por cuenta: si después se le quita el permiso en el panel, se respeta.
/// </summary>
public sealed class Administradores(IUserManager usuarios, ILogger<Administradores> logger)
    : BackgroundService, IEventConsumer<UserUpdatedEventArgs>
{
    private static readonly SemaphoreSlim Turno = new(1, 1);

    /// <summary>Al hacer administrador a alguien. Aparte: Jellyfin avisa sin haber terminado de guardar.</summary>
    public Task OnEvent(UserUpdatedEventArgs eventArgs)
    {
        if (eventArgs.Argument.HasPermission(PermissionKind.IsAdministrator)
            && Complemento.Instancia?.Configuration.AdministradoresRevisados.Contains(eventArgs.Argument.Id) == false)
        {
            _ = Task.Run(async () =>
            {
                await Task.Delay(500).ConfigureAwait(false);
                await Revisar().ConfigureAwait(false);
            });
        }

        return Task.CompletedTask;
    }

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        await Task.Yield();
        await Revisar().ConfigureAwait(false);
    }

    private async Task Revisar()
    {
        await Turno.WaitAsync().ConfigureAwait(false);
        try
        {
            if (Complemento.Instancia is not { } complemento)
            {
                return;
            }

            foreach (var usuario in usuarios.GetUsers().ToList())
            {
                if (!usuario.HasPermission(PermissionKind.IsAdministrator)
                    || complemento.Configuration.AdministradoresRevisados.Contains(usuario.Id))
                {
                    continue;
                }

                if (!usuario.HasPermission(PermissionKind.EnableContentDeletion))
                {
                    var permisos = usuarios.GetUserDto(usuario).Policy;
                    permisos.EnableContentDeletion = true;
                    await usuarios.UpdatePolicyAsync(usuario.Id, permisos).ConfigureAwait(false);
                    logger.LogInformation("Vidazmo: el administrador {Usuario} ya puede borrar y usar la papelera", usuario.Username);
                }

                complemento.Configuration.AdministradoresRevisados = [.. complemento.Configuration.AdministradoresRevisados, usuario.Id];
                complemento.SaveConfiguration();
            }
        }
#pragma warning disable CA1031 // Un fallo aquí no puede impedir que arranque Jellyfin
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: no se ha podido dar el permiso de borrar a los administradores");
        }
        finally
        {
            Turno.Release();
        }
    }
}
