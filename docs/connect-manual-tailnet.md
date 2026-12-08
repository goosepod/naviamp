# Naviamp Connect across a Tailnet

Automatic Connect discovery uses local DNS-SD/mDNS. Routed Tailnets normally carry the TCP connection but do not forward that discovery traffic. Use a manual address when the other device does not appear under **Nearby** in **Connect a device**.

1. Put both devices on the same Tailnet. Confirm that the device you are connecting from can reach the other device's Tailnet IP or MagicDNS hostname. The other device's firewall and Tailnet policy must allow its Connect TCP listener.
2. On the device you want to reach, open **Settings → Devices → Let another device connect**. Select **Can't connect?** to see its port. The port is fixed at 42430 unless that port was busy, in which case the device shows the port it is using instead. The device's Tailnet app supplies its IP or hostname.
3. On the other device, open **Settings → Devices → Connect a device**, select **Can't find it?**, and enter `host:port` or `[IPv6 address]:port` under **Address and port**. Select **Connect at an address**, then enter the six-digit code shown on the first device.
4. If the device's address changes, or its port changes (only when 42430 was busy), connect at the new address the same way. Naviamp verifies the saved device identity before accepting the new address; if it cannot, it asks you to connect again with a new code.

An address supplies a route only. Connecting still requires the code shown on the other device and a signed identity proof, and reconnecting still pins the stored identity. Manual entry does not change automatic discovery or same-network connections.

A device reached only by address shows no live Available, Playing, Paused or Offline status, and **Forget** on it removes it only from the device you are using.
