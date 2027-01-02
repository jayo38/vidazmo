using System.Text.Json.Serialization;
using Jellyfin.Data.Events.Users;
using MediaBrowser.Common.Configuration;
using MediaBrowser.Common.Plugins;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Events;
using MediaBrowser.Controller.Plugins;
using MediaBrowser.Model.Plugins;
using MediaBrowser.Model.Serialization;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.DependencyInjection;

namespace Vidazmo.Web;

public class Ajustes : BasePluginConfiguration
{
    public bool SubtitulosEnEspanol { get; set; } = true;

    /// <summary>Servicio de la papelera, visto desde Jellyfin. Por defecto, el propio equipo desde un contenedor de Docker.</summary>
    public string PapeleraUrl { get; set; } = "http://172.17.0.1:9195";

    /// <summary>Pantalla de inicio propia: portada grande, bibliotecas en pastillas y colores de Vidazmo.</summary>
    public bool InicioPropio { get; set; } = true;

    /// <summary>Que el Chromecast y Vidazmo TV cambien de calidad solos cuando la conexión va justa.</summary>
    public bool CalidadEnTele { get; set; } = true;

    /// <summary>Que la app oficial de Jellyfin para Android cambie de calidad sola. Vidazmo ya lo hace por su cuenta. En la 1.10.0 era CalidadEnMovil, apagado: con otro nombre, lo guardado no cuenta.</summary>
    public bool CalidadEnApp { get; set; } = true;

    /// <summary>Recordar por serie el audio elegido a mano y, si no hay en el idioma del usuario, empezar en versión original.</summary>
    public bool IdiomaPorSerie { get; set; } = true;

    /// <summary>Dirección del servidor para la tele cuando el móvil está en Tailscale. Vacía: la misma que el móvil.</summary>
    public string DireccionTele { get; set; } = string.Empty;

    /// <summary>Código que da Google al registrar nuestro reproductor para la tele. Vacío: se usa el de Jellyfin.</summary>
    public string ReceptorTele { get; set; } = string.Empty;

    /// <summary>Instalar las versiones nuevas y reiniciar Jellyfin cuando nadie lo esté usando.</summary>
    public bool ActualizarSolo { get; set; } = true;

    /// <summary>«Se va pronto»: archivo con lo que otro programa va a borrar. Vacío: apagado.</summary>
    public string SeVaArchivo { get; set; } = string.Empty;

    /// <summary>La cuenta cuyos favoritos salvan una película de «Se va pronto». Vacía: ninguna.</summary>
    public Guid SeVaSalva { get; set; }

    /// <summary>Días que se avisa de una película o serie antes de borrarla de verdad. 0: se borra al momento.</summary>
    public int SeVaDias { get; set; }

    /// <summary>Avisar también de lo que está en las carpetas del botón de mover.</summary>
    public bool SeVaCola { get; set; }

    /// <summary>Lo borrado que aún avisa. Se cambia en Vidazmo/Borradas: fuera de aquí, para que otra pantalla no lo pise al guardar.</summary>
    [JsonIgnore]
    public Marca[] SeVaMarcas { get; set; } = [];

    /// <summary>Bibliotecas cuyos carteles salen en la entrada, a la vista de cualquiera. Vacío: ninguna.</summary>
    public Guid[] PortadaBibliotecas { get; set; } = [];

    /// <summary>Correcciones de Vidazmo TV para modelos concretos.</summary>
    public AjustesTv[] TvModelos { get; set; } = [];

    public string ReiniciadoPara { get; set; } = string.Empty;

    public Guid[] UsuariosRevisados { get; set; } = [];

    public Guid[] AdministradoresRevisados { get; set; } = [];

    /// <summary>Color de cada usuario sin foto: «código:número».</summary>
    public string[] Colores { get; set; } = [];

    /// <summary>Mover con Radarr y Sonarr. No va en lo que Jellyfin enseña de la configuración, porque lleva las claves: se ve y se cambia en Vidazmo/Mover/Ajustes.</summary>
    [JsonIgnore]
    public AjustesMover Mover { get; set; } = new();

    /// <summary>Solicitudes propias con Seerr. No sale a la web porque lleva claves: se ve y se cambia en Vidazmo/Solicitudes/Ajustes.</summary>
    [JsonIgnore]
    public AjustesSolicitudes Solicitudes { get; set; } = new();
}

public class Complemento : BasePlugin<Ajustes>, IHasWebPages
{
    public Complemento(IApplicationPaths paths, IXmlSerializer xml)
        : base(paths, xml) => Instancia = this;

    public static Complemento? Instancia { get; private set; }

    /// <summary>Las pantallas de ajustes guardan la configuración entera, pero lo de mover, las solicitudes y lo borrado que avisa no les llega: se conserva.</summary>
    public override void UpdateConfiguration(BasePluginConfiguration configuration)
    {
        lock (Borrados.Cerrojo)
        {
            if (configuration is Ajustes nuevos)
            {
                nuevos.Mover = Configuration.Mover;
                nuevos.Solicitudes = Configuration.Solicitudes;
                nuevos.SeVaMarcas = Configuration.SeVaMarcas;
            }

            base.UpdateConfiguration(configuration);
        }
    }

    public override string Name => "Vidazmo";

    public override Guid Id => Guid.Parse("5a0c9b1e-6d0b-4c55-9f5e-1d2a7c0e38b4");

    public override string Description => "Logos, subtítulos, Chromecast y papelera de Vidazmo en la web de Jellyfin.";

    /// <summary>La pantalla de ajustes: Panel de control, Complementos, Vidazmo.</summary>
    public IEnumerable<PluginPageInfo> GetPages() => [new PluginPageInfo { Name = "Vidazmo", EmbeddedResourcePath = "ajustes.html" }];
}

public class Registro : IPluginServiceRegistrator
{
    public void RegisterServices(IServiceCollection serviceCollection, IServerApplicationHost applicationHost)
    {
        serviceCollection.AddTransient<IStartupFilter, Filtro>();
        PistasConIdioma.Registrar(serviceCollection);
        serviceCollection.AddHostedService<SubtitulosEspanol>();
        serviceCollection.AddHostedService<Administradores>();
        serviceCollection.AddScoped<IEventConsumer<UserUpdatedEventArgs>, Administradores>();
        serviceCollection.AddSingleton<Actualizacion>();
        serviceCollection.AddHostedService(s => s.GetRequiredService<Actualizacion>());
        serviceCollection.AddSingleton<Novedades>();
        serviceCollection.AddHostedService(s => s.GetRequiredService<Novedades>());
        serviceCollection.AddSingleton<Borrados>();
        serviceCollection.AddHostedService(s => s.GetRequiredService<Borrados>());
        serviceCollection.Configure<MvcOptions>(o => o.Filters.Add<FiltroBorrar>());
        serviceCollection.AddSingleton<Portada>();
        serviceCollection.AddSingleton<EstadoSolicitudes>();
        serviceCollection.AddSingleton<Tele>();
        serviceCollection.AddSingleton<Movil>();
        serviceCollection.AddSingleton<Pases>();
        serviceCollection.AddHostedService(s => s.GetRequiredService<Tele>());
        serviceCollection.AddHostedService(s => s.GetRequiredService<Movil>());
        serviceCollection.AddScoped<IEventConsumer<UserCreatedEventArgs>, SubtitulosEspanol>();
    }
}

public class Filtro : IStartupFilter
{
    public Action<IApplicationBuilder> Configure(Action<IApplicationBuilder> next) => app =>
    {
        app.UseMiddleware<Portero>();
        app.UseMiddleware<Intermediario>();
        next(app);
    };
}
