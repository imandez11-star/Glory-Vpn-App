<div align="center">

<img src="assets/glory-banner.svg" alt="Glory VPN — Cross-Platform Xray-core v26 Client" width="100%" />

<br />

<p>
  <a href="../../releases/latest">
    <img src="https://img.shields.io/badge/Download-Latest%20Release-22D3EE?style=for-the-badge&logo=github&logoColor=060A14" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Core-Xray%20v26.12-6366F1?style=for-the-badge&logo=cloudflare&logoColor=white" alt="Xray-core v26" />
  <img src="https://img.shields.io/badge/Windows-x64%20.NET%208-0EA5E9?style=for-the-badge&logo=windows&logoColor=white" alt="Windows x64" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20NDK-10B981?style=for-the-badge&logo=android&logoColor=white" alt="Android" />
</p>

<p>
  <strong>🌐 Language:</strong> &nbsp;
  <strong>English</strong> &nbsp;•&nbsp;
  <a href="README.fa.md">🇮🇷 فارسی (Persian)</a>
</p>

<p>
  <strong>Glory VPN</strong> is a modern, high-speed, cross-platform VPN suite for <strong>Windows</strong> and <strong>Android</strong> built on official <strong>Xray-core v26</strong> with a Neo-Glass Obsidian interface, zero-admin Dual-Layer Split Tunneling, strict online subscription verification, and Cloudflare Workers panel integration.
</p>

<p>
  <a href="#-downloads">Downloads</a> &nbsp;•&nbsp;
  <a href="#-key-features">Features</a> &nbsp;•&nbsp;
  <a href="#-windows-split-tunneling-architecture">Architecture</a> &nbsp;•&nbsp;
  <a href="#-build-from-source">Build from Source</a> &nbsp;•&nbsp;
  <a href="SECURITY.md">Security</a>
</p>

</div>

---

## 📦 Downloads

All binaries are automatically built, verified against real `xray.exe run -test` across all protocols, signed (Android), and published directly to [**GitHub Releases**](../../releases/latest) with SHA-256 checksums.

| Platform | Package | Highlights | Download |
| :--- | :--- | :--- | :---: |
| **Windows x64** | `GloryVPN-*-Windows-x64-Setup.exe` | Branded Inno Setup installer, seamless in-place upgrade, Zero-UAC startup | [**Download EXE**](../../releases/latest) |
| **Windows x64** | `GloryVPN-*-Windows-x64-Portable.zip` | Zero-install portable edition (`portable.flag` pre-enabled) | [**Download ZIP**](../../releases/latest) |
| **Android (Modern)** | `GloryVPN-*-arm64-v8a.apk` | Signed 64-bit APK with `libhev-socks5-tunnel.so` & Iran geo assets | [**Download APK**](../../releases/latest) |
| **Android (Legacy)** | `GloryVPN-*-armeabi-v7a.apk` | Signed 32-bit APK for older Android devices | [**Download APK**](../../releases/latest) |
| **Android (All)** | `GloryVPN-*-universal.apk` | Universal multi-ABI signed APK | [**Download APK**](../../releases/latest) |

---

## ✨ Key Features

<table>
<tr>
<td width="50%" valign="top">

### 💻 Windows Desktop Client (WPF / .NET 8)
- **Pure Xray-core v26 System Proxy** — Rock-solid `VLESS` (Reality, Vision, XHTTP, WS, gRPC, HTTPUpgrade), `VMess`, `Trojan`, and `Shadowsocks` without Wintun/TUN driver conflicts.
- **Zero-UAC Launch (`asInvoker`)** — Starts silently with Windows without Administrator popups.
- **Smart Dual-Layer Split Tunneling**:
  - **Per-Application (PID-Aware)**: Instantly route or bypass any Windows `.exe` (`chrome.exe`, `Telegram.exe`, `Discord.exe`, `steam.exe`, custom `.exe`) with live hot-reload and a **Live Routing Monitor**.
  - **Per-Domain & IP/CIDR**: Add custom Direct or Force-VPN domains/IPs plus one-click **Auto-Bypass Iranian Sites & IPs** (`Chocolate4U` geoip/geosite).
- **Neo-Glass Obsidian UI** — Fixed navigation rail, 2-column dashboard, live traffic sparkline graph, server search, pinned favorites, Dark/Light mode, and Persian RTL / English LTR.

</td>
<td width="50%" valign="top">

### 📱 Android Client (Kotlin / v2rayNG-core)
- **Official Xray-core + Native TUN** — Built with `libv2ray.aar` and NDK-compiled `libhev-socks5-tunnel.so` verified on every CI build.
- **Strict Online Subscription Gate** — Validates subscription status before entry; displays clear offline, expired, or quota-exhausted notices with one-tap **Renew** & **Retry** while preserving the user's link.
- **Smart Auto-Ping & Favorites** — Automatic latency testing, ascending sort, and pinned favorite nodes.
- **Persian (Jalali / Shamsi) Calendar** — Exact expiry dates, remaining duration, and real-time quota progress.
- **Cloudflare Free KV-Friendly Sync** — Local 1-second quota cutoff with intelligent batched usage reporting (~95% fewer KV writes) + concurrent device presence & remote kick.

</td>
</tr>
</table>

---

## 🔀 Windows Split Tunneling Architecture

Instead of relying on fragile kernel TUN drivers, Glory VPN Windows uses a **Zero-Admin, PID-Aware Local Proxy Dispatcher** paired with **Xray-core v26 Dual Inbounds**:

```mermaid
flowchart LR
    A[Windows Apps & System Proxy] -->|127.0.0.1:HTTP / SOCKS5| B[SmartProxyDispatcher<br/>iphlpapi.dll PID Lookup]
    B -->|Bypassed .exe| C[Xray direct-http / direct-socks]
    B -->|Proxied .exe| D[Xray proxy-http / proxy-socks]
    C -->|Rule: inboundTag direct-*| E((Direct Internet))
    D -->|Custom Direct Domains & Bypass Iran| E
    D -->|Custom Proxy Domains & Default| F((Encrypted VPN Tunnel))
```

1. **Layer 1 (Per-App PID Routing)**: `SmartProxyDispatcher` inspects each incoming loopback socket via Windows `GetExtendedTcpTable`, identifies the owning `.exe`, and splices it straight to Xray's `direct-*` or `proxy-*` inbound—hot-reloading changes live with zero disconnect.
2. **Layer 2 (Per-Domain & IP Routing)**: Xray-core v26 sniffs `HTTP` / `TLS` / `QUIC` on proxied traffic and applies user-defined Direct/Proxy domain & CIDR rules alongside Iran auto-bypass (`geoip.dat` & `geosite.dat`).

---

## 🗂 Repository Structure

```text
.
├── windows-app/              # .NET 8 WPF Windows Client (Neo-Glass UI + Xray v26 + SmartProxyDispatcher)
│   ├── Models/               # State, server, domain-rule, and split-activity models
│   ├── Services/             # XrayConfigBuilder, SmartProxyDispatcher, CoreSelfVerifier, Cloudflare API
│   └── installer/            # Branded Inno Setup 6 installer script (GloryVPN.iss)
├── v2rayng-patch/            # Android Glory VPN overlay patch applied on top of 2dust/v2rayNG in CI
├── cloudflare-panel/         # Cloudflare Workers subscription, usage sync, presence & update metadata API
├── assets/                   # Repository vector branding assets
└── .github/workflows/        # Unified CI/CD pipeline building & uploading directly to GitHub Releases
```

---

## 🛠 Build from Source

### Windows x64 (`.NET 8 SDK`)
```powershell
dotnet publish windows-app/GloryVPN.csproj -c Release -r win-x64 --self-contained true -o windows-app/publish-win-x64
```
Place official `xray.exe`, `geoip.dat`, and `geosite.dat` inside `windows-app/publish-win-x64/core/`, then run the built-in config self-verifier:
```powershell
.\windows-app\publish-win-x64\GloryVPN.exe --verify-core-configs verify_report.txt
```

### Automated Cloud Builds (GitHub Actions)
Push to `main` or trigger [**Build & Release Glory VPN**](../../actions/workflows/build.yml) manually from the **Actions** tab. Both Windows packages and signed Android APKs are uploaded directly to **GitHub Releases** with zero Actions artifact storage usage.

---

<div align="center">
  <sub>Built with precision for speed, clarity, and reliability • <a href="../../issues/new/choose">Report a Bug</a> • <a href="SECURITY.md">Security Policy</a></sub>
</div>
