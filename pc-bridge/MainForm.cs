using System;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DualSensePCBridge;

public sealed class MainForm : Form
{
    private const int HOTKEY_ID_PRIVACY = 9001;
    private const int WM_HOTKEY = 0x0312;

    [DllImport("user32.dll")]
    private static extern bool RegisterHotKey(IntPtr hWnd, int id, uint fsModifiers, uint vk);

    [DllImport("user32.dll")]
    private static extern bool UnregisterHotKey(IntPtr hWnd, int id);

    private readonly VirtualGamepadService _gamepad;
    private readonly BluetoothServerService _bluetooth;
    private readonly WifiControlServer _wifi;
    private readonly VideoStreamService _video;
    private readonly AudioStreamService _audio;
    private readonly PcPrivacyService _privacy;
    private readonly GameLibraryService _library;
    private readonly HubHttpServer _hubServer;

    private readonly Button _btnGameLibrary;

    private readonly Label _driverStatusLabel;
    private readonly Label _btStatusLabel;
    private readonly Label _wifiStatusLabel;
    private readonly Label _streamStatusLabel;
    private readonly GroupBox _streamGroup;
    private readonly Label _rateLabel;
    private string _lastNetSummary = string.Empty;
    private readonly ComboBox _cbResolution;
    private readonly ComboBox _cbBitrate;
    private readonly ComboBox _cbEncoder;
    private readonly CheckBox _chkAudio;
    private readonly CheckBox _chkBlackout;
    private readonly CheckBox _chkMutePc;
    private readonly RadioButton _rbDualShock4;
    private readonly RadioButton _rbXbox360;
    private readonly Button _btnInstallViGEm;
    private readonly Button _btnTestRumble;
    private readonly Button _btnRestartBt;
    private readonly TelemetryPanel _telemetryPanel;
    private readonly System.Windows.Forms.Timer _uiTimer;

    private ControllerPacket _latestPacket = ControllerPacket.Neutral;
    private int _packetCount;
    private byte _rumbleLarge;
    private byte _rumbleSmall;
    private Color _lightbarColor = Color.FromArgb(0, 120, 255);

    public MainForm()
    {
        Text = "DualSense PC Bridge — Controle + Tela & Som no Celular";
        ClientSize = new Size(800, 655);
        MinimumSize = new Size(740, 585);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(14, 17, 24);
        ForeColor = Color.FromArgb(242, 245, 250);
        Font = new Font("Segoe UI", 9.5f, FontStyle.Regular);

        _gamepad = new VirtualGamepadService();
        _bluetooth = new BluetoothServerService(_gamepad);
        _wifi = new WifiControlServer(_gamepad);
        _video = new VideoStreamService();
        _audio = new AudioStreamService();
        _privacy = new PcPrivacyService(this);
        _library = new GameLibraryService();
        _library.Load();
        _hubServer = new HubHttpServer(_library, this);

        // Header panel
        var header = new Panel
        {
            Dock = DockStyle.Top,
            Height = 72,
            BackColor = Color.FromArgb(20, 25, 36),
            Padding = new Padding(18, 12, 18, 10)
        };
        var title = new Label
        {
            Text = "DualSense PC Bridge",
            Font = new Font("Segoe UI", 16f, FontStyle.Bold),
            ForeColor = Color.White,
            AutoSize = true,
            Location = new Point(18, 10)
        };
        var subtitle = new Label
        {
            Text = "Controle PlayStation / Xbox + Streaming de Tela e Áudio do PC sem delay via Wi-Fi (NVENC)",
            Font = new Font("Segoe UI", 9.5f),
            ForeColor = Color.FromArgb(154, 165, 186),
            AutoSize = true,
            Location = new Point(19, 41)
        };
        _btnGameLibrary = new Button
        {
            Text = $"Biblioteca de Jogos ({_library.GetGamesSnapshot().Count})",
            Location = new Point(552, 18),
            Size = new Size(230, 36),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(0, 120, 255),
            ForeColor = Color.White,
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold),
            Anchor = AnchorStyles.Top | AnchorStyles.Right
        };
        _btnGameLibrary.FlatAppearance.BorderSize = 0;
        _btnGameLibrary.Click += (_, _) =>
        {
            using var dlg = new GameLibraryForm(_library);
            dlg.ShowDialog(this);
        };
        header.Controls.Add(title);
        header.Controls.Add(subtitle);
        header.Controls.Add(_btnGameLibrary);

        _library.LibraryChanged += () => BeginInvoke(() =>
        {
            _btnGameLibrary.Text = $"Biblioteca de Jogos ({_library.GetGamesSnapshot().Count})";
        });
        _hubServer.LaunchRequested += gameName => BeginInvoke(() =>
        {
            _streamStatusLabel.Text = $"Hub PS5 iniciou: {gameName}";
        });

        // Status card
        var statusGroup = new GroupBox
        {
            Text = "Status do Sistema",
            ForeColor = Color.FromArgb(170, 185, 210),
            Location = new Point(18, 84),
            Size = new Size(764, 118),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        _driverStatusLabel = new Label
        {
            Text = "Inicializando driver...",
            Location = new Point(14, 22),
            Size = new Size(544, 22),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold)
        };
        _wifiStatusLabel = new Label
        {
            Text = $"{NetworkHelper.GetDisplayAddressSummary()} • Aguardando celular...",
            Location = new Point(14, 46),
            Size = new Size(544, 20),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
            ForeColor = Color.FromArgb(120, 215, 255)
        };
        _btStatusLabel = new Label
        {
            Text = "Bluetooth aguardando...",
            Location = new Point(14, 68),
            Size = new Size(544, 20),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
            ForeColor = Color.FromArgb(180, 194, 216)
        };
        _rateLabel = new Label
        {
            Text = "Pacotes: 0 Hz",
            Location = new Point(14, 91),
            Size = new Size(340, 20),
            ForeColor = Color.FromArgb(140, 156, 180)
        };

        _btnInstallViGEm = new Button
        {
            Text = "Baixar Driver ViGEmBus (GitHub)",
            Location = new Point(568, 22),
            Size = new Size(182, 34),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(0, 120, 255),
            ForeColor = Color.White,
            Anchor = AnchorStyles.Top | AnchorStyles.Right
        };
        _btnInstallViGEm.FlatAppearance.BorderSize = 0;
        _btnInstallViGEm.Click += (_, _) => OpenViGEmDownloadPage();

        _btnRestartBt = new Button
        {
            Text = "Reiniciar Wi-Fi / BT",
            Location = new Point(568, 64),
            Size = new Size(182, 32),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(37, 45, 62),
            ForeColor = Color.White,
            Anchor = AnchorStyles.Top | AnchorStyles.Right
        };
        _btnRestartBt.FlatAppearance.BorderColor = Color.FromArgb(65, 78, 104);
        _btnRestartBt.Click += (_, _) =>
        {
            _wifi.Start();
            _video.Start();
            _audio.Start();
            _hubServer.Start();
            _bluetooth.Start();
        };

        statusGroup.Controls.Add(_driverStatusLabel);
        statusGroup.Controls.Add(_wifiStatusLabel);
        statusGroup.Controls.Add(_btStatusLabel);
        statusGroup.Controls.Add(_rateLabel);
        statusGroup.Controls.Add(_btnInstallViGEm);
        statusGroup.Controls.Add(_btnRestartBt);

        // Streaming Video & Audio card
        _lastNetSummary = NetworkHelper.GetDisplayAddressSummary();
        _streamGroup = new GroupBox
        {
            Text = $"Streaming de Tela + Som para o Celular ({_lastNetSummary})",
            ForeColor = Color.FromArgb(120, 225, 165),
            Location = new Point(18, 208),
            Size = new Size(764, 122),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        var lblRes = new Label { Text = "Tela:", Location = new Point(14, 28), AutoSize = true, ForeColor = Color.FromArgb(200, 210, 230) };
        _cbResolution = new ComboBox
        {
            Location = new Point(52, 24),
            Width = 175,
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(26, 33, 48),
            ForeColor = Color.White
        };
        _cbResolution.Items.AddRange(new object[]
        {
            "720p 60 FPS (Recomendado)",
            "1080p 60 FPS (Full HD)",
            "720p 30 FPS (Economia)"
        });
        _cbResolution.SelectedIndex = 0;

        var lblBit = new Label { Text = "Taxa:", Location = new Point(236, 28), AutoSize = true, ForeColor = Color.FromArgb(200, 210, 230) };
        _cbBitrate = new ComboBox
        {
            Location = new Point(276, 24),
            Width = 128,
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(26, 33, 48),
            ForeColor = Color.White
        };
        _cbBitrate.Items.AddRange(new object[]
        {
            "10 Mbps",
            "16 Mbps (Recom.)",
            "24 Mbps (Nítido)",
            "35 Mbps (Ultra)",
            "50 Mbps (Cabo USB)"
        });
        _cbBitrate.SelectedIndex = 1;

        var lblEnc = new Label { Text = "Placa:", Location = new Point(412, 28), AutoSize = true, ForeColor = Color.FromArgb(200, 210, 230) };
        _cbEncoder = new ComboBox
        {
            Location = new Point(456, 24),
            Width = 148,
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(26, 33, 48),
            ForeColor = Color.White
        };
        _cbEncoder.Items.AddRange(new object[]
        {
            "Auto (NVIDIA NVENC)",
            "NVIDIA NVENC",
            "Windows GPU (MF)",
            "CPU (x264)"
        });
        _cbEncoder.SelectedIndex = 0;

        _chkAudio = new CheckBox
        {
            Text = "Enviar Som (WASAPI)",
            Location = new Point(612, 26),
            AutoSize = true,
            Checked = true,
            ForeColor = Color.White
        };

        _chkBlackout = new CheckBox
        {
            Text = "Apagar tela do PC ao transmitir (Ctrl+Alt+F12 restaura)",
            Location = new Point(14, 58),
            AutoSize = true,
            Checked = true,
            ForeColor = Color.FromArgb(230, 238, 250)
        };
        _chkMutePc = new CheckBox
        {
            Text = "Mutar som do PC ao transmitir (só sai no celular)",
            Location = new Point(412, 58),
            AutoSize = true,
            Checked = true,
            ForeColor = Color.FromArgb(230, 238, 250)
        };

        _streamStatusLabel = new Label
        {
            Text = "Vídeo & Som aguardando celular...",
            Location = new Point(14, 90),
            Size = new Size(734, 22),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right,
            ForeColor = Color.FromArgb(165, 220, 190)
        };

        _cbResolution.SelectedIndexChanged += (_, _) => ApplyStreamConfig();
        _cbBitrate.SelectedIndexChanged += (_, _) => ApplyStreamConfig();
        _cbEncoder.SelectedIndexChanged += (_, _) => ApplyStreamConfig();
        _chkAudio.CheckedChanged += (_, _) => _audio.Enabled = _chkAudio.Checked;
        _chkBlackout.CheckedChanged += (_, _) => _privacy.BlackoutScreenEnabled = _chkBlackout.Checked;
        _chkMutePc.CheckedChanged += (_, _) => _privacy.MuteSpeakersEnabled = _chkMutePc.Checked;

        _streamGroup.Controls.Add(lblRes);
        _streamGroup.Controls.Add(_cbResolution);
        _streamGroup.Controls.Add(lblBit);
        _streamGroup.Controls.Add(_cbBitrate);
        _streamGroup.Controls.Add(lblEnc);
        _streamGroup.Controls.Add(_cbEncoder);
        _streamGroup.Controls.Add(_chkAudio);
        _streamGroup.Controls.Add(_chkBlackout);
        _streamGroup.Controls.Add(_chkMutePc);
        _streamGroup.Controls.Add(_streamStatusLabel);

        // Controller Mode group
        var modeGroup = new GroupBox
        {
            Text = "Tipo de Controle Reconhecido pelo Windows / Steam",
            ForeColor = Color.FromArgb(170, 185, 210),
            Location = new Point(18, 336),
            Size = new Size(764, 62),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        _rbDualShock4 = new RadioButton
        {
            Text = "PlayStation DualShock 4 (Steam — botões △ ○ ✕ □ + Lightbar + Vibração)",
            Location = new Point(16, 25),
            AutoSize = true,
            Checked = true,
            ForeColor = Color.White
        };
        _rbXbox360 = new RadioButton
        {
            Text = "Xbox 360 (XInput)",
            Location = new Point(525, 25),
            AutoSize = true,
            ForeColor = Color.White
        };

        _rbDualShock4.CheckedChanged += (_, _) =>
        {
            if (_rbDualShock4.Checked) SwitchControllerType(VirtualControllerType.DualShock4);
        };
        _rbXbox360.CheckedChanged += (_, _) =>
        {
            if (_rbXbox360.Checked) SwitchControllerType(VirtualControllerType.Xbox360);
        };

        _btnTestRumble = new Button
        {
            Text = "Testar Vibração",
            Location = new Point(642, 20),
            Size = new Size(110, 30),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(34, 43, 60),
            ForeColor = Color.FromArgb(150, 205, 255),
            Anchor = AnchorStyles.Top | AnchorStyles.Right
        };
        _btnTestRumble.FlatAppearance.BorderColor = Color.FromArgb(0, 120, 255);
        _btnTestRumble.Click += async (_, _) =>
        {
            await _wifi.SendTestRumbleAsync();
            await _bluetooth.SendTestRumbleAsync();
        };

        modeGroup.Controls.Add(_rbDualShock4);
        modeGroup.Controls.Add(_rbXbox360);
        modeGroup.Controls.Add(_btnTestRumble);

        // Live telemetry canvas
        _telemetryPanel = new TelemetryPanel
        {
            Location = new Point(18, 406),
            Size = new Size(764, 232),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };

        Controls.Add(header);
        Controls.Add(statusGroup);
        Controls.Add(_streamGroup);
        Controls.Add(modeGroup);
        Controls.Add(_telemetryPanel);

        _bluetooth.StatusChanged += msg => BeginInvoke(() =>
        {
            _btStatusLabel.Text = msg;
            _btStatusLabel.ForeColor = _bluetooth.IsClientConnected
                ? Color.FromArgb(46, 204, 113)
                : Color.FromArgb(180, 194, 216);
        });

        _wifi.StatusChanged += msg => BeginInvoke(() =>
        {
            _wifiStatusLabel.Text = msg;
            _wifiStatusLabel.ForeColor = _wifi.IsClientConnected
                ? Color.FromArgb(46, 204, 113)
                : Color.FromArgb(120, 215, 255);
            UpdatePrivacyState();
        });

        _video.StatusChanged += msg => BeginInvoke(() =>
        {
            _streamStatusLabel.Text = msg;
            _streamStatusLabel.ForeColor = _video.IsStreaming
                ? Color.FromArgb(46, 204, 113)
                : Color.FromArgb(165, 220, 190);
        });
        _video.StreamingStateChanged += _ => BeginInvoke(UpdatePrivacyState);
        _privacy.StatusChanged += msg => BeginInvoke(() => _streamStatusLabel.Text = msg);

        _audio.StatusChanged += msg => BeginInvoke(() =>
        {
            if (!_video.IsStreaming)
            {
                _streamStatusLabel.Text = msg;
            }
        });

        Action<ControllerPacket> onPacket = pkt =>
        {
            _latestPacket = pkt;
            System.Threading.Interlocked.Increment(ref _packetCount);
        };
        _bluetooth.PacketReceived += onPacket;
        _wifi.PacketReceived += onPacket;

        Action<byte, byte, byte, byte, byte> onFeedback = (large, small, r, g, b) =>
        {
            _rumbleLarge = large;
            _rumbleSmall = small;
            _lightbarColor = Color.FromArgb(r, g, b);
        };
        _bluetooth.FeedbackSent += onFeedback;
        _wifi.FeedbackSent += onFeedback;

        _uiTimer = new System.Windows.Forms.Timer { Interval = 33 };
        int tickCounter = 0;
        _uiTimer.Tick += (_, _) =>
        {
            tickCounter++;
            if (tickCounter >= 30)
            {
                string netSummary = NetworkHelper.GetDisplayAddressSummary();
                if (!string.Equals(netSummary, _lastNetSummary, StringComparison.Ordinal))
                {
                    _lastNetSummary = netSummary;
                    _streamGroup.Text = $"Streaming de Tela + Som para o Celular ({netSummary})";
                    if (!_wifi.IsClientConnected)
                    {
                        _wifiStatusLabel.Text = $"{netSummary} • Aguardando celular...";
                    }
                }
                int hz = System.Threading.Interlocked.Exchange(ref _packetCount, 0);
                bool anyConnected = _wifi.IsClientConnected || _bluetooth.IsClientConnected;
                string videoInfo = _video.IsStreaming ? $" • Vídeo {_video.CurrentFps} FPS ({_video.CurrentEncoderName})" : "";
                _rateLabel.Text = anyConnected
                    ? $"Pacotes recebidos: {hz} Hz{videoInfo}"
                    : "Pacotes: 0 Hz (Aguardando celular)";
                tickCounter = 0;
            }
            _telemetryPanel.UpdateState(_latestPacket, _rumbleLarge, _rumbleSmall, _lightbarColor);
        };
        _uiTimer.Start();

        Shown += (_, _) =>
        {
            SwitchControllerType(VirtualControllerType.DualShock4);
            ApplyStreamConfig();
            _wifi.Start();
            _video.Start();
            _audio.Start();
            _hubServer.Start();
            _bluetooth.Start();
        };
    }

    private void UpdatePrivacyState()
    {
        bool active = _wifi.IsClientConnected || _video.IsStreaming;
        _privacy.SetStreamingActive(active);
    }

    private void ApplyStreamConfig()
    {
        var (w, h, fps) = _cbResolution.SelectedIndex switch
        {
            1 => (1920, 1080, 60),
            2 => (1280, 720, 30),
            _ => (1280, 720, 60)
        };
        int bitrate = _cbBitrate.SelectedIndex switch
        {
            0 => 10,
            2 => 24,
            3 => 35,
            4 => 50,
            _ => 16
        };
        VideoEncoderPreference enc = _cbEncoder.SelectedIndex switch
        {
            1 => VideoEncoderPreference.Nvenc,
            2 => VideoEncoderPreference.MediaFoundation,
            3 => VideoEncoderPreference.Software,
            _ => VideoEncoderPreference.Auto
        };
        _video.UpdateConfig(new VideoStreamConfig(w, h, fps, bitrate, enc));
    }

    private void SwitchControllerType(VirtualControllerType type)
    {
        bool ok = _gamepad.Initialize(type);
        _driverStatusLabel.Text = _gamepad.StatusMessage;
        _driverStatusLabel.ForeColor = ok
            ? Color.FromArgb(46, 204, 113)
            : Color.FromArgb(255, 92, 108);
    }

    private static void OpenViGEmDownloadPage()
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = "https://github.com/nefarius/ViGEmBus/releases/latest",
                UseShellExecute = true
            });
        }
        catch
        {
        }
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        // Ctrl + Alt + F12 emergency toggle to restore PC monitor while streaming
        RegisterHotKey(Handle, HOTKEY_ID_PRIVACY, 0x0003, 0x7B);
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_HOTKEY && m.WParam.ToInt32() == HOTKEY_ID_PRIVACY)
        {
            _privacy.ToggleEmergencyRestore();
            _chkBlackout.Checked = _privacy.BlackoutScreenEnabled;
            return;
        }
        base.WndProc(ref m);
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        try { UnregisterHotKey(Handle, HOTKEY_ID_PRIVACY); } catch { }
        _uiTimer.Stop();
        _privacy.Dispose();
        _hubServer.Dispose();
        _audio.Dispose();
        _video.Dispose();
        _wifi.Dispose();
        _bluetooth.Dispose();
        _gamepad.Dispose();
        base.OnFormClosing(e);
    }

    private sealed class TelemetryPanel : Panel
    {
        private ControllerPacket _pkt = ControllerPacket.Neutral;
        private byte _large;
        private byte _small;
        private Color _led = Color.FromArgb(0, 120, 255);

        public TelemetryPanel()
        {
            DoubleBuffered = true;
            BackColor = Color.FromArgb(20, 25, 36);
        }

        public void UpdateState(ControllerPacket pkt, byte large, byte small, Color led)
        {
            _pkt = pkt;
            _large = large;
            _small = small;
            _led = led;
            Invalidate();
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            Graphics g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;

            using var borderPen = new Pen(Color.FromArgb(46, 56, 78), 1.5f);
            g.DrawRectangle(borderPen, 0, 0, Width - 1, Height - 1);

            // Analog Sticks
            DrawStick(g, 82, 92, 46, _pkt.Lx, _pkt.Ly, "Analógico Esq.", _pkt.L3);
            DrawStick(g, 204, 92, 46, _pkt.Rx, _pkt.Ry, "Analógico Dir.", _pkt.R3);

            // L2 / R2 Trigger bars
            DrawBar(g, 286, 36, 150, 20, _pkt.L2 / 255f, $"L2: {(_pkt.L2 * 100 / 255)}%", Color.FromArgb(0, 130, 255));
            DrawBar(g, 286, 68, 150, 20, _pkt.R2 / 255f, $"R2: {(_pkt.R2 * 100 / 255)}%", Color.FromArgb(0, 130, 255));

            // Rumble motor bars + RGB Lightbar swatch
            DrawBar(g, 286, 108, 150, 18, _large / 255f, $"Vibração Forte: {(_large * 100 / 255)}%", Color.FromArgb(245, 166, 35));
            DrawBar(g, 286, 136, 150, 18, _small / 255f, $"Vibração Fina: {(_small * 100 / 255)}%", Color.FromArgb(46, 204, 113));

            using var ledBrush = new SolidBrush(_led);
            g.FillRoundedRectangle(ledBrush, 286, 166, 150, 22, 6);
            using var textBrush = new SolidBrush(Color.White);
            using var font = new Font("Segoe UI", 8.5f, FontStyle.Bold);
            g.DrawString("Cor da Barra Lightbar", font, textBrush, 294, 169);

            // Active Buttons Grid
            int bx = 468;
            int by = 32;
            DrawBadge(g, bx, by, "✕", _pkt.Cross);
            DrawBadge(g, bx + 54, by, "○", _pkt.Circle);
            DrawBadge(g, bx + 108, by, "□", _pkt.Square);
            DrawBadge(g, bx + 162, by, "△", _pkt.Triangle);

            DrawBadge(g, bx, by + 44, "L1", _pkt.L1);
            DrawBadge(g, bx + 54, by + 44, "R1", _pkt.R1);
            DrawBadge(g, bx + 108, by + 44, "L3", _pkt.L3);
            DrawBadge(g, bx + 162, by + 44, "R3", _pkt.R3);

            DrawBadge(g, bx, by + 88, "CRE", _pkt.Create);
            DrawBadge(g, bx + 54, by + 88, "OPT", _pkt.Options);
            DrawBadge(g, bx + 108, by + 88, "PS", _pkt.Ps);
            DrawBadge(g, bx + 162, by + 88, "PAD", _pkt.Touchpad);

            string dpadTxt = _pkt.DPad switch
            {
                0 => "N",
                1 => "NE",
                2 => "L",
                3 => "SE",
                4 => "S",
                5 => "SO",
                6 => "O",
                7 => "NO",
                _ => "Neutro"
            };
            g.DrawString($"D-Pad: {dpadTxt}", font, textBrush, bx, by + 138);
        }

        private static void DrawStick(Graphics g, int cx, int cy, int r, byte xByte, byte yByte, string label, bool pressed)
        {
            using var wellBrush = new SolidBrush(Color.FromArgb(12, 15, 21));
            using var rimPen = new Pen(pressed ? Color.FromArgb(0, 130, 255) : Color.FromArgb(65, 76, 98), 2f);
            g.FillEllipse(wellBrush, cx - r, cy - r, r * 2, r * 2);
            g.DrawEllipse(rimPen, cx - r, cy - r, r * 2, r * 2);

            float nx = (xByte - 128f) / 127.5f;
            float ny = (yByte - 128f) / 127.5f;
            int kx = cx + (int)(nx * (r - 12));
            int ky = cy + (int)(ny * (r - 12));

            using var knobBrush = new SolidBrush(pressed ? Color.FromArgb(0, 120, 255) : Color.FromArgb(62, 72, 92));
            g.FillEllipse(knobBrush, kx - 12, ky - 12, 24, 24);

            using var f = new Font("Segoe UI", 8.5f);
            using var tb = new SolidBrush(Color.FromArgb(180, 194, 216));
            var sz = g.MeasureString(label, f);
            g.DrawString(label, f, tb, cx - sz.Width / 2f, cy + r + 8);
        }

        private static void DrawBar(Graphics g, int x, int y, int w, int h, float ratio, string text, Color color)
        {
            using var bg = new SolidBrush(Color.FromArgb(12, 15, 21));
            g.FillRectangle(bg, x, y, w, h);

            int fillW = (int)(w * Math.Clamp(ratio, 0f, 1f));
            if (fillW > 0)
            {
                using var fg = new SolidBrush(color);
                g.FillRectangle(fg, x, y, fillW, h);
            }

            using var pen = new Pen(Color.FromArgb(60, 72, 96));
            g.DrawRectangle(pen, x, y, w, h);

            using var f = new Font("Segoe UI", 8.5f, FontStyle.Bold);
            using var tb = new SolidBrush(Color.White);
            g.DrawString(text, f, tb, x + 6, y + 2);
        }

        private static void DrawBadge(Graphics g, int x, int y, string text, bool active)
        {
            using var fill = new SolidBrush(active ? Color.FromArgb(0, 120, 255) : Color.FromArgb(30, 37, 52));
            using var border = new Pen(active ? Color.FromArgb(110, 185, 255) : Color.FromArgb(60, 72, 96));
            g.FillRectangle(fill, x, y, 48, 34);
            g.DrawRectangle(border, x, y, 48, 34);

            using var f = new Font("Segoe UI", 9f, FontStyle.Bold);
            using var tb = new SolidBrush(active ? Color.White : Color.FromArgb(165, 178, 200));
            var sz = g.MeasureString(text, f);
            g.DrawString(text, f, tb, x + (48 - sz.Width) / 2f, y + (34 - sz.Height) / 2f);
        }
    }
}

internal static class GraphicsExtensions
{
    public static void FillRoundedRectangle(this Graphics g, Brush brush, int x, int y, int w, int h, int r)
    {
        using var path = new GraphicsPath();
        int d = r * 2;
        path.AddArc(x, y, d, d, 180, 90);
        path.AddArc(x + w - d, y, d, d, 270, 90);
        path.AddArc(x + w - d, y + h - d, d, d, 0, 90);
        path.AddArc(x, y + h - d, d, d, 90, 90);
        path.CloseFigure();
        g.FillPath(brush, path);
    }
}
