using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Vidazmo.Web;

/// <summary>
/// La web solo pinta una frase a la vez y olvida las que van arriba ({\an8}). Aquí se reparten los tiempos para que
/// en cada momento haya un único texto con todas las frases que tocan.
/// </summary>
public static partial class Subtitulos
{
    [GeneratedRegex(@"\{[^}]*\\an?([1-9]|1[01])(?!\d)[^}]*\}")]
    private static partial Regex Posicion();

    public static string Unir(string json)
    {
        var raiz = JsonNode.Parse(json);
        if (raiz?["TrackEvents"] is not JsonArray eventos || eventos.Count is 0 or > 50_000)
        {
            return json;
        }

        var frases = new List<Frase>(eventos.Count);
        foreach (var e in eventos)
        {
            var inicio = (long)e!["StartPositionTicks"]!;
            var fin = (long)e["EndPositionTicks"]!;
            var texto = (string?)e["Text"] ?? string.Empty;
            if (fin > inicio && !string.IsNullOrWhiteSpace(texto))
            {
                frases.Add(new Frase(inicio, fin, texto, EsDeArriba(texto)));
            }
        }

        // Sin nada que se pise ni que vaya arriba, se deja tal cual
        var orden = frases.OrderBy(f => f.Inicio).ToList();
        var sePisan = orden.Zip(orden.Skip(1)).Any(p => p.Second.Inicio < p.First.Fin);
        if (!sePisan && !orden.Any(f => f.Arriba))
        {
            return json;
        }

        var cortes = orden.SelectMany(f => new[] { f.Inicio, f.Fin }).Distinct().Order().ToList();
        var nuevos = new JsonArray();
        var activas = new List<Frase>();
        var siguiente = 0;
        for (var i = 0; i + 1 < cortes.Count; i++)
        {
            var (desde, hasta) = (cortes[i], cortes[i + 1]);
            activas.RemoveAll(f => f.Fin <= desde);
            while (siguiente < orden.Count && orden[siguiente].Inicio <= desde)
            {
                activas.Add(orden[siguiente++]);
            }

            if (activas.Count == 0)
            {
                continue;
            }

            var abajo = string.Join('\n', activas.Where(f => !f.Arriba).Select(f => f.Texto).Distinct());
            var arriba = string.Join('\n', activas.Where(f => f.Arriba).Select(f => f.Texto).Distinct());
            var texto = arriba.Length == 0 ? abajo : $"<span class=\"vidazmo-arriba\">{arriba}</span>{abajo}";
            nuevos.Add(new JsonObject
            {
                ["Id"] = nuevos.Count.ToString(System.Globalization.CultureInfo.InvariantCulture),
                ["Text"] = texto,
                ["StartPositionTicks"] = desde,
                // La web da por buenos los dos extremos: se separan para que no coincidan dos
                ["EndPositionTicks"] = hasta - 1
            });
        }

        raiz["TrackEvents"] = nuevos;
        return raiz.ToJsonString(new JsonSerializerOptions { Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping });
    }

    private static bool EsDeArriba(string texto)
    {
        var m = Posicion().Match(texto);
        if (!m.Success)
        {
            return false;
        }

        var n = int.Parse(m.Groups[1].Value, System.Globalization.CultureInfo.InvariantCulture);
        // \anN: 7-9 arriba. \aN (formato antiguo): 5-7 arriba
        return m.Value.Contains("\\an", StringComparison.Ordinal) ? n is >= 7 and <= 9 : n is >= 5 and <= 7;
    }

    private sealed record Frase(long Inicio, long Fin, string Texto, bool Arriba);
}
