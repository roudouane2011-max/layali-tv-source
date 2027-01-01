using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Layali.Desktop;

public static class DesktopStore
{
    private static readonly string Folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "LayaliTV");
    private static readonly string FilePath = Path.Combine(Folder, "desktop.dat");
    private static readonly object Gate = new();
    public static DesktopState Load()
    {
        lock (Gate)
        {
            try
            {
                if (!File.Exists(FilePath)) return new DesktopState();
                var bytes = ProtectedData.Unprotect(File.ReadAllBytes(FilePath), Encoding.UTF8.GetBytes("LAYALI-DESKTOP-LOCAL-V1"), DataProtectionScope.CurrentUser);
                return JsonSerializer.Deserialize<DesktopState>(bytes) ?? new DesktopState();
            }
            catch { return new DesktopState(); }
        }
    }
    public static void Save(DesktopState state)
    {
        lock (Gate)
        {
            Directory.CreateDirectory(Folder);
            var bytes = JsonSerializer.SerializeToUtf8Bytes(state);
            var protectedBytes = ProtectedData.Protect(bytes, Encoding.UTF8.GetBytes("LAYALI-DESKTOP-LOCAL-V1"), DataProtectionScope.CurrentUser);
            var temp = FilePath + ".tmp"; File.WriteAllBytes(temp, protectedBytes);
            if (File.Exists(FilePath)) File.Replace(temp, FilePath, null); else File.Move(temp, FilePath);
        }
    }
}