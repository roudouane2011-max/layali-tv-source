using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Layali.Desktop;

public static class DesktopStore
{
    private static readonly string Folder = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LayaliTV");
    private static readonly string FilePath = Path.Combine(Folder, "desktop.dat");
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };
    private static readonly object Gate = new();

    public static DesktopState Load()
    {
        lock (Gate)
        {
            try
            {
                if (!File.Exists(FilePath)) return new DesktopState();
                var protectedBytes = File.ReadAllBytes(FilePath);
                var clear = ProtectedData.Unprotect(protectedBytes, Encoding.UTF8.GetBytes("LAYALI-DESKTOP-LOCAL-V1"), DataProtectionScope.CurrentUser);
                return JsonSerializer.Deserialize<DesktopState>(clear, JsonOptions) ?? new DesktopState();
            }
            catch
            {
                // Never overwrite an unreadable store. A fresh state is used in memory only.
                return new DesktopState();
            }
        }
    }

    public static void Save(DesktopState state)
    {
        lock (Gate)
        {
            Directory.CreateDirectory(Folder);
            var clear = JsonSerializer.SerializeToUtf8Bytes(state, JsonOptions);
            var protectedBytes = ProtectedData.Protect(clear, Encoding.UTF8.GetBytes("LAYALI-DESKTOP-LOCAL-V1"), DataProtectionScope.CurrentUser);
            var temp = FilePath + ".tmp";
            File.WriteAllBytes(temp, protectedBytes);
            if (File.Exists(FilePath)) File.Replace(temp, FilePath, null);
            else File.Move(temp, FilePath);
        }
    }
}
