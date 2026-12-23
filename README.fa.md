<div align="center">

<img src="assets/glory-banner.svg" alt="Glory VPN — کلاینت مدرن Xray-core v26 برای ویندوز و اندروید" width="100%" />

<br />

<p>
  <a href="../../releases/latest">
    <img src="https://img.shields.io/badge/Download-آخرین%20نسخه-22D3EE?style=for-the-badge&logo=github&logoColor=060A14" alt="آخرین نسخه" />
  </a>
  <img src="https://img.shields.io/badge/Core-Xray%20v26.12-6366F1?style=for-the-badge&logo=cloudflare&logoColor=white" alt="Xray-core v26" />
  <img src="https://img.shields.io/badge/Windows-x64%20.NET%208-0EA5E9?style=for-the-badge&logo=windows&logoColor=white" alt="ویندوز 64 بیتی" />
  <img src="https://img.shields.io/badge/Android-Kotlin%20%2B%20NDK-10B981?style=for-the-badge&logo=android&logoColor=white" alt="اندروید" />
</p>

<p>
  <strong>🌐 زبان:</strong> &nbsp;
  <a href="README.md">🇬🇧 English</a> &nbsp;•&nbsp;
  <strong>🇮🇷 فارسی</strong>
</p>

</div>

<div dir="rtl">

**Glory VPN** یک مجموعه کلاینت مدرن، سریع و یکپارچه برای **ویندوز** و **اندروید** بر پایه هسته رسمی **Xray-core v26** است که با رابط کاربری شیشه‌ای تاریک (Neo-Glass)، اسپلیت تانلینگ دو‌لایه بدون نیاز به درایور TUN، بررسی آنلاین اشتراک پیش از ورود و اتصال مستقیم به پنل Cloudflare Workers طراحی شده است.

---

## 📦 دانلود آخرین نسخه

تمامی فایل‌ها به‌صورت خودکار در GitHub Actions ساخته شده، با `xray.exe run -test` روی تمامی پروتکل‌ها تست شده و همراه با چک‌سام SHA-256 مستقیماً در بخش [**Releases**](../../releases/latest) منتشر می‌شوند.

| پلتفرم | نام فایل | توضیحات | دانلود |
| :--- | :--- | :--- | :---: |
| **ویندوز ۶۴ بیتی (نصاب)** | `GloryVPN-*-Windows-x64-Setup.exe` | نصاب اختصاصی با قابلیت آپدیت خودکار روی نسخه قبلی و اجرا بدون UAC | [**دانلود Setup**](../../releases/latest) |
| **ویندوز ۶۴ بیتی (پرتابل)** | `GloryVPN-*-Windows-x64-Portable.zip` | نسخه بدون نیاز به نصب (فایل `portable.flag` فعال است) | [**دانلود Portable**](../../releases/latest) |
| **اندروید (جدید)** | `GloryVPN-*-arm64-v8a.apk` | نسخه ۶۴ بیتی امضاشده با هسته رسمی Xray و کتابخانه بومی TUN | [**دانلود APK**](../../releases/latest) |
| **اندروید (قدیمی)** | `GloryVPN-*-armeabi-v7a.apk` | نسخه ۳۲ بیتی امضاشده برای گوشی‌های قدیمی‌تر | [**دانلود APK**](../../releases/latest) |
| **اندروید (همه‌کاره)** | `GloryVPN-*-universal.apk` | نسخه جامع سازگار با تمامی پردازنده‌ها | [**دانلود APK**](../../releases/latest) |

---

## ✨ امکانات کلیدی

### 💻 نسخه ویندوز (Neo-Glass WPF • .NET 8)
- **هسته خالص Xray-core v26 در حالت System Proxy** — پشتیبانی کامل از `VLESS` (Reality، Vision، XHTTP، WS، gRPC، HTTPUpgrade)، `VMess`، `Trojan` و `Shadowsocks` بدون دردسرهای درایور Wintun و بدون نیاز به دسترسی ادمین (Zero-UAC).
- **اسپلیت تانلینگ دو‌لایه هوشمند**:
  - **تفکیک برنامه‌ها (`.exe` / PID-Aware)**: عبور مستقیم یا عبور از VPN برای برنامه‌های دلخواه (مرورگرها، تلگرام، دیسکورد، استیم یا فایل `.exe` دلخواه) با **اعمال آنی بدون قطع اتصال** و **نمایشگر زنده فعالیت (Live Routing Monitor)**.
  - **تفکیک دامنه‌ها، سایت‌ها و آی‌پی‌ها**: افزودن دامنه یا IP/CIDR به لیست مستقیم (Direct) یا اجبار به VPN + **دور زدن خودکار سایت‌ها و بانک‌های ایرانی** (`geoip.dat` و `geosite.dat` بهینه‌شده ایران).
- **رابط کاربری مدرن شیشه‌ای (فیروزه‌ای و نیلی)** — نوار منوی ثابت کناری، داشبورد دو ستونه، نمودار زنده سرعت دانلود و آپلود، جستجوی سریع سرورها، پین کردن سرورهای محبوب، حالت تاریک/روشن و پشتیبانی کامل فارسی (RTL) و انگلیسی (LTR).

### 📱 نسخه اندروید (Kotlin • v2rayNG-core)
- **بررسی آنلاین اشتراک پیش از ورود** — جلوگیری از ورود آفلاین یا اشتراک منقضی/تمام‌شده با پیام واضح، دکمه‌های **تمدید اشتراک** و **تلاش مجدد** بدون پاک شدن لینک ذخیره‌شده کاربر.
- **تاریخ انقضای دقیق شمسی (جلالی)**، نمایش نام اشتراک، نوار حجم مصرفی و تست پینگ خودکار.
- **محاسبه هوشمند مصرف سازگار با Cloudflare Free KV** — قطع آنی در صورت اتمام حجم و همگام‌سازی دسته‌ای ترافیک (~۹۵٪ کاهش نوشتن در KV) همراه با مدیریت دستگاه‌های آنلاین و امکان قطع دستگاه‌های دیگر (Kick).

---

## 🔀 نحوه عملکرد اسپلیت تانلینگ در ویندوز

</div>

```mermaid
flowchart LR
    A[Windows Apps & System Proxy] -->|127.0.0.1:HTTP / SOCKS5| B[SmartProxyDispatcher<br/>Windows PID Detection]
    B -->|Bypassed App| C[Xray direct-http / direct-socks]
    B -->|Proxied App| D[Xray proxy-http / proxy-socks]
    C -->|Direct Rule| E((Direct Internet))
    D -->|Custom Direct Domains & Iran Bypass| E
    D -->|Custom Proxy Domains & Default| F((Encrypted VPN Tunnel))
```

<div dir="rtl">

---

## 🛠 ساخت خودکار در GitHub Actions

با هر Push روی شاخه `main` یا اجرای دستی از تب [**Actions**](../../actions/workflows/build.yml)، بیلد ویندوز و اندروید به‌صورت همزمان اجرا شده و فایل‌های خروجی بدون مصرف سهمیه Artifact Storage، مستقیماً در **GitHub Releases** منتشر می‌شوند.

</div>
