using System.IO;
using System.Net;
using System.Net.Http;
using System.Text.RegularExpressions;

namespace Layali.Desktop;

public static class PlaylistService
{
    private static readonly HttpClient Client = new(new SocketsHttpHandler
    {
        AutomaticDecompression = DecompressionMethods.All,
        PooledConnectionLifetime = TimeSpan.FromMinutes(10)
    }) { Timeout = TimeSpan.FromMinutes(4) };

    public static async Task<List<ChannelItem>> LoadAsync(PlaylistSource source, CancellationToken cancellationToken, IProgress<string>? progress = null)
    {
        if (!source.Enabled) return [];
        var url = source.PlaylistUrl;
        if (string.IsNullOrWhiteSpace(url)) throw new InvalidOperationException("Source URL is empty.");
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        request.Headers.UserAgent.ParseAdd("LAYALI-TV-Desktop/0.2");
        request.Headers.Accept.ParseAdd("*/*");
        using var response = await Client.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancellationToken);
        response.EnsureSuccessStatusCode();
        await using var stream = await response.Content.ReadAsStreamAsync(cancellationToken);
        using var reader = new StreamReader(stream);
        return await ParseAsync(reader, source, cancellationToken, progress);
    }

    public static async Task<List<ChannelItem>> LoadFileAsync(string path, PlaylistSource source, CancellationToken cancellationToken, IProgress<string>? progress = null)
    {
        using var reader = new StreamReader(path);
        return await ParseAsync(reader, source, cancellationToken, progress);
    }

    private static async Task<List<ChannelItem>> ParseAsync(TextReader reader, PlaylistSource source, CancellationToken ct, IProgress<string>? progress)
    {
        var items = new List<ChannelItem>(4096);
        string? line, name = null, group = null, logo = null, tvgId = null;
        var scanned = 0;
        while ((line = await reader.ReadLineAsync(ct)) is not null)
        {
            ct.ThrowIfCancellationRequested();
            scanned++;
            if (line.StartsWith("#EXTINF", StringComparison.OrdinalIgnoreCase))
            {
                var titleComma = line.IndexOf(',');
                name = titleComma >= 0 ? line[(titleComma + 1)..].Trim() : "";
                group = Attribute(line, "group-title");
                logo = Attribute(line, "tvg-logo");
                tvgId = Attribute(line, "tvg-id");
                continue;
            }
            if (line.StartsWith("#") || string.IsNullOrWhiteSpace(line)) continue;
            if (!Uri.TryCreate(line.Trim(), UriKind.Absolute, out var uri) ||
                (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps))
            {
                name = group = logo = tvgId = null;
                continue;
            }
            var cleanName = string.IsNullOrWhiteSpace(name) ? FallbackName(uri) : name!;
            items.Add(new ChannelItem
            {
                Name = cleanName,
                Group = string.IsNullOrWhiteSpace(group) ? "Uncategorized" : group!,
                Logo = logo ?? "",
                TvgId = tvgId ?? "",
                Url = uri.ToString(),
                SourceId = source.Id,
                SourceName = source.SafeLabel,
                Type = InferType(uri, group)
            });
            name = group = logo = tvgId = null;
            if (items.Count >= 150_000) break;
            if (items.Count % 5000 == 0) progress?.Report($"Imported {items.Count:N0} channels…");
        }
        progress?.Report($"Loaded {items.Count:N0} channels from {source.SafeLabel}.");
        return items;
    }

    private static string Attribute(string line, string key)
    {
        var match = Regex.Match(line, $@"(?:^|\s){Regex.Escape(key)}=""([^""]*)""", RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);
        return match.Success ? WebUtility.HtmlDecode(match.Groups[1].Value) : "";
    }

    private static string FallbackName(Uri uri)
    {
        var value = Path.GetFileName(uri.AbsolutePath);
        return string.IsNullOrWhiteSpace(value) ? uri.Host : Uri.UnescapeDataString(value);
    }

    private static string InferType(Uri uri, string? group)
    {
        var text = $"{uri.AbsolutePath} {group}".ToLowerInvariant();
        if (text.Contains("movie") || text.Contains("vod") || text.Contains("film")) return "Movies";
        if (text.Contains("series") || text.Contains("episode")) return "Series";
        return "Live";
    }
}
