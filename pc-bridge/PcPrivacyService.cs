using System;
using System.Diagnostics;
using System.Drawing;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using NAudio.CoreAudioApi;

namespace DualSensePCBridge;

public sealed class PcPrivacyService : IDisposable
{
    private readonly Control _uiDispatcher;
    private BlackoutOverlayForm? _overlay;
    private System.Windows.Forms.Timer? _blackoutDelayTimer;
    private System.Windows.Forms.Timer? _topMostKeepAliveTimer;
    private bool _streamingActive;
    private bool _blackoutEnabled = true;
    private bool _muteEnabled = true;

    private bool _didMuteSpeakers;
    private bool _previousSpeakerMute;

    private int? _savedBrightness;
    private bool _disposed;

    public bool BlackoutScreenEnabled
    {
        get => _blackoutEnabled;
        set
        {
            _blackoutEnabled = value;
            ApplyCurrentState();
        }
    }

    public bool MuteSpeakersEnabled
    {
        get => _muteEnabled;
        set
        {
            _muteEnabled = value;
            ApplyCurrentState();
        }
    }

    public bool IsBlackoutVisible => _overlay != null && !_overlay.IsDisposed && _overlay.IsShown;

    public event Action<string>? StatusChanged;

    public PcPrivacyService(Control uiDispatcher)
    {
        _uiDispatcher = uiDispatcher;
        AppDomain.CurrentDomain.ProcessExit += OnProcessExit;
    }

    public void SetStreamingActive(bool active)
    {
        if (_disposed) return;
        _streamingActive = active;
        ApplyCurrentState();
    }

    public void ToggleEmergencyRestore()
    {
        _blackoutEnabled = !_blackoutEnabled;
        ApplyCurrentState();
    }

    private void ApplyCurrentState()
    {
        if (_disposed) return;

        bool wantBlackout = _streamingActive && _blackoutEnabled;
        bool wantMute = _streamingActive && _muteEnabled;

        if (wantMute)
        {
            TryMuteSpeakers();
        }
        else
        {
            RestoreSpeakers();
        }

        if (_uiDispatcher.IsHandleCreated && !_uiDispatcher.IsDisposed)
        {
            if (_uiDispatcher.InvokeRequired)
            {
                try { _uiDispatcher.BeginInvoke(() => UpdateBlackoutUi(wantBlackout)); } catch { }
            }
            else
            {
                UpdateBlackoutUi(wantBlackout);
            }
        }
    }

    private void UpdateBlackoutUi(bool show)
    {
        if (_disposed) show = false;

        if (show)
        {
            if (IsBlackoutVisible)
            {
                return;
            }
            if (_blackoutDelayTimer == null)
            {
                _blackoutDelayTimer = new System.Windows.Forms.Timer { Interval = 400 };
                _blackoutDelayTimer.Tick += (_, _) =>
                {
                    _blackoutDelayTimer?.Stop();
                    if (!_disposed && _streamingActive && _blackoutEnabled)
                    {
                        ShowOverlayNow();
                    }
                };
            }
            _blackoutDelayTimer.Stop();
            _blackoutDelayTimer.Start();
        }
        else
        {
            _blackoutDelayTimer?.Stop();
            CloseOverlay();
            RestoreMonitorBrightnessAsync();
        }
    }

    private void ShowOverlayNow()
    {
        if (_overlay == null || _overlay.IsDisposed)
        {
            var form = new BlackoutOverlayForm();
            if (!form.ShowWithoutFocus())
            {
                form.Close();
                form.Dispose();
                _overlay = null;
                StatusChanged?.Invoke("Aviso: Windows não suportou WDA_EXCLUDEFROMCAPTURE; tela do PC mantida acesa.");
                return;
            }
            _overlay = form;
        }
        if (_topMostKeepAliveTimer == null)
        {
            _topMostKeepAliveTimer = new System.Windows.Forms.Timer { Interval = 1500 };
            _topMostKeepAliveTimer.Tick += (_, _) =>
            {
                if (!_disposed && _streamingActive && _blackoutEnabled && _overlay != null && !_overlay.IsDisposed)
                {
                    _overlay.BringToTopMost();
                }
            };
        }
        _topMostKeepAliveTimer.Start();
        DimMonitorBrightnessAsync();
    }

    private void CloseOverlay()
    {
        _blackoutDelayTimer?.Stop();
        _topMostKeepAliveTimer?.Stop();
        if (_overlay != null)
        {
            try
            {
                if (!_overlay.IsDisposed)
                {
                    _overlay.Close();
                    _overlay.Dispose();
                }
            }
            catch
            {
            }
            _overlay = null;
        }
    }

    private void TryMuteSpeakers()
    {
        if (_didMuteSpeakers) return;
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            using var device = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
            _previousSpeakerMute = device.AudioEndpointVolume.Mute;
            if (!_previousSpeakerMute)
            {
                device.AudioEndpointVolume.Mute = true;
            }
            _didMuteSpeakers = true;
        }
        catch
        {
        }
    }

    private void RestoreSpeakers()
    {
        if (!_didMuteSpeakers) return;
        try
        {
            using var enumerator = new MMDeviceEnumerator();
            using var device = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
            device.AudioEndpointVolume.Mute = _previousSpeakerMute;
        }
        catch
        {
        }
        finally
        {
            _didMuteSpeakers = false;
        }
    }

    private void DimMonitorBrightnessAsync()
    {
        if (_savedBrightness != null) return;
        System.Threading.ThreadPool.QueueUserWorkItem(_ =>
        {
            try
            {
                string script =
                    "$b = (Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightness -ErrorAction SilentlyContinue | Select-Object -First 1).CurrentBrightness; " +
                    "if ($null -ne $b) { Write-Output $b; (Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods -ErrorAction SilentlyContinue | Select-Object -First 1).WmiSetBrightness(0, 0) | Out-Null }";
                using var p = Process.Start(new ProcessStartInfo
                {
                    FileName = "powershell.exe",
                    Arguments = $"-NoProfile -NonInteractive -WindowStyle Hidden -Command \"{script}\"",
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true
                });
                if (p == null) return;
                string outStr = p.StandardOutput.ReadToEnd().Trim();
                p.WaitForExit(1500);
                if (int.TryParse(outStr, out int cur))
                {
                    _savedBrightness = cur;
                }
            }
            catch
            {
            }
        });
    }

    private void RestoreMonitorBrightnessAsync()
    {
        int? prev = _savedBrightness;
        if (prev == null) return;
        _savedBrightness = null;

        System.Threading.ThreadPool.QueueUserWorkItem(_ =>
        {
            try
            {
                int val = Math.Clamp(prev.Value, 10, 100);
                string script =
                    $"(Get-CimInstance -Namespace root/WMI -ClassName WmiMonitorBrightnessMethods -ErrorAction SilentlyContinue | Select-Object -First 1).WmiSetBrightness(0, {val}) | Out-Null";
                using var p = Process.Start(new ProcessStartInfo
                {
                    FileName = "powershell.exe",
                    Arguments = $"-NoProfile -NonInteractive -WindowStyle Hidden -Command \"{script}\"",
                    UseShellExecute = false,
                    CreateNoWindow = true
                });
                p?.WaitForExit(1500);
            }
            catch
            {
            }
        });
    }

    public void RestoreAll()
    {
        _streamingActive = false;
        RestoreSpeakers();
        CloseOverlay();
        RestoreMonitorBrightnessAsync();
    }

    private void OnProcessExit(object? sender, EventArgs e)
    {
        RestoreSpeakers();
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;
        AppDomain.CurrentDomain.ProcessExit -= OnProcessExit;
        try { _blackoutDelayTimer?.Stop(); _blackoutDelayTimer?.Dispose(); } catch { }
        _blackoutDelayTimer = null;
        try { _topMostKeepAliveTimer?.Stop(); _topMostKeepAliveTimer?.Dispose(); } catch { }
        _topMostKeepAliveTimer = null;
        RestoreAll();
    }

    private sealed class BlackoutOverlayForm : Form
    {
        private const int WS_EX_LAYERED = 0x80000;
        private const int WS_EX_TRANSPARENT = 0x20;
        private const int WS_EX_TOOLWINDOW = 0x80;
        private const int WS_EX_NOACTIVATE = 0x08000000;
        private const int WM_NCHITTEST = 0x0084;
        private const int HTTRANSPARENT = -1;
        private const uint LWA_ALPHA = 0x00000002;
        private const uint SWP_NOACTIVATE = 0x0010;
        private const uint SWP_SHOWWINDOW = 0x0040;
        private const uint WDA_EXCLUDEFROMCAPTURE = 0x00000011;
        private static readonly IntPtr HWND_TOPMOST = new(-1);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool SetWindowDisplayAffinity(IntPtr hWnd, uint dwAffinity);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool SetLayeredWindowAttributes(IntPtr hwnd, uint crKey, byte bAlpha, uint dwFlags);

        [DllImport("user32.dll", SetLastError = true)]
        private static extern bool SetWindowPos(
            IntPtr hWnd,
            IntPtr hWndInsertAfter,
            int x,
            int y,
            int cx,
            int cy,
            uint uFlags);

        public bool AffinitySucceeded { get; private set; }
        public bool IsShown { get; private set; }

        public BlackoutOverlayForm()
        {
            FormBorderStyle = FormBorderStyle.None;
            BackColor = Color.Black;
            ShowInTaskbar = false;
            TopMost = true;
            StartPosition = FormStartPosition.Manual;
            Bounds = SystemInformation.VirtualScreen;
        }

        protected override bool ShowWithoutActivation => true;

        protected override CreateParams CreateParams
        {
            get
            {
                CreateParams cp = base.CreateParams;
                cp.ExStyle |= WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE;
                return cp;
            }
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            SetLayeredWindowAttributes(Handle, 0, 255, LWA_ALPHA);
            AffinitySucceeded = SetWindowDisplayAffinity(Handle, WDA_EXCLUDEFROMCAPTURE);
        }

        protected override void OnPaintBackground(PaintEventArgs e)
        {
            e.Graphics.FillRectangle(Brushes.Black, ClientRectangle);
        }

        public bool ShowWithoutFocus()
        {
            CreateHandle();
            if (!AffinitySucceeded) return false;
            SetLayeredWindowAttributes(Handle, 0, 255, LWA_ALPHA);
            BringToTopMost();
            IsShown = true;
            return true;
        }

        public void BringToTopMost()
        {
            if (IsDisposed || !IsHandleCreated) return;
            Rectangle b = SystemInformation.VirtualScreen;
            SetWindowPos(
                Handle,
                HWND_TOPMOST,
                b.Left,
                b.Top,
                b.Width,
                b.Height,
                SWP_NOACTIVATE | SWP_SHOWWINDOW
            );
            Invalidate();
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == WM_NCHITTEST)
            {
                m.Result = (IntPtr)HTTRANSPARENT;
                return;
            }
            base.WndProc(ref m);
        }
    }
}
