# Glory VPN — Cloudflare Worker Volume & Traffic Accounting API

این راهنما مسیر لازم برای اضافه کردن **محاسبه و کنترل حجم مصرفی مشترکین** به پنل کلادفلر شما را توضیح می‌دهد.

اپلیکیشن Glory VPN به‌صورت خودکار و دقیق ترافیک واقعی عبورکرده از تونل VPN (بدون محاسبه ترافیک مستقیم سایت‌های ایران) را اندازه‌گیری کرده و به‌صورت دوره‌ای و هنگام قطع اتصال به آدرس زیر ارسال می‌کند:

```
POST https://<YOUR_PANEL_DOMAIN>/api/app/usage/<TOKEN>
```

> تا زمانی که این مسیر را به Worker اضافه نکرده باشید، اپلیکیشن بدون هیچ خطا یا مزاحمتی به‌کار خود ادامه می‌دهد و مصرف را به‌صورت محلی نمایش می‌دهد. به محض اضافه کردن کد زیر به Worker، همگام‌سازی خودکار حجم بین اپ و پنل فعال می‌شود.

---

## ۱. ساختار درخواست (Request JSON)

```json
{
  "deltaBytes": 5242880,
  "txBytes": 1048576,
  "rxBytes": 4194304,
  "batchId": "550e8400-e29b-41d4-a716-446655440000",
  "deviceId": "android-8f12a9c4b1e034d2",
  "appVersion": "2.0.1",
  "timestamp": 1765000000000
}
```

- `deltaBytes`: مجموع بایت‌های مصرف‌شده از آخرین ارسال موفق (`txBytes + rxBytes`).
- `batchId`: شناسه یکتا برای جلوگیری از ثبت تکراری در صورت قطع و وصل اینترنت (Idempotent).

---

## ۲. ساختار پاسخ مورد انتظار (Response JSON)

### در مسیر `GET /api/app/check/:token`
```json
{
  "status": "ok",
  "username": "Ali Rezaei",
  "expireAt": 1781654400000,
  "daysLeft": 30,
  "totalGB": 50,
  "usedBytes": 12884901888,
  "subUrl": "https://<YOUR_PANEL_DOMAIN>/sub/<TOKEN>"
}
```
> **نکته:** `expireAt` می‌تواند بر حسب میلی‌ثانیه (۱۳ رقمی) یا ثانیه (۱۰ رقمی) باشد؛ اپ هر دو را دقیقاً به تاریخ شمسی (منطقه زمانی تهران) تبدیل می‌کند. اگر `totalGB` برابر `0` باشد، اشتراک نامحدود در نظر گرفته می‌شود.

### در مسیر `POST /api/app/usage/:token`
```json
{
  "status": "ok",
  "usedBytes": 12890144768,
  "totalGB": 50,
  "quotaExceeded": false
}
```
اگر حجم کاربر تمام شده باشد:
```json
{
  "status": "quota_exceeded",
  "usedBytes": 53687091200,
  "totalGB": 50,
  "quotaExceeded": true,
  "reason": "حجم اشتراک شما به پایان رسیده است."
}
```

---

## ۳. کد آماده برای اضافه کردن به Cloudflare Worker (KV)

در فایل `worker.js` پنل کلادفلر خود، هندلر زیر را در بخش routing اضافه کنید (نام `env.SUBS_KV` و کلید کاربر را با ساختار فعلی پنل خود هماهنگ کنید):

```javascript
// POST /api/app/usage/:token
if (request.method === "POST" && url.pathname.startsWith("/api/app/usage/")) {
  const token = decodeURIComponent(url.pathname.slice("/api/app/usage/".length)).trim();
  if (!token) {
    return Response.json({ status: "error", reason: "Invalid token" }, { status: 400 });
  }

  // خواندن اطلاعات کاربر از KV (مطابق کلید پنل فعلی شما)
  const rawUser = await env.SUBS_KV.get(`user:${token}`);
  if (!rawUser) {
    return Response.json({ status: "error", reason: "اشتراک یافت نشد." }, { status: 404 });
  }

  const user = JSON.parse(rawUser);
  if (user.disabled || user.blocked) {
    return Response.json({ status: "error", reason: "اشتراک شما غیرفعال شده است." }, { status: 403 });
  }

  let body = {};
  try {
    body = await request.json();
  } catch {
    return Response.json({ status: "error", reason: "Invalid JSON" }, { status: 400 });
  }

  const batchId = String(body.batchId || "").trim();
  const deltaBytes = Math.max(0, Math.min(Number(body.deltaBytes || 0), 50 * 1024 * 1024 * 1024));

  // جلوگیری از ثبت تکراری یک بسته (Idempotency)
  const processedBatches = Array.isArray(user.recentBatches) ? user.recentBatches : [];
  if (batchId && processedBatches.includes(batchId)) {
    const totalGB = Number(user.totalGB || 0);
    const usedBytes = Number(user.usedBytes || 0);
    const limitBytes = totalGB > 0 ? totalGB * 1073741824 : 0;
    const quotaExceeded = limitBytes > 0 && usedBytes >= limitBytes;
    return Response.json({
      status: quotaExceeded ? "quota_exceeded" : "ok",
      usedBytes,
      totalGB,
      quotaExceeded
    });
  }

  // افزایش حجم مصرفی کاربر
  user.usedBytes = Math.max(0, Number(user.usedBytes || 0)) + deltaBytes;
  user.lastUsageAt = Date.now();
  if (batchId) {
    processedBatches.push(batchId);
    // فقط ۵۰ شناسه اخیر نگه داشته شود
    user.recentBatches = processedBatches.slice(-50);
  }

  const totalGB = Number(user.totalGB || 0);
  const limitBytes = totalGB > 0 ? totalGB * 1073741824 : 0;
  const quotaExceeded = limitBytes > 0 && user.usedBytes >= limitBytes;

  await env.SUBS_KV.put(`user:${token}`, JSON.stringify(user));

  return Response.json({
    status: quotaExceeded ? "quota_exceeded" : "ok",
    usedBytes: user.usedBytes,
    totalGB,
    quotaExceeded,
    reason: quotaExceeded ? "حجم اشتراک شما به پایان رسیده است." : undefined
  });
}
```

### نکته اختیاری برای آپدیت‌های بعدی در GitHub Secrets
برای امضای رسمی اپلیکیشن با کلید اختصاصی خودتان، می‌توانید کلید `.jks` خود را در GitHub Secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) ثبت کنید. در غیر این صورت، سیستم بیلد به‌صورت خودکار از کلید ثابت پروژه استفاده می‌کند تا تمام نسخه‌های بعدی **بدون نیاز به حذف نسخه قبلی** مستقیم روی گوشی آپدیت شوند.
