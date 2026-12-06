using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Win32;

namespace DualSensePCBridge;

public sealed class GameEntry
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N")[..12];
    public string Name { get; set; } = string.Empty;
    public string ExecutablePath { get; set; } = string.Empty;
    public string WorkingDirectory { get; set; } = string.Empty;
    public string Arguments { get; set; } = string.Empty;
    public string Category { get; set; } = "Ação";
    public string? CoverPath { get; set; }
    public string? HeroPath { get; set; }
    public string Source { get; set; } = "Manual";
}

public sealed class GameLibraryData
{
    public List<GameEntry> Games { get; set; } = new();
    public List<string> WatchFolders { get; set; } = new();
}

public sealed record BrowseEntry(string Name, string FullPath, bool IsDir);

public sealed record BrowseResult(string CurrentPath, string? ParentPath, List<BrowseEntry> Entries);

public sealed class GameLibraryService
{
    private static readonly string[] IgnoredExePrefixes =
    {
        "unins", "setup", "vc_redist", "vcredist", "dxsetup", "crash",
        "unitycrashhandler", "ue4prereq", "ueprereq", "redist", "launcher_helper",
        "easyanticheat", "battleye", "directx", "dotnet", "webview2", "updater",
        "uninstall", "cleanup", "touchup", "activationui", "easteamproxy", "report"
    };

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNameCaseInsensitive = true
    };

    private readonly object _lock = new();
    private readonly string _storagePath;
    private readonly Dictionary<string, (byte[] Bytes, string Mime)> _generatedImageCache = new();
    private GameLibraryData _data = new();

    private string? _activeGameId;
    private Process? _activeGameProcess;

    public event Action? LibraryChanged;

    public string? RunningGameId
    {
        get
        {
            lock (_lock)
            {
                if (_activeGameProcess != null)
                {
                    try
                    {
                        if (_activeGameProcess.HasExited)
                        {
                            _activeGameProcess = null;
                            _activeGameId = null;
                        }
                    }
                    catch
                    {
                    }
                }
                return _activeGameId;
            }
        }
    }

    public GameLibraryService()
    {
        string dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "DualSensePCBridge"
        );
        Directory.CreateDirectory(dir);
        _storagePath = Path.Combine(dir, "library.json");
    }

    public void Load()
    {
        lock (_lock)
        {
            try
            {
                if (File.Exists(_storagePath))
                {
                    string json = File.ReadAllText(_storagePath);
                    var loaded = JsonSerializer.Deserialize<GameLibraryData>(json, JsonOpts);
                    if (loaded != null)
                    {
                        _data = loaded;
                    }
                }
            }
            catch
            {
                _data = new GameLibraryData();
            }
        }
        RescanWatchFolders();
    }

    private void SaveLocked()
    {
        try
        {
            string json = JsonSerializer.Serialize(_data, JsonOpts);
            File.WriteAllText(_storagePath, json);
        }
        catch
        {
        }
    }

    public List<GameEntry> GetGamesSnapshot()
    {
        lock (_lock)
        {
            return _data.Games.Select(g => new GameEntry
            {
                Id = g.Id,
                Name = g.Name,
                ExecutablePath = g.ExecutablePath,
                WorkingDirectory = g.WorkingDirectory,
                Arguments = g.Arguments,
                Category = g.Category,
                CoverPath = g.CoverPath,
                HeroPath = g.HeroPath,
                Source = g.Source
            }).ToList();
        }
    }

    public List<string> GetWatchFoldersSnapshot()
    {
        lock (_lock)
        {
            return _data.WatchFolders.ToList();
        }
    }

    public GameEntry AddManualGame(
        string name,
        string executablePath,
        string category = "Ação",
        string? coverPath = null,
        string? heroPath = null,
        string? arguments = null,
        string source = "Manual")
    {
        string cleanPath = executablePath.Trim().Trim('"');
        string cleanName = string.IsNullOrWhiteSpace(name)
            ? Path.GetFileNameWithoutExtension(cleanPath)
            : name.Trim();
        string cleanCat = string.IsNullOrWhiteSpace(category) ? "Ação" : category.Trim();
        string workDir = File.Exists(cleanPath)
            ? (Path.GetDirectoryName(cleanPath) ?? string.Empty)
            : string.Empty;

        GameEntry result;
        lock (_lock)
        {
            var existing = _data.Games.FirstOrDefault(g =>
                string.Equals(g.ExecutablePath, cleanPath, StringComparison.OrdinalIgnoreCase));

            if (existing != null)
            {
                if (!string.IsNullOrWhiteSpace(name)) existing.Name = cleanName;
                if (!string.IsNullOrWhiteSpace(category)) existing.Category = cleanCat;
                if (!string.IsNullOrWhiteSpace(coverPath)) existing.CoverPath = coverPath;
                if (!string.IsNullOrWhiteSpace(heroPath)) existing.HeroPath = heroPath;
                if (!string.IsNullOrWhiteSpace(arguments)) existing.Arguments = arguments;
                result = existing;
            }
            else
            {
                result = new GameEntry
                {
                    Name = cleanName,
                    ExecutablePath = cleanPath,
                    WorkingDirectory = workDir,
                    Arguments = arguments ?? string.Empty,
                    Category = cleanCat,
                    CoverPath = coverPath,
                    HeroPath = heroPath,
                    Source = source
                };
                _data.Games.Add(result);
            }
            _generatedImageCache.Remove("cover_" + result.Id);
            _generatedImageCache.Remove("hero_" + result.Id);
            SaveLocked();
        }
        LibraryChanged?.Invoke();
        return result;
    }

    public bool UpdateGame(GameEntry updated)
    {
        lock (_lock)
        {
            var existing = _data.Games.FirstOrDefault(g => g.Id == updated.Id);
            if (existing == null) return false;
            existing.Name = updated.Name;
            existing.ExecutablePath = updated.ExecutablePath;
            existing.WorkingDirectory = updated.WorkingDirectory;
            existing.Arguments = updated.Arguments;
            existing.Category = updated.Category;
            existing.CoverPath = updated.CoverPath;
            existing.HeroPath = updated.HeroPath;
            _generatedImageCache.Remove("cover_" + existing.Id);
            _generatedImageCache.Remove("hero_" + existing.Id);
            SaveLocked();
        }
        LibraryChanged?.Invoke();
        return true;
    }

    public bool RemoveGame(string id)
    {
        bool removed;
        lock (_lock)
        {
            removed = _data.Games.RemoveAll(g => g.Id == id) > 0;
            if (removed)
            {
                _generatedImageCache.Remove("cover_" + id);
                _generatedImageCache.Remove("hero_" + id);
                SaveLocked();
            }
        }
        if (removed) LibraryChanged?.Invoke();
        return removed;
    }

    public int AddWatchFolder(string folderPath)
    {
        string clean = folderPath.Trim().Trim('"').TrimEnd('\\');
        if (string.IsNullOrWhiteSpace(clean) || !Directory.Exists(clean)) return 0;

        lock (_lock)
        {
            if (!_data.WatchFolders.Any(f => string.Equals(f, clean, StringComparison.OrdinalIgnoreCase)))
            {
                _data.WatchFolders.Add(clean);
                SaveLocked();
            }
        }
        return RescanWatchFolders();
    }

    public void RemoveWatchFolder(string folderPath)
    {
        lock (_lock)
        {
            if (_data.WatchFolders.RemoveAll(f => string.Equals(f, folderPath, StringComparison.OrdinalIgnoreCase)) > 0)
            {
                SaveLocked();
            }
        }
        LibraryChanged?.Invoke();
    }

    public int RescanWatchFolders()
    {
        List<string> folders;
        lock (_lock) folders = _data.WatchFolders.ToList();

        int addedCount = 0;
        foreach (string folder in folders)
        {
            if (!Directory.Exists(folder)) continue;
            addedCount += ScanFolderInternal(folder);
        }
        if (addedCount > 0) LibraryChanged?.Invoke();
        return addedCount;
    }

    private int ScanFolderInternal(string rootFolder)
    {
        int added = 0;
        try
        {
            // Direct .exe / .lnk files placed inside rootFolder
            foreach (string file in Directory.GetFiles(rootFolder))
            {
                string ext = Path.GetExtension(file).ToLowerInvariant();
                if (ext is not (".exe" or ".lnk")) continue;
                if (ext == ".exe" && IsIgnoredExe(file)) continue;

                string name = Path.GetFileNameWithoutExtension(file);
                if (AddIfNewFolderGame(name, file)) added++;
            }

            // One subfolder per game (classic C:\Games\God of War\GoW.exe layout)
            foreach (string sub in Directory.GetDirectories(rootFolder))
            {
                string? bestExe = FindMainExeInGameFolder(sub);
                if (bestExe != null)
                {
                    string folderName = Path.GetFileName(sub);
                    if (AddIfNewFolderGame(folderName, bestExe)) added++;
                }
            }
        }
        catch
        {
        }
        return added;
    }

    private bool AddIfNewFolderGame(string name, string exePath)
    {
        lock (_lock)
        {
            if (_data.Games.Any(g => string.Equals(g.ExecutablePath, exePath, StringComparison.OrdinalIgnoreCase)))
            {
                return false;
            }
            _data.Games.Add(new GameEntry
            {
                Name = name,
                ExecutablePath = exePath,
                WorkingDirectory = Path.GetDirectoryName(exePath) ?? string.Empty,
                Category = GuessCategory(name),
                Source = "Pasta"
            });
            SaveLocked();
            return true;
        }
    }

    private static string? FindMainExeInGameFolder(string gameFolder)
    {
        try
        {
            var candidates = new List<FileInfo>();
            void Collect(string dir, int depth)
            {
                if (depth > 2) return;
                foreach (string f in Directory.GetFiles(dir, "*.exe"))
                {
                    if (!IsIgnoredExe(f)) candidates.Add(new FileInfo(f));
                }
                foreach (string sub in Directory.GetDirectories(dir))
                {
                    string sn = Path.GetFileName(sub).ToLowerInvariant();
                    if (sn is "__redist" or "_commonredist" or "redist" or "directx" or "engine") continue;
                    Collect(sub, depth + 1);
                }
            }
            Collect(gameFolder, 0);
            if (candidates.Count == 0) return null;

            string folderLower = Path.GetFileName(gameFolder).ToLowerInvariant().Replace(" ", "");
            var exactMatch = candidates.FirstOrDefault(fi =>
                Path.GetFileNameWithoutExtension(fi.Name).ToLowerInvariant().Replace(" ", "").Contains(folderLower) &&
                fi.DirectoryName == gameFolder);
            if (exactMatch != null) return exactMatch.FullName;

            return candidates.OrderByDescending(f => f.Length).First().FullName;
        }
        catch
        {
            return null;
        }
    }

    private static bool IsIgnoredExe(string filePath)
    {
        string fn = Path.GetFileNameWithoutExtension(filePath).ToLowerInvariant();
        return IgnoredExePrefixes.Any(prefix => fn.StartsWith(prefix, StringComparison.Ordinal) || fn.Contains("crashreporter"));
    }

    public int ImportSteamGames()
    {
        string? steamRoot = FindSteamRoot();
        if (steamRoot == null) return 0;

        var steamLibs = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        string mainApps = Path.Combine(steamRoot, "steamapps");
        if (Directory.Exists(mainApps)) steamLibs.Add(mainApps);

        string vdfPath = Path.Combine(mainApps, "libraryfolders.vdf");
        if (File.Exists(vdfPath))
        {
            try
            {
                string content = File.ReadAllText(vdfPath);
                foreach (Match m in Regex.Matches(content, "\"path\"\\s+\"([^\"]+)\""))
                {
                    string libPath = m.Groups[1].Value.Replace(@"\\", @"\");
                    string apps = Path.Combine(libPath, "steamapps");
                    if (Directory.Exists(apps)) steamLibs.Add(apps);
                }
            }
            catch
            {
            }
        }

        string cacheDir = Path.Combine(steamRoot, "appcache", "librarycache");
        int addedOrUpdated = 0;

        foreach (string lib in steamLibs)
        {
            try
            {
                foreach (string acf in Directory.GetFiles(lib, "appmanifest_*.acf"))
                {
                    string text = File.ReadAllText(acf);
                    string appId = Regex.Match(text, "\"appid\"\\s+\"(\\d+)\"").Groups[1].Value;
                    string name = Regex.Match(text, "\"name\"\\s+\"([^\"]+)\"").Groups[1].Value;
                    if (string.IsNullOrEmpty(appId) || string.IsNullOrEmpty(name)) continue;
                    if (appId == "228980" || name.Contains("Proton", StringComparison.OrdinalIgnoreCase) ||
                        name.Contains("Steamworks", StringComparison.OrdinalIgnoreCase)) continue;

                    (string? cover, string? hero) = FindSteamArtwork(cacheDir, appId);
                    string uri = $"steam://rungameid/{appId}";

                    lock (_lock)
                    {
                        var existing = _data.Games.FirstOrDefault(g =>
                            string.Equals(g.ExecutablePath, uri, StringComparison.OrdinalIgnoreCase));
                        if (existing == null)
                        {
                            _data.Games.Add(new GameEntry
                            {
                                Name = name,
                                ExecutablePath = uri,
                                Category = GuessCategory(name),
                                CoverPath = cover,
                                HeroPath = hero,
                                Source = "Steam"
                            });
                            addedOrUpdated++;
                        }
                        else if (existing.CoverPath == null && cover != null)
                        {
                            existing.CoverPath = cover;
                            existing.HeroPath ??= hero;
                            _generatedImageCache.Remove("cover_" + existing.Id);
                            _generatedImageCache.Remove("hero_" + existing.Id);
                            addedOrUpdated++;
                        }
                        SaveLocked();
                    }
                }
            }
            catch
            {
            }
        }

        if (addedOrUpdated > 0) LibraryChanged?.Invoke();
        return addedOrUpdated;
    }

    private static string? FindSteamRoot()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Valve\Steam");
            string? regPath = key?.GetValue("SteamPath")?.ToString()?.Replace('/', '\\');
            if (!string.IsNullOrWhiteSpace(regPath) && Directory.Exists(regPath)) return regPath;
        }
        catch
        {
        }
        string pf86 = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86), "Steam");
        return Directory.Exists(pf86) ? pf86 : null;
    }

    private static (string? Cover, string? Hero) FindSteamArtwork(string cacheDir, string appId)
    {
        if (!Directory.Exists(cacheDir)) return (null, null);

        string[] coverCandidates =
        {
            Path.Combine(cacheDir, $"{appId}_library_600x900.jpg"),
            Path.Combine(cacheDir, appId, "library_600x900.jpg"),
            Path.Combine(cacheDir, appId, "library_capsule.jpg"),
            Path.Combine(cacheDir, $"{appId}_header.jpg"),
            Path.Combine(cacheDir, appId, "header.jpg")
        };
        string[] heroCandidates =
        {
            Path.Combine(cacheDir, $"{appId}_library_hero.jpg"),
            Path.Combine(cacheDir, appId, "library_hero.jpg"),
            Path.Combine(cacheDir, $"{appId}_header.jpg"),
            Path.Combine(cacheDir, appId, "header.jpg")
        };

        string? cover = coverCandidates.FirstOrDefault(File.Exists);
        string? hero = heroCandidates.FirstOrDefault(File.Exists);
        return (cover, hero);
    }

    public bool HasRealCover(GameEntry entry) =>
        !string.IsNullOrWhiteSpace(entry.CoverPath) && File.Exists(entry.CoverPath);

    public bool HasRealHero(GameEntry entry) =>
        !string.IsNullOrWhiteSpace(entry.HeroPath) && File.Exists(entry.HeroPath);

    public bool LaunchGame(string id, out string message, out string gameName)
    {
        GameEntry? entry;
        lock (_lock)
        {
            entry = _data.Games.FirstOrDefault(g => g.Id == id);
        }
        if (entry == null)
        {
            gameName = string.Empty;
            message = "Jogo não encontrado na biblioteca.";
            return false;
        }
        gameName = entry.Name;

        string target = entry.ExecutablePath?.Trim() ?? string.Empty;
        bool isUri = target.Contains("://", StringComparison.Ordinal);
        if (!isUri && !File.Exists(target))
        {
            message = $"Arquivo não encontrado no PC: {target}";
            return false;
        }

        try
        {
            string workDir = entry.WorkingDirectory;
            if ((string.IsNullOrWhiteSpace(workDir) || !Directory.Exists(workDir)) && !isUri)
            {
                workDir = Path.GetDirectoryName(target) ?? string.Empty;
            }

            var psi = new ProcessStartInfo
            {
                FileName = target,
                Arguments = entry.Arguments ?? string.Empty,
                UseShellExecute = true
            };
            if (!string.IsNullOrWhiteSpace(workDir) && Directory.Exists(workDir))
            {
                psi.WorkingDirectory = workDir;
            }
            var proc = Process.Start(psi);
            lock (_lock)
            {
                _activeGameId = entry.Id;
                _activeGameProcess = proc;
            }
            message = $"Iniciando {entry.Name}...";
            return true;
        }
        catch (Exception ex)
        {
            message = $"Erro ao abrir {entry.Name}: {ex.Message}";
            return false;
        }
    }

    public void StopRunningGame()
    {
        Process? proc;
        lock (_lock)
        {
            proc = _activeGameProcess;
            _activeGameProcess = null;
            _activeGameId = null;
        }
        if (proc != null)
        {
            try
            {
                if (!proc.HasExited)
                {
                    if (!proc.CloseMainWindow())
                    {
                        proc.Kill(entireProcessTree: true);
                    }
                    else if (!proc.WaitForExit(1500))
                    {
                        proc.Kill(entireProcessTree: true);
                    }
                }
                proc.Dispose();
            }
            catch
            {
            }
        }
    }

    public (byte[] Bytes, string Mime) GetCoverImageBytes(string id)
    {
        GameEntry? entry;
        lock (_lock) entry = _data.Games.FirstOrDefault(g => g.Id == id);
        if (entry == null) return (Array.Empty<byte>(), "image/png");

        if (!string.IsNullOrWhiteSpace(entry.CoverPath) && File.Exists(entry.CoverPath))
        {
            try { return (File.ReadAllBytes(entry.CoverPath), MimeFromPath(entry.CoverPath)); } catch { }
        }

        string cacheKey = "cover_" + id;
        lock (_lock)
        {
            if (_generatedImageCache.TryGetValue(cacheKey, out var cached)) return cached;
        }

        byte[] png = GenerateCoverCardPng(entry.Name, entry.ExecutablePath);
        var res = (png, "image/png");
        lock (_lock) _generatedImageCache[cacheKey] = res;
        return res;
    }

    public (byte[] Bytes, string Mime) GetHeroImageBytes(string id)
    {
        GameEntry? entry;
        lock (_lock) entry = _data.Games.FirstOrDefault(g => g.Id == id);
        if (entry == null) return (Array.Empty<byte>(), "image/png");

        if (!string.IsNullOrWhiteSpace(entry.HeroPath) && File.Exists(entry.HeroPath))
        {
            try { return (File.ReadAllBytes(entry.HeroPath), MimeFromPath(entry.HeroPath)); } catch { }
        }
        if (!string.IsNullOrWhiteSpace(entry.CoverPath) && File.Exists(entry.CoverPath))
        {
            try { return (File.ReadAllBytes(entry.CoverPath), MimeFromPath(entry.CoverPath)); } catch { }
        }

        string cacheKey = "hero_" + id;
        lock (_lock)
        {
            if (_generatedImageCache.TryGetValue(cacheKey, out var cached)) return cached;
        }

        byte[] png = GenerateHeroBannerPng(entry.Name, entry.ExecutablePath);
        var res = (png, "image/png");
        lock (_lock) _generatedImageCache[cacheKey] = res;
        return res;
    }

    public BrowseResult BrowseDirectory(string? path)
    {
        string clean = (path ?? string.Empty).Trim();
        var entries = new List<BrowseEntry>();

        if (string.IsNullOrEmpty(clean) || !Directory.Exists(clean))
        {
            foreach (var d in DriveInfo.GetDrives())
            {
                try
                {
                    if (!d.IsReady) continue;
                    string label = string.IsNullOrWhiteSpace(d.VolumeLabel)
                        ? d.Name
                        : $"{d.Name} ({d.VolumeLabel})";
                    entries.Add(new BrowseEntry(label, d.Name, true));
                }
                catch
                {
                }
            }
            return new BrowseResult(string.Empty, null, entries);
        }

        try
        {
            foreach (string dir in Directory.GetDirectories(clean).OrderBy(x => x, StringComparer.OrdinalIgnoreCase))
            {
                try
                {
                    var di = new DirectoryInfo(dir);
                    if ((di.Attributes & FileAttributes.System) != 0) continue;
                    entries.Add(new BrowseEntry(di.Name, di.FullName, true));
                }
                catch
                {
                }
            }
            foreach (string file in Directory.GetFiles(clean).OrderBy(x => x, StringComparer.OrdinalIgnoreCase))
            {
                string ext = Path.GetExtension(file).ToLowerInvariant();
                if (ext is ".exe" or ".lnk" or ".bat")
                {
                    entries.Add(new BrowseEntry(Path.GetFileName(file), file, false));
                }
            }
        }
        catch
        {
        }

        string trimmed = clean.TrimEnd('\\');
        string? parent = trimmed.Length <= 2 ? string.Empty : (Path.GetDirectoryName(trimmed) ?? string.Empty);
        return new BrowseResult(clean, parent, entries);
    }

    private static byte[] GenerateCoverCardPng(string title, string exePath)
    {
        using var bmp = new Bitmap(400, 400);
        using var g = Graphics.FromImage(bmp);
        g.SmoothingMode = SmoothingMode.HighQuality;
        g.InterpolationMode = InterpolationMode.HighQualityBicubic;
        g.PixelOffsetMode = PixelOffsetMode.HighQuality;

        int hash = Math.Abs(title.GetHashCode());
        Color top = Color.FromArgb(20 + (hash % 24), 34 + ((hash >> 4) % 36), 68 + ((hash >> 8) % 60));
        Color bot = Color.FromArgb(10, 14, 22);
        using (var bg = new LinearGradientBrush(new Rectangle(0, 0, 400, 400), top, bot, 135f))
        {
            g.FillRectangle(bg, 0, 0, 400, 400);
        }

        using var iconBmp = ExtractBestIconBitmap(exePath);
        if (iconBmp != null)
        {
            Rectangle src = GetOpaqueBounds(iconBmp);
            g.DrawImage(iconBmp, new Rectangle(0, 0, 400, 400), src, GraphicsUnit.Pixel);
        }

        using var ms = new MemoryStream();
        bmp.Save(ms, ImageFormat.Png);
        return ms.ToArray();
    }

    private static byte[] GenerateHeroBannerPng(string title, string exePath)
    {
        using var bmp = new Bitmap(960, 540);
        using var g = Graphics.FromImage(bmp);
        g.SmoothingMode = SmoothingMode.HighQuality;
        g.InterpolationMode = InterpolationMode.HighQualityBicubic;

        int hash = Math.Abs(title.GetHashCode());
        Color left = Color.FromArgb(14, 20, 34);
        Color right = Color.FromArgb(24 + (hash % 30), 46 + ((hash >> 4) % 45), 95 + ((hash >> 8) % 65));
        using (var bg = new LinearGradientBrush(new Rectangle(0, 0, 960, 540), left, right, 25f))
        {
            g.FillRectangle(bg, 0, 0, 960, 540);
        }

        using var iconBmp = ExtractBestIconBitmap(exePath);
        if (iconBmp != null)
        {
            Rectangle src = GetOpaqueBounds(iconBmp);
            g.DrawImage(iconBmp, new Rectangle(520, 70, 380, 380), src, GraphicsUnit.Pixel);
        }

        using var ms = new MemoryStream();
        bmp.Save(ms, ImageFormat.Png);
        return ms.ToArray();
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern uint PrivateExtractIcons(
        string lpszFile,
        int nIconIndex,
        int cxIcon,
        int cyIcon,
        IntPtr[] phicon,
        uint[] piconid,
        uint nIcons,
        uint flags);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr hIcon);

    private static Bitmap? ExtractBestIconBitmap(string exePath)
    {
        if (string.IsNullOrWhiteSpace(exePath) || !File.Exists(exePath))
        {
            return null;
        }
        try
        {
            IntPtr[] handles = new IntPtr[1];
            uint[] ids = new uint[1];
            uint extracted = PrivateExtractIcons(exePath, 0, 256, 256, handles, ids, 1, 0);
            if (extracted > 0 && handles[0] != IntPtr.Zero)
            {
                try
                {
                    using Icon ic = Icon.FromHandle(handles[0]);
                    return new Bitmap(ic.ToBitmap());
                }
                finally
                {
                    DestroyIcon(handles[0]);
                }
            }
        }
        catch
        {
        }

        try
        {
            using Icon? assoc = Icon.ExtractAssociatedIcon(exePath);
            if (assoc != null)
            {
                return assoc.ToBitmap();
            }
        }
        catch
        {
        }
        return null;
    }

    private static Rectangle GetOpaqueBounds(Bitmap bmp)
    {
        int minX = bmp.Width;
        int minY = bmp.Height;
        int maxX = -1;
        int maxY = -1;

        for (int y = 0; y < bmp.Height; y++)
        {
            for (int x = 0; x < bmp.Width; x++)
            {
                if (bmp.GetPixel(x, y).A > 20)
                {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }

        if (maxX < minX || maxY < minY)
        {
            return new Rectangle(0, 0, bmp.Width, bmp.Height);
        }
        return new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
    }

    private static string MimeFromPath(string path) => Path.GetExtension(path).ToLowerInvariant() switch
    {
        ".jpg" or ".jpeg" => "image/jpeg",
        ".webp" => "image/webp",
        _ => "image/png"
    };

    private static string GuessCategory(string name)
    {
        string n = name.ToLowerInvariant();
        if (n.Contains("forza") || n.Contains("need for speed") || n.Contains("f1 ") || n.Contains("moto") || n.Contains("racing") || n.Contains("assetto")) return "Corrida";
        if (n.Contains("fifa") || n.Contains("fc 2") || n.Contains("pes") || n.Contains("efootball") || n.Contains("nba") || n.Contains("rocket")) return "Esportes";
        if (n.Contains("counter") || n.Contains("call of duty") || n.Contains("valorant") || n.Contains("halo") || n.Contains("doom") || n.Contains("resident") || n.Contains("battlefield")) return "Tiro";
        if (n.Contains("witcher") || n.Contains("elden") || n.Contains("final fantasy") || n.Contains("cyberpunk") || n.Contains("skyrim") || n.Contains("baldur")) return "RPG";
        return "Ação";
    }
}
