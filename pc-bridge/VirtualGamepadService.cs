using System;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Exceptions;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.DualShock4;
using Nefarius.ViGEm.Client.Targets.Xbox360;

namespace DualSensePCBridge;

public enum VirtualControllerType
{
    DualShock4,
    Xbox360
}

public sealed class VirtualGamepadService : IDisposable
{
    private readonly object _sync = new();
    private ViGEmClient? _client;
    private IDualShock4Controller? _ds4;
    private IXbox360Controller? _xbox;
    private CancellationTokenSource? _ds4FeedbackCts;
    private byte _ds4Large;
    private byte _ds4Small;
    private byte _ds4R;
    private byte _ds4G = 120;
    private byte _ds4B = 255;
    private VirtualControllerType _activeType = VirtualControllerType.DualShock4;

    public bool IsDriverAvailable { get; private set; }
    public string StatusMessage { get; private set; } = "Inicializando ViGEmBus...";
    public VirtualControllerType ActiveType => _activeType;

    public event Action<byte, byte, byte, byte, byte>? FeedbackReceived;

    public bool Initialize(VirtualControllerType type)
    {
        lock (_sync)
        {
            DisconnectControllers();
            _activeType = type;

            try
            {
                _client ??= new ViGEmClient();

                if (type == VirtualControllerType.DualShock4)
                {
                    var ds4 = _client.CreateDualShock4Controller();
                    ds4.AutoSubmitReport = false;
                    ds4.Connect();
                    _ds4 = ds4;

                    _ds4FeedbackCts = new CancellationTokenSource();
                    var token = _ds4FeedbackCts.Token;
                    _ = Task.Run(() => PollDs4Feedback(ds4, token), token);

                    StatusMessage = "ViGEmBus OK • Controle Virtual DualShock 4 ativo (Steam PS)";
                }
                else
                {
                    var xbox = _client.CreateXbox360Controller();
                    xbox.AutoSubmitReport = false;
                    xbox.FeedbackReceived += OnXboxFeedback;
                    xbox.Connect();
                    _xbox = xbox;
                    StatusMessage = "ViGEmBus OK • Controle Virtual Xbox 360 ativo (XInput)";
                }

                IsDriverAvailable = true;
                ApplyPacketLocked(ControllerPacket.Neutral);
                return true;
            }
            catch (VigemBusNotFoundException)
            {
                IsDriverAvailable = false;
                StatusMessage = "Driver ViGEmBus não encontrado! Instale o ViGEmBus v1.22.0 do GitHub.";
                return false;
            }
            catch (Exception ex)
            {
                IsDriverAvailable = false;
                StatusMessage = $"Erro ao iniciar controle virtual: {ex.Message}";
                return false;
            }
        }
    }

    public void SubmitPacket(in ControllerPacket packet)
    {
        lock (_sync)
        {
            if (!IsDriverAvailable) return;
            ApplyPacketLocked(packet);
        }
    }

    public void ResetNeutral()
    {
        SubmitPacket(ControllerPacket.Neutral);
    }

    private void ApplyPacketLocked(in ControllerPacket p)
    {
        if (_activeType == VirtualControllerType.DualShock4 && _ds4 != null)
        {
            _ds4.SetButtonState(DualShock4Button.Cross, p.Cross);
            _ds4.SetButtonState(DualShock4Button.Circle, p.Circle);
            _ds4.SetButtonState(DualShock4Button.Square, p.Square);
            _ds4.SetButtonState(DualShock4Button.Triangle, p.Triangle);
            _ds4.SetButtonState(DualShock4Button.ShoulderLeft, p.L1);
            _ds4.SetButtonState(DualShock4Button.ShoulderRight, p.R1);
            _ds4.SetButtonState(DualShock4Button.TriggerLeft, p.L2Digital || p.L2 > 64);
            _ds4.SetButtonState(DualShock4Button.TriggerRight, p.R2Digital || p.R2 > 64);
            _ds4.SetButtonState(DualShock4Button.Share, p.Create);
            _ds4.SetButtonState(DualShock4Button.Options, p.Options);
            _ds4.SetButtonState(DualShock4Button.ThumbLeft, p.L3);
            _ds4.SetButtonState(DualShock4Button.ThumbRight, p.R3);

            _ds4.SetButtonState(DualShock4SpecialButton.Ps, p.Ps);
            _ds4.SetButtonState(DualShock4SpecialButton.Touchpad, p.Touchpad);

            _ds4.SetDPadDirection(MapDs4Dpad(p.DPad));

            _ds4.SetAxisValue(DualShock4Axis.LeftThumbX, p.Lx);
            _ds4.SetAxisValue(DualShock4Axis.LeftThumbY, p.Ly);
            _ds4.SetAxisValue(DualShock4Axis.RightThumbX, p.Rx);
            _ds4.SetAxisValue(DualShock4Axis.RightThumbY, p.Ry);

            _ds4.SetSliderValue(DualShock4Slider.LeftTrigger, p.L2);
            _ds4.SetSliderValue(DualShock4Slider.RightTrigger, p.R2);

            _ds4.SubmitReport();
        }
        else if (_activeType == VirtualControllerType.Xbox360 && _xbox != null)
        {
            _xbox.SetButtonState(Xbox360Button.A, p.Cross);
            _xbox.SetButtonState(Xbox360Button.B, p.Circle);
            _xbox.SetButtonState(Xbox360Button.X, p.Square);
            _xbox.SetButtonState(Xbox360Button.Y, p.Triangle);
            _xbox.SetButtonState(Xbox360Button.LeftShoulder, p.L1);
            _xbox.SetButtonState(Xbox360Button.RightShoulder, p.R1);
            _xbox.SetButtonState(Xbox360Button.Back, p.Create);
            _xbox.SetButtonState(Xbox360Button.Start, p.Options);
            _xbox.SetButtonState(Xbox360Button.LeftThumb, p.L3);
            _xbox.SetButtonState(Xbox360Button.RightThumb, p.R3);
            _xbox.SetButtonState(Xbox360Button.Guide, p.Ps);

            bool up = p.DPad is 0 or 1 or 7;
            bool right = p.DPad is 1 or 2 or 3;
            bool down = p.DPad is 3 or 4 or 5;
            bool left = p.DPad is 5 or 6 or 7;
            _xbox.SetButtonState(Xbox360Button.Up, up);
            _xbox.SetButtonState(Xbox360Button.Right, right);
            _xbox.SetButtonState(Xbox360Button.Down, down);
            _xbox.SetButtonState(Xbox360Button.Left, left);

            _xbox.SetAxisValue(Xbox360Axis.LeftThumbX, ByteToXboxAxis(p.Lx, invert: false));
            _xbox.SetAxisValue(Xbox360Axis.LeftThumbY, ByteToXboxAxis(p.Ly, invert: true));
            _xbox.SetAxisValue(Xbox360Axis.RightThumbX, ByteToXboxAxis(p.Rx, invert: false));
            _xbox.SetAxisValue(Xbox360Axis.RightThumbY, ByteToXboxAxis(p.Ry, invert: true));

            _xbox.SetSliderValue(Xbox360Slider.LeftTrigger, p.L2);
            _xbox.SetSliderValue(Xbox360Slider.RightTrigger, p.R2);

            _xbox.SubmitReport();
        }
    }

    private static DualShock4DPadDirection MapDs4Dpad(byte dpad) => dpad switch
    {
        0 => DualShock4DPadDirection.North,
        1 => DualShock4DPadDirection.Northeast,
        2 => DualShock4DPadDirection.East,
        3 => DualShock4DPadDirection.Southeast,
        4 => DualShock4DPadDirection.South,
        5 => DualShock4DPadDirection.Southwest,
        6 => DualShock4DPadDirection.West,
        7 => DualShock4DPadDirection.Northwest,
        _ => DualShock4DPadDirection.None
    };

    private static short ByteToXboxAxis(byte val, bool invert)
    {
        if (val == 128) return 0;
        double normalized = (val - 128.0) / 127.5;
        if (invert) normalized = -normalized;
        int scaled = (int)Math.Round(normalized * 32767.0);
        return (short)Math.Clamp(scaled, short.MinValue, short.MaxValue);
    }

    private void PollDs4Feedback(IDualShock4Controller ds4, CancellationToken token)
    {
        while (!token.IsCancellationRequested)
        {
            try
            {
                byte[] reportBuffer = ds4.AwaitRawOutputReport(250, out bool timedOut).ToArray();
                if (timedOut || reportBuffer.Length < 9) continue;

                byte featureFlags = reportBuffer[1];
                bool hasRumble = (featureFlags & 0x01) != 0;
                bool hasLightbar = (featureFlags & 0x02) != 0;

                if (hasRumble)
                {
                    _ds4Small = reportBuffer[4];
                    _ds4Large = reportBuffer[5];
                }

                if (hasLightbar)
                {
                    _ds4R = reportBuffer[6];
                    _ds4G = reportBuffer[7];
                    _ds4B = reportBuffer[8];
                }

                if (hasRumble || hasLightbar)
                {
                    FeedbackReceived?.Invoke(_ds4Large, _ds4Small, _ds4R, _ds4G, _ds4B);
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                if (token.IsCancellationRequested) break;
                Thread.Sleep(50);
            }
        }
    }

    private void OnXboxFeedback(object sender, Xbox360FeedbackReceivedEventArgs e)
    {
        FeedbackReceived?.Invoke(e.LargeMotor, e.SmallMotor, 0, 120, 255);
    }

    private void DisconnectControllers()
    {
        if (_ds4FeedbackCts != null)
        {
            try
            {
                _ds4FeedbackCts.Cancel();
                _ds4FeedbackCts.Dispose();
            }
            catch
            {
            }
            _ds4FeedbackCts = null;
        }

        if (_ds4 != null)
        {
            try
            {
                _ds4.Disconnect();
            }
            catch
            {
            }
            _ds4 = null;
        }

        if (_xbox != null)
        {
            try
            {
                _xbox.FeedbackReceived -= OnXboxFeedback;
                _xbox.Disconnect();
            }
            catch
            {
            }
            _xbox = null;
        }
    }

    public void Dispose()
    {
        lock (_sync)
        {
            DisconnectControllers();
            _client?.Dispose();
            _client = null;
        }
    }
}
