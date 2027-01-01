using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Layali.Desktop;

// Protocol-compatible source sync with the existing Android LAYALI client (l1 AES-GCM).
// The existing Supabase schema and Android project are read-only dependencies.
public sealed class SupabaseSyncService
{
    private const string BaseUrl = "https://wefufbgbkjpdvrohfodt.supabase.co";
    private const string AnonKey = "sb_publishable_qdIXVwUObK022M6A01999g__sz2Lu2o";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private readonly DesktopState _state;
    public SupabaseSyncService(DesktopState state) => _state = state;
    public bool SignedIn => !string.IsNullOrWhiteSpace(_state.SupabaseRefreshToken) && !string.IsNullOrWhiteSpace(_state.SupabaseUserId);

    public async Task PairWithPhoneAsync(Action<string> onCode, CancellationToken ct)
    {
        var code = RandomNumberGenerator.GetInt32(0, 1_000_000).ToString("D6");
        var sessionId = Guid.NewGuid().ToString();
        var hash = Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(sessionId + ":" + code)));
        using var create = await SendAsync(HttpMethod.Post, "/rest/v1/layali_pairing_sessions", new { id = sessionId, code_hash = hash }, null, ct);
        if (!create.IsSuccessStatusCode) throw new InvalidOperationException($"Could not create pairing session ({(int)create.StatusCode}). Check the Supabase pairing schema.");
        onCode(code);
        var deadline = DateTimeOffset.UtcNow.AddMinutes(9);
        while (DateTimeOffset.UtcNow < deadline)
        {
            ct.ThrowIfCancellationRequested(); await Task.Delay(TimeSpan.FromSeconds(3), ct);
            using var poll = await SendAsync(HttpMethod.Get, $"/rest/v1/layali_pairing_sessions?id=eq.{Uri.EscapeDataString(sessionId)}&select=status", null, null, ct);
            if (!poll.IsSuccessStatusCode) continue;
            var rows = JsonNode.Parse(await poll.Content.ReadAsStringAsync(ct)) as JsonArray;
            var status = rows?.FirstOrDefault()?["status"]?.GetValue<string>() ?? "";
            if (status == "expired" || status == "locked") throw new InvalidOperationException($"Pairing {status}.");
            if (status != "confirmed") continue;
            using var exchange = await SendAsync(HttpMethod.Post, "/rest/v1/rpc/exchange_layali_pairing", new { p_session = sessionId, p_code = code }, null, ct);
            if (!exchange.IsSuccessStatusCode) throw new InvalidOperationException("Phone confirmation succeeded, but session exchange failed.");
            var cipher = (await exchange.Content.ReadAsStringAsync(ct)).Trim().Trim('"');
            var clear = Decrypt("pair:" + code, cipher);
            if (string.IsNullOrWhiteSpace(clear)) throw new InvalidOperationException("Pairing payload could not be decrypted.");
            var seed = JsonNode.Parse(clear)!;
            _state.SupabaseRefreshToken = seed["rt"]?.GetValue<string>();
            _state.SupabaseUserId = seed["uid"]?.GetValue<string>();
            _state.SupabaseEmail = seed["email"]?.GetValue<string>();
            if (string.IsNullOrWhiteSpace(_state.SupabaseRefreshToken) || string.IsNullOrWhiteSpace(_state.SupabaseUserId)) throw new InvalidOperationException("Pairing response is missing account data.");
            await RefreshTokenAsync(ct); DesktopStore.Save(_state); return;
        }
        throw new TimeoutException("Pairing expired. Generate a new code and try again.");
    }

    public async Task<string> SyncSourcesAsync(IReadOnlyList<PlaylistSource> localSources, CancellationToken ct)
    {
        if (!SignedIn) throw new InvalidOperationException("Connect this PC to your LAYALI account first.");
        await RefreshTokenAsync(ct);
        using var rowsResponse = await SendAsync(HttpMethod.Get, "/rest/v1/layali_sync_records?select=profile_id,updated_at,device_id,payload", null, _state.SupabaseAccessToken, ct);
        if (!rowsResponse.IsSuccessStatusCode) throw new InvalidOperationException($"Sync download failed ({(int)rowsResponse.StatusCode}).");
        var remoteRows = JsonNode.Parse(await rowsResponse.Content.ReadAsStringAsync(ct)) as JsonArray ?? [];
        var profileId = _state.SyncProfileId;
        JsonObject? remotePayloadTemplate = null;
        var remoteSourceStamp = 0L;
        var remoteWipedAt = 0L;
        var unsupportedRemote = new Dictionary<string, JsonNode>(StringComparer.Ordinal);
        var remoteTombstones = new Dictionary<string, JsonNode>(StringComparer.Ordinal);
        var merged = localSources.Where(s => !s.IsLocalFile).ToDictionary(SourceKey, Clone, StringComparer.Ordinal);
        foreach (var row in remoteRows)
        {
            var id = row?["profile_id"]?.GetValue<string>() ?? "";
            var stamp = row?["updated_at"]?.GetValue<long>() ?? 0;
            if (string.IsNullOrWhiteSpace(profileId)) profileId = id;
            if (!string.IsNullOrWhiteSpace(id) && id == profileId && row?["payload"] is JsonObject profilePayload)
                remotePayloadTemplate = (JsonObject)profilePayload.DeepClone();
            var encrypted = row?["payload"]?["sources_enc_blob"]?.GetValue<string>() ?? "";
            if (string.IsNullOrWhiteSpace(encrypted)) continue;
            var plain = Decrypt(_state.SupabaseUserId!, encrypted);
            if (plain is null) throw new InvalidOperationException("An existing synced source record could not be decrypted (possibly an E2E l2 record). Sync stopped safely; no data was uploaded.");
            var sourceRoot = JsonNode.Parse(plain);
            var sourceRows = sourceRoot?["sources"] as JsonArray;
            if (sourceRows is null) continue;
            remoteWipedAt = Math.Max(remoteWipedAt, sourceRoot?["wipedAt"]?.GetValue<long>() ?? 0);
            if (sourceRoot?["tombstones"] is JsonArray tombRows)
            {
                foreach (var tomb in tombRows)
                {
                    if (tomb is null) continue;
                    var tombKey = (tomb["sid"]?.GetValue<string>() ?? "") + "|" + (tomb["core"]?.GetValue<string>() ?? "");
                    var tombAt = tomb["at"]?.GetValue<long>() ?? tomb["deletedAt"]?.GetValue<long>() ?? 0;
                    if (tombAt <= 0) continue;
                    if (!remoteTombstones.TryGetValue(tombKey, out var oldTomb) || tombAt > (oldTomb["at"]?.GetValue<long>() ?? 0))
                        remoteTombstones[tombKey] = tomb.DeepClone();
                }
            }
            foreach (var node in sourceRows)
            {
                if (node is null) continue;
                var remoteType = node["type"]?.GetValue<int>() ?? 0;
                if (remoteType != 0 && remoteType != 1)
                {
                    var rawKey = node["sid"]?.GetValue<string>() ?? node.ToJsonString();
                    unsupportedRemote[rawKey] = node.DeepClone();
                    continue;
                }
                var remote = new PlaylistSource
                {
                    Id = node["sid"]?.GetValue<string>() ?? Guid.NewGuid().ToString("N"),
                    Name = node["name"]?.GetValue<string>() ?? "Synced source",
                    Type = (node["type"]?.GetValue<int>() ?? 0) == 1 ? "Xtream" : "M3U",
                    Url = node["url"]?.GetValue<string>() ?? "", Host = node["host"]?.GetValue<string>() ?? "",
                    Username = node["user"]?.GetValue<string>() ?? "", Password = node["pass"]?.GetValue<string>() ?? "",
                    Enabled = node["enabled"]?.GetValue<bool>() ?? true, IsLocalFile = false, UpdatedAt = node["su"]?.GetValue<long>() ?? stamp
                };
                if (string.IsNullOrWhiteSpace(remote.PlaylistUrl)) continue;
                var key = SourceKey(remote);
                if (!merged.TryGetValue(key, out var current) || remote.UpdatedAt > current.UpdatedAt) merged[key] = remote;
            }
            remoteSourceStamp = Math.Max(remoteSourceStamp, sourceRoot?["updatedAt"]?.GetValue<long>() ?? stamp);
        }
        profileId ??= Guid.NewGuid().ToString();
        _state.SyncProfileId = profileId;
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var liveSources = merged.Values.Where(s => s.UpdatedAt > remoteWipedAt && !remoteTombstones.Values.Any(t =>
            ((t["sid"]?.GetValue<string>() ?? "") == s.Id || (t["core"]?.GetValue<string>() ?? "") == CoreFingerprint(s)) &&
            (t["at"]?.GetValue<long>() ?? 0) >= s.UpdatedAt)).ToList();
        var sourceArray = new JsonArray();
        foreach (var s in liveSources)
        {
            sourceArray.Add(JsonSerializer.SerializeToNode(new
            {
                type = s.Type == "Xtream" ? 1 : 0, name = s.Name, url = s.Url, host = s.Host,
                user = s.Username, pass = s.Password, epg = "", enabled = s.Enabled,
                showLive = true, showMovies = true, showSeries = true, allowAdult = false,
                sid = s.Id, su = s.UpdatedAt > 0 ? s.UpdatedAt : now
            }));
        }
        foreach (var raw in unsupportedRemote.Values) sourceArray.Add(raw.DeepClone());
        var tombArray = new JsonArray();
        foreach (var tomb in remoteTombstones.Values) tombArray.Add(tomb.DeepClone());
        var sourceRootOut = new JsonObject
        {
            ["active"] = 0, ["updatedAt"] = Math.Max(now, remoteSourceStamp + 1),
            ["sources"] = sourceArray, ["tombstones"] = tombArray, ["wipedAt"] = remoteWipedAt
        };
        var encryptedSources = Encrypt(_state.SupabaseUserId!, sourceRootOut.ToJsonString());
        var payloadOut = remotePayloadTemplate ?? new JsonObject
        {
            ["name"] = "Default", ["color"] = 0, ["kids"] = false,
            ["fav_stamps"] = new JsonObject(), ["fav_tombs"] = new JsonObject(),
            ["applang"] = -1, ["applang_at"] = 0, ["v"] = 3,
            ["prof_tombs"] = new JsonObject(), ["settings"] = new JsonObject()
        };
        // Keep the selected Android profile's favourites, history, settings and metadata intact.
        // This Windows phase owns only the encrypted source-list field.
        payloadOut["sources_enc_blob"] = encryptedSources;
        var body = new[] { new { user_id = _state.SupabaseUserId, profile_id = profileId, updated_at = now, device_id = _state.DeviceId, payload = payloadOut } };
        using var push = await SendAsync(HttpMethod.Post, "/rest/v1/layali_sync_records?on_conflict=user_id%2Cprofile_id", body, _state.SupabaseAccessToken, ct, "resolution=merge-duplicates,return=minimal");
        if (!push.IsSuccessStatusCode) throw new InvalidOperationException($"Sync upload failed ({(int)push.StatusCode}): {await push.Content.ReadAsStringAsync(ct)}");
        _state.Sources = localSources.Where(s => s.IsLocalFile).Concat(merged.Values).ToList(); _state.LastSyncAt = now; DesktopStore.Save(_state);
        return $"Synced {merged.Count:N0} source(s) with {_state.SupabaseEmail ?? "your LAYALI account"}.";
    }

    private async Task RefreshTokenAsync(CancellationToken ct)
    {
        using var response = await SendAsync(HttpMethod.Post, "/auth/v1/token?grant_type=refresh_token", new { refresh_token = _state.SupabaseRefreshToken }, null, ct);
        if (!response.IsSuccessStatusCode) throw new InvalidOperationException("Your LAYALI session expired. Pair this PC again from the phone.");
        var token = JsonNode.Parse(await response.Content.ReadAsStringAsync(ct))!;
        _state.SupabaseAccessToken = token["access_token"]?.GetValue<string>();
        _state.SupabaseRefreshToken = token["refresh_token"]?.GetValue<string>() ?? _state.SupabaseRefreshToken;
        _state.SupabaseUserId = token["user"]?["id"]?.GetValue<string>() ?? _state.SupabaseUserId;
        _state.SupabaseEmail = token["user"]?["email"]?.GetValue<string>() ?? _state.SupabaseEmail;
        if (string.IsNullOrWhiteSpace(_state.SupabaseAccessToken)) throw new InvalidOperationException("Supabase did not return an access token.");
        DesktopStore.Save(_state);
    }

    private static async Task<HttpResponseMessage> SendAsync(HttpMethod method, string path, object? body, string? bearer, CancellationToken ct, string? prefer = null)
    {
        using var request = new HttpRequestMessage(method, BaseUrl + path);
        request.Headers.Add("apikey", AnonKey);
        if (!string.IsNullOrWhiteSpace(bearer)) request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
        if (!string.IsNullOrWhiteSpace(prefer)) request.Headers.TryAddWithoutValidation("Prefer", prefer);
        if (body is not null) request.Content = new StringContent(JsonSerializer.Serialize(body), Encoding.UTF8, "application/json");
        return await Http.SendAsync(request, ct);
    }

    private static string SourceKey(PlaylistSource s) => !string.IsNullOrWhiteSpace(s.Id) ? s.Id : $"{s.Type}|{s.Url}|{s.Host}|{s.Username}";
    private static string CoreFingerprint(PlaylistSource s)
    {
        var type = s.Type == "Xtream" ? 1 : 0;
        var input = $"{type}|{s.Url.Trim()}|{s.Host.Trim()}|{s.Username.Trim()}";
        return "lg" + Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(input)))[..32];
    }
    private static PlaylistSource Clone(PlaylistSource s) => new() { Id = s.Id, Name = s.Name, Type = s.Type, Url = s.Url, Host = s.Host, Username = s.Username, Password = s.Password, Enabled = s.Enabled, IsLocalFile = s.IsLocalFile, UpdatedAt = s.UpdatedAt };
    private static byte[] DeriveKey(string account) => Rfc2898DeriveBytes.Pbkdf2(Encoding.UTF8.GetBytes("layali-sync:" + account), Encoding.UTF8.GetBytes("layali-sync-v1:" + account), 120_000, HashAlgorithmName.SHA256, 32);
    private static string Encrypt(string account, string plain) => EncryptWithKey(DeriveKey(account), plain, "l1:");
    private static string EncryptWithKey(byte[] key, string plain, string prefix)
    {
        var nonce = RandomNumberGenerator.GetBytes(12); var data = Encoding.UTF8.GetBytes(plain);
        var cipher = new byte[data.Length]; var tag = new byte[16];
        using var aes = new AesGcm(key, 16); aes.Encrypt(nonce, data, cipher, tag);
        return prefix + Convert.ToBase64String(nonce.Concat(cipher).Concat(tag).ToArray());
    }
    private static string? Decrypt(string account, string stored) => DecryptWithKey(DeriveKey(account), stored, "l1:");
    private static string? DecryptWithKey(byte[] key, string stored, string prefix)
    {
        try
        {
            if (!stored.StartsWith(prefix, StringComparison.Ordinal)) return null;
            var blob = Convert.FromBase64String(stored[prefix.Length..]); if (blob.Length <= 28) return null;
            var nonce = blob[..12]; var tag = blob[^16..]; var cipher = blob[12..^16]; var plain = new byte[cipher.Length];
            using var aes = new AesGcm(key, 16); aes.Decrypt(nonce, cipher, tag, plain);
            return Encoding.UTF8.GetString(plain);
        }
        catch (CryptographicException) { return null; } catch (FormatException) { return null; }
    }
}
