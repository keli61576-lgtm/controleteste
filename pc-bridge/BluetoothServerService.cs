using System;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using InTheHand.Net.Sockets;

namespace DualSensePCBridge;

public sealed class BluetoothServerService : IDisposable
{
    private readonly VirtualGamepadService _gamepad;
    private readonly SemaphoreSlim _writeLock = new(1, 1);

    private BluetoothListener? _listener;
    private CancellationTokenSource? _cts;
    private Stream? _activeStream;
    private long _lastFeedbackTickMs;
    private byte _lastLarge;
    private byte _lastSmall;
    private byte _lastR;
    private byte _lastG = 120;
    private byte _lastB = 255;

    public bool IsListening { get; private set; }
    public bool IsClientConnected { get; private set; }
    public string ConnectedClientName { get; private set; } = string.Empty;

    public event Action<string>? StatusChanged;
    public event Action<ControllerPacket>? PacketReceived;
    public event Action<byte, byte, byte, byte, byte>? FeedbackSent;

    public BluetoothServerService(VirtualGamepadService gamepad)
    {
        _gamepad = gamepad;
        _gamepad.FeedbackReceived += OnGamepadFeedback;
    }

    public void Start()
    {
        Stop();

        _cts = new CancellationTokenSource();
        var token = _cts.Token;

        try
        {
            _listener = new BluetoothListener(ProtocolDecoder.ServiceUuid)
            {
                ServiceName = "DualSense Virtual Controller"
            };
            _listener.Start();
            IsListening = true;
            StatusChanged?.Invoke("Bluetooth ativo. Aguardando conexão do celular...");

            _ = Task.Run(() => AcceptLoopAsync(token), token);
        }
        catch (Exception ex)
        {
            IsListening = false;
            StatusChanged?.Invoke($"Erro ao iniciar Bluetooth: {ex.Message} (Verifique se o Bluetooth do PC está ligado)");
        }
    }

    private async Task AcceptLoopAsync(CancellationToken token)
    {
        while (!token.IsCancellationRequested && _listener != null)
        {
            try
            {
                BluetoothClient client = await _listener.AcceptBluetoothClientAsync().WaitAsync(token);
                await HandleClientAsync(client, token);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                if (!token.IsCancellationRequested)
                {
                    StatusChanged?.Invoke($"Aguardando reconexão Bluetooth ({ex.Message})");
                    await Task.Delay(500, token);
                }
            }
        }
    }

    private async Task HandleClientAsync(BluetoothClient client, CancellationToken token)
    {
        try
        {
            using (client)
            using (Stream stream = client.GetStream())
            {
                _activeStream = stream;
                IsClientConnected = true;
                ConnectedClientName = string.IsNullOrWhiteSpace(client.RemoteMachineName)
                    ? "Celular Android"
                    : client.RemoteMachineName;

                StatusChanged?.Invoke($"Conectado a: {ConnectedClientName}");

                var decoder = new ProtocolDecoder();
                byte[] buffer = new byte[256];

                while (!token.IsCancellationRequested)
                {
                    int bytesRead = await stream.ReadAsync(buffer.AsMemory(0, buffer.Length), token);
                    if (bytesRead <= 0) break;

                    for (int i = 0; i < bytesRead; i++)
                    {
                        if (decoder.TryFeedByte(buffer[i], out ControllerPacket pkt))
                        {
                            _gamepad.SubmitPacket(pkt);
                            PacketReceived?.Invoke(pkt);
                        }
                    }
                }
            }
        }
        catch (OperationCanceledException)
        {
        }
        catch (Exception)
        {
        }
        finally
        {
            _activeStream = null;
            IsClientConnected = false;
            ConnectedClientName = string.Empty;
            _gamepad.ResetNeutral();

            if (!token.IsCancellationRequested)
            {
                StatusChanged?.Invoke("Celular desconectado. Aguardando nova conexão...");
            }
        }
    }

    private void OnGamepadFeedback(byte large, byte small, byte r, byte g, byte b)
    {
        long now = Environment.TickCount64;
        bool rumbleChanged = Math.Abs(large - _lastLarge) > 12 || Math.Abs(small - _lastSmall) > 12 ||
                             (large == 0 && _lastLarge != 0) || (small == 0 && _lastSmall != 0);
        bool colorChanged = r != _lastR || g != _lastG || b != _lastB;

        if (!rumbleChanged && !colorChanged && (now - _lastFeedbackTickMs) < 25)
        {
            return;
        }

        _lastFeedbackTickMs = now;
        _lastLarge = large;
        _lastSmall = small;
        _lastR = r;
        _lastG = g;
        _lastB = b;

        FeedbackSent?.Invoke(large, small, r, g, b);
        _ = SendFeedbackAsync(large, small, r, g, b);
    }

    public async Task SendTestRumbleAsync()
    {
        await SendFeedbackAsync(220, 180, 0, 210, 255);
        FeedbackSent?.Invoke(220, 180, 0, 210, 255);
        await Task.Delay(400);
        await SendFeedbackAsync(0, 0, 0, 120, 255);
        FeedbackSent?.Invoke(0, 0, 0, 120, 255);
    }

    private async Task SendFeedbackAsync(byte large, byte small, byte r, byte g, byte b)
    {
        Stream? stream = _activeStream;
        if (stream == null || !IsClientConnected) return;

        byte[] payload = ProtocolDecoder.BuildFeedbackPacket(large, small, r, g, b);
        await _writeLock.WaitAsync();
        try
        {
            if (_activeStream != null && IsClientConnected)
            {
                await _activeStream.WriteAsync(payload);
                await _activeStream.FlushAsync();
            }
        }
        catch
        {
        }
        finally
        {
            _writeLock.Release();
        }
    }

    public void Stop()
    {
        IsListening = false;
        IsClientConnected = false;
        _activeStream = null;

        try
        {
            _cts?.Cancel();
        }
        catch
        {
        }
        _cts?.Dispose();
        _cts = null;

        if (_listener != null)
        {
            try
            {
                _listener.Stop();
            }
            catch
            {
            }
            _listener = null;
        }
    }

    public void Dispose()
    {
        _gamepad.FeedbackReceived -= OnGamepadFeedback;
        Stop();
        _writeLock.Dispose();
    }
}
