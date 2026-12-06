using System;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace DualSensePCBridge;

public sealed class WifiControlServer : IDisposable
{
    public const int DiscoveryPort = 45820;
    public const int ControlPort = 45821;

    private const string DiscoverProbe = "DUALSENSE_PC_DISCOVER";
    private const string HelloPrefix = "DUALSENSE_PC_HELLO";

    private const byte TypeState = 0x01;
    private const byte TypeHelloPing = 0x03;
    private const byte TypeDisconnect = 0x04;
    private const byte TypeAckPong = 0x05;

    private readonly VirtualGamepadService _gamepad;
    private readonly object _sendLock = new();

    private volatile bool _running;
    private UdpClient? _discoveryUdp;
    private UdpClient? _controlUdp;
    private Thread? _discoveryThread;
    private Thread? _beaconThread;
    private Thread? _controlThread;

    private IPEndPoint? _activeClient;
    private long _lastPacketTickMs;
    private long _lastAckTickMs;
    private int _lastSeq = -1;

    private long _lastFeedbackTickMs;
    private byte _lastLarge;
    private byte _lastSmall;
    private byte _lastR;
    private byte _lastG = 120;
    private byte _lastB = 255;

    public bool IsClientConnected { get; private set; }
    public string ConnectedClientIp { get; private set; } = string.Empty;

    public event Action<string>? StatusChanged;
    public event Action<ControllerPacket>? PacketReceived;
    public event Action<byte, byte, byte, byte, byte>? FeedbackSent;

    public WifiControlServer(VirtualGamepadService gamepad)
    {
        _gamepad = gamepad;
        _gamepad.FeedbackReceived += OnGamepadFeedback;
    }

    public void Start()
    {
        Stop();
        try
        {
            _discoveryUdp = new UdpClient(AddressFamily.InterNetwork);
            _discoveryUdp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            _discoveryUdp.EnableBroadcast = true;
            _discoveryUdp.Client.ReceiveTimeout = 800;
            _discoveryUdp.Client.Bind(new IPEndPoint(IPAddress.Any, DiscoveryPort));

            _controlUdp = new UdpClient(AddressFamily.InterNetwork);
            _controlUdp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            try { _controlUdp.Client.SetSocketOption(SocketOptionLevel.IP, SocketOptionName.TypeOfService, 0xB8); } catch { }
            _controlUdp.Client.ReceiveTimeout = 600;
            _controlUdp.Client.Bind(new IPEndPoint(IPAddress.Any, ControlPort));

            _running = true;
            StatusChanged?.Invoke($"Rede ativa ({NetworkHelper.GetDisplayAddressSummary()} • UDP {ControlPort}). Aguardando celular...");

            _discoveryThread = new Thread(DiscoveryLoop) { IsBackground = true, Name = "WifiDiscovery" };
            _beaconThread = new Thread(BeaconLoop) { IsBackground = true, Name = "WifiBeacon" };
            _controlThread = new Thread(ControlLoop) { IsBackground = true, Name = "WifiControl" };

            _discoveryThread.Start();
            _beaconThread.Start();
            _controlThread.Start();
        }
        catch (Exception ex)
        {
            Stop();
            StatusChanged?.Invoke($"Erro ao iniciar servidor Wi-Fi: {ex.Message}");
        }
    }

    private void DiscoveryLoop()
    {
        while (_running)
        {
            try
            {
                var udp = _discoveryUdp;
                if (udp == null) break;

                IPEndPoint remote = new(IPAddress.Any, 0);
                byte[] data = udp.Receive(ref remote);
                string msg = Encoding.UTF8.GetString(data).Trim();
                if (msg.StartsWith(DiscoverProbe, StringComparison.Ordinal))
                {
                    var (matchedIp, isUsb) = NetworkHelper.FindMatchingLocalInterface(remote.Address);
                    byte[] hello = BuildHelloBytes(matchedIp, isUsb);
                    udp.Send(hello, hello.Length, remote);
                }
            }
            catch (SocketException ex) when (ex.SocketErrorCode == SocketError.TimedOut)
            {
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void BeaconLoop()
    {
        while (_running)
        {
            try
            {
                if (!IsClientConnected && _discoveryUdp != null)
                {
                    foreach (var iface in NetworkHelper.GetActiveInterfaces())
                    {
                        byte[] hello = BuildHelloBytes(iface.Ip, iface.IsUsb);
                        try
                        {
                            _discoveryUdp.Send(hello, hello.Length, new IPEndPoint(iface.Broadcast, DiscoveryPort));
                        }
                        catch
                        {
                        }
                        if (iface.IsUsb)
                        {
                            foreach (IPAddress gw in iface.Gateways)
                            {
                                try
                                {
                                    _discoveryUdp.Send(hello, hello.Length, new IPEndPoint(gw, DiscoveryPort));
                                }
                                catch
                                {
                                }
                            }
                        }
                    }
                }
                Thread.Sleep(2000);
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void ControlLoop()
    {
        while (_running)
        {
            try
            {
                var udp = _controlUdp;
                if (udp == null) break;

                IPEndPoint remote = new(IPAddress.Any, 0);
                byte[] data = udp.Receive(ref remote);
                HandleControlPacket(remote, data);
            }
            catch (SocketException ex) when (ex.SocketErrorCode == SocketError.TimedOut)
            {
                CheckTimeout();
            }
            catch
            {
                if (!_running) break;
            }
        }
    }

    private void HandleControlPacket(IPEndPoint remote, byte[] data)
    {
        if (data.Length < 14 || data[0] != 0xAA || data[1] != 0x55) return;

        byte xor = 0;
        for (int i = 2; i <= 12; i++) xor ^= data[i];
        if (xor != data[13]) return;

        byte type = data[2];
        long now = Environment.TickCount64;

        if (type == TypeDisconnect)
        {
            if (_activeClient != null && _activeClient.Address.Equals(remote.Address))
            {
                DisconnectActiveClient();
            }
            return;
        }

        bool isNewClient = _activeClient == null || !_activeClient.Address.Equals(remote.Address);
        bool endpointChanged = _activeClient == null || !_activeClient.Equals(remote);
        bool hadGap = (now - _lastPacketTickMs) > 300;
        int seq = data[12];

        if (!isNewClient && !hadGap && type != TypeHelloPing && _lastSeq >= 0)
        {
            int diff = (seq - _lastSeq) & 0xFF;
            if (diff == 0 || diff > 127) return;
        }

        _lastSeq = seq;
        _lastPacketTickMs = now;
        _activeClient = remote;

        if (isNewClient)
        {
            IsClientConnected = true;
            ConnectedClientIp = remote.Address.ToString();
            SendFeedbackFrame(TypeAckPong, 0, 0, 0, 120, 255);
            _lastAckTickMs = now;
            var (_, isUsb) = NetworkHelper.FindMatchingLocalInterface(remote.Address);
            StatusChanged?.Invoke(isUsb
                ? $"Cabo USB Conectado: {ConnectedClientIp} (Sub-ms • Qualidade Máxima)"
                : $"Wi-Fi Conectado: {ConnectedClientIp} (Sub-ms controle)");
        }
        else if (type == TypeHelloPing || endpointChanged || (now - _lastAckTickMs) >= 900)
        {
            SendFeedbackFrame(TypeAckPong, 0, 0, _lastR, _lastG, _lastB);
            _lastAckTickMs = now;
        }

        if (type == TypeState || type == TypeHelloPing)
        {
            var pkt = new ControllerPacket
            {
                ButtonsLow = data[3],
                ButtonsHigh = data[4],
                DPad = data[5],
                Lx = data[6],
                Ly = data[7],
                Rx = data[8],
                Ry = data[9],
                L2 = data[10],
                R2 = data[11],
                Seq = data[12]
            };
            _gamepad.SubmitPacket(pkt);
            PacketReceived?.Invoke(pkt);
        }
    }

    private void CheckTimeout()
    {
        if (!IsClientConnected || _activeClient == null) return;
        long now = Environment.TickCount64;
        if ((now - _lastPacketTickMs) > 4000)
        {
            DisconnectActiveClient();
        }
        else if ((now - _lastAckTickMs) >= 1200)
        {
            SendFeedbackFrame(TypeAckPong, 0, 0, _lastR, _lastG, _lastB);
            _lastAckTickMs = now;
        }
    }

    private void DisconnectActiveClient()
    {
        _activeClient = null;
        _lastSeq = -1;
        IsClientConnected = false;
        ConnectedClientIp = string.Empty;
        _gamepad.ResetNeutral();
        if (_running)
        {
            StatusChanged?.Invoke($"Desconectado. Aguardando celular ({NetworkHelper.GetDisplayAddressSummary()})...");
        }
    }

    private void OnGamepadFeedback(byte large, byte small, byte r, byte g, byte b)
    {
        if (!IsClientConnected) return;

        long now = Environment.TickCount64;
        bool rumbleChanged = Math.Abs(large - _lastLarge) > 12 || Math.Abs(small - _lastSmall) > 12 ||
                             (large == 0 && _lastLarge != 0) || (small == 0 && _lastSmall != 0);
        bool colorChanged = r != _lastR || g != _lastG || b != _lastB;

        if (!rumbleChanged && !colorChanged && (now - _lastFeedbackTickMs) < 25) return;

        _lastFeedbackTickMs = now;
        _lastLarge = large;
        _lastSmall = small;
        _lastR = r;
        _lastG = g;
        _lastB = b;

        FeedbackSent?.Invoke(large, small, r, g, b);
        SendFeedbackFrame(0x02, large, small, r, g, b);
    }

    public async Task SendTestRumbleAsync()
    {
        SendFeedbackFrame(0x02, 220, 180, 0, 210, 255);
        FeedbackSent?.Invoke(220, 180, 0, 210, 255);
        await Task.Delay(400);
        SendFeedbackFrame(0x02, 0, 0, 0, 120, 255);
        FeedbackSent?.Invoke(0, 0, 0, 120, 255);
    }

    private void SendFeedbackFrame(byte type, byte large, byte small, byte r, byte g, byte b)
    {
        var ep = _activeClient;
        var udp = _controlUdp;
        if (ep == null || udp == null || !_running) return;

        byte[] packet = ProtocolDecoder.BuildFeedbackPacket(large, small, r, g, b);
        packet[2] = type;
        byte xor = 0;
        for (int i = 2; i <= 7; i++) xor ^= packet[i];
        packet[8] = xor;

        lock (_sendLock)
        {
            try
            {
                udp.Send(packet, packet.Length, ep);
            }
            catch
            {
            }
        }
    }

    private static byte[] BuildHelloBytes(string ip, bool isUsb)
    {
        string machine = Environment.MachineName.Replace("|", " ").Trim();
        if (string.IsNullOrEmpty(machine)) machine = "Windows PC";
        string tag = isUsb ? "USB" : "WIFI";
        string payload = $"{HelloPrefix}|{machine}|{ControlPort}|{VideoStreamService.VideoPort}|{AudioStreamService.AudioPort}|{ip}|{HubHttpServer.HubPort}|{tag}";
        return Encoding.UTF8.GetBytes(payload);
    }

    public void Stop()
    {
        _running = false;
        IsClientConnected = false;
        _activeClient = null;
        try { _discoveryUdp?.Close(); } catch { }
        try { _controlUdp?.Close(); } catch { }
        _discoveryUdp = null;
        _controlUdp = null;
    }

    public void Dispose()
    {
        _gamepad.FeedbackReceived -= OnGamepadFeedback;
        Stop();
    }
}
