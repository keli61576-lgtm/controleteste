using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace DualSensePCBridge;

public sealed record ActiveInterfaceInfo(
    string Ip,
    IPAddress Broadcast,
    List<IPAddress> Gateways,
    bool IsUsb,
    string Name);

public static class NetworkHelper
{
    public static bool IsVirtualAdapter(NetworkInterface ni)
    {
        string name = (ni.Name + " " + ni.Description).ToLowerInvariant();
        return name.Contains("vethernet") || name.Contains("vmware") ||
               name.Contains("virtualbox") || name.Contains("hyper-v") ||
               name.Contains("loopback");
    }

    public static bool IsUsbTetherInterface(NetworkInterface ni)
    {
        if (ni.OperationalStatus != OperationalStatus.Up) return false;
        if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) return false;
        if (IsVirtualAdapter(ni)) return false;

        string name = (ni.Name + " " + ni.Description).ToLowerInvariant();
        return name.Contains("rndis") || name.Contains("remote ndis") ||
               name.Contains("android") || name.Contains("usb") ||
               name.Contains("ncm") || name.Contains("tether");
    }

    public static List<ActiveInterfaceInfo> GetActiveInterfaces()
    {
        var list = new List<ActiveInterfaceInfo>();
        try
        {
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                if (IsVirtualAdapter(ni)) continue;

                bool isUsb = IsUsbTetherInterface(ni);
                var ipProps = ni.GetIPProperties();
                var gateways = new List<IPAddress>();
                foreach (GatewayIPAddressInformation gw in ipProps.GatewayAddresses)
                {
                    if (gw.Address.AddressFamily == AddressFamily.InterNetwork &&
                        !IPAddress.IsLoopback(gw.Address) &&
                        !gw.Address.Equals(IPAddress.Any))
                    {
                        gateways.Add(gw.Address);
                    }
                }

                foreach (UnicastIPAddressInformation ua in ipProps.UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(ua.Address)) continue;

                    IPAddress bcast = IPAddress.Broadcast;
                    if (ua.IPv4Mask != null)
                    {
                        byte[] ipBytes = ua.Address.GetAddressBytes();
                        byte[] maskBytes = ua.IPv4Mask.GetAddressBytes();
                        byte[] bcastBytes = new byte[4];
                        for (int i = 0; i < 4; i++)
                        {
                            bcastBytes[i] = (byte)(ipBytes[i] | ~maskBytes[i]);
                        }
                        bcast = new IPAddress(bcastBytes);
                    }

                    list.Add(new ActiveInterfaceInfo(
                        ua.Address.ToString(),
                        bcast,
                        gateways,
                        isUsb,
                        ni.Name));
                }
            }
        }
        catch
        {
        }
        return list;
    }

    public static string? GetUsbIpv4Address()
    {
        return GetActiveInterfaces().FirstOrDefault(x => x.IsUsb)?.Ip;
    }

    public static (string Ip, bool IsUsb) FindMatchingLocalInterface(IPAddress remoteAddress)
    {
        try
        {
            if (remoteAddress.AddressFamily == AddressFamily.InterNetwork)
            {
                byte[] remBytes = remoteAddress.GetAddressBytes();
                foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (ni.OperationalStatus != OperationalStatus.Up) continue;
                    if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                    if (IsVirtualAdapter(ni)) continue;

                    bool isUsb = IsUsbTetherInterface(ni);
                    foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                    {
                        if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask == null) continue;
                        byte[] ipBytes = ua.Address.GetAddressBytes();
                        byte[] maskBytes = ua.IPv4Mask.GetAddressBytes();
                        bool match = true;
                        for (int i = 0; i < 4; i++)
                        {
                            if ((ipBytes[i] & maskBytes[i]) != (remBytes[i] & maskBytes[i]))
                            {
                                match = false;
                                break;
                            }
                        }
                        if (match) return (ua.Address.ToString(), isUsb);
                    }
                }
            }
        }
        catch
        {
        }
        return (GetLocalIpv4Address(), false);
    }

    public static string GetDisplayAddressSummary()
    {
        string? usbIp = GetUsbIpv4Address();
        string wifiIp = GetLocalIpv4Address();
        if (!string.IsNullOrEmpty(usbIp) && !string.Equals(usbIp, wifiIp, StringComparison.Ordinal))
        {
            return $"USB: {usbIp} • Wi-Fi: {wifiIp}";
        }
        if (!string.IsNullOrEmpty(usbIp))
        {
            return $"USB: {usbIp}";
        }
        return $"Wi-Fi: {wifiIp}";
    }

    public static string GetLocalIpv4Address()
    {
        try
        {
            string? fallback = null;
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                bool isVirtual = IsVirtualAdapter(ni);
                bool isUsb = IsUsbTetherInterface(ni);

                foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(ua.Address)) continue;

                    string ip = ua.Address.ToString();
                    if (!isVirtual && !isUsb &&
                        (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ||
                         ni.NetworkInterfaceType == NetworkInterfaceType.Ethernet))
                    {
                        return ip;
                    }
                    fallback ??= ip;
                }
            }
            return fallback ?? "127.0.0.1";
        }
        catch
        {
            return "127.0.0.1";
        }
    }

    public static List<IPAddress> GetBroadcastAddresses()
    {
        var result = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var info in GetActiveInterfaces())
        {
            result.Add(info.Broadcast);
        }
        return result.ToList();
    }
}
