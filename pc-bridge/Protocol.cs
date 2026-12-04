using System;

namespace DualSensePCBridge;

public readonly struct ControllerPacket
{
    public byte ButtonsLow { get; init; }
    public byte ButtonsHigh { get; init; }
    public byte DPad { get; init; }
    public byte Lx { get; init; }
    public byte Ly { get; init; }
    public byte Rx { get; init; }
    public byte Ry { get; init; }
    public byte L2 { get; init; }
    public byte R2 { get; init; }
    public byte Seq { get; init; }

    public bool Cross => (ButtonsLow & (1 << 0)) != 0;
    public bool Circle => (ButtonsLow & (1 << 1)) != 0;
    public bool Square => (ButtonsLow & (1 << 2)) != 0;
    public bool Triangle => (ButtonsLow & (1 << 3)) != 0;
    public bool L1 => (ButtonsLow & (1 << 4)) != 0;
    public bool R1 => (ButtonsLow & (1 << 5)) != 0;
    public bool Create => (ButtonsLow & (1 << 6)) != 0;
    public bool Options => (ButtonsLow & (1 << 7)) != 0;

    public bool L3 => (ButtonsHigh & (1 << 0)) != 0;
    public bool R3 => (ButtonsHigh & (1 << 1)) != 0;
    public bool Ps => (ButtonsHigh & (1 << 2)) != 0;
    public bool Touchpad => (ButtonsHigh & (1 << 3)) != 0;
    public bool L2Digital => (ButtonsHigh & (1 << 4)) != 0;
    public bool R2Digital => (ButtonsHigh & (1 << 5)) != 0;
    public bool MicMute => (ButtonsHigh & (1 << 6)) != 0;

    public static ControllerPacket Neutral => new()
    {
        ButtonsLow = 0,
        ButtonsHigh = 0,
        DPad = 8,
        Lx = 128,
        Ly = 128,
        Rx = 128,
        Ry = 128,
        L2 = 0,
        R2 = 0,
        Seq = 0
    };
}

/// <summary>
/// Binary protocol codec shared with the Android APK:
/// - Input packet (Phone -> PC): 14 bytes [0xAA, 0x55, 0x01, ..., XOR]
/// - Feedback packet (PC -> Phone): 9 bytes [0xBB, 0x66, 0x02, large, small, R, G, B, XOR]
/// </summary>
public sealed class ProtocolDecoder
{
    public const int InputPacketSize = 14;
    public const int FeedbackPacketSize = 9;
    public static readonly Guid ServiceUuid = new("d5e0a1b2-5c4d-4e3f-9a8b-7c6d5e4f3a2b");

    private readonly byte[] _frame = new byte[InputPacketSize];
    private int _pos;

    public void Reset() => _pos = 0;

    public bool TryFeedByte(byte b, out ControllerPacket packet)
    {
        packet = default;

        switch (_pos)
        {
            case 0:
                if (b == 0xAA) _frame[_pos++] = b;
                return false;

            case 1:
                if (b == 0x55)
                {
                    _frame[_pos++] = b;
                }
                else
                {
                    _pos = b == 0xAA ? 1 : 0;
                    if (_pos == 1) _frame[0] = b;
                }
                return false;

            case 2:
                if (b == 0x01)
                {
                    _frame[_pos++] = b;
                }
                else
                {
                    _pos = b == 0xAA ? 1 : 0;
                    if (_pos == 1) _frame[0] = b;
                }
                return false;

            default:
                _frame[_pos++] = b;
                if (_pos < InputPacketSize) return false;

                _pos = 0;
                byte xor = 0;
                for (int i = 2; i <= 12; i++)
                {
                    xor ^= _frame[i];
                }
                if (_frame[13] != xor) return false;

                packet = new ControllerPacket
                {
                    ButtonsLow = _frame[3],
                    ButtonsHigh = _frame[4],
                    DPad = _frame[5],
                    Lx = _frame[6],
                    Ly = _frame[7],
                    Rx = _frame[8],
                    Ry = _frame[9],
                    L2 = _frame[10],
                    R2 = _frame[11],
                    Seq = _frame[12]
                };
                return true;
        }
    }

    public static byte[] BuildFeedbackPacket(byte largeMotor, byte smallMotor, byte r, byte g, byte b)
    {
        byte[] packet = new byte[FeedbackPacketSize];
        packet[0] = 0xBB;
        packet[1] = 0x66;
        packet[2] = 0x02;
        packet[3] = largeMotor;
        packet[4] = smallMotor;
        packet[5] = r;
        packet[6] = g;
        packet[7] = b;

        byte xor = 0;
        for (int i = 2; i <= 7; i++)
        {
            xor ^= packet[i];
        }
        packet[8] = xor;
        return packet;
    }
}
