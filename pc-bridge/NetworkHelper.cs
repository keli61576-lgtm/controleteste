using System;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;

namespace DualSensePCBridge;

public static class NetworkHelper
{
    public static string GetLocalIpv4Address()
    {
        try
        {
            string? fallback = null;
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                string name = (ni.Name + " " + ni.Description).ToLowerInvariant();
                bool isVirtual = name.Contains("vethernet") || name.Contains("vmware") ||
                                 name.Contains("virtualbox") || name.Contains("hyper-v") ||
                                 name.Contains("loopback");

                foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (IPAddress.IsLoopback(ua.Address)) continue;

                    string ip = ua.Address.ToString();
                    if (!isVirtual && (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211 ||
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
        try
        {
            foreach (NetworkInterface ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up) continue;
                if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

                foreach (UnicastIPAddressInformation ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                    if (ua.IPv4Mask == null) continue;

                    byte[] ipBytes = ua.Address.GetAddressBytes();
                    byte[] maskBytes = ua.IPv4Mask.GetAddressBytes();
                    byte[] bcastBytes = new byte[4];
                    for (int i = 0; i < 4; i++)
                    {
                        bcastBytes[i] = (byte)(ipBytes[i] | ~maskBytes[i]);
                    }
                    result.Add(new IPAddress(bcastBytes));
                }
            }
        }
        catch
        {
        }
        return result.ToList();
    }
}
