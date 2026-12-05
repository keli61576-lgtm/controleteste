using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Threading;
using System.Windows.Forms;

namespace DualSensePCBridge;

public enum VideoEncoderPreference
{
    Auto,
    Nvenc,
    MediaFoundation,
    Software
}

public sealed record VideoStreamConfig(
    int Width = 1280,
    int Height = 720,
    int Fps = 60,
    int BitrateMbps = 16,
    VideoEncoderPreference EncoderPreference = VideoEncoderPreference.Auto
);

public sealed class VideoStreamService : IDisposable
{
    public const int VideoPort = 45822;

    private static readonly byte[] AnnexBStartCode = { 0x00, 0x00, 0x00, 0x01 };

    private readonly object _lock = new();
    private VideoStreamConfig _config = new();

    private volatile bool _running;
    private TcpListener? _listener;
    private TcpClient? _activeClient;
    private Process? _activeFfmpeg;
    private Thread? _acceptThread;

    public bool IsStreaming { get; private set; }
    public string CurrentEncoderName { get; private set; } = "-";
    public int CurrentFps { get; private set; }

    public event Action<string>? StatusChanged;
    public event Action<bool>? StreamingStateChanged;

    public void Start()
    {
        Stop();
        try
        {
            _listener = new TcpListener(IPAddress.Any, VideoPort);
            _listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _listener.Start(2);

            _running = true;
            string? ffmpegPath = FindFfmpegPath();
            StatusChanged?.Invoke(ffmpegPath != null
                ? $"Vídeo pronto (TCP {VideoPort} • NVIDIA NVENC / FFmpeg OK)"
                : "Vídeo: ffmpeg.exe não encontrado na pasta do programa!");

            _acceptThread = new Thread(AcceptLoop) { IsBackground = true, Name = "VideoStreamAccept" };
            _acceptThread.Start();
        }
        catch (Exception ex)
        {
            StatusChanged?.Invoke($"Erro ao iniciar servidor de vídeo: {ex.Message}");
        }
    }

    public void UpdateConfig(VideoStreamConfig nextConfig)
    {
        bool restartNeeded;
        lock (_lock)
        {
            restartNeeded = _config != nextConfig && IsStreaming;
            _config = nextConfig;
        }
        if (restartNeeded)
        {
            ForceRestartClientStream();
        }
    }

    private void ForceRestartClientStream()
    {
        lock (_lock)
        {
            KillFfmpegLocked();
            try { _activeClient?.Close(); } catch { }
            _activeClient = null;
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
                client.NoDelay = true;
                client.SendBufferSize = 65536;
                client.SendTimeout = 2500;

                // Replace any previous stale viewer
                ForceRestartClientStream();

                lock (_lock)
                {
                    _activeClient = client;
                }

                var streamThread = new Thread(() => ServeClient(client))
                {
                    IsBackground = true,
                    Name = "VideoStreamClient"
                };
                streamThread.Start();
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void ServeClient(TcpClient client)
    {
        string remoteIp = ((IPEndPoint?)client.Client.RemoteEndPoint)?.Address.ToString() ?? "Celular";
        string? ffmpegPath = FindFfmpegPath();
        if (ffmpegPath == null)
        {
            StatusChanged?.Invoke("ffmpeg.exe ausente! Coloque ffmpeg.exe ao lado do DualSensePCBridge.exe.");
            try { client.Close(); } catch { }
            return;
        }

        VideoStreamConfig cfg;
        lock (_lock) cfg = _config;

        try
        {
            NetworkStream netOut = client.GetStream();

            // Send 9-byte stream header: VID1 + width(2B) + height(2B) + fps(1B)
            byte[] header = new byte[9];
            header[0] = (byte)'V';
            header[1] = (byte)'I';
            header[2] = (byte)'D';
            header[3] = (byte)'1';
            header[4] = (byte)(cfg.Width >> 8);
            header[5] = (byte)(cfg.Width & 0xFF);
            header[6] = (byte)(cfg.Height >> 8);
            header[7] = (byte)(cfg.Height & 0xFF);
            header[8] = (byte)cfg.Fps;
            netOut.Write(header, 0, header.Length);
            netOut.Flush();

            IsStreaming = true;
            StreamingStateChanged?.Invoke(true);

            foreach (var (tierName, args) in BuildEncoderTiers(cfg))
            {
                if (!_running || !IsStillActiveClient(client)) break;

                CurrentEncoderName = tierName;
                StatusChanged?.Invoke($"Transmitindo tela ({cfg.Width}x{cfg.Height}@{cfg.Fps} • {tierName}) → {remoteIp}");

                bool emittedFrames = RunFfmpegPipeline(ffmpegPath, args, client, netOut, out bool clientDisconnected);
                if (clientDisconnected || !_running || !IsStillActiveClient(client))
                {
                    break;
                }
                if (emittedFrames)
                {
                    break;
                }
            }
        }
        catch
        {
        }
        finally
        {
            IsStreaming = false;
            CurrentFps = 0;
            StreamingStateChanged?.Invoke(false);
            lock (_lock)
            {
                KillFfmpegLocked();
                if (ReferenceEquals(_activeClient, client))
                {
                    _activeClient = null;
                }
            }
            try { client.Close(); } catch { }

            if (_running)
            {
                StatusChanged?.Invoke($"Vídeo aguardando celular (TCP {VideoPort})...");
            }
        }
    }

    private bool IsStillActiveClient(TcpClient client)
    {
        lock (_lock)
        {
            return ReferenceEquals(_activeClient, client) && client.Connected;
        }
    }

    private bool RunFfmpegPipeline(
        string ffmpegPath,
        string arguments,
        TcpClient client,
        NetworkStream netOut,
        out bool clientDisconnected)
    {
        clientDisconnected = false;
        int framesSent = 0;
        long fpsWindowStart = Environment.TickCount64;
        int fpsWindowCount = 0;

        Process? proc = null;
        try
        {
            var psi = new ProcessStartInfo
            {
                FileName = ffmpegPath,
                Arguments = arguments,
                UseShellExecute = false,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                CreateNoWindow = true
            };
            proc = Process.Start(psi);
            if (proc == null) return false;

            lock (_lock)
            {
                _activeFfmpeg = proc;
            }

            // Drain stderr asynchronously to prevent process deadlock
            proc.BeginErrorReadLine();

            Stream flv = proc.StandardOutput.BaseStream;

            // Read 9-byte FLV header + 4-byte PreviousTagSize0
            byte[] flvHead = new byte[13];
            if (!ReadExact(flv, flvHead, 13)) return false;

            byte[] tagHeader = new byte[11];
            byte[] tailPrevSize = new byte[4];
            byte[] tagData = new byte[1024 * 1024];
            byte[] sendScratch = new byte[1024 * 1024 + 5];
            int naluLengthSize = 4;

            while (_running && IsStillActiveClient(client))
            {
                if (!ReadExact(flv, tagHeader, 11)) break;

                byte tagType = (byte)(tagHeader[0] & 0x1F);
                int dataSize = (tagHeader[1] << 16) | (tagHeader[2] << 8) | tagHeader[3];
                if (dataSize <= 0 || dataSize > 8 * 1024 * 1024) break;

                if (dataSize > tagData.Length)
                {
                    tagData = new byte[dataSize + 65536];
                    sendScratch = new byte[tagData.Length + 5];
                }
                if (!ReadExact(flv, tagData, dataSize)) break;
                if (!ReadExact(flv, tailPrevSize, 4)) break;

                if (tagType != 0x09 || dataSize < 5) continue;

                byte frameAndCodec = tagData[0];
                int codecId = frameAndCodec & 0x0F;
                if (codecId != 7) continue; // Only AVC/H.264

                bool isKeyframe = ((frameAndCodec >> 4) & 0x0F) == 1;
                byte avcPacketType = tagData[1];

                try
                {
                    if (avcPacketType == 0)
                    {
                        byte[]? spsPpsAnnexB = ParseAvcConfigToAnnexB(tagData, 5, dataSize, out naluLengthSize);
                        if (spsPpsAnnexB != null && spsPpsAnnexB.Length > 0)
                        {
                            WriteFramedPacket(netOut, 0x01, spsPpsAnnexB, 0, spsPpsAnnexB.Length, ref sendScratch);
                        }
                    }
                    else if (avcPacketType == 1)
                    {
                        if (ConvertAvccToAnnexB(tagData, 5, dataSize, naluLengthSize, out byte[]? fallbackBuf, out int fallbackLen))
                        {
                            byte frameType = isKeyframe ? (byte)0x02 : (byte)0x03;
                            if (fallbackBuf != null)
                            {
                                WriteFramedPacket(netOut, frameType, fallbackBuf, 0, fallbackLen, ref sendScratch);
                            }
                            else
                            {
                                WriteFramedPacket(netOut, frameType, tagData, 5, dataSize - 5, ref sendScratch);
                            }

                            framesSent++;
                            fpsWindowCount++;
                            long now = Environment.TickCount64;
                            if (now - fpsWindowStart >= 1000)
                            {
                                CurrentFps = fpsWindowCount;
                                fpsWindowCount = 0;
                                fpsWindowStart = now;
                            }
                        }
                    }
                }
                catch
                {
                    clientDisconnected = true;
                    break;
                }
            }
        }
        catch
        {
        }
        finally
        {
            if (proc != null)
            {
                try
                {
                    if (!proc.HasExited) proc.Kill(entireProcessTree: true);
                }
                catch
                {
                }
                try { proc.Dispose(); } catch { }
            }
            lock (_lock)
            {
                if (ReferenceEquals(_activeFfmpeg, proc))
                {
                    _activeFfmpeg = null;
                }
            }
        }

        return framesSent > 0;
    }

    private static byte[]? ParseAvcConfigToAnnexB(
        byte[] buf,
        int offset,
        int endOffset,
        out int naluLengthSize)
    {
        naluLengthSize = 4;
        if (offset + 7 > endOffset) return null;

        naluLengthSize = (buf[offset + 4] & 0x03) + 1;
        int pos = offset + 5;
        int numSps = buf[pos++] & 0x1F;

        using var ms = new MemoryStream(128);
        for (int i = 0; i < numSps; i++)
        {
            if (pos + 2 > endOffset) return null;
            int len = (buf[pos] << 8) | buf[pos + 1];
            pos += 2;
            if (len <= 0 || pos + len > endOffset) return null;
            ms.Write(AnnexBStartCode, 0, 4);
            ms.Write(buf, pos, len);
            pos += len;
        }

        if (pos + 1 > endOffset) return ms.ToArray();
        int numPps = buf[pos++];
        for (int i = 0; i < numPps; i++)
        {
            if (pos + 2 > endOffset) break;
            int len = (buf[pos] << 8) | buf[pos + 1];
            pos += 2;
            if (len <= 0 || pos + len > endOffset) break;
            ms.Write(AnnexBStartCode, 0, 4);
            ms.Write(buf, pos, len);
            pos += len;
        }
        return ms.ToArray();
    }

    private static bool ConvertAvccToAnnexB(
        byte[] buf,
        int offset,
        int endOffset,
        int naluLengthSize,
        out byte[]? fallbackBuf,
        out int fallbackLen)
    {
        fallbackBuf = null;
        fallbackLen = 0;

        if (naluLengthSize == 4)
        {
            int pos = offset;
            bool any = false;
            while (pos + 4 <= endOffset)
            {
                int naluLen = (buf[pos] << 24) | (buf[pos + 1] << 16) | (buf[pos + 2] << 8) | buf[pos + 3];
                if (naluLen <= 0 || pos + 4 + naluLen > endOffset) break;

                buf[pos] = 0x00;
                buf[pos + 1] = 0x00;
                buf[pos + 2] = 0x00;
                buf[pos + 3] = 0x01;
                pos += 4 + naluLen;
                any = true;
            }
            return any;
        }

        using var ms = new MemoryStream(endOffset - offset + 16);
        int p = offset;
        while (p + naluLengthSize <= endOffset)
        {
            int naluLen = 0;
            for (int k = 0; k < naluLengthSize; k++)
            {
                naluLen = (naluLen << 8) | buf[p + k];
            }
            p += naluLengthSize;
            if (naluLen <= 0 || p + naluLen > endOffset) break;
            ms.Write(AnnexBStartCode, 0, 4);
            ms.Write(buf, p, naluLen);
            p += naluLen;
        }
        if (ms.Length == 0) return false;
        fallbackBuf = ms.ToArray();
        fallbackLen = fallbackBuf.Length;
        return true;
    }

    private static void WriteFramedPacket(
        Stream netOut,
        byte frameType,
        byte[] data,
        int offset,
        int length,
        ref byte[] scratch)
    {
        int total = 5 + length;
        if (scratch.Length < total)
        {
            scratch = new byte[total + 4096];
        }
        scratch[0] = frameType;
        scratch[1] = (byte)((length >> 24) & 0xFF);
        scratch[2] = (byte)((length >> 16) & 0xFF);
        scratch[3] = (byte)((length >> 8) & 0xFF);
        scratch[4] = (byte)(length & 0xFF);
        Buffer.BlockCopy(data, offset, scratch, 5, length);
        netOut.Write(scratch, 0, total);
    }

    private static bool ReadExact(Stream s, byte[] buffer, int count)
    {
        int readTotal = 0;
        while (readTotal < count)
        {
            int n = s.Read(buffer, readTotal, count - readTotal);
            if (n <= 0) return false;
            readTotal += n;
        }
        return true;
    }

    private static List<(string Name, string Args)> BuildEncoderTiers(VideoStreamConfig cfg)
    {
        int maxRate = Math.Max(cfg.BitrateMbps + 4, (int)Math.Ceiling(cfg.BitrateMbps * 1.5));
        int bufM = Math.Max(8, cfg.BitrateMbps);
        int gop = Math.Max(60, cfg.Fps * 5);

        Rectangle screenBounds = Screen.PrimaryScreen?.Bounds ?? new Rectangle(0, 0, 1920, 1080);
        bool matchesNative = screenBounds.Width == cfg.Width && screenBounds.Height == cfg.Height;

        string ddagrabFilter = matchesNative
            ? "hwdownload,format=bgra,format=nv12"
            : $"hwdownload,format=bgra,scale={cfg.Width}:{cfg.Height}:flags=bilinear,format=nv12";

        string nvencOpts =
            $"-c:v h264_nvenc -preset p4 -tune ll -zerolatency 1 -delay 0 -no-scenecut 1 -bf 0 " +
            $"-rc vbr -cq 19 -b:v {cfg.BitrateMbps}M -maxrate {maxRate}M -bufsize {bufM}M -g {gop} " +
            $"-spatial-aq 1 -aq-strength 8 -profile:v high -an -f flv -flvflags no_duration_filesize -flush_packets 1 pipe:1";

        string ddagrabDirectNvenc =
            $"-hide_banner -loglevel error -init_hw_device d3d11va " +
            $"-f lavfi -i ddagrab=framerate={cfg.Fps}:output_idx=0:draw_mouse=1 " +
            nvencOpts;

        string ddagrabNvenc =
            $"-hide_banner -loglevel error -f lavfi -i ddagrab=framerate={cfg.Fps}:output_idx=0:draw_mouse=1 " +
            $"-vf {ddagrabFilter} " +
            nvencOpts;

        string ddagrabMf =
            $"-hide_banner -loglevel error -f lavfi -i ddagrab=framerate={cfg.Fps}:output_idx=0:draw_mouse=1 " +
            $"-vf {ddagrabFilter} " +
            $"-c:v h264_mf -rate_control vbr -b:v {cfg.BitrateMbps}M -maxrate {maxRate}M -g {gop} -bf 0 " +
            $"-an -f flv -flvflags no_duration_filesize -flush_packets 1 pipe:1";

        string gdiScale = matchesNative
            ? "format=nv12"
            : $"scale={cfg.Width}:{cfg.Height}:flags=bilinear,format=nv12";

        string gdiNvenc =
            $"-hide_banner -loglevel error -f gdigrab -framerate {cfg.Fps} -draw_mouse 1 -i desktop " +
            $"-vf {gdiScale} " +
            nvencOpts;

        string gdiX264Scale = matchesNative
            ? "format=yuv420p"
            : $"scale={cfg.Width}:{cfg.Height}:flags=bilinear,format=yuv420p";

        string gdiX264 =
            $"-hide_banner -loglevel error -f gdigrab -framerate {cfg.Fps} -draw_mouse 1 -i desktop " +
            $"-vf {gdiX264Scale} " +
            $"-c:v libx264 -preset veryfast -tune zerolatency -crf 21 -maxrate {maxRate}M " +
            $"-bufsize {bufM}M -g {gop} -bf 0 -profile:v high -an -f flv -flvflags no_duration_filesize -flush_packets 1 pipe:1";

        var nvencList = new List<(string Name, string Args)>();
        if (matchesNative)
        {
            nvencList.Add(("NVIDIA NVENC (Zero-Copy DXGI)", ddagrabDirectNvenc));
        }
        nvencList.Add(("NVIDIA NVENC (DXGI)", ddagrabNvenc));
        nvencList.Add(("NVIDIA NVENC (GDI)", gdiNvenc));

        var autoList = new List<(string Name, string Args)>();
        if (matchesNative)
        {
            autoList.Add(("NVIDIA NVENC (Zero-Copy DXGI)", ddagrabDirectNvenc));
        }
        autoList.Add(("NVIDIA NVENC (DXGI)", ddagrabNvenc));
        autoList.Add(("Windows GPU (MediaFoundation)", ddagrabMf));
        autoList.Add(("NVIDIA NVENC (GDI)", gdiNvenc));
        autoList.Add(("CPU (x264 Ultrafast)", gdiX264));

        return cfg.EncoderPreference switch
        {
            VideoEncoderPreference.Nvenc => nvencList,
            VideoEncoderPreference.MediaFoundation => new()
            {
                ("Windows GPU (MediaFoundation)", ddagrabMf),
                ("CPU (x264 Ultrafast)", gdiX264)
            },
            VideoEncoderPreference.Software => new()
            {
                ("CPU (x264 Ultrafast)", gdiX264)
            },
            _ => autoList
        };
    }

    private static string? FindFfmpegPath()
    {
        string local = Path.Combine(AppContext.BaseDirectory, "ffmpeg.exe");
        if (File.Exists(local)) return local;

        string appData = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "DualSensePCBridge",
            "ffmpeg.exe"
        );
        if (File.Exists(appData)) return appData;

        string? pathEnv = Environment.GetEnvironmentVariable("PATH");
        if (!string.IsNullOrEmpty(pathEnv))
        {
            foreach (string dir in pathEnv.Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
            {
                try
                {
                    string cand = Path.Combine(dir.Trim(), "ffmpeg.exe");
                    if (File.Exists(cand)) return cand;
                }
                catch
                {
                }
            }
        }
        return null;
    }

    private void KillFfmpegLocked()
    {
        if (_activeFfmpeg != null)
        {
            try
            {
                if (!_activeFfmpeg.HasExited) _activeFfmpeg.Kill(entireProcessTree: true);
            }
            catch
            {
            }
            try { _activeFfmpeg.Dispose(); } catch { }
            _activeFfmpeg = null;
        }
    }

    public void Stop()
    {
        _running = false;
        IsStreaming = false;
        lock (_lock)
        {
            KillFfmpegLocked();
            try { _activeClient?.Close(); } catch { }
            _activeClient = null;
        }
        try { _listener?.Stop(); } catch { }
        _listener = null;
    }

    public void Dispose()
    {
        Stop();
    }
}
