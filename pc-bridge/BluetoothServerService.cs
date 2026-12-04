using System;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;

namespace DualSensePCBridge;

/// <summary>
/// Native Win32 Winsock2 Bluetooth Classic (RFCOMM + SDP) server.
/// Uses direct ws2_32.dll P/Invoke so it works reliably in unpackaged .NET 8
/// single-file Windows executables without third-party Bluetooth wrappers.
/// </summary>
public sealed class BluetoothServerService : IDisposable
{
    private const int AF_BTH = 32;
    private const int SOCK_STREAM = 1;
    private const int BTHPROTO_RFCOMM = 3;
    private const uint BT_PORT_ANY = 0xFFFFFFFFu;

    private const uint NS_BTH = 16;
    private const uint RNRSERVICE_REGISTER = 0;
    private const uint RNRSERVICE_DELETE = 2;
    private const int SOCKET_ERROR = -1;
    private static readonly IntPtr INVALID_SOCKET = new(-1);

    private readonly VirtualGamepadService _gamepad;
    private readonly object _socketLock = new();
    private readonly object _sendLock = new();

    private bool _wsaInitialized;
    private volatile bool _running;
    private IntPtr _serverSocket = INVALID_SOCKET;
    private IntPtr _clientSocket = INVALID_SOCKET;
    private Thread? _acceptThread;

    // Unmanaged allocations for SDP registration/deregistration
    private bool _sdpRegistered;
    private WSAQUERYSETW _sdpQuerySet;
    private IntPtr _pSockAddr = IntPtr.Zero;
    private IntPtr _pCsAddrInfo = IntPtr.Zero;
    private IntPtr _pServiceGuid = IntPtr.Zero;
    private IntPtr _pServiceName = IntPtr.Zero;
    private IntPtr _pServiceComment = IntPtr.Zero;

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

        try
        {
            if (!_wsaInitialized)
            {
                byte[] wsaData = new byte[512];
                int wsaErr = WSAStartup(0x0202, wsaData);
                if (wsaErr != 0)
                {
                    StatusChanged?.Invoke($"Erro ao inicializar Winsock Bluetooth (código {wsaErr}).");
                    return;
                }
                _wsaInitialized = true;
            }

            IntPtr sock = socket(AF_BTH, SOCK_STREAM, BTHPROTO_RFCOMM);
            if (sock == INVALID_SOCKET)
            {
                int err = WSAGetLastError();
                StatusChanged?.Invoke(FormatWinsockError("criar socket Bluetooth", err));
                return;
            }

            _serverSocket = sock;

            var bindAddr = new SOCKADDR_BTH
            {
                addressFamily = AF_BTH,
                btAddr = 0,
                serviceClassId = Guid.Empty,
                port = BT_PORT_ANY
            };

            int addrSize = Marshal.SizeOf<SOCKADDR_BTH>();
            if (bind(sock, ref bindAddr, addrSize) == SOCKET_ERROR)
            {
                int err = WSAGetLastError();
                CloseSocketHandle(ref _serverSocket);
                StatusChanged?.Invoke(FormatWinsockError("vincular porta Bluetooth", err));
                return;
            }

            var boundAddr = new SOCKADDR_BTH();
            int boundSize = addrSize;
            if (getsockname(sock, ref boundAddr, ref boundSize) == SOCKET_ERROR)
            {
                int err = WSAGetLastError();
                CloseSocketHandle(ref _serverSocket);
                StatusChanged?.Invoke(FormatWinsockError("obter canal RFCOMM", err));
                return;
            }

            if (!RegisterSdpService(boundAddr, out int sdpErr))
            {
                CloseSocketHandle(ref _serverSocket);
                StatusChanged?.Invoke(FormatWinsockError("anunciar serviço Bluetooth SDP", sdpErr));
                return;
            }

            if (listen(sock, 4) == SOCKET_ERROR)
            {
                int err = WSAGetLastError();
                UnregisterSdpService();
                CloseSocketHandle(ref _serverSocket);
                StatusChanged?.Invoke(FormatWinsockError("escutar conexões Bluetooth", err));
                return;
            }

            _running = true;
            IsListening = true;
            StatusChanged?.Invoke($"Bluetooth ativo (Canal RFCOMM {boundAddr.port}). Aguardando conexão do celular...");

            _acceptThread = new Thread(AcceptLoop)
            {
                IsBackground = true,
                Name = "DualSense-BT-Accept"
            };
            _acceptThread.Start();
        }
        catch (Exception ex)
        {
            Stop();
            StatusChanged?.Invoke($"Erro ao iniciar Bluetooth: {ex.Message}");
        }
    }

    private void AcceptLoop()
    {
        int addrSize = Marshal.SizeOf<SOCKADDR_BTH>();

        while (_running)
        {
            IntPtr srv;
            lock (_socketLock)
            {
                srv = _serverSocket;
            }
            if (srv == INVALID_SOCKET) break;

            var remoteAddr = new SOCKADDR_BTH();
            int remoteLen = addrSize;
            IntPtr client = accept(srv, ref remoteAddr, ref remoteLen);

            if (client == INVALID_SOCKET)
            {
                if (!_running) break;
                Thread.Sleep(250);
                continue;
            }

            HandleClient(client, remoteAddr.btAddr);
        }
    }

    private void HandleClient(IntPtr clientSock, ulong btAddr)
    {
        lock (_socketLock)
        {
            _clientSocket = clientSock;
        }

        string addrFormatted = FormatBtAddress(btAddr);
        IsClientConnected = true;
        ConnectedClientName = $"Celular ({addrFormatted})";
        StatusChanged?.Invoke($"Conectado a: {ConnectedClientName}");

        var decoder = new ProtocolDecoder();
        byte[] buffer = new byte[256];

        try
        {
            while (_running)
            {
                int received = recv(clientSock, buffer, buffer.Length, 0);
                if (received <= 0) break;

                for (int i = 0; i < received; i++)
                {
                    if (decoder.TryFeedByte(buffer[i], out ControllerPacket pkt))
                    {
                        _gamepad.SubmitPacket(pkt);
                        PacketReceived?.Invoke(pkt);
                    }
                }
            }
        }
        catch
        {
        }
        finally
        {
            lock (_socketLock)
            {
                if (_clientSocket == clientSock)
                {
                    _clientSocket = INVALID_SOCKET;
                }
            }
            closesocket(clientSock);

            IsClientConnected = false;
            ConnectedClientName = string.Empty;
            _gamepad.ResetNeutral();

            if (_running)
            {
                StatusChanged?.Invoke("Celular desconectado. Aguardando nova conexão...");
            }
        }
    }

    private bool RegisterSdpService(SOCKADDR_BTH boundAddr, out int lastError)
    {
        UnregisterSdpService();

        int saSize = Marshal.SizeOf<SOCKADDR_BTH>();
        _pSockAddr = Marshal.AllocHGlobal(saSize);
        Marshal.StructureToPtr(boundAddr, _pSockAddr, false);

        var csAddr = new CSADDR_INFO
        {
            LocalAddr = new SOCKET_ADDRESS { lpSockaddr = _pSockAddr, iSockaddrLength = saSize },
            RemoteAddr = new SOCKET_ADDRESS { lpSockaddr = _pSockAddr, iSockaddrLength = saSize },
            iSocketType = SOCK_STREAM,
            iProtocol = BTHPROTO_RFCOMM
        };

        _pCsAddrInfo = Marshal.AllocHGlobal(Marshal.SizeOf<CSADDR_INFO>());
        Marshal.StructureToPtr(csAddr, _pCsAddrInfo, false);

        _pServiceGuid = Marshal.AllocHGlobal(Marshal.SizeOf<Guid>());
        Marshal.StructureToPtr(ProtocolDecoder.ServiceUuid, _pServiceGuid, false);

        _pServiceName = Marshal.StringToHGlobalUni("DualSense Virtual Controller");
        _pServiceComment = Marshal.StringToHGlobalUni("DualSense Virtual Controller RFCOMM Bridge");

        _sdpQuerySet = new WSAQUERYSETW
        {
            dwSize = (uint)Marshal.SizeOf<WSAQUERYSETW>(),
            lpszServiceInstanceName = _pServiceName,
            lpServiceClassId = _pServiceGuid,
            lpVersion = IntPtr.Zero,
            lpszComment = _pServiceComment,
            dwNameSpace = NS_BTH,
            lpNSProviderId = IntPtr.Zero,
            lpszContext = IntPtr.Zero,
            dwNumberOfProtocols = 0,
            lpafpProtocols = IntPtr.Zero,
            lpszQueryString = IntPtr.Zero,
            dwNumberOfCsAddrs = 1,
            lpcsaBuffer = _pCsAddrInfo,
            dwOutputFlags = 0,
            lpBlob = IntPtr.Zero
        };

        int res = WSASetService(ref _sdpQuerySet, RNRSERVICE_REGISTER, 0);
        if (res == SOCKET_ERROR)
        {
            lastError = WSAGetLastError();
            FreeSdpMemory();
            return false;
        }

        lastError = 0;
        _sdpRegistered = true;
        return true;
    }

    private void UnregisterSdpService()
    {
        if (_sdpRegistered)
        {
            try
            {
                WSASetService(ref _sdpQuerySet, RNRSERVICE_DELETE, 0);
            }
            catch
            {
            }
            _sdpRegistered = false;
        }
        FreeSdpMemory();
    }

    private void FreeSdpMemory()
    {
        FreeHGlobalSafe(ref _pSockAddr);
        FreeHGlobalSafe(ref _pCsAddrInfo);
        FreeHGlobalSafe(ref _pServiceGuid);
        FreeHGlobalSafe(ref _pServiceName);
        FreeHGlobalSafe(ref _pServiceComment);
    }

    private static void FreeHGlobalSafe(ref IntPtr ptr)
    {
        if (ptr != IntPtr.Zero)
        {
            Marshal.FreeHGlobal(ptr);
            ptr = IntPtr.Zero;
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
        SendFeedbackBytes(large, small, r, g, b);
    }

    public async Task SendTestRumbleAsync()
    {
        SendFeedbackBytes(220, 180, 0, 210, 255);
        FeedbackSent?.Invoke(220, 180, 0, 210, 255);
        await Task.Delay(400);
        SendFeedbackBytes(0, 0, 0, 120, 255);
        FeedbackSent?.Invoke(0, 0, 0, 120, 255);
    }

    private void SendFeedbackBytes(byte large, byte small, byte r, byte g, byte b)
    {
        IntPtr client;
        lock (_socketLock)
        {
            client = _clientSocket;
        }
        if (client == INVALID_SOCKET || !IsClientConnected) return;

        byte[] payload = ProtocolDecoder.BuildFeedbackPacket(large, small, r, g, b);
        lock (_sendLock)
        {
            if (_clientSocket == INVALID_SOCKET || !IsClientConnected) return;
            try
            {
                int sentTotal = 0;
                while (sentTotal < payload.Length)
                {
                    if (sentTotal == 0)
                    {
                        int n = send(client, payload, payload.Length, 0);
                        if (n <= 0) break;
                        sentTotal += n;
                    }
                    else
                    {
                        byte[] rem = new byte[payload.Length - sentTotal];
                        Buffer.BlockCopy(payload, sentTotal, rem, 0, rem.Length);
                        int n = send(client, rem, rem.Length, 0);
                        if (n <= 0) break;
                        sentTotal += n;
                    }
                }
            }
            catch
            {
            }
        }
    }

    public void Stop()
    {
        _running = false;
        IsListening = false;
        IsClientConnected = false;

        UnregisterSdpService();

        lock (_socketLock)
        {
            CloseSocketHandle(ref _clientSocket);
            CloseSocketHandle(ref _serverSocket);
        }

        if (_acceptThread != null && _acceptThread != Thread.CurrentThread)
        {
            try
            {
                _acceptThread.Join(500);
            }
            catch
            {
            }
        }
        _acceptThread = null;
    }

    private static void CloseSocketHandle(ref IntPtr sock)
    {
        if (sock != INVALID_SOCKET)
        {
            try
            {
                closesocket(sock);
            }
            catch
            {
            }
            sock = INVALID_SOCKET;
        }
    }

    private static string FormatBtAddress(ulong addr)
    {
        if (addr == 0) return "Bluetooth";
        return string.Format(
            "{0:X2}:{1:X2}:{2:X2}:{3:X2}:{4:X2}:{5:X2}",
            (addr >> 40) & 0xFF,
            (addr >> 32) & 0xFF,
            (addr >> 24) & 0xFF,
            (addr >> 16) & 0xFF,
            (addr >> 8) & 0xFF,
            addr & 0xFF
        );
    }

    private static string FormatWinsockError(string action, int err) => err switch
    {
        10047 or 10049 or 10050 or 10065 =>
            $"Bluetooth do PC desligado ou adaptador não encontrado ao {action} (código {err}). Ligue o Bluetooth do Windows e clique em Reiniciar Bluetooth.",
        _ => $"Erro ao {action} (código Winsock {err}). Verifique se o Bluetooth do PC está ligado."
    };

    public void Dispose()
    {
        _gamepad.FeedbackReceived -= OnGamepadFeedback;
        Stop();
        if (_wsaInitialized)
        {
            try
            {
                WSACleanup();
            }
            catch
            {
            }
            _wsaInitialized = false;
        }
    }

    [StructLayout(LayoutKind.Sequential, Pack = 1)]
    private struct SOCKADDR_BTH
    {
        public ushort addressFamily;
        public ulong btAddr;
        public Guid serviceClassId;
        public uint port;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SOCKET_ADDRESS
    {
        public IntPtr lpSockaddr;
        public int iSockaddrLength;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CSADDR_INFO
    {
        public SOCKET_ADDRESS LocalAddr;
        public SOCKET_ADDRESS RemoteAddr;
        public int iSocketType;
        public int iProtocol;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct WSAQUERYSETW
    {
        public uint dwSize;
        public IntPtr lpszServiceInstanceName;
        public IntPtr lpServiceClassId;
        public IntPtr lpVersion;
        public IntPtr lpszComment;
        public uint dwNameSpace;
        public IntPtr lpNSProviderId;
        public IntPtr lpszContext;
        public uint dwNumberOfProtocols;
        public IntPtr lpafpProtocols;
        public IntPtr lpszQueryString;
        public uint dwNumberOfCsAddrs;
        public IntPtr lpcsaBuffer;
        public uint dwOutputFlags;
        public IntPtr lpBlob;
    }

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int WSAStartup(ushort wVersionRequested, byte[] lpWSAData);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int WSACleanup();

    [DllImport("ws2_32.dll")]
    private static extern int WSAGetLastError();

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern IntPtr socket(int af, int type, int protocol);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int bind(IntPtr s, ref SOCKADDR_BTH name, int namelen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int getsockname(IntPtr s, ref SOCKADDR_BTH name, ref int namelen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int listen(IntPtr s, int backlog);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern IntPtr accept(IntPtr s, ref SOCKADDR_BTH addr, ref int addrlen);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int recv(IntPtr s, byte[] buf, int len, int flags);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int send(IntPtr s, byte[] buf, int len, int flags);

    [DllImport("ws2_32.dll", SetLastError = true)]
    private static extern int closesocket(IntPtr s);

    [DllImport("ws2_32.dll", EntryPoint = "WSASetServiceW", SetLastError = true)]
    private static extern int WSASetService(ref WSAQUERYSETW lpqsRegInfo, uint essoperation, uint dwFlags);
}
