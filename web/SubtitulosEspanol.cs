using Jellyfin.Data.Events.Users;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Controller.Events;
using MediaBrowser.Controller.Library;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// Subtítulos en español para los usuarios que no han elegido idioma. Se hace una sola vez por usuario:
/// si después lo cambia o lo quita, se respeta.
/// </summary>
public sealed class SubtitulosEspanol(IUserManager usuarios, ILogger<SubtitulosEspanol> logger)
    : BackgroundService, IEventConsumer<UserCreatedEventArgs>
{
    private const string Espanol = "spa";
    private static readonly SemaphoreSlim Turno = new(1, 1);

    public Task OnEvent(UserCreatedEventArgs eventArgs) => Revisar([eventArgs.Argument]);

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        await Task.Yield();
        await Revisar(usuarios.GetUsers().ToList()).ConfigureAwait(false);
    }

    private async Task Revisar(IReadOnlyList<User> lista)
    {
        await Turno.WaitAsync().ConfigureAwait(false);
        try
        {
            var complemento = Complemento.Instancia;
            if (complemento is null || !complemento.Configuration.SubtitulosEnEspanol)
            {
                return;
            }

            foreach (var usuario in lista)
            {
                if (complemento.Configuration.UsuariosRevisados.Contains(usuario.Id))
                {
                    continue;
                }

                var ajustes = usuarios.GetUserDto(usuario).Configuration;
                if (string.IsNullOrEmpty(ajustes.SubtitleLanguagePreference))
                {
                    ajustes.SubtitleLanguagePreference = Espanol;
                    // El modo de fábrica no muestra los que van dentro del vídeo sin marcar
                    if (ajustes.SubtitleMode == SubtitlePlaybackMode.Default)
                    {
                        ajustes.SubtitleMode = SubtitlePlaybackMode.Smart;
                    }

                    await usuarios.UpdateConfigurationAsync(usuario.Id, ajustes).ConfigureAwait(false);
                }

                complemento.Configuration.UsuariosRevisados = [.. complemento.Configuration.UsuariosRevisados, usuario.Id];
                complemento.SaveConfiguration();
            }
        }
#pragma warning disable CA1031 // Un fallo aquí no puede impedir que arranque Jellyfin
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: no se han podido poner los subtítulos en español");
        }
        finally
        {
            Turno.Release();
        }
    }
}
