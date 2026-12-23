# Security Policy

## Supported Versions

Only the latest build published under **GitHub Releases** receives active security updates and core upgrades (Xray-core v26 & Iran geo rule updates).

| Platform | Supported |
| :--- | :---: |
| Windows x64 (`v2.0.x` latest) | :white_check_mark: |
| Android Signed APKs (`v2.0.x` latest) | :white_check_mark: |
| Older versions | :x: |

## Security Practices

- **No Hardcoded Secrets**: Subscription links, tokens, and release signing credentials are never committed to source code.
- **Zero-UAC Windows Execution**: Glory VPN Windows runs under `asInvoker` without requesting unnecessary Administrator privileges or loading third-party kernel network drivers.
- **Verified Checksums**: Every release publishes `SHA256SUMS-Windows.txt` and `SHA256SUMS-Android.txt` for binary integrity verification.

## Reporting a Vulnerability

Please do **not** open a public issue with sensitive subscription tokens, private keys, or exploitable security details. Instead, report vulnerabilities privately to the repository maintainer via GitHub Private Vulnerability Reporting.
