using System.Collections.ObjectModel;
using System.Text.Json.Serialization;

namespace Layali.Desktop;

public sealed class PlaylistSource
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");
    public string Name { get; set; } = "Playlist";
    public string Type { get; set; } = "M3U";
    public bool IsLocalFile { get; set; }
    public string Url { get; set; } = "";
    public string Host { get; set; } = "";
    public string Username { get; set; } = "";
    public string Password { get; set; } = "";
    public bool Enabled { get; set; } = true;
    public long UpdatedAt { get; set; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    [JsonIgnore]
    public string SafeLabel => string.IsNullOrWhiteSpace(Name) ? Type : Name;
    public override string ToString() => SafeLabel;
    [JsonIgnore]
    public string PlaylistUrl => Type == "Xtream"
        ? $"{Host.TrimEnd('/')}/get.php?username={Uri.EscapeDataString(Username)}&password={Uri.EscapeDataString(Password)}&type=m3u_plus&output=ts"
        : Url;
}

public sealed class ChannelItem
{
    public string Name { get; set; } = "";
    public string Group { get; set; } = "Uncategorized";
    public string Logo { get; set; } = "";
    public string Url { get; set; } = "";
    public string TvgId { get; set; } = "";
    public string SourceId { get; set; } = "";
    public string SourceName { get; set; } = "";
    public string Type { get; set; } = "Live";
}

public sealed class DesktopState
{
    public List<PlaylistSource> Sources { get; set; } = [];
    public string? LastSourceId { get; set; }
    public string? LastChannelUrl { get; set; }
    public string? LastChannelName { get; set; }
    public string? SupabaseAccessToken { get; set; }
    public string? SupabaseRefreshToken { get; set; }
    public string? SupabaseUserId { get; set; }
    public string? SupabaseEmail { get; set; }
    public string DeviceId { get; set; } = Guid.NewGuid().ToString();
    public string? SyncProfileId { get; set; }
    public long LastSyncAt { get; set; }
}
