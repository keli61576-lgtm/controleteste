using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DualSensePCBridge;

public sealed class HubHttpServer : IDisposable
{
    public const int HubPort = 45824;

    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
        PropertyNameCaseInsensitive = true
    };

    private readonly GameLibraryService _library;
    private readonly Control _uiInvoker;
    private volatile bool _running;
    private TcpListener? _listener;
    private Thread? _acceptThread;

    public event Action<string>? LaunchRequested;

    public HubHttpServer(GameLibraryService library, Control uiInvoker)
    {
        _library = library;
        _uiInvoker = uiInvoker;
    }

    public void Start()
    {
        Stop();
        try
        {
            _listener = new TcpListener(IPAddress.Any, HubPort);
            _listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _listener.Start(16);
            _running = true;

            _acceptThread = new Thread(AcceptLoop) { IsBackground = true, Name = "HubHttpAccept" };
            _acceptThread.Start();
        }
        catch
        {
        }
    }

    private void AcceptLoop()
    {
        while (_running)
        {
            try
            {
                var listener = _listener;
                if (listener == null) break;
                TcpClient client = listener.AcceptTcpClient();
                _ = Task.Run(() => HandleClientAsync(client));
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void HandleClientAsync(TcpClient client)
    {
        using (client)
        {
            try
            {
                client.NoDelay = true;
                client.ReceiveTimeout = 4000;
                client.SendTimeout = 4000;
                using NetworkStream stream = client.GetStream();

                if (!TryReadHttpRequest(stream, out string method, out string rawUrl, out string body))
                {
                    return;
                }

                string path = rawUrl;
                string query = string.Empty;
                int qIdx = rawUrl.IndexOf('?');
                if (qIdx >= 0)
                {
                    path = rawUrl[..qIdx];
                    query = rawUrl[(qIdx + 1)..];
                }

                if (method == "GET" && path == "/api/games")
                {
                    var games = _library.GetGamesSnapshot();
                    var payload = new
                    {
                        pcName = Environment.MachineName,
                        runningGameId = _library.RunningGameId,
                        watchFolders = _library.GetWatchFoldersSnapshot(),
                        games = games.ConvertAll(g => new
                        {
                            id = g.Id,
                            name = g.Name,
                            exePath = g.ExecutablePath,
                            category = g.Category,
                            source = g.Source,
                            hasCover = _library.HasRealCover(g),
                            hasHero = _library.HasRealHero(g)
                        })
                    };
                    WriteJson(stream, 200, payload);
                    return;
                }

                if (method == "GET" && path.StartsWith("/api/cover/", StringComparison.Ordinal))
                {
                    string id = Uri.UnescapeDataString(path["/api/cover/".Length..]);
                    var (bytes, mime) = _library.GetCoverImageBytes(id);
                    if (bytes.Length == 0)
                    {
                        WriteStatus(stream, 404, "Not Found");
                        return;
                    }
                    WriteBytes(stream, 200, mime, bytes, cacheMaxAgeSec: 30);
                    return;
                }

                if (method == "GET" && path.StartsWith("/api/hero/", StringComparison.Ordinal))
                {
                    string id = Uri.UnescapeDataString(path["/api/hero/".Length..]);
                    var (bytes, mime) = _library.GetHeroImageBytes(id);
                    if (bytes.Length == 0)
                    {
                        WriteStatus(stream, 404, "Not Found");
                        return;
                    }
                    WriteBytes(stream, 200, mime, bytes, cacheMaxAgeSec: 30);
                    return;
                }

                if (method == "GET" && path == "/api/browse")
                {
                    string targetPath = ExtractQueryParam(query, "path");
                    var res = _library.BrowseDirectory(targetPath);
                    WriteJson(stream, 200, res);
                    return;
                }

                if (method == "POST" && path.StartsWith("/api/launch/", StringComparison.Ordinal))
                {
                    string id = Uri.UnescapeDataString(path["/api/launch/".Length..]);
                    bool ok = false;
                    string msg = string.Empty;
                    string gameName = string.Empty;
                    if (_uiInvoker.IsHandleCreated && !_uiInvoker.IsDisposed)
                    {
                        _uiInvoker.Invoke(() =>
                        {
                            ok = _library.LaunchGame(id, out msg, out gameName);
                        });
                    }
                    else
                    {
                        ok = _library.LaunchGame(id, out msg, out gameName);
                    }
                    if (ok) LaunchRequested?.Invoke(gameName);
                    WriteJson(stream, ok ? 200 : 400, new { ok, message = msg, gameName });
                    return;
                }

                if (method == "POST" && path == "/api/stop-game")
                {
                    _library.StopRunningGame();
                    WriteJson(stream, 200, new { ok = true });
                    return;
                }

                if (method == "POST" && path == "/api/games/add")
                {
                    var req = JsonSerializer.Deserialize<AddGameRequest>(body, JsonOpts);
                    if (req == null || string.IsNullOrWhiteSpace(req.ExePath))
                    {
                        WriteJson(stream, 400, new { ok = false, message = "Caminho do executável vazio." });
                        return;
                    }
                    var added = _library.AddManualGame(
                        req.Name ?? string.Empty,
                        req.ExePath,
                        req.Category ?? "Ação",
                        req.CoverPath,
                        req.HeroPath
                    );
                    WriteJson(stream, 200, new { ok = true, game = added });
                    return;
                }

                if (method == "POST" && path == "/api/folders/add")
                {
                    var req = JsonSerializer.Deserialize<AddFolderRequest>(body, JsonOpts);
                    if (req == null || string.IsNullOrWhiteSpace(req.FolderPath))
                    {
                        WriteJson(stream, 400, new { ok = false, message = "Caminho da pasta vazio." });
                        return;
                    }
                    int count = _library.AddWatchFolder(req.FolderPath);
                    WriteJson(stream, 200, new { ok = true, added = count });
                    return;
                }

                if (method == "POST" && path == "/api/folders/delete")
                {
                    var req = JsonSerializer.Deserialize<AddFolderRequest>(body, JsonOpts);
                    if (req == null || string.IsNullOrWhiteSpace(req.FolderPath))
                    {
                        WriteJson(stream, 400, new { ok = false, message = "Caminho da pasta vazio." });
                        return;
                    }
                    _library.RemoveWatchFolder(req.FolderPath);
                    WriteJson(stream, 200, new { ok = true });
                    return;
                }

                if (method == "POST" && path == "/api/folders/rescan")
                {
                    int added = _library.RescanWatchFolders();
                    WriteJson(stream, 200, new { ok = true, added });
                    return;
                }

                if (method == "POST" && path.StartsWith("/api/games/delete/", StringComparison.Ordinal))
                {
                    string id = Uri.UnescapeDataString(path["/api/games/delete/".Length..]);
                    bool ok = _library.RemoveGame(id);
                    WriteJson(stream, 200, new { ok });
                    return;
                }

                if (method == "POST" && path == "/api/scan-steam")
                {
                    int added = _library.ImportSteamGames();
                    WriteJson(stream, 200, new { ok = true, added });
                    return;
                }

                WriteStatus(stream, 404, "Not Found");
            }
            catch
            {
            }
        }
    }

    private static bool TryReadHttpRequest(
        NetworkStream stream,
        out string method,
        out string url,
        out string body)
    {
        method = string.Empty;
        url = string.Empty;
        body = string.Empty;

        using var headerMs = new MemoryStream();
        byte[] tmp = new byte[4096];
        int headerEnd = -1;

        while (headerMs.Length < 65536)
        {
            int n = stream.Read(tmp, 0, tmp.Length);
            if (n <= 0) return false;
            headerMs.Write(tmp, 0, n);
            byte[] buf = headerMs.GetBuffer();
            int len = (int)headerMs.Length;
            headerEnd = IndexOfHeaderEnd(buf, len);
            if (headerEnd >= 0) break;
        }
        if (headerEnd < 0) return false;

        byte[] fullBuf = headerMs.GetBuffer();
        int totalRead = (int)headerMs.Length;
        string headerText = Encoding.UTF8.GetString(fullBuf, 0, headerEnd);
        string[] lines = headerText.Split(new[] { "\r\n" }, StringSplitOptions.None);
        if (lines.Length == 0) return false;

        string[] firstParts = lines[0].Split(' ');
        if (firstParts.Length < 2) return false;
        method = firstParts[0].ToUpperInvariant();
        url = firstParts[1];

        int contentLength = 0;
        for (int i = 1; i < lines.Length; i++)
        {
            if (lines[i].StartsWith("Content-Length:", StringComparison.OrdinalIgnoreCase))
            {
                int.TryParse(lines[i]["Content-Length:".Length..].Trim(), out contentLength);
            }
        }

        if (contentLength > 0 && contentLength <= 2 * 1024 * 1024)
        {
            int bodyOffset = headerEnd + 4;
            int alreadyHave = totalRead - bodyOffset;
            byte[] bodyBytes = new byte[contentLength];
            if (alreadyHave > 0)
            {
                int toCopy = Math.Min(alreadyHave, contentLength);
                Buffer.BlockCopy(fullBuf, bodyOffset, bodyBytes, 0, toCopy);
            }
            int pos = Math.Max(0, alreadyHave);
            while (pos < contentLength)
            {
                int n = stream.Read(bodyBytes, pos, contentLength - pos);
                if (n <= 0) break;
                pos += n;
            }
            body = Encoding.UTF8.GetString(bodyBytes, 0, pos);
        }
        return true;
    }

    private static int IndexOfHeaderEnd(byte[] buf, int len)
    {
        for (int i = 0; i <= len - 4; i++)
        {
            if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n')
            {
                return i;
            }
        }
        return -1;
    }

    private static string ExtractQueryParam(string query, string key)
    {
        if (string.IsNullOrEmpty(query)) return string.Empty;
        foreach (string pair in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = pair.IndexOf('=');
            if (eq < 0) continue;
            if (string.Equals(pair[..eq], key, StringComparison.OrdinalIgnoreCase))
            {
                return Uri.UnescapeDataString(pair[(eq + 1)..].Replace('+', ' '));
            }
        }
        return string.Empty;
    }

    private static void WriteJson(Stream s, int statusCode, object obj)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(obj, JsonOpts));
        WriteBytes(s, statusCode, "application/json; charset=utf-8", bytes, cacheMaxAgeSec: 0);
    }

    private static void WriteStatus(Stream s, int code, string text)
    {
        byte[] bytes = Encoding.UTF8.GetBytes(text);
        WriteBytes(s, code, "text/plain; charset=utf-8", bytes, cacheMaxAgeSec: 0);
    }

    private static void WriteBytes(Stream s, int code, string mime, byte[] payload, int cacheMaxAgeSec)
    {
        string reason = code == 200 ? "OK" : code == 404 ? "Not Found" : "Bad Request";
        string cacheHdr = cacheMaxAgeSec > 0
            ? $"Cache-Control: public, max-age={cacheMaxAgeSec}\r\n"
            : "Cache-Control: no-store\r\n";

        string hdr =
            $"HTTP/1.1 {code} {reason}\r\n" +
            $"Content-Type: {mime}\r\n" +
            $"Content-Length: {payload.Length}\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            cacheHdr +
            "Connection: close\r\n\r\n";
        byte[] hdrBytes = Encoding.ASCII.GetBytes(hdr);
        s.Write(hdrBytes, 0, hdrBytes.Length);
        s.Write(payload, 0, payload.Length);
        s.Flush();
    }

    public void Stop()
    {
        _running = false;
        try { _listener?.Stop(); } catch { }
        _listener = null;
    }

    public void Dispose() => Stop();

    private sealed class AddGameRequest
    {
        public string? Name { get; set; }
        public string? ExePath { get; set; }
        public string? Category { get; set; }
        public string? CoverPath { get; set; }
        public string? HeroPath { get; set; }
    }

    private sealed class AddFolderRequest
    {
        public string? FolderPath { get; set; }
    }
}
