using System;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using NAudio.Wave;

namespace DualSensePCBridge;

public sealed class AudioStreamService : IDisposable
{
    public const int AudioPort = 45823;
    private const int ChunkBytes = 960; // 5 ms @ 48kHz stereo 16-bit PCM (240 frames * 4 bytes)

    private readonly object _lock = new();
    private readonly byte[] _accum = new byte[ChunkBytes];
    private int _accumPos;
    private ushort _seq;

    private volatile bool _running;
    private volatile bool _enabled = true;
    private UdpClient? _udp;
    private Thread? _listenThread;
    private WasapiLoopbackCapture? _capture;

    private IPEndPoint? _subscriber;
    private long _lastSubTickMs;

    public bool Enabled
    {
        get => _enabled;
        set
        {
            _enabled = value;
            if (!value)
            {
                StopCapture();
                StatusChanged?.Invoke("Áudio PC: Desativado");
            }
        }
    }

    public bool IsStreaming { get; private set; }
    public event Action<string>? StatusChanged;

    public void Start()
    {
        Stop();
        try
        {
            _udp = new UdpClient(AddressFamily.InterNetwork);
            _udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _udp.Client.ReceiveTimeout = 800;
            _udp.Client.Bind(new IPEndPoint(IPAddress.Any, AudioPort));

            _running = true;
            StatusChanged?.Invoke("Áudio PC: Pronto (WASAPI 48kHz)");

            _listenThread = new Thread(ListenLoop) { IsBackground = true, Name = "AudioSubListener" };
            _listenThread.Start();
        }
        catch (Exception ex)
        {
            StatusChanged?.Invoke($"Áudio PC erro: {ex.Message}");
        }
    }

    private void ListenLoop()
    {
        while (_running)
        {
            try
            {
                var udp = _udp;
                if (udp == null) break;

                IPEndPoint remote = new(IPAddress.Any, 0);
                byte[] data = udp.Receive(ref remote);
                string msg = Encoding.UTF8.GetString(data).Trim();

                if (msg == "AUDIO_SUB")
                {
                    lock (_lock)
                    {
                        _subscriber = remote;
                        _lastSubTickMs = Environment.TickCount64;
                    }
                    if (_enabled && _capture == null)
                    {
                        StartCapture();
                    }
                }
                else if (msg == "AUDIO_UNSUB")
                {
                    lock (_lock)
                    {
                        if (_subscriber != null && _subscriber.Address.Equals(remote.Address))
                        {
                            _subscriber = null;
                        }
                    }
                    StopCapture();
                }
            }
            catch (SocketException ex) when (ex.SocketErrorCode == SocketError.TimedOut)
            {
                CheckSubscriberTimeout();
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void CheckSubscriberTimeout()
    {
        bool expired = false;
        lock (_lock)
        {
            if (_subscriber != null && (Environment.TickCount64 - _lastSubTickMs) > 5000)
            {
                _subscriber = null;
                expired = true;
            }
        }
        if (expired)
        {
            StopCapture();
        }
    }

    private void StartCapture()
    {
        lock (_lock)
        {
            if (_capture != null || !_running || !_enabled) return;
            try
            {
                _accumPos = 0;
                var cap = new WasapiLoopbackCapture();
                cap.DataAvailable += OnAudioDataAvailable;
                cap.RecordingStopped += (_, _) =>
                {
                    IsStreaming = false;
                };
                cap.StartRecording();
                _capture = cap;
                IsStreaming = true;
                StatusChanged?.Invoke($"Áudio PC transmitindo ({cap.WaveFormat.SampleRate}Hz)");
            }
            catch (Exception ex)
            {
                StatusChanged?.Invoke($"Áudio WASAPI falhou: {ex.Message}");
                StopCaptureLocked();
            }
        }
    }

    private void StopCapture()
    {
        lock (_lock)
        {
            StopCaptureLocked();
        }
    }

    private void StopCaptureLocked()
    {
        if (_capture != null)
        {
            try
            {
                _capture.DataAvailable -= OnAudioDataAvailable;
                _capture.StopRecording();
                _capture.Dispose();
            }
            catch
            {
            }
            _capture = null;
        }
        IsStreaming = false;
        if (_running && _enabled)
        {
            StatusChanged?.Invoke("Áudio PC: Pronto (WASAPI 48kHz)");
        }
    }

    private void OnAudioDataAvailable(object? sender, WaveInEventArgs e)
    {
        if (!_running || !_enabled || e.BytesRecorded <= 0) return;

        IPEndPoint? target;
        WaveFormat? fmt;
        lock (_lock)
        {
            target = _subscriber;
            fmt = _capture?.WaveFormat;
        }
        if (target == null || fmt == null) return;

        int channels = Math.Max(1, fmt.Channels);
        int srcRate = Math.Max(8000, fmt.SampleRate);
        bool isFloat = fmt.Encoding == WaveFormatEncoding.IeeeFloat && fmt.BitsPerSample == 32;
        bool isPcm16 = fmt.Encoding == WaveFormatEncoding.Pcm && fmt.BitsPerSample == 16;
        if (!isFloat && !isPcm16) return;

        int bytesPerSample = fmt.BitsPerSample / 8;
        int bytesPerFrame = bytesPerSample * channels;
        int srcFrames = e.BytesRecorded / bytesPerFrame;
        if (srcFrames <= 0) return;

        if (srcRate == 48000)
        {
            for (int f = 0; f < srcFrames; f++)
            {
                int frameOffset = f * bytesPerFrame;
                ReadStereoSample(e.Buffer, frameOffset, channels, isFloat, out short l, out short r);
                AppendStereoFrame(l, r, target);
            }
        }
        else
        {
            double step = srcRate / 48000.0;
            double pos = 0.0;
            while (pos < srcFrames)
            {
                int i0 = (int)pos;
                int i1 = Math.Min(i0 + 1, srcFrames - 1);
                double frac = pos - i0;

                ReadStereoSample(e.Buffer, i0 * bytesPerFrame, channels, isFloat, out short l0, out short r0);
                ReadStereoSample(e.Buffer, i1 * bytesPerFrame, channels, isFloat, out short l1, out short r1);

                short l = (short)(l0 + (l1 - l0) * frac);
                short r = (short)(r0 + (r1 - r0) * frac);
                AppendStereoFrame(l, r, target);
                pos += step;
            }
        }
    }

    private static void ReadStereoSample(
        byte[] buf,
        int offset,
        int channels,
        bool isFloat,
        out short left,
        out short right)
    {
        if (isFloat)
        {
            float fl = BitConverter.ToSingle(buf, offset);
            float fr = channels >= 2 ? BitConverter.ToSingle(buf, offset + 4) : fl;
            left = FloatToInt16(fl);
            right = FloatToInt16(fr);
        }
        else
        {
            left = BitConverter.ToInt16(buf, offset);
            right = channels >= 2 ? BitConverter.ToInt16(buf, offset + 2) : left;
        }
    }

    private static short FloatToInt16(float sample)
    {
        int s = (int)MathF.Round(Math.Clamp(sample, -1f, 1f) * 32767f);
        return (short)Math.Clamp(s, short.MinValue, short.MaxValue);
    }

    private void AppendStereoFrame(short left, short right, IPEndPoint target)
    {
        _accum[_accumPos++] = (byte)(left & 0xFF);
        _accum[_accumPos++] = (byte)((left >> 8) & 0xFF);
        _accum[_accumPos++] = (byte)(right & 0xFF);
        _accum[_accumPos++] = (byte)((right >> 8) & 0xFF);

        if (_accumPos >= ChunkBytes)
        {
            SendChunk(target);
            _accumPos = 0;
        }
    }

    private void SendChunk(IPEndPoint target)
    {
        var udp = _udp;
        if (udp == null || !_running) return;

        ushort seq = unchecked(++_seq);
        byte[] pkt = new byte[8 + ChunkBytes];
        pkt[0] = (byte)'A';
        pkt[1] = (byte)'U';
        pkt[2] = (byte)'D';
        pkt[3] = (byte)'1';
        pkt[4] = (byte)(seq >> 8);
        pkt[5] = (byte)(seq & 0xFF);
        pkt[6] = 0;
        pkt[7] = 0;
        Buffer.BlockCopy(_accum, 0, pkt, 8, ChunkBytes);

        try
        {
            udp.Send(pkt, pkt.Length, target);
        }
        catch
        {
        }
    }

    public void Stop()
    {
        _running = false;
        StopCapture();
        try { _udp?.Close(); } catch { }
        _udp = null;
    }

    public void Dispose()
    {
        Stop();
    }
}
