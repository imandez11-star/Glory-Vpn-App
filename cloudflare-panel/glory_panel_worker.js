/**
 * ============================================================================
 * Glory VPN — Cloudflare Worker Panel (v9 Glory Edition)
 * ============================================================================
 * KV Binding Required: VPN_KV
 * Environment Variable (Optional): ADMIN_PASS (Default: admin123)
 *
 * 100% Backward Compatible with existing VPN_KV data (SYS_CORE, USR_*, PRS_*, SRC_*)
 * Includes:
 *  - Glory VPN Dark/Light Obsidian + Electric Cyan Dashboard Theme
 *  - Per-User Server Selection (Create & Edit User)
 *  - Data Quota & Idempotent Client Traffic Accounting (POST /api/app/usage/:token)
 *  - Concurrent Device Limit + Instant Online/Offline + Remote Device Kick (POST /api/app/presence/:token)
 *  - Direct In-App Support & Renew Subscription Links (supportUrl & renewUrl)
 *  - In-App Auto-Update (Android APK & Windows Setup/ZIP) + One-Time Broadcast + OS Notification (GET /api/app/meta)
 *  - Organized Categorized Settings Menu (Brand/Links, Nodes, Security, Telegram, Backup)
 *  - Cloudflare Free-Tier KV Write Optimization
 * ============================================================================
 */

const DEFAULT_SETTINGS = {
  brand: "Glory VPN",
  nameTemplate: "{brand} | {flag} {country_en} #{num}",
  filterAds: true,
  customBlockedWords: "",
  showInfoNode: true,
  infoNodeTemplate: "👤 {name} | ⏳ {expire}",
  adminPath: "/admin",
  adminPass: "",
  maxDailyIPs: 3,
  rateLimitPerMin: 10,
  autoCleanupDays: 0,
  cleanIP: "",
  autoBan: true,
  supportUrl: "",
  renewUrl: "",
  supportTg: "",
  customerNotice: "",
  tgToken: "",
  tgChatId: ""
};

const DEFAULT_APP_UPDATES = {
  android: { version: "", versionCode: 0, downloadUrl: "", changelog: "", force: false },
  windows: { version: "", versionCode: 0, downloadUrl: "", changelog: "", force: false }
};

const PRESENCE_STALE_MS = 6 * 60 * 1000;       // 6 min without heartbeat => offline
const PRESENCE_WRITE_MIN_MS = 150 * 1000;      // 2.5 min heartbeat write throttle (saves Free KV writes)
const PRESENCE_KV_TTL_SEC = 600;               // 10 min KV auto-expiration
const KICK_MARKER_TTL_MS = 90 * 1000;          // 90 sec one-shot kick signal window

const COUNTRY_NAMES = {
  AF: ["Afghanistan", "افغانستان"], AL: ["Albania", "آلبانی"], DZ: ["Algeria", "الجزایر"],
  AD: ["Andorra", "آندورا"], AO: ["Angola", "آنگولا"], AR: ["Argentina", "آرژانتین"],
  AM: ["Armenia", "ارمنستان"], AU: ["Australia", "استرالیا"], AT: ["Austria", "اتریش"],
  AZ: ["Azerbaijan", "آذربایجان"], BH: ["Bahrain", "بحرین"], BD: ["Bangladesh", "بنگلادش"],
  BY: ["Belarus", "بلاروس"], BE: ["Belgium", "بلژیک"], BZ: ["Belize", "بلیز"],
  BO: ["Bolivia", "بولیوی"], BA: ["Bosnia", "بوسنی"], BR: ["Brazil", "برزیل"],
  BN: ["Brunei", "برونئی"], BG: ["Bulgaria", "بلغارستان"], KH: ["Cambodia", "کامبوج"],
  CM: ["Cameroon", "کامرون"], CA: ["Canada", "کانادا"], CL: ["Chile", "شیلی"],
  CN: ["China", "چین"], CO: ["Colombia", "کلمبیا"], CR: ["Costa Rica", "کاستاریکا"],
  HR: ["Croatia", "کرواسی"], CU: ["Cuba", "کوبا"], CY: ["Cyprus", "قبرس"],
  CZ: ["Czechia", "چک"], DK: ["Denmark", "دانمارک"], DO: ["Dominican", "دومینیکن"],
  EC: ["Ecuador", "اکوادور"], EG: ["Egypt", "مصر"], SV: ["El Salvador", "السالوادور"],
  EE: ["Estonia", "استونی"], ET: ["Ethiopia", "اتیوپی"], FI: ["Finland", "فنلاند"],
  FR: ["France", "فرانسه"], GE: ["Georgia", "گرجستان"], DE: ["Germany", "آلمان"],
  GH: ["Ghana", "غنا"], GR: ["Greece", "یونان"], GT: ["Guatemala", "گواتمالا"],
  HK: ["Hong Kong", "هنگ کنگ"], HU: ["Hungary", "مجارستان"], IS: ["Iceland", "ایسلند"],
  IN: ["India", "هند"], ID: ["Indonesia", "اندونزی"], IR: ["Iran", "ایران"],
  IQ: ["Iraq", "عراق"], IE: ["Ireland", "ایرلند"], IL: ["Israel", "اسرائیل"],
  IT: ["Italy", "ایتالیا"], JM: ["Jamaica", "جامائیکا"], JP: ["Japan", "ژاپن"],
  JO: ["Jordan", "اردن"], KZ: ["Kazakhstan", "قزاقستان"], KE: ["Kenya", "کنیا"],
  KR: ["South Korea", "کره جنوبی"], KW: ["Kuwait", "کویت"], KG: ["Kyrgyzstan", "قرقیزستان"],
  LA: ["Laos", "لائوس"], LV: ["Latvia", "لتونی"], LB: ["Lebanon", "لبنان"],
  LY: ["Libya", "لیبی"], LI: ["Liechtenstein", "لیختن‌اشتاین"], LT: ["Lithuania", "لیتوانی"],
  LU: ["Luxembourg", "لوکزامبورگ"], MO: ["Macau", "ماکائو"], MK: ["North Macedonia", "مقدونیه"],
  MY: ["Malaysia", "مالزی"], MV: ["Maldives", "مالدیو"], MT: ["Malta", "مالت"],
  MX: ["Mexico", "مکزیک"], MD: ["Moldova", "مولداوی"], MC: ["Monaco", "موناکو"],
  MN: ["Mongolia", "مغولستان"], ME: ["Montenegro", "مونته‌نگرو"], MA: ["Morocco", "مراکش"],
  MM: ["Myanmar", "میانمار"], NP: ["Nepal", "نپال"], NL: ["Netherlands", "هلند"],
  NZ: ["New Zealand", "نیوزیلند"], NG: ["Nigeria", "نیجریه"], NO: ["Norway", "نروژ"],
  OM: ["Oman", "عمان"], PK: ["Pakistan", "پاکستان"], PS: ["Palestine", "فلسطین"],
  PA: ["Panama", "پاناما"], PY: ["Paraguay", "پاراگوئه"], PE: ["Peru", "پرو"],
  PH: ["Philippines", "فیلیپین"], PL: ["Poland", "لهستان"], PT: ["Portugal", "پرتغال"],
  QA: ["Qatar", "قطر"], RO: ["Romania", "رومانی"], RU: ["Russia", "روسیه"],
  SA: ["Saudi Arabia", "عربستان"], RS: ["Serbia", "صربستان"], SC: ["Seychelles", "سیشل"],
  SG: ["Singapore", "سنگاپور"], SK: ["Slovakia", "اسلواکی"], SI: ["Slovenia", "اسلوونی"],
  ZA: ["South Africa", "آفریقای جنوبی"], ES: ["Spain", "اسپانیا"], LK: ["Sri Lanka", "سریلانکا"],
  SD: ["Sudan", "سودان"], SE: ["Sweden", "سوئد"], CH: ["Switzerland", "سوئیس"],
  SY: ["Syria", "سوریه"], TW: ["Taiwan", "تایوان"], TJ: ["Tajikistan", "تاجیکستان"],
  TZ: ["Tanzania", "تانزانیا"], TH: ["Thailand", "تایلند"], TN: ["Tunisia", "تونس"],
  TR: ["Turkey", "ترکیه"], TM: ["Turkmenistan", "ترکمنستان"], UA: ["Ukraine", "اوکراین"],
  AE: ["UAE", "امارات"], GB: ["UK", "انگلیس"], UK: ["UK", "انگلیس"],
  US: ["USA", "آمریکا"], UY: ["Uruguay", "اروگوئه"], UZ: ["Uzbekistan", "ازبکستان"],
  VE: ["Venezuela", "ونزوئلا"], VN: ["Vietnam", "ویتنام"], YE: ["Yemen", "یمن"]
};

const COUNTRY_ALIASES = [
  { rx: /(united\s*states|america|usa|new\s*york|los\s*angeles|dallas|miami|seattle|chicago|ashburn|silicon)/i, code: "US" },
  { rx: /(united\s*kingdom|britain|england|london|manchester|\buk\b)/i, code: "GB" },
  { rx: /(germany|frankfurt|berlin|munich|falkenstein|nuremberg|\bde\b)/i, code: "DE" },
  { rx: /(netherlands|holland|amsterdam|rotterdam|\bnl\b)/i, code: "NL" },
  { rx: /(france|paris|marseille|strasbourg|roubaix|gravelines|\bfr\b)/i, code: "FR" },
  { rx: /(turkey|istanbul|ankara|izmir|bursa|\btr\b)/i, code: "TR" },
  { rx: /(emirates|dubai|abu\s*dhabi|fujairah|\buae\b|\bae\b)/i, code: "AE" },
  { rx: /(finland|helsinki|\bfi\b)/i, code: "FI" },
  { rx: /(sweden|stockholm|\bse\b)/i, code: "SE" },
  { rx: /(switzerland|zurich|geneva|\bch\b)/i, code: "CH" },
  { rx: /(austria|vienna|\bat\b)/i, code: "AT" },
  { rx: /(canada|toronto|montreal|vancouver|\bca\b)/i, code: "CA" },
  { rx: /(singapore|\bsg\b)/i, code: "SG" },
  { rx: /(japan|tokyo|osaka|\bjp\b)/i, code: "JP" },
  { rx: /(russia|moscow|petersburg|\bru\b)/i, code: "RU" },
  { rx: /(poland|warsaw|\bpl\b)/i, code: "PL" },
  { rx: /(italy|milan|rome|\bit\b)/i, code: "IT" },
  { rx: /(spain|madrid|barcelona|\bes\b)/i, code: "ES" },
  { rx: /(romania|bucharest|\bro\b)/i, code: "RO" },
  { rx: /(bulgaria|sofia|\bbg\b)/i, code: "BG" },
  { rx: /(ukraine|kyiv|kiev|\bua\b)/i, code: "UA" },
  { rx: /(india|mumbai|delhi|bangalore|\bin\b)/i, code: "IN" },
  { rx: /(australia|sydney|melbourne|\bau\b)/i, code: "AU" },
  { rx: /(brazil|sao\s*paulo|\bbr\b)/i, code: "BR" },
  { rx: /(korea|seoul|\bkr\b)/i, code: "KR" },
  { rx: /(hong\s*kong|\bhk\b)/i, code: "HK" },
  { rx: /(taiwan|taipei|\btw\b)/i, code: "TW" },
  { rx: /(iran|tehran|\bir\b)/i, code: "IR" }
];

const NO_CACHE_HEADERS = {
  "Cache-Control": "no-store, no-cache, must-revalidate, proxy-revalidate, max-age=0",
  "Pragma": "no-cache",
  "Expires": "0",
  "CDN-Cache-Control": "no-store",
  "Cloudflare-CDN-Cache-Control": "no-store"
};

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, "") || "/";

    if (!env.VPN_KV) {
      return new Response("خطا: دیتابیس KV با نام VPN_KV متصل نیست.", {
        status: 500,
        headers: { "Content-Type": "text/plain; charset=utf-8", ...NO_CACHE_HEADERS }
      });
    }

    const core = await loadCore(env);
    const adminPass = core.settings.adminPass || env.ADMIN_PASS || "admin123";
    const adminPath = (core.settings.adminPath || "/admin").replace(/\/+$/, "") || "/admin";

    if (path === adminPath || (path === "/" && adminPath === "/")) {
      return new Response(renderPanelHTML(), {
        headers: { "Content-Type": "text/html; charset=utf-8", ...NO_CACHE_HEADERS }
      });
    }

    // Subscription endpoint (100% compatible with Glory VPN & standard V2Ray clients)
    if (path.startsWith("/sub/")) {
      const token = decodeURIComponent(path.slice(5)).trim();
      return handleSubscription(request, env, core, token, url);
    }

    // Glory App endpoints
    if (path === "/api/app/login" && request.method === "POST") {
      return handleAppLogin(request, env, core, url);
    }
    if (path.startsWith("/api/app/check/")) {
      const token = decodeURIComponent(path.slice(15)).trim();
      return handleAppCheck(request, env, core, token, url);
    }
    if (path.startsWith("/api/app/usage/") && request.method === "POST") {
      const token = decodeURIComponent(path.slice(15)).trim();
      return handleAppUsage(request, env, core, token);
    }
    if (path.startsWith("/api/app/presence/") && request.method === "POST") {
      const token = decodeURIComponent(path.slice(18)).trim();
      return handleAppPresence(request, env, core, token);
    }
    if (path === "/api/app/meta" && request.method === "GET") {
      return handleAppMeta(request, env, core, url);
    }

    // Admin & Reseller API
    if (path.startsWith("/api/")) {
      return handleAPI(request, env, core, path, adminPass, url);
    }

    return new Response("Not Found", { status: 404, headers: NO_CACHE_HEADERS });
  },

  async scheduled(event, env, ctx) {
    if (!env.VPN_KV) return;
    const core = await loadCore(env);
    await refreshAllSources(env, core);
    await cleanupExpiredUsers(env, core);
  }
};

// ============================================================================
// Utilities, Security & Encoding
// ============================================================================
function timingSafeEqualStr(a, b) {
  const sa = String(a ?? "");
  const sb = String(b ?? "");
  const enc = new TextEncoder();
  const ba = enc.encode(sa);
  const bb = enc.encode(sb);
  const len = Math.max(ba.length, bb.length);
  let diff = ba.length ^ bb.length;
  for (let i = 0; i < len; i++) {
    diff |= (ba[i] || 0) ^ (bb[i] || 0);
  }
  return diff === 0;
}

function normalizeSafeHttpsUrl(raw) {
  let s = String(raw || "").trim();
  if (!s) return "";
  if (/^@[a-zA-Z0-9_]{3,64}$/.test(s)) {
    s = "https://t.me/" + s.slice(1);
  } else if (/^t\.me\/[a-zA-Z0-9_+/?=&.-]+$/i.test(s)) {
    s = "https://" + s;
  }
  try {
    const u = new URL(s);
    if (u.protocol !== "https:") return "";
    const host = (u.hostname || "").toLowerCase();
    if (!host || host === "localhost" || host === "127.0.0.1" || host === "::1" || host === "0.0.0.0") return "";
    if (/^(10\.|192\.168\.|169\.254\.|127\.|172\.(1[6-9]|2\d|3[01])\.)/.test(host)) return "";
    if (!host.includes(".")) return "";
    return u.toString();
  } catch (e) {
    return "";
  }
}

function resolveUserLinks(core, user) {
  const reseller = user && user.resellerId && core.resellers[user.resellerId] ? core.resellers[user.resellerId] : null;
  const rawSupport =
    (reseller && (reseller.customSupportUrl || reseller.customSupport)) ||
    core.settings.supportUrl ||
    core.settings.supportTg ||
    "";
  const rawRenew =
    (reseller && reseller.customRenewUrl) ||
    core.settings.renewUrl ||
    "";
  return {
    supportUrl: normalizeSafeHttpsUrl(rawSupport),
    renewUrl: normalizeSafeHttpsUrl(rawRenew)
  };
}

function codeToFlag(code) {
  const c = (code === "UK" ? "GB" : code).toUpperCase();
  if (!/^[A-Z]{2}$/.test(c)) return "🌐";
  return String.fromCodePoint(127397 + c.charCodeAt(0), 127397 + c.charCodeAt(1));
}

function getCountryInfoByCode(code) {
  const upper = (code || "").toUpperCase();
  const normalized = upper === "UK" ? "GB" : upper;
  const pair = COUNTRY_NAMES[normalized];
  if (pair) return { code: normalized, flag: codeToFlag(normalized), en: pair[0], fa: pair[1] };
  if (/^[A-Z]{2}$/.test(normalized)) return { code: normalized, flag: codeToFlag(normalized), en: normalized, fa: normalized };
  return { code: "GL", flag: "🌐", en: "Server", fa: "سرور" };
}

function utf8ToBase64(str) {
  const bytes = new TextEncoder().encode(str);
  let binary = "";
  for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
  return btoa(binary);
}

function base64ToUtf8(b64) {
  const clean = b64.replace(/\s+/g, "").replace(/-/g, "+").replace(/_/g, "/");
  const binary = atob(clean);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return new TextDecoder().decode(bytes);
}

function escHtml(s) {
  return String(s ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function formatBytesHuman(bytes) {
  const b = Math.max(0, Number(bytes || 0));
  if (b < 1024) return b + " B";
  if (b < 1048576) return (b / 1024).toFixed(1) + " KB";
  if (b < 1073741824) return (b / 1048576).toFixed(1) + " MB";
  return (b / 1073741824).toFixed(2) + " GB";
}

function isQuotaExceeded(user) {
  const totalGB = Number(user?.totalGB || 0);
  if (totalGB <= 0) return false;
  return Number(user?.usedBytes || 0) >= totalGB * 1073741824;
}

function sanitizeUpdateConfig(obj) {
  if (!obj || typeof obj !== "object") return null;
  const version = String(obj.version || "").trim();
  const versionCode = Math.max(0, Math.floor(Number(obj.versionCode || 0)));
  const downloadUrl = normalizeSafeHttpsUrl(obj.downloadUrl || "");
  if (!downloadUrl || (!version && versionCode <= 0)) return null;
  return {
    version: version || String(versionCode),
    versionCode,
    downloadUrl,
    changelog: String(obj.changelog || "").trim(),
    force: Boolean(obj.force)
  };
}

function sanitizeAnnouncement(obj) {
  if (!obj || typeof obj !== "object") return null;
  const id = String(obj.id || "").trim();
  const title = String(obj.title || "").trim();
  const body = String(obj.body || "").trim();
  if (!id || (!title && !body)) return null;
  const safeActionUrl = normalizeSafeHttpsUrl(obj.actionUrl || "");
  const actionLabel = safeActionUrl ? String(obj.actionLabel || "").trim() : "";
  return {
    id,
    title: title || "اطلاعیه Glory VPN",
    body,
    actionLabel: actionLabel || undefined,
    actionUrl: safeActionUrl || undefined,
    notify: obj.notify !== false,
    createdAt: Number(obj.createdAt || Date.now())
  };
}

// ============================================================================
// KV Persistence Layer (SYS_CORE, USR_*, PRS_*, SRC_*)
// ============================================================================
async function loadCore(env) {
  let core = await env.VPN_KV.get("SYS_CORE", { type: "json" });
  if (!core) {
    core = {
      settings: { ...DEFAULT_SETTINGS },
      resellers: {},
      sources: [],
      nodeCatalog: [],
      auditLogs: [],
      appUpdates: { android: { ...DEFAULT_APP_UPDATES.android }, windows: { ...DEFAULT_APP_UPDATES.windows } },
      announcement: null
    };
  }
  core.settings = { ...DEFAULT_SETTINGS, ...(core.settings || {}) };
  core.resellers = core.resellers || {};
  core.sources = core.sources || [];
  core.nodeCatalog = core.nodeCatalog || [];
  core.auditLogs = core.auditLogs || [];
  core.appUpdates = {
    android: { ...DEFAULT_APP_UPDATES.android, ...(core.appUpdates?.android || {}) },
    windows: { ...DEFAULT_APP_UPDATES.windows, ...(core.appUpdates?.windows || {}) }
  };
  core.announcement = core.announcement || null;
  return core;
}

async function saveCore(env, core) {
  if (core.auditLogs.length > 80) core.auditLogs = core.auditLogs.slice(0, 80);
  await env.VPN_KV.put("SYS_CORE", JSON.stringify(core));
}

async function getUser(env, token) {
  if (!token) return null;
  return await env.VPN_KV.get("USR_" + token, { type: "json" });
}

async function saveUser(env, user) {
  await env.VPN_KV.put("USR_" + user.token, JSON.stringify(user));
}

async function deleteUserKV(env, token) {
  await env.VPN_KV.delete("USR_" + token);
  await env.VPN_KV.delete("PRS_" + token);
}

async function getAllUsers(env) {
  const users = {};
  let cursor = undefined;
  do {
    const list = await env.VPN_KV.list({ prefix: "USR_", cursor });
    const fetched = await Promise.all(list.keys.map((k) => env.VPN_KV.get(k.name, { type: "json" })));
    for (const u of fetched) {
      if (u && u.token) users[u.token] = u;
    }
    cursor = list.list_complete ? undefined : list.cursor;
  } while (cursor);
  return users;
}

async function getUserPresence(env, token) {
  const raw = await env.VPN_KV.get("PRS_" + token, { type: "json" });
  return {
    devices: raw && raw.devices && typeof raw.devices === "object" ? raw.devices : {},
    kicked: raw && raw.kicked && typeof raw.kicked === "object" ? raw.kicked : {}
  };
}

function prunePresenceDevices(devicesMap, now) {
  const active = {};
  for (const [id, d] of Object.entries(devicesMap || {})) {
    if (d && now - Number(d.lastSeen || 0) <= PRESENCE_STALE_MS) {
      active[id] = d;
    }
  }
  return active;
}

function pruneKickedMap(kickedMap, now) {
  const active = {};
  for (const [id, exp] of Object.entries(kickedMap || {})) {
    if (Number(exp || 0) > now) active[id] = Number(exp);
  }
  return active;
}

async function persistPresence(env, token, activeMap, kickedMap) {
  const hasDevices = Object.keys(activeMap || {}).length > 0;
  const hasKicked = Object.keys(kickedMap || {}).length > 0;
  if (!hasDevices && !hasKicked) {
    await env.VPN_KV.delete("PRS_" + token);
    return;
  }
  await env.VPN_KV.put(
    "PRS_" + token,
    JSON.stringify({ devices: activeMap || {}, kicked: kickedMap || {} }),
    { expirationTtl: PRESENCE_KV_TTL_SEC }
  );
}

async function getAllOnlinePresence(env) {
  const map = {};
  const now = Date.now();
  let cursor = undefined;
  do {
    const list = await env.VPN_KV.list({ prefix: "PRS_", cursor });
    const fetched = await Promise.all(
      list.keys.map(async (k) => ({
        token: k.name.slice(4),
        data: await env.VPN_KV.get(k.name, { type: "json" })
      }))
    );
    for (const item of fetched) {
      if (!item.data || !item.data.devices) continue;
      const activeList = Object.values(prunePresenceDevices(item.data.devices, now)).sort(
        (a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0)
      );
      if (activeList.length > 0) map[item.token] = activeList;
    }
    cursor = list.list_complete ? undefined : list.cursor;
  } while (cursor);
  return map;
}

function addAuditLog(core, actor, action) {
  core.auditLogs.unshift({ actor, action, time: Date.now() });
}

function jsonRes(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...NO_CACHE_HEADERS }
  });
}

// ============================================================================
// Admin & Reseller Authentication + API
// ============================================================================
function authenticate(request, core, adminPass) {
  const authHeader = request.headers.get("Authorization") || "";
  const token = authHeader.replace(/^Bearer\s+/i, "").trim();
  if (!token) return null;

  if (timingSafeEqualStr(token, adminPass)) {
    return { role: "admin", id: "admin", name: "مدیر کل" };
  }

  if (token.includes(":")) {
    const idx = token.indexOf(":");
    const u = token.slice(0, idx).trim();
    const p = token.slice(idx + 1).trim();
    const reseller = Object.values(core.resellers).find(
      (r) => r.username === u && timingSafeEqualStr(r.password || "", p) && r.active !== false
    );
    if (reseller) {
      return { role: "reseller", id: reseller.id, name: reseller.name, profile: reseller };
    }
  }
  return null;
}

async function handleAPI(request, env, core, path, adminPass, url) {
  const auth = authenticate(request, core, adminPass);
  if (!auth) {
    return jsonRes({ error: "اطلاعات ورود اشتباه است یا حساب غیرفعال است." }, 401);
  }

  let body = {};
  if (request.method === "POST") {
    const rawBody = await request.text();
    if (rawBody && rawBody.trim()) {
      try {
        body = JSON.parse(rawBody);
      } catch (e) {
        return jsonRes({ error: "فرمت JSON نامعتبر است." }, 400);
      }
    }
  }

  if (path === "/api/data" && request.method === "GET") {
    const [allUsers, presenceMap] = await Promise.all([getAllUsers(env), getAllOnlinePresence(env)]);

    if (auth.role === "admin") {
      return jsonRes({
        role: "admin",
        profile: { name: "مدیر کل" },
        users: allUsers,
        presence: presenceMap,
        resellers: core.resellers,
        sources: core.sources,
        nodeCatalog: core.nodeCatalog,
        auditLogs: core.auditLogs,
        appUpdates: core.appUpdates,
        announcement: core.announcement,
        settings: { ...core.settings, adminPass: "" }
      });
    } else {
      const myUsers = {};
      const myPresence = {};
      for (const [k, u] of Object.entries(allUsers)) {
        if (u.resellerId === auth.id) {
          myUsers[k] = u;
          if (presenceMap[k]) myPresence[k] = presenceMap[k];
        }
      }
      const allowedGroupIds = auth.profile.groups || [];
      const allowedSources = core.sources.filter((s) => allowedGroupIds.includes(s.id));
      const allowedCatalog = (core.nodeCatalog || []).filter(
        (n) => !n.isInfoNode && allowedGroupIds.includes(n.sourceId)
      );
      return jsonRes({
        role: "reseller",
        profile: auth.profile,
        users: myUsers,
        presence: myPresence,
        resellers: {},
        sources: allowedSources,
        nodeCatalog: allowedCatalog,
        auditLogs: [],
        appUpdates: DEFAULT_APP_UPDATES,
        announcement: null,
        settings: {
          brand: auth.profile.customBrand || core.settings.brand,
          maxDailyIPs: core.settings.maxDailyIPs
        }
      });
    }
  }

  if (path === "/api/user/save" && request.method === "POST") {
    const existingUser = body.token ? await getUser(env, body.token) : null;
    const isEdit = Boolean(existingUser);

    if (isEdit && auth.role === "reseller" && existingUser.resellerId !== auth.id) {
      return jsonRes({ error: "دسترسی غیرمجاز به این کاربر" }, 403);
    }

    const bulkCount = isEdit ? 1 : Math.min(50, Math.max(1, Number(body.bulkCount || 1)));
    if (!isEdit && auth.role === "reseller") {
      const allUsers = await getAllUsers(env);
      const maxU = Number(auth.profile.maxUsers || 0);
      const currentCount = Object.values(allUsers).filter((u) => u.resellerId === auth.id).length;
      if (maxU > 0 && currentCount + bulkCount > maxU) {
        return jsonRes({ error: "سقف مجاز ساخت کاربر شما تکمیل شده است." }, 403);
      }
    }

    const allowedGroups =
      auth.role === "admin"
        ? body.groups || []
        : (body.groups || []).filter((g) => (auth.profile.groups || []).includes(g));

    // Per-user custom server selection (null = all enabled servers in user's groups)
    let allowedNodeFps = null;
    if (Array.isArray(body.allowedNodeFps) && body.allowedNodeFps.length > 0) {
      const catalogSet = new Set(
        (core.nodeCatalog || [])
          .filter((n) => !n.isInfoNode && (auth.role === "admin" || (auth.profile.groups || []).includes(n.sourceId)))
          .map((n) => n.fp)
      );
      const filtered = body.allowedNodeFps.filter((fp) => typeof fp === "string" && (catalogSet.size === 0 || catalogSet.has(fp)));
      allowedNodeFps = filtered.length > 0 ? Array.from(new Set(filtered)) : null;
    }

    const totalGB = Math.max(0, Number(body.totalGB || 0));
    const maxDevices = Math.max(0, Math.floor(Number(body.maxDevices || 0)));
    const hasExplicitUsedBytes = body.usedBytes !== undefined && body.usedBytes !== null && body.usedBytes !== "";
    const explicitUsedBytes = hasExplicitUsedBytes ? Math.max(0, Math.floor(Number(body.usedBytes || 0))) : null;

    const createdTokens = [];
    for (let i = 0; i < bulkCount; i++) {
      const tok = isEdit ? body.token : generateToken(16);
      const base = isEdit ? existingUser : {};
      const userName = bulkCount > 1 ? `${body.name} #${i + 1}` : body.name;
      const isNowActive = body.active !== false;
      const resetIPs = isEdit && base.active === false && isNowActive;

      let appUser = (body.username || "").trim();
      if (bulkCount > 1 && appUser) appUser = `${appUser}${i + 1}`;
      if (!appUser) appUser = base.username || ("u" + generateToken(5).toLowerCase());
      const appPass = (body.password || "").trim() || base.password || generateDigits(6);

      const userObj = {
        ...base,
        token: tok,
        name: userName,
        username: appUser,
        password: appPass,
        contact: body.contact || "",
        price: Number(body.price || 0),
        totalGB,
        usedBytes: isEdit ? (explicitUsedBytes !== null ? explicitUsedBytes : Number(base.usedBytes || 0)) : 0,
        recentBatches: isEdit ? (Array.isArray(base.recentBatches) ? base.recentBatches : []) : [],
        maxDevices,
        allowedNodeFps,
        activateOnFirstUse: Boolean(body.activateOnFirstUse),
        durationHours: Number(body.durationHours || 720),
        activatedAt: body.activateOnFirstUse ? base.activatedAt || null : base.activatedAt || Date.now(),
        expireAt: body.activateOnFirstUse ? (base.activatedAt ? base.expireAt : null) : body.expireAt || null,
        maxIPs: body.maxIPs ? Number(body.maxIPs) : null,
        active: isNowActive,
        groups: allowedGroups,
        note: body.note || "",
        resellerId: base.resellerId || auth.id,
        createdAt: base.createdAt || Date.now(),
        dailyIPs: resetIPs ? [] : base.dailyIPs || [],
        ipHistory: resetIPs ? [] : base.ipHistory || [],
        lastUpdate: base.lastUpdate || null
      };

      await saveUser(env, userObj);
      createdTokens.push({ name: userName, token: tok, username: appUser, password: appPass });
    }

    addAuditLog(core, auth.name, isEdit ? `ویرایش کاربر ${body.name}` : `ساخت ${bulkCount} اشتراک (${body.name})`);
    await saveCore(env, core);
    return jsonRes({ ok: true, createdTokens });
  }

  if (path === "/api/user/bulk-action" && request.method === "POST") {
    const tokens = Array.isArray(body.tokens) ? body.tokens : [];
    const action = body.action;
    let affected = 0;
    const now = Date.now();

    for (const tok of tokens) {
      const u = await getUser(env, tok);
      if (!u) continue;
      if (auth.role === "reseller" && u.resellerId !== auth.id) continue;

      if (action === "delete") {
        await deleteUserKV(env, tok);
      } else if (action === "ban") {
        u.active = false;
        await saveUser(env, u);
      } else if (action === "unban") {
        u.active = true;
        u.dailyIPs = [];
        u.ipHistory = [];
        await saveUser(env, u);
      } else if (action === "renew30") {
        const base = u.expireAt && u.expireAt > now ? u.expireAt : now;
        u.expireAt = base + 30 * 86400000;
        u.active = true;
        u.dailyIPs = [];
        await saveUser(env, u);
      } else if (action === "resetUsage") {
        u.usedBytes = 0;
        u.recentBatches = [];
        await saveUser(env, u);
      } else if (action === "kickOnline") {
        const prs = await getUserPresence(env, tok);
        const kickedMap = pruneKickedMap(prs.kicked, now);
        for (const devId of Object.keys(prs.devices || {})) {
          kickedMap[devId] = now + KICK_MARKER_TTL_MS;
        }
        await persistPresence(env, tok, {}, kickedMap);
      }
      affected++;
    }

    addAuditLog(core, auth.name, `عملیات (${action}) روی ${affected} کاربر`);
    await saveCore(env, core);
    return jsonRes({ ok: true, affected });
  }

  if (path === "/api/user/presence-clear" && request.method === "POST") {
    const tok = String(body.token || "").trim();
    const u = await getUser(env, tok);
    if (!u) return jsonRes({ error: "کاربر یافت نشد" }, 404);
    if (auth.role === "reseller" && u.resellerId !== auth.id) {
      return jsonRes({ error: "دسترسی غیرمجاز" }, 403);
    }
    const now = Date.now();
    const prs = await getUserPresence(env, tok);
    const activeMap = prunePresenceDevices(prs.devices, now);
    const kickedMap = pruneKickedMap(prs.kicked, now);
    const targetDeviceId = String(body.deviceId || "").trim();

    if (targetDeviceId) {
      delete activeMap[targetDeviceId];
      kickedMap[targetDeviceId] = now + KICK_MARKER_TTL_MS;
      await persistPresence(env, tok, activeMap, kickedMap);
    } else {
      for (const devId of Object.keys(activeMap)) {
        kickedMap[devId] = now + KICK_MARKER_TTL_MS;
      }
      await persistPresence(env, tok, {}, kickedMap);
    }
    return jsonRes({ ok: true });
  }

  if (path === "/api/user/revoke" && request.method === "POST") {
    const oldTok = body.token;
    const u = await getUser(env, oldTok);
    if (!u) return jsonRes({ error: "کاربر یافت نشد" }, 404);
    if (auth.role === "reseller" && u.resellerId !== auth.id) {
      return jsonRes({ error: "دسترسی غیرمجاز" }, 403);
    }

    const newTok = generateToken(16);
    const updated = { ...u, token: newTok, dailyIPs: [], ipHistory: [] };
    await saveUser(env, updated);
    await deleteUserKV(env, oldTok);

    addAuditLog(core, auth.name, `تغییر لینک اشتراک کاربر ${u.name}`);
    await saveCore(env, core);
    return jsonRes({ ok: true, newToken: newTok });
  }

  if (path === "/api/reseller/self-settings" && request.method === "POST" && auth.role === "reseller") {
    const r = core.resellers[auth.id];
    if (r) {
      const rawSupUrl = String(body.customSupportUrl || "").trim();
      const rawRenUrl = String(body.customRenewUrl || "").trim();
      if (rawSupUrl && !normalizeSafeHttpsUrl(rawSupUrl)) {
        return jsonRes({ error: "لینک پشتیبانی اختصاصی باید آدرس معتبر https:// (یا @آیدی تلگرام) باشد." }, 400);
      }
      if (rawRenUrl && !normalizeSafeHttpsUrl(rawRenUrl)) {
        return jsonRes({ error: "لینک تمدید اختصاصی باید آدرس معتبر https:// (یا @آیدی تلگرام) باشد." }, 400);
      }
      r.customBrand = (body.customBrand || "").trim();
      r.customSupport = (body.customSupport || "").trim();
      r.customSupportUrl = rawSupUrl ? normalizeSafeHttpsUrl(rawSupUrl) : "";
      r.customRenewUrl = rawRenUrl ? normalizeSafeHttpsUrl(rawRenUrl) : "";
      r.customNotice = (body.customNotice || "").trim();
      await saveCore(env, core);
    }
    return jsonRes({ ok: true });
  }

  if (auth.role !== "admin") {
    return jsonRes({ error: "این بخش فقط برای مدیر کل فعال است." }, 403);
  }

  if (path === "/api/app-meta/save" && request.method === "POST") {
    if (body.appUpdates) {
      const a = body.appUpdates.android || {};
      const w = body.appUpdates.windows || {};
      const aUrlRaw = String(a.downloadUrl || "").trim();
      const wUrlRaw = String(w.downloadUrl || "").trim();
      if (aUrlRaw && !normalizeSafeHttpsUrl(aUrlRaw)) {
        return jsonRes({ error: "لینک دانلود آپدیت اندروید باید آدرس عمومی و امن https:// باشد." }, 400);
      }
      if (wUrlRaw && !normalizeSafeHttpsUrl(wUrlRaw)) {
        return jsonRes({ error: "لینک دانلود آپدیت ویندوز باید آدرس عمومی و امن https:// باشد." }, 400);
      }

      core.appUpdates = {
        android: {
          version: String(a.version || "").trim(),
          versionCode: Math.max(0, Math.floor(Number(a.versionCode || 0))),
          downloadUrl: aUrlRaw ? normalizeSafeHttpsUrl(aUrlRaw) : "",
          changelog: String(a.changelog || "").trim(),
          force: Boolean(a.force)
        },
        windows: {
          version: String(w.version || "").trim(),
          versionCode: Math.max(0, Math.floor(Number(w.versionCode || 0))),
          downloadUrl: wUrlRaw ? normalizeSafeHttpsUrl(wUrlRaw) : "",
          changelog: String(w.changelog || "").trim(),
          force: Boolean(w.force)
        }
      };
      addAuditLog(core, auth.name, "بروزرسانی تنظیمات آپدیت درون‌برنامه‌ای (Android / Windows)");
    }

    if (body.clearAnnouncement) {
      core.announcement = null;
      addAuditLog(core, auth.name, "پاک کردن پیام همگانی اپلیکیشن");
    } else if (body.announcement) {
      const title = String(body.announcement.title || "").trim();
      const text = String(body.announcement.body || "").trim();
      if (!title && !text) {
        return jsonRes({ error: "عنوان یا متن پیام را وارد کنید." }, 400);
      }
      const actionUrlRaw = String(body.announcement.actionUrl || "").trim();
      const actionUrl = actionUrlRaw ? normalizeSafeHttpsUrl(actionUrlRaw) : "";
      if (actionUrlRaw && !actionUrl) {
        return jsonRes({ error: "لینک دکمه پیام باید آدرس امن https:// باشد." }, 400);
      }
      core.announcement = {
        id: "msg_" + Date.now() + "_" + generateToken(4),
        title: title || "اطلاعیه Glory VPN",
        body: text,
        actionLabel: actionUrl ? String(body.announcement.actionLabel || "مشاهده").trim() : "",
        actionUrl,
        notify: body.announcement.notify !== false,
        createdAt: Date.now()
      };
      addAuditLog(core, auth.name, `انتشار پیام یک‌بارمصرف جدید: ${core.announcement.title}`);
    }

    await saveCore(env, core);
    return jsonRes({ ok: true, appUpdates: core.appUpdates, announcement: core.announcement });
  }

  if (path === "/api/reseller/save" && request.method === "POST") {
    const id = body.id || "res_" + generateToken(8);
    const existing = core.resellers[id] || {};
    core.resellers[id] = {
      ...existing,
      id,
      name: body.name,
      username: body.username,
      password: body.password,
      maxUsers: Number(body.maxUsers || 0),
      unitPrice: Number(body.unitPrice || 0),
      paidAmount: Number(body.paidAmount || 0),
      active: body.active !== false,
      groups: body.groups || [],
      note: body.note || ""
    };
    addAuditLog(core, auth.name, `ذخیره اطلاعات نماینده ${body.name}`);
    await saveCore(env, core);
    return jsonRes({ ok: true });
  }

  if (path === "/api/reseller/delete" && request.method === "POST") {
    if (body.id && core.resellers[body.id]) {
      const rName = core.resellers[body.id].name;
      delete core.resellers[body.id];
      addAuditLog(core, auth.name, `حذف نماینده ${rName}`);
      await saveCore(env, core);
    }
    return jsonRes({ ok: true });
  }

  if (path === "/api/sources/save" && request.method === "POST") {
    core.sources = Array.isArray(body.sources) ? body.sources : [];
    addAuditLog(core, auth.name, `بروزرسانی لیست ساب‌لینک‌های مادر (${core.sources.length} پکیج)`);
    await saveCore(env, core);
    return jsonRes({ ok: true });
  }

  if (path === "/api/sources/refresh" && request.method === "POST") {
    const count = await refreshAllSources(env, core);
    await syncNodeCatalog(env, core);
    await saveCore(env, core);
    return jsonRes({ ok: true, refreshed: count, nodeCatalog: core.nodeCatalog });
  }

  if (path === "/api/nodes/save" && request.method === "POST") {
    if (Array.isArray(body.nodeCatalog)) {
      core.nodeCatalog = body.nodeCatalog;
      const infoItem = core.nodeCatalog.find((n) => n.isInfoNode);
      if (infoItem) core.settings.showInfoNode = infoItem.enabled !== false;
      addAuditLog(core, auth.name, "بروزرسانی انتخاب و ترتیب نمایش سرورها");
      await saveCore(env, core);
    }
    return jsonRes({ ok: true });
  }

  if (path === "/api/settings/save" && request.method === "POST") {
    const incoming = body.settings || {};
    const rawAdminPath = String(incoming.adminPath || core.settings.adminPath || "/admin").trim();
    const safeAdminPath = (rawAdminPath.startsWith("/") ? rawAdminPath : "/" + rawAdminPath).replace(/\/+$/, "") || "/admin";
    if (safeAdminPath === "/api" || safeAdminPath.startsWith("/api/") || safeAdminPath === "/sub" || safeAdminPath.startsWith("/sub/")) {
      return jsonRes({ error: "مسیر پنل نمی‌تواند با /api یا /sub تداخل داشته باشد." }, 400);
    }

    const rawSupUrl = String(incoming.supportUrl ?? core.settings.supportUrl ?? "").trim();
    const rawRenUrl = String(incoming.renewUrl ?? core.settings.renewUrl ?? "").trim();
    if (rawSupUrl && !normalizeSafeHttpsUrl(rawSupUrl)) {
      return jsonRes({ error: "لینک مستقیم پشتیبانی باید آدرس امن https:// (یا @آیدی تلگرام) باشد." }, 400);
    }
    if (rawRenUrl && !normalizeSafeHttpsUrl(rawRenUrl)) {
      return jsonRes({ error: "لینک مستقیم تمدید اشتراک باید آدرس امن https:// (یا @آیدی تلگرام) باشد." }, 400);
    }

    const keepPass = incoming.adminPass ? String(incoming.adminPass).trim() : core.settings.adminPass;
    core.settings = {
      ...core.settings,
      ...incoming,
      adminPath: safeAdminPath,
      adminPass: keepPass,
      supportUrl: rawSupUrl ? normalizeSafeHttpsUrl(rawSupUrl) : "",
      renewUrl: rawRenUrl ? normalizeSafeHttpsUrl(rawRenUrl) : ""
    };
    const infoItem = core.nodeCatalog.find((n) => n.isInfoNode);
    if (infoItem) infoItem.enabled = core.settings.showInfoNode !== false;
    addAuditLog(core, auth.name, "ذخیره تنظیمات کلی پنل");
    await saveCore(env, core);
    return jsonRes({ ok: true, settings: { ...core.settings, adminPass: "" } });
  }

  if (path === "/api/telegram/test" && request.method === "POST") {
    const s = body.settings || {};
    const ok = await sendTelegram(s.tgToken, s.tgChatId, "✅ اتصال ربات تلگرام پنل Glory VPN با موفقیت برقرار شد!");
    if (!ok) return jsonRes({ error: "ارسال پیام به تلگرام ناموفق بود." }, 400);
    return jsonRes({ ok: true });
  }

  if (path === "/api/restore" && request.method === "POST") {
    if (body.resellers) core.resellers = body.resellers;
    if (body.sources) core.sources = body.sources;
    if (body.nodeCatalog) core.nodeCatalog = body.nodeCatalog;
    if (body.appUpdates) core.appUpdates = body.appUpdates;
    if (body.announcement !== undefined) core.announcement = body.announcement;
    if (body.settings) core.settings = { ...core.settings, ...body.settings };
    if (body.users) {
      for (const u of Object.values(body.users)) {
        if (u && u.token) await saveUser(env, u);
      }
    }
    addAuditLog(core, auth.name, "بازگردانی فایل بکاپ");
    await saveCore(env, core);
    return jsonRes({ ok: true });
  }

  return jsonRes({ error: "مسیر API یافت نشد" }, 404);
}

// ============================================================================
// Subscription Endpoint (/sub/:token)
// ============================================================================
async function handleSubscription(request, env, core, token, url) {
  const user = await getUser(env, token);
  const ua = (request.headers.get("User-Agent") || "").toLowerCase();
  const isBrowser =
    ua.includes("mozilla") &&
    !ua.includes("v2ray") &&
    !ua.includes("clash") &&
    !ua.includes("shadowrocket") &&
    !ua.includes("sing-box") &&
    !ua.includes("hiddify") &&
    !ua.includes("nekoray") &&
    !ua.includes("streisand") &&
    !ua.includes("gloryvpn");

  if (!user) {
    if (isBrowser) {
      return new Response("اشتراک نامعتبر است یا حذف شده است.", {
        status: 404,
        headers: { "Content-Type": "text/plain; charset=utf-8", ...NO_CACHE_HEADERS }
      });
    }
    const deletedNode = `vless://00000000-0000-0000-0000-000000000000@127.0.0.1:443?type=tcp#${encodeURIComponent("❌ اشتراک شما حذف شده یا غیرفعال است")}`;
    return new Response(utf8ToBase64(deletedNode), {
      headers: {
        "Content-Type": "text/plain; charset=utf-8",
        "Subscription-Userinfo": "upload=0; download=0; total=0; expire=1",
        "Profile-Update-Interval": "1",
        ...NO_CACHE_HEADERS
      }
    });
  }

  const now = Date.now();
  let dirty = false;

  if (!isBrowser && user.activateOnFirstUse && !user.activatedAt && user.active !== false) {
    user.activatedAt = now;
    user.expireAt = now + (user.durationHours || 720) * 3600000;
    dirty = true;
  }

  const isExpired = user.expireAt && now > user.expireAt;
  const isBanned = user.active === false;
  const overQuota = isQuotaExceeded(user);

  const clientIP = request.headers.get("CF-Connecting-IP") || "0.0.0.0";
  const todayStr = new Date().toISOString().slice(0, 10);
  if (user.ipDate !== todayStr) {
    user.ipDate = todayStr;
    user.dailyIPs = [];
    user.ipHistory = [];
    dirty = true;
  }

  if (!isBrowser && !isBanned && !isExpired && !overQuota) {
    const maxIPs = user.maxIPs || core.settings.maxDailyIPs || 3;
    const lastHitTime = user.ipHistory && user.ipHistory[0] ? user.ipHistory[0].time : 0;
    const isBurstDuplicate = now - lastHitTime < 10000;

    if (!user.dailyIPs.includes(clientIP) && !isBurstDuplicate) {
      user.dailyIPs.push(clientIP);
      user.ipHistory.unshift({ ip: clientIP, app: detectAppName(ua), time: now });
      if (user.ipHistory.length > 20) user.ipHistory.pop();
      user.lastUpdate = now;
      dirty = true;

      if (user.dailyIPs.length > maxIPs && core.settings.autoBan !== false) {
        user.active = false;
        await sendTelegram(
          core.settings.tgToken,
          core.settings.tgChatId,
          `🚨 کاربر <b>${escHtml(user.name)}</b> به دلیل عبور از سقف IP روزانه (${user.dailyIPs.length}/${maxIPs}) مسدود شد.`
        );
      }
    } else if (!user.lastUpdate || now - user.lastUpdate > 1800000) {
      user.lastUpdate = now;
      dirty = true;
    }
  }

  if (dirty) await saveUser(env, user);

  if (isBrowser && url.searchParams.get("raw") !== "1") {
    return new Response(renderCustomerStatusHTML(user, core, url.origin), {
      headers: { "Content-Type": "text/html; charset=utf-8", ...NO_CACHE_HEADERS }
    });
  }

  if (user.active === false || isExpired || overQuota) {
    const reason =
      user.active === false
        ? "⛔ اشتراک شما مسدود شده است"
        : overQuota
        ? "📊 حجم اشتراک شما به پایان رسیده است"
        : "⏳ اعتبار اشتراک شما به پایان رسیده است";
    const dummyNode = `vless://00000000-0000-0000-0000-000000000000@127.0.0.1:443?type=tcp#${encodeURIComponent(reason)}`;
    return new Response(utf8ToBase64(dummyNode), {
      headers: {
        "Content-Type": "text/plain; charset=utf-8",
        "Subscription-Userinfo": "upload=0; download=0; total=0; expire=1",
        "Profile-Update-Interval": "1",
        ...NO_CACHE_HEADERS
      }
    });
  }

  const reseller = user.resellerId && core.resellers[user.resellerId] ? core.resellers[user.resellerId] : null;
  const brand = (reseller && reseller.customBrand) || core.settings.brand || "Glory VPN";
  const processed = await buildUserSubscriptionNodes(env, core, user, brand, url.hostname, false);

  const expireSec = user.expireAt ? Math.floor(user.expireAt / 1000) : 0;
  const usedBytes = Math.max(0, Math.floor(Number(user.usedBytes || 0)));
  const totalBytes = Number(user.totalGB || 0) > 0 ? Math.floor(Number(user.totalGB) * 1073741824) : 0;
  const userInfoHeader = `upload=0; download=${usedBytes}; total=${totalBytes}; expire=${expireSec}`;

  return new Response(utf8ToBase64(processed.join("\n")), {
    headers: {
      "Content-Type": "text/plain; charset=utf-8",
      "Subscription-Userinfo": userInfoHeader,
      "Profile-Title": `base64:${utf8ToBase64(brand)}`,
      "Profile-Update-Interval": "1",
      ...NO_CACHE_HEADERS
    }
  });
}

// ============================================================================
// Glory App API: Login, Check, Usage, Presence (with Kick), Meta (with Links)
// ============================================================================
async function handleAppLogin(request, env, core, url) {
  let body = {};
  try { body = await request.json(); } catch (e) {}

  const rawLink = (body.loginLink || "").trim();
  const inputUser = (body.username || "").trim();
  const inputPass = (body.password || "").trim();

  let matchedUser = null;
  if (rawLink) {
    let extractedToken = rawLink;
    if (rawLink.includes("/sub/")) extractedToken = rawLink.split("/sub/")[1].split(/[?#\s]/)[0].trim();
    else if (rawLink.includes("token=")) {
      const m = rawLink.match(/token=([a-zA-Z0-9_-]+)/);
      if (m) extractedToken = m[1];
    }
    matchedUser = await getUser(env, extractedToken);
  } else if (inputUser && !inputPass) {
    let tok = inputUser;
    if (inputUser.includes("/sub/")) tok = inputUser.split("/sub/")[1].split(/[?#\s]/)[0].trim();
    matchedUser = await getUser(env, tok);
  } else if (inputUser && inputPass) {
    const allUsers = await getAllUsers(env);
    matchedUser = Object.values(allUsers).find(
      (u) => u.username && u.username.toLowerCase() === inputUser.toLowerCase() && timingSafeEqualStr(u.password || "", inputPass)
    );
  } else {
    return jsonRes({ ok: false, error: "لطفاً لینک اشتراک یا نام کاربری و رمز عبور را وارد کنید." }, 400);
  }

  if (!matchedUser) return jsonRes({ ok: false, error: "❌ اطلاعات ورود یا لینک اشتراک نامعتبر است." }, 401);

  const now = Date.now();
  let dirty = false;
  if (matchedUser.activateOnFirstUse && !matchedUser.activatedAt && matchedUser.active !== false) {
    matchedUser.activatedAt = now;
    matchedUser.expireAt = now + (matchedUser.durationHours || 720) * 3600000;
    dirty = true;
  }

  const links = resolveUserLinks(core, matchedUser);
  if (matchedUser.active === false) return jsonRes({ ok: false, error: "⛔ اشتراک شما مسدود شده است.", ...links }, 403);
  if (matchedUser.expireAt && now > matchedUser.expireAt) return jsonRes({ ok: false, error: "⏳ اعتبار اشتراک شما به پایان رسیده است.", ...links }, 403);
  if (isQuotaExceeded(matchedUser)) return jsonRes({ ok: false, error: "📊 حجم اشتراک شما به پایان رسیده است.", ...links }, 403);

  const clientIP = request.headers.get("CF-Connecting-IP") || "0.0.0.0";
  const todayStr = new Date().toISOString().slice(0, 10);
  if (matchedUser.ipDate !== todayStr) {
    matchedUser.ipDate = todayStr;
    matchedUser.dailyIPs = [];
    matchedUser.ipHistory = [];
    dirty = true;
  }
  const ua = (request.headers.get("User-Agent") || "").toLowerCase();
  if (!matchedUser.dailyIPs.includes(clientIP)) {
    matchedUser.dailyIPs.push(clientIP);
    matchedUser.ipHistory.unshift({ ip: clientIP, app: detectAppName(ua), time: now });
    if (matchedUser.ipHistory.length > 20) matchedUser.ipHistory.pop();
    matchedUser.lastUpdate = now;
    dirty = true;
  }
  if (dirty) await saveUser(env, matchedUser);

  const reseller = matchedUser.resellerId && core.resellers[matchedUser.resellerId] ? core.resellers[matchedUser.resellerId] : null;
  const brand = (reseller && reseller.customBrand) || core.settings.brand || "Glory VPN";
  const servers = await buildUserSubscriptionNodes(env, core, matchedUser, brand, url.hostname, true);

  const daysLeft = matchedUser.expireAt ? Math.max(0, Math.ceil((matchedUser.expireAt - now) / 86400000)) : 999;
  const expireDateStr = matchedUser.expireAt ? new Date(matchedUser.expireAt).toLocaleDateString("fa-IR") : "نامحدود";
  const reqPlatform = (url.searchParams.get("platform") || (ua.includes("windows") ? "windows" : "android")).toLowerCase();
  const androidUpdate = sanitizeUpdateConfig(core.appUpdates?.android);
  const windowsUpdate = sanitizeUpdateConfig(core.appUpdates?.windows);
  const announcement = sanitizeAnnouncement(core.announcement);

  return jsonRes({
    ok: true,
    token: matchedUser.token,
    name: matchedUser.name,
    username: matchedUser.name,
    daysLeft,
    expireAt: matchedUser.expireAt || 0,
    expireDate: expireDateStr,
    totalGB: Number(matchedUser.totalGB || 0),
    usedBytes: Number(matchedUser.usedBytes || 0),
    maxDevices: Number(matchedUser.maxDevices || 0),
    supportUrl: links.supportUrl || undefined,
    renewUrl: links.renewUrl || undefined,
    subUrl: `${url.origin}/sub/${matchedUser.token}`,
    servers,
    update: reqPlatform === "windows" ? windowsUpdate : androidUpdate,
    androidUpdate,
    windowsUpdate,
    announcement
  });
}

async function handleAppCheck(request, env, core, token, url) {
  const user = await getUser(env, token);
  if (!user) {
    return jsonRes({ status: "blocked", reason: "اشتراک یافت نشد یا حذف شده است" }, 403);
  }

  const now = Date.now();
  let dirty = false;

  if (user.activateOnFirstUse && !user.activatedAt && user.active !== false) {
    user.activatedAt = now;
    user.expireAt = now + (user.durationHours || 720) * 3600000;
    dirty = true;
  }

  const isExpired = user.expireAt && now > user.expireAt;
  const overQuota = isQuotaExceeded(user);
  const clientIP = request.headers.get("CF-Connecting-IP") || "0.0.0.0";
  const todayStr = new Date().toISOString().slice(0, 10);

  if (user.ipDate !== todayStr) {
    user.ipDate = todayStr;
    user.dailyIPs = [];
    user.ipHistory = [];
    dirty = true;
  }

  if (user.active !== false && !isExpired && !overQuota) {
    const maxIPs = user.maxIPs || core.settings.maxDailyIPs || 3;
    const lastHitTime = user.ipHistory && user.ipHistory[0] ? user.ipHistory[0].time : 0;
    if (!user.dailyIPs.includes(clientIP) && now - lastHitTime >= 10000) {
      user.dailyIPs.push(clientIP);
      user.ipHistory.unshift({ ip: clientIP, app: detectAppName((request.headers.get("User-Agent") || "").toLowerCase()), time: now });
      if (user.ipHistory.length > 20) user.ipHistory.pop();
      user.lastUpdate = now;
      dirty = true;
      if (user.dailyIPs.length > maxIPs && core.settings.autoBan !== false) {
        user.active = false;
      }
    }
  }

  if (dirty) await saveUser(env, user);

  const links = resolveUserLinks(core, user);

  if (user.active === false) {
    return jsonRes({
      status: "blocked",
      reason: "⛔ اشتراک شما مسدود شده است",
      supportUrl: links.supportUrl || undefined,
      renewUrl: links.renewUrl || undefined
    });
  }
  if (isExpired) {
    return jsonRes({
      status: "blocked",
      reason: "⏳ اعتبار اشتراک به پایان رسیده است",
      supportUrl: links.supportUrl || undefined,
      renewUrl: links.renewUrl || undefined
    });
  }
  if (overQuota) {
    return jsonRes({
      status: "quota_exceeded",
      quotaExceeded: true,
      totalGB: Number(user.totalGB || 0),
      usedBytes: Number(user.usedBytes || 0),
      supportUrl: links.supportUrl || undefined,
      renewUrl: links.renewUrl || undefined,
      reason: "📊 حجم اشتراک شما به پایان رسیده است"
    });
  }

  const isPingOnly = url.searchParams.get("ping") === "1";
  let servers = [];
  if (!isPingOnly) {
    const reseller = user.resellerId && core.resellers[user.resellerId] ? core.resellers[user.resellerId] : null;
    const brand = (reseller && reseller.customBrand) || core.settings.brand || "Glory VPN";
    servers = await buildUserSubscriptionNodes(env, core, user, brand, url.hostname, true);
  }

  const daysLeft = user.expireAt ? Math.max(0, Math.ceil((user.expireAt - now) / 86400000)) : 999;
  const ua = (request.headers.get("User-Agent") || "").toLowerCase();
  const reqPlatform = (url.searchParams.get("platform") || (ua.includes("windows") ? "windows" : "android")).toLowerCase();
  const androidUpdate = sanitizeUpdateConfig(core.appUpdates?.android);
  const windowsUpdate = sanitizeUpdateConfig(core.appUpdates?.windows);
  const announcement = sanitizeAnnouncement(core.announcement);

  return jsonRes({
    status: "ok",
    name: user.name,
    username: user.name,
    daysLeft,
    expireAt: user.expireAt || 0,
    totalGB: Number(user.totalGB || 0),
    usedBytes: Number(user.usedBytes || 0),
    maxDevices: Number(user.maxDevices || 0),
    quotaExceeded: false,
    supportUrl: links.supportUrl || undefined,
    renewUrl: links.renewUrl || undefined,
    subUrl: `${url.origin}/sub/${user.token}`,
    servers,
    update: reqPlatform === "windows" ? windowsUpdate : androidUpdate,
    androidUpdate,
    windowsUpdate,
    announcement
  });
}

async function handleAppUsage(request, env, core, token) {
  const user = await getUser(env, token);
  if (!user) return jsonRes({ status: "error", reason: "اشتراک یافت نشد." }, 404);
  if (user.active === false) return jsonRes({ status: "blocked", reason: "اشتراک شما غیرفعال شده است." }, 403);

  let body = {};
  try { body = await request.json(); } catch (e) {
    return jsonRes({ status: "error", reason: "Invalid JSON" }, 400);
  }

  const batchId = String(body.batchId || "").trim();
  const rawDelta =
    body.deltaBytes !== undefined
      ? Number(body.deltaBytes || 0)
      : Number(body.txBytes || 0) + Number(body.rxBytes || 0);
  const deltaBytes = Math.max(0, Math.min(Math.floor(rawDelta), 50 * 1073741824));

  const processed = Array.isArray(user.recentBatches) ? user.recentBatches : [];
  if (batchId && processed.includes(batchId)) {
    const quotaExceeded = isQuotaExceeded(user);
    return jsonRes({
      status: quotaExceeded ? "quota_exceeded" : "ok",
      usedBytes: Math.max(0, Number(user.usedBytes || 0)),
      totalGB: Number(user.totalGB || 0),
      quotaExceeded
    });
  }

  if (deltaBytes > 0 || batchId) {
    user.usedBytes = Math.max(0, Number(user.usedBytes || 0)) + deltaBytes;
    user.lastUsageAt = Date.now();
    if (batchId) {
      processed.push(batchId);
      user.recentBatches = processed.slice(-40);
    }
    await saveUser(env, user);
  }

  const quotaExceeded = isQuotaExceeded(user);
  return jsonRes({
    status: quotaExceeded ? "quota_exceeded" : "ok",
    usedBytes: Math.max(0, Number(user.usedBytes || 0)),
    totalGB: Number(user.totalGB || 0),
    quotaExceeded,
    reason: quotaExceeded ? "📊 حجم اشتراک شما به پایان رسیده است." : undefined
  });
}

async function handleAppPresence(request, env, core, token) {
  const user = await getUser(env, token);
  if (!user) {
    return jsonRes({ status: "blocked", allowed: false, reason: "اشتراک یافت نشد." }, 404);
  }

  let body = {};
  try { body = await request.json(); } catch (e) {}

  const now = Date.now();
  const action = String(body.action || "heartbeat").toLowerCase();
  const deviceId = String(body.deviceId || "").trim().replace(/[^a-zA-Z0-9._:-]/g, "").slice(0, 80);
  const deviceName = String(body.deviceName || "Device").trim().slice(0, 64);
  const platform = String(body.platform || "unknown").trim().toLowerCase().slice(0, 24);
  const appVersion = String(body.appVersion || "").trim().slice(0, 24);
  const vpnConnected = Boolean(body.vpnConnected);
  const clientIp = request.headers.get("CF-Connecting-IP") || "0.0.0.0";
  const maxDevices = Math.max(0, Math.floor(Number(user.maxDevices || 0)));

  const prs = await getUserPresence(env, token);
  const activeMap = prunePresenceDevices(prs.devices, now);
  const kickedMap = pruneKickedMap(prs.kicked, now);
  const effectiveDeviceId = deviceId || `${platform}-${clientIp}`;

  // 1) Instant slot release on app exit / swipe-close / logout (zero throttle)
  if (action === "offline") {
    const hadDevice = Boolean(activeMap[effectiveDeviceId]);
    if (hadDevice) {
      delete activeMap[effectiveDeviceId];
      await persistPresence(env, token, activeMap, kickedMap);
    }
    const list = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
    return jsonRes({
      status: "ok",
      allowed: true,
      maxDevices,
      onlineCount: list.length,
      clientIp,
      activeDevices: list
    });
  }

  // Subscription state validation
  const isExpired = user.expireAt && now > user.expireAt;
  if (user.active === false || isExpired || isQuotaExceeded(user)) {
    const reason =
      user.active === false
        ? "⛔ اشتراک شما مسدود شده است."
        : isExpired
        ? "⏳ اعتبار اشتراک شما به پایان رسیده است."
        : "📊 حجم اشتراک شما به پایان رسیده است.";
    return jsonRes({
      status: "blocked",
      allowed: false,
      maxDevices,
      onlineCount: Object.keys(activeMap).length,
      clientIp,
      reason,
      activeDevices: Object.values(activeMap)
    }, 403);
  }

  // 2) Remote device kick (initiated by user from Active Devices / Limit Modal)
  if (action === "kick") {
    const targetDeviceId = String(body.targetDeviceId || "").trim().replace(/[^a-zA-Z0-9._:-]/g, "").slice(0, 80);
    if (!targetDeviceId || targetDeviceId === effectiveDeviceId) {
      const list = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
      return jsonRes({
        status: "error",
        allowed: Boolean(activeMap[effectiveDeviceId]) || maxDevices === 0 || list.length < maxDevices,
        maxDevices,
        onlineCount: list.length,
        clientIp,
        reason: "شناسه دستگاه هدف برای قطع اتصال نامعتبر است.",
        activeDevices: list
      }, 400);
    }

    delete activeMap[targetDeviceId];
    kickedMap[targetDeviceId] = now + KICK_MARKER_TTL_MS;
    delete kickedMap[effectiveDeviceId];

    // Claim the freed slot immediately for the requesting device if capacity allows
    const alreadyRegistered = Boolean(activeMap[effectiveDeviceId]);
    const canClaim = alreadyRegistered || maxDevices === 0 || Object.keys(activeMap).length < maxDevices;
    if (canClaim) {
      const prevSelf = activeMap[effectiveDeviceId];
      activeMap[effectiveDeviceId] = {
        deviceId: effectiveDeviceId,
        deviceName: deviceName || prevSelf?.deviceName || "Device",
        platform: platform || prevSelf?.platform || "unknown",
        appVersion: appVersion || prevSelf?.appVersion || "",
        ip: clientIp,
        vpnConnected,
        lastSeen: now
      };
    }

    await persistPresence(env, token, activeMap, kickedMap);
    const activeList = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
    const isAllowed = Boolean(activeMap[effectiveDeviceId]);

    return jsonRes({
      status: isAllowed ? "ok" : "limit_exceeded",
      allowed: isAllowed,
      kicked: true,
      targetDeviceId,
      maxDevices,
      onlineCount: activeList.length,
      clientIp,
      reason: isAllowed
        ? undefined
        : `سقف دستگاه همزمان (${maxDevices} دستگاه) هنوز تکمیل است. یک دستگاه دیگر را قطع کنید.`,
      activeDevices: activeList
    }, isAllowed ? 200 : 403);
  }

  // 3) One-shot remote kick enforcement on active heartbeat
  if (action === "heartbeat" && kickedMap[effectiveDeviceId] && kickedMap[effectiveDeviceId] > now) {
    delete kickedMap[effectiveDeviceId];
    delete activeMap[effectiveDeviceId];
    await persistPresence(env, token, activeMap, kickedMap);
    const activeList = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
    return jsonRes({
      status: "kicked",
      allowed: false,
      maxDevices,
      onlineCount: activeList.length,
      clientIp,
      reason: "⚡ اتصال این دستگاه از دستگاه دیگر یا پنل مدیریت قطع شد.",
      activeDevices: activeList
    }, 403);
  }

  // Clear kick marker on explicit fresh online / reconnect
  let kickCleared = false;
  if (action === "online" && kickedMap[effectiveDeviceId]) {
    delete kickedMap[effectiveDeviceId];
    kickCleared = true;
  }

  const prev = activeMap[effectiveDeviceId];
  const currentCount = Object.keys(activeMap).length;

  // 4) Enforce concurrent device limit
  if (!prev && maxDevices > 0 && currentCount >= maxDevices) {
    const activeList = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
    return jsonRes({
      status: "limit_exceeded",
      allowed: false,
      maxDevices,
      onlineCount: activeList.length,
      clientIp,
      reason: `سقف دستگاه همزمان (${maxDevices} دستگاه) تکمیل شده است. ابتدا از یکی از دستگاه‌های فعال خارج شوید یا آن را از لیست زیر قطع کنید.`,
      activeDevices: activeList
    }, 403);
  }

  const updatedDevice = {
    deviceId: effectiveDeviceId,
    deviceName: deviceName || prev?.deviceName || "Device",
    platform: platform || prev?.platform || "unknown",
    appVersion: appVersion || prev?.appVersion || "",
    ip: clientIp,
    vpnConnected,
    lastSeen: now
  };
  activeMap[effectiveDeviceId] = updatedDevice;

  // Free KV Write Optimization: always write on new device / IP change / VPN toggle / kick clear; throttle heartbeat writes
  const shouldWrite =
    !prev ||
    kickCleared ||
    (action === "online" && (prev.ip !== clientIp || prev.vpnConnected !== vpnConnected || now - prev.lastSeen >= 45000)) ||
    prev.ip !== clientIp ||
    prev.vpnConnected !== vpnConnected ||
    prev.deviceName !== updatedDevice.deviceName ||
    now - Number(prev.lastSeen || 0) >= PRESENCE_WRITE_MIN_MS;

  if (shouldWrite) {
    await persistPresence(env, token, activeMap, kickedMap);
  }

  const activeList = Object.values(activeMap).sort((a, b) => Number(b.lastSeen || 0) - Number(a.lastSeen || 0));
  return jsonRes({
    status: "ok",
    allowed: true,
    maxDevices,
    onlineCount: activeList.length,
    clientIp,
    activeDevices: activeList
  });
}

async function handleAppMeta(request, env, core, url) {
  const ua = (request.headers.get("User-Agent") || "").toLowerCase();
  const platform = (url.searchParams.get("platform") || (ua.includes("windows") ? "windows" : "android")).toLowerCase();
  const token = (url.searchParams.get("token") || "").trim();
  const user = token ? await getUser(env, token) : null;
  const links = resolveUserLinks(core, user);

  const androidUpdate = sanitizeUpdateConfig(core.appUpdates?.android);
  const windowsUpdate = sanitizeUpdateConfig(core.appUpdates?.windows);
  const announcement = sanitizeAnnouncement(core.announcement);

  return jsonRes({
    status: "ok",
    platform,
    update: platform === "windows" ? windowsUpdate : androidUpdate,
    androidUpdate,
    windowsUpdate,
    announcement,
    supportUrl: links.supportUrl || undefined,
    renewUrl: links.renewUrl || undefined
  });
}

// ============================================================================
// Subscription Node Builder (Supports Per-User Server Selection)
// ============================================================================
function getNodeFingerprint(link) {
  const clean = link.split("#")[0].trim();
  if (clean.startsWith("vmess://")) {
    try {
      const obj = JSON.parse(base64ToUtf8(clean.slice(8)));
      return `vmess:${obj.add || ""}:${obj.port || ""}:${obj.id || ""}:${obj.path || ""}`;
    } catch (e) {}
  }
  return clean;
}

function extractRemark(link) {
  const hashIdx = link.indexOf("#");
  if (hashIdx !== -1) {
    try { return decodeURIComponent(link.slice(hashIdx + 1)); }
    catch (e) { return link.slice(hashIdx + 1); }
  } else if (link.startsWith("vmess://")) {
    try {
      const obj = JSON.parse(base64ToUtf8(link.slice(8)));
      return obj.ps || "";
    } catch (e) {}
  }
  return "";
}

function buildUserInfoNode(user, settings, brand) {
  const now = Date.now();
  let expDate = "نامحدود";
  let daysText = "نامحدود";

  if (user.activateOnFirstUse && !user.activatedAt) {
    const d = Math.round((user.durationHours || 720) / 24);
    expDate = `${d} روز پس از اولین اتصال`;
    daysText = `${d} روز`;
  } else if (user.expireAt) {
    const days = Math.max(0, Math.ceil((user.expireAt - now) / 86400000));
    expDate = new Date(user.expireAt).toLocaleDateString("fa-IR");
    daysText = `${days} روز`;
  }

  const volText =
    Number(user.totalGB || 0) > 0
      ? `${formatBytesHuman(user.usedBytes || 0)} / ${user.totalGB} GB`
      : "نامحدود";

  const tpl = settings.infoNodeTemplate || "👤 {name} | ⏳ {expire}";
  const title = tpl
    .replace(/\{name\}/gi, user.name || "")
    .replace(/\{expire\}/gi, expDate)
    .replace(/\{days\}/gi, daysText)
    .replace(/\{volume\}/gi, volText)
    .replace(/\{brand\}/gi, brand || "")
    .trim();

  return `vless://00000000-0000-0000-0000-000000000000@127.0.0.1:443?type=tcp#${encodeURIComponent(title || `👤 ${user.name}`)}`;
}

function formatNodeName(tpl, brand, country, num) {
  let name = (tpl || "{brand} | {flag} {country_en} #{num}")
    .replace(/\{brand\}/gi, brand || "")
    .replace(/\{flag\}/gi, country.flag)
    .replace(/\{country_en\}/gi, country.en)
    .replace(/\{country_fa\}/gi, country.fa)
    .replace(/\{num\}/gi, String(num));

  name = name
    .replace(/\s*\|\s*\|\s*/g, " | ")
    .replace(/^\s*\|\s*/, "")
    .replace(/\s*\|\s*$/, "")
    .replace(/\s{2,}/g, " ")
    .trim();

  return name || `${country.flag} ${country.en} #${num}`;
}

function transformSingleLink(link, proxyMode, settings, brand, workerHost, counters) {
  const remark = extractRemark(link);
  const country = detectCountry(remark);
  const key = country.code || country.en;
  counters[key] = (counters[key] || 0) + 1;

  const newName = formatNodeName(settings.nameTemplate, brand, country, counters[key]);
  const targetAddr = settings.cleanIP || (proxyMode ? workerHost : "");
  const hashIdx = link.indexOf("#");

  if (link.startsWith("vmess://")) {
    try {
      const jsonStr = base64ToUtf8(link.slice(8).split("#")[0]);
      const obj = JSON.parse(jsonStr);
      obj.ps = newName;
      if (targetAddr && obj.net === "ws") obj.add = targetAddr;
      return "vmess://" + utf8ToBase64(JSON.stringify(obj));
    } catch (e) {
      return (hashIdx !== -1 ? link.slice(0, hashIdx) : link) + "#" + encodeURIComponent(newName);
    }
  } else {
    let base = hashIdx !== -1 ? link.slice(0, hashIdx) : link;
    if (targetAddr && /type=(ws|grpc|httpupgrade)/i.test(base)) {
      base = base.replace(/@([^:/?#]+)(:\d+)?/, `@${targetAddr}$2`);
    }
    return base + "#" + encodeURIComponent(newName);
  }
}

async function buildUserSubscriptionNodes(env, core, user, brand, workerHost, isAppMode = false) {
  const hasCustomNodes = Array.isArray(user.allowedNodeFps) && user.allowedNodeFps.length > 0;
  const customFpSet = hasCustomNodes ? new Set(user.allowedNodeFps) : null;

  const neededSourceIds = new Set(user.groups || []);
  if (hasCustomNodes) {
    for (const item of core.nodeCatalog || []) {
      if (!item.isInfoNode && customFpSet.has(item.fp) && item.sourceId) {
        neededSourceIds.add(item.sourceId);
      }
    }
  }

  const allowedSources = core.sources
    .filter((s) => neededSourceIds.has(s.id))
    .sort((a, b) => (a.priority || 99) - (b.priority || 99));

  const liveMap = new Map();
  const liveOrder = [];

  for (const src of allowedSources) {
    let rawText = await env.VPN_KV.get("SRC_" + src.id);
    if (!rawText) {
      rawText = await fetchAndDecodeSource(src.url);
      if (rawText) await env.VPN_KV.put("SRC_" + src.id, rawText);
    }
    if (!rawText) continue;

    const lines = rawText.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    for (const line of lines) {
      if (!/^(vless|vmess|trojan|ss|ssr|hy2|hysteria2|tuic):\/\//i.test(line)) continue;
      const fp = getNodeFingerprint(line);
      if (!liveMap.has(fp)) {
        const entry = { fp, line, sourceId: src.id, proxyMode: Boolean(src.proxyMode) };
        liveMap.set(fp, entry);
        liveOrder.push(entry);
      }
    }
  }

  const adRegex = /(تست|کانال|channel|telegram|t\.me|پشتیبانی|support|انقضا|expire|traffic|حجم|باقیمانده|اطلاع|vip\s*info)/i;
  const customWords = (core.settings.customBlockedWords || "")
    .split(/[,،\n]+/)
    .map((w) => w.trim())
    .filter(Boolean);

  const isFilteredOut = (remark) => {
    if (core.settings.filterAds !== false && adRegex.test(remark)) return true;
    if (customWords.length > 0 && customWords.some((w) => remark.toLowerCase().includes(w.toLowerCase()))) return true;
    return false;
  };

  const result = [];
  const counters = {};
  const catalog = Array.isArray(core.nodeCatalog) ? core.nodeCatalog : [];

  if (catalog.length > 0) {
    const handledFps = new Set();

    for (const item of catalog) {
      if (item.isInfoNode) {
        if (!isAppMode && item.enabled !== false && core.settings.showInfoNode !== false) {
          result.push(buildUserInfoNode(user, core.settings, brand));
        }
        continue;
      }

      handledFps.add(item.fp);

      if (hasCustomNodes) {
        if (!customFpSet.has(item.fp)) continue;
      } else {
        if (item.enabled === false) continue;
      }

      const live = liveMap.get(item.fp);
      if (!live) continue;

      const remark = extractRemark(live.line);
      if (!hasCustomNodes && isFilteredOut(remark)) continue;

      result.push(transformSingleLink(live.line, live.proxyMode, core.settings, brand, workerHost, counters));
    }

    if (!hasCustomNodes) {
      for (const live of liveOrder) {
        if (handledFps.has(live.fp)) continue;
        const remark = extractRemark(live.line);
        if (isFilteredOut(remark)) continue;
        result.push(transformSingleLink(live.line, live.proxyMode, core.settings, brand, workerHost, counters));
      }
    }
  } else {
    if (!isAppMode && core.settings.showInfoNode !== false) {
      result.push(buildUserInfoNode(user, core.settings, brand));
    }
    for (const live of liveOrder) {
      if (hasCustomNodes && !customFpSet.has(live.fp)) continue;
      const remark = extractRemark(live.line);
      if (!hasCustomNodes && isFilteredOut(remark)) continue;
      result.push(transformSingleLink(live.line, live.proxyMode, core.settings, brand, workerHost, counters));
    }
  }

  return result;
}

async function syncNodeCatalog(env, core) {
  const existingMap = new Map();
  let infoNodeEntry = null;

  for (const item of core.nodeCatalog || []) {
    if (item.isInfoNode) infoNodeEntry = item;
    else existingMap.set(item.fp, item);
  }

  if (!infoNodeEntry) {
    infoNodeEntry = { id: "INFO_NODE", isInfoNode: true, enabled: core.settings.showInfoNode !== false };
  } else {
    infoNodeEntry.enabled = core.settings.showInfoNode !== false;
  }

  const liveEntries = new Map();
  const sortedSources = [...core.sources].sort((a, b) => (a.priority || 99) - (b.priority || 99));

  for (const src of sortedSources) {
    const rawText = await env.VPN_KV.get("SRC_" + src.id);
    if (!rawText) continue;

    const lines = rawText.split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    for (const line of lines) {
      if (!/^(vless|vmess|trojan|ss|ssr|hy2|hysteria2|tuic):\/\//i.test(line)) continue;
      const fp = getNodeFingerprint(line);
      if (liveEntries.has(fp)) continue;

      const remark = extractRemark(line);
      const country = detectCountry(remark);
      const prev = existingMap.get(fp);

      liveEntries.set(fp, {
        id: prev ? prev.id : "nd_" + generateToken(8),
        fp,
        sourceId: src.id,
        sourceName: src.name,
        rawRemark: remark || "بدون نام",
        flag: country.flag,
        countryEn: country.en,
        countryFa: country.fa,
        enabled: prev ? prev.enabled !== false : true
      });
    }
  }

  const nextCatalog = [];
  let hasInfo = false;
  for (const oldItem of core.nodeCatalog || []) {
    if (oldItem.isInfoNode) {
      nextCatalog.push(infoNodeEntry);
      hasInfo = true;
    } else if (liveEntries.has(oldItem.fp)) {
      nextCatalog.push(liveEntries.get(oldItem.fp));
      liveEntries.delete(oldItem.fp);
    }
  }
  if (!hasInfo) nextCatalog.unshift(infoNodeEntry);
  for (const freshItem of liveEntries.values()) nextCatalog.push(freshItem);
  core.nodeCatalog = nextCatalog;
}

function detectCountry(remark) {
  if (!remark) return { code: "GL", flag: "🌐", en: "Server", fa: "سرور" };

  const flagMatch = remark.match(/[\uD83C][\uDDE6-\uDDFF][\uD83C][\uDDE6-\uDDFF]/);
  if (flagMatch) {
    const code = [...flagMatch[0]].map((c) => String.fromCharCode(c.codePointAt(0) - 127397)).join("");
    return getCountryInfoByCode(code);
  }
  for (const item of COUNTRY_ALIASES) {
    if (item.rx.test(remark)) return getCountryInfoByCode(item.code);
  }
  for (const [code, [en, fa]] of Object.entries(COUNTRY_NAMES)) {
    const escapedEn = en.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    const rx = new RegExp(`(?:^|[^a-zA-Z])(${code}|${escapedEn}|${fa})(?:$|[^a-zA-Z])`, "i");
    if (rx.test(remark)) return getCountryInfoByCode(code);
  }
  return { code: "GL", flag: "🌐", en: "Server", fa: "سرور" };
}

async function fetchAndDecodeSource(url) {
  try {
    const res = await fetch(url, {
      headers: { "User-Agent": "v2rayNG/1.8.5" },
      cf: { cacheTtl: 0, cacheEverything: false }
    });
    if (!res.ok) return "";
    const text = (await res.text()).trim();
    if (text.includes("://")) return text;
    try { return base64ToUtf8(text); } catch (e) { return text; }
  } catch (e) {
    return "";
  }
}

async function refreshAllSources(env, core) {
  let count = 0;
  for (const src of core.sources) {
    const data = await fetchAndDecodeSource(src.url);
    if (data) {
      await env.VPN_KV.put("SRC_" + src.id, data);
      count++;
    }
  }
  return count;
}

async function cleanupExpiredUsers(env, core) {
  const days = Number(core.settings.autoCleanupDays || 0);
  if (days <= 0) return;
  const cutoff = Date.now() - days * 86400000;
  const allUsers = await getAllUsers(env);
  for (const u of Object.values(allUsers)) {
    if (u.expireAt && u.expireAt < cutoff) await deleteUserKV(env, u.token);
  }
}

function detectAppName(ua) {
  if (ua.includes("gloryvpn")) return ua.includes("windows") ? "Glory Windows" : "Glory Android";
  if (ua.includes("v2rayng")) return "v2rayNG";
  if (ua.includes("hiddify")) return "Hiddify";
  if (ua.includes("streisand")) return "Streisand";
  if (ua.includes("shadowrocket")) return "Shadowrocket";
  if (ua.includes("clash")) return "Clash / Meta";
  if (ua.includes("sing-box")) return "Sing-Box";
  if (ua.includes("nekoray") || ua.includes("nekobox")) return "NekoBox";
  return "VPN Client";
}

function generateToken(len = 16) {
  const chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
  let out = "";
  const arr = new Uint8Array(len);
  crypto.getRandomValues(arr);
  for (let i = 0; i < len; i++) out += chars[arr[i] % chars.length];
  return out;
}

function generateDigits(len = 6) {
  let out = "";
  const arr = new Uint8Array(len);
  crypto.getRandomValues(arr);
  for (let i = 0; i < len; i++) out += String(arr[i] % 10);
  return out;
}

async function sendTelegram(token, chatId, text) {
  if (!token || !chatId) return false;
  try {
    const res = await fetch(`https://api.telegram.org/bot${token}/sendMessage`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ chat_id: chatId, text, parse_mode: "HTML" })
    });
    return res.ok;
  } catch (e) {
    return false;
  }
}

// ============================================================================
// Customer Status Page (Matching Glory VPN Theme + Direct Support & Renew CTA)
// ============================================================================
function renderCustomerStatusHTML(user, core, origin) {
  const reseller = user.resellerId && core.resellers[user.resellerId] ? core.resellers[user.resellerId] : null;
  const brand = (reseller && reseller.customBrand) || core.settings.brand || "Glory VPN";
  const notice = (reseller && reseller.customNotice) || core.settings.customerNotice || "";
  const links = resolveUserLinks(core, user);
  const subUrl = `${origin}/sub/${user.token}`;
  const appDeepLink = `gloryvpn://login?url=${encodeURIComponent(subUrl)}`;

  const now = Date.now();
  const isWait = user.activateOnFirstUse && !user.activatedAt;
  const isExp = !isWait && user.expireAt && now > user.expireAt;
  const isBan = user.active === false;
  const overQuota = isQuotaExceeded(user);

  let statusText = "اشتراک فعال و آماده اتصال";
  let statusColor = "#10b981";
  let statusBg = "rgba(16,185,129,0.14)";
  if (isBan) { statusText = "اشتراک مسدود شده است"; statusColor = "#ef4444"; statusBg = "rgba(239,68,68,0.14)"; }
  else if (overQuota) { statusText = "حجم اشتراک به پایان رسیده است"; statusColor = "#ef4444"; statusBg = "rgba(239,68,68,0.14)"; }
  else if (isExp) { statusText = "اعتبار اشتراک به پایان رسیده است"; statusColor = "#ef4444"; statusBg = "rgba(239,68,68,0.14)"; }
  else if (isWait) { statusText = "آماده فعال‌سازی با اولین اتصال"; statusColor = "#f59e0b"; statusBg = "rgba(245,158,11,0.14)"; }

  const expDate = isWait
    ? `${Math.round((user.durationHours || 720) / 24)} روز پس از اولین اتصال`
    : user.expireAt
    ? new Date(user.expireAt).toLocaleDateString("fa-IR")
    : "نامحدود";

  const totalGB = Number(user.totalGB || 0);
  const usedBytes = Math.max(0, Number(user.usedBytes || 0));
  const usedPct = totalGB > 0 ? Math.min(100, Math.round((usedBytes / (totalGB * 1073741824)) * 100)) : 0;
  const volText = totalGB > 0 ? `${formatBytesHuman(usedBytes)} از ${totalGB} GB (${usedPct}%)` : `${formatBytesHuman(usedBytes)} / نامحدود`;
  const maxDevText = Number(user.maxDevices || 0) > 0 ? `${user.maxDevices} دستگاه همزمان` : "نامحدود";

  const renewBtn = links.renewUrl
    ? `<a href="${escHtml(links.renewUrl)}" target="_blank" rel="noopener noreferrer" class="btn btn-amber">💳 تمدید یا خرید اشتراک جدید</a>`
    : "";
  const supportBtn = links.supportUrl
    ? `<a href="${escHtml(links.supportUrl)}" target="_blank" rel="noopener noreferrer" class="btn btn-outline">💬 ارتباط مستقیم با پشتیبانی</a>`
    : "";

  const noticeBox = notice
    ? `<div class="notice">📢 ${escHtml(notice)}</div>`
    : "";

  return `<!DOCTYPE html>
<html lang="fa" dir="rtl">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>${escHtml(brand)} — وضعیت اشتراک</title>
<link href="https://cdn.jsdelivr.net/gh/rastikerdar/vazirmatn@v33.003/Vazirmatn-font-face.css" rel="stylesheet">
<script src="https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js"></script>
<style>
  * { box-sizing: border-box; font-family: 'Vazirmatn', sans-serif; }
  body { margin: 0; min-height: 100vh; background: #070B14; background-image: radial-gradient(circle at 80% 10%, rgba(56,189,248,0.16), transparent 45%), radial-gradient(circle at 15% 90%, rgba(16,185,129,0.12), transparent 45%); color: #F1F5F9; display: flex; align-items: center; justify-content: center; padding: 18px; }
  .card { width: 100%; max-width: 440px; background: rgba(15, 23, 42, 0.92); border: 1px solid rgba(56, 189, 248, 0.18); border-radius: 26px; padding: 26px; text-align: center; box-shadow: 0 24px 60px rgba(0,0,0,0.6); }
  .logo { width: 58px; height: 58px; border-radius: 18px; margin: 0 auto 12px; background: linear-gradient(135deg, #38BDF8, #0284C7); display:flex; align-items:center; justify-content:center; box-shadow: 0 10px 28px rgba(56,189,248,0.35); }
  .pill { display:inline-flex; align-items:center; gap:7px; padding:6px 14px; border-radius:99px; font-weight:700; font-size:12.5px; margin-bottom:18px; background:${statusBg}; color:${statusColor}; border:1px solid ${statusColor}44; }
  .notice { background:rgba(56,189,248,0.12); border:1px solid rgba(56,189,248,0.3); padding:12px; border-radius:14px; font-size:12.5px; margin-bottom:16px; text-align:right; line-height:1.7; }
  .row { display:flex; justify-content:space-between; align-items:center; padding:11px 0; border-bottom:1px solid rgba(148,163,184,0.1); font-size:13px; }
  .row span { color:#94A3B8; }
  .bar { height:7px; background:rgba(148,163,184,0.14); border-radius:99px; overflow:hidden; margin:10px 0 4px; }
  .bar-fill { height:100%; background:linear-gradient(90deg,#38BDF8,#10B981); border-radius:99px; width:${usedPct}%; }
  .btn { width:100%; padding:12px; border:none; border-radius:14px; background:linear-gradient(135deg,#38BDF8,#0284C7); color:#04111E; font-weight:800; font-size:13.5px; cursor:pointer; margin-top:10px; display:block; text-decoration:none; }
  .btn-em { background:linear-gradient(135deg,#10B981,#059669); color:#fff; }
  .btn-amber { background:linear-gradient(135deg,#F59E0B,#D97706); color:#070B14; }
  .btn-outline { background:rgba(255,255,255,0.05); border:1px solid rgba(148,163,184,0.18); color:#E2E8F0; font-weight:600; }
  input { width:100%; padding:10px 12px; border-radius:12px; border:1px solid rgba(56,189,248,0.2); background:#070B14; color:#94A3B8; font-size:11.5px; margin-top:10px; }
</style>
</head>
<body>
  <div class="card">
    <div class="logo">
      <svg width="30" height="30" viewBox="0 0 24 24" fill="none"><path d="M12 2L4 5.5V11.5C4 16.8 7.4 21.6 12 23C16.6 21.6 20 16.8 20 11.5V5.5L12 2Z" stroke="#04111E" stroke-width="2.2" fill="#E0F2FE" fill-opacity="0.25"/><path d="M13 7L8.5 13H12L11 17L15.5 11H12L13 7Z" fill="#04111E"/></svg>
    </div>
    <h2 style="margin:0 0 8px; letter-spacing:0.3px">${escHtml(brand)}</h2>
    <div class="pill">● ${escHtml(statusText)}</div>
    ${noticeBox}
    <div class="row"><span>نام مشترک</span><strong>${escHtml(user.name)}</strong></div>
    ${user.username ? `<div class="row"><span>اکانت اپلیکیشن</span><strong dir="ltr">${escHtml(user.username)} / ${escHtml(user.password || "")}</strong></div>` : ""}
    <div class="row"><span>تاریخ اعتبار</span><strong>${escHtml(expDate)}</strong></div>
    <div class="row"><span>مصرف حجم</span><strong>${escHtml(volText)}</strong></div>
    ${totalGB > 0 ? `<div class="bar"><div class="bar-fill"></div></div>` : ""}
    <div class="row"><span>محدودیت دستگاه</span><strong>${escHtml(maxDevText)}</strong></div>
    <div id="qr" style="background:#fff;padding:12px;border-radius:16px;display:inline-block;margin:16px auto 4px"></div>
    <input type="text" id="subLink" value="${escHtml(subUrl)}" readonly dir="ltr">
    <a href="${escHtml(appDeepLink)}" class="btn btn-em">🚀 ورود مستقیم به اپلیکیشن Glory VPN</a>
    <button class="btn" onclick="navigator.clipboard.writeText(document.getElementById('subLink').value); this.innerText='✅ لینک اشتراک کپی شد!'">📋 کپی لینک اشتراک</button>
    ${renewBtn}
    ${supportBtn}
  </div>
  <script>new QRCode(document.getElementById('qr'), { text: ${JSON.stringify(subUrl)}, width: 162, height: 162 });</script>
</body>
</html>`;
}

// ============================================================================
// Admin Dashboard UI (Glory VPN Obsidian + Electric Cyan Theme — v9)
// ============================================================================
function renderPanelHTML() {
  return String.raw`<!DOCTYPE html>
<html lang="fa" dir="rtl">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0">
<title>Glory VPN — پنل مدیریت هوشمند</title>
<link href="https://cdn.jsdelivr.net/gh/rastikerdar/vazirmatn@v33.003/Vazirmatn-font-face.css" rel="stylesheet">
<link href="https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;600&family=Space+Grotesk:wght@600;700&display=swap" rel="stylesheet">
<script src="https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js"></script>
<style>
  :root {
    --bg: #070B14;
    --bg-grad: radial-gradient(circle at 85% 6%, rgba(56, 189, 248, 0.14), transparent 42%), radial-gradient(circle at 8% 92%, rgba(16, 185, 129, 0.11), transparent 44%);
    --card: rgba(15, 23, 42, 0.86);
    --card-solid: #0F172A;
    --card-elev: #131C31;
    --card-hover: rgba(30, 41, 59, 0.88);
    --border: rgba(56, 189, 248, 0.14);
    --border-soft: rgba(148, 163, 184, 0.14);
    --text: #F1F5F9;
    --muted: #94A3B8;
    --cyan: #38BDF8;
    --cyan-deep: #0284C7;
    --emerald: #10B981;
    --amber: #F59E0B;
    --crimson: #EF4444;
    --violet: #A78BFA;
    --input-bg: #080E1B;
  }
  body.light {
    --bg: #F1F5F9;
    --bg-grad: radial-gradient(circle at 85% 8%, rgba(2, 132, 199, 0.11), transparent 45%), radial-gradient(circle at 12% 92%, rgba(16, 185, 129, 0.09), transparent 45%);
    --card: rgba(255, 255, 255, 0.92);
    --card-solid: #FFFFFF;
    --card-elev: #F8FAFC;
    --card-hover: #F1F5F9;
    --border: rgba(2, 132, 199, 0.18);
    --border-soft: rgba(15, 23, 42, 0.1);
    --text: #0F172A;
    --muted: #64748B;
    --input-bg: #FFFFFF;
  }
  * { box-sizing: border-box; font-family: 'Vazirmatn', sans-serif; }
  code, .mono { font-family: 'JetBrains Mono', monospace; }
  .brand-font { font-family: 'Space Grotesk', 'Vazirmatn', sans-serif; }
  body { margin: 0; background-color: var(--bg); background-image: var(--bg-grad); background-attachment: fixed; color: var(--text); min-height: 100vh; }

  .layout { display: flex; min-height: 100vh; }
  .sidebar {
    width: 274px; flex-shrink: 0; background: var(--card); backdrop-filter: blur(22px);
    border-left: 1px solid var(--border); padding: 20px 15px; display: flex; flex-direction: column; justify-content: space-between;
    position: sticky; top: 0; height: 100vh; z-index: 60; transition: 0.25s; overflow-y: auto;
  }
  .brand-box { display: flex; align-items: center; gap: 12px; padding: 4px 8px 16px; border-bottom: 1px solid var(--border-soft); margin-bottom: 14px; }
  .brand-logo {
    width: 44px; height: 44px; border-radius: 14px; background: linear-gradient(135deg, #38BDF8, #0284C7);
    display: flex; align-items: center; justify-content: center; box-shadow: 0 8px 24px rgba(56, 189, 248, 0.3); flex-shrink: 0;
  }
  .nav-group-label {
    font-size: 10.5px; font-weight: 700; color: var(--muted); padding: 10px 12px 4px;
    letter-spacing: 0.3px; opacity: 0.8;
  }
  .nav-list { display: flex; flex-direction: column; gap: 4px; }
  .nav-item {
    display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 13px; border-radius: 12px; cursor: pointer;
    color: var(--muted); font-weight: 500; font-size: 13px; transition: 0.18s; border: 1px solid transparent;
  }
  .nav-item-main { display: flex; align-items: center; gap: 10px; min-width: 0; }
  .nav-count {
    font-size: 10.5px; font-weight: 700; padding: 2px 7px; border-radius: 99px;
    background: rgba(148, 163, 184, 0.12); color: var(--muted);
  }
  .nav-item:hover { background: var(--card-hover); color: var(--text); }
  .nav-item.active {
    background: linear-gradient(135deg, rgba(56, 189, 248, 0.18), rgba(2, 132, 199, 0.12));
    color: var(--cyan); border-color: rgba(56, 189, 248, 0.35); font-weight: 700;
  }
  .nav-item.active .nav-count { background: rgba(56, 189, 248, 0.22); color: var(--cyan); }
  body.light .nav-item.active { color: #0369A1; }
  body.light .nav-item.active .nav-count { color: #0369A1; }

  .main { flex: 1; padding: 22px 26px; max-width: 100%; overflow-x: hidden; }
  .topbar { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 12px; margin-bottom: 20px; }
  .mobile-menu-btn { display: none; }

  .glass-card {
    background: var(--card); backdrop-filter: blur(18px); border: 1px solid var(--border);
    border-radius: 20px; padding: 20px; box-shadow: 0 12px 32px -12px rgba(0, 0, 0, 0.35); margin-bottom: 18px;
  }
  .stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(195px, 1fr)); gap: 14px; margin-bottom: 20px; }
  .stat-card {
    background: var(--card); border: 1px solid var(--border); border-radius: 18px; padding: 16px 18px;
    position: relative; overflow: hidden;
  }
  .stat-card::after {
    content: ""; position: absolute; inset-inline-end: -20px; top: -20px; width: 70px; height: 70px;
    border-radius: 50%; background: radial-gradient(circle, rgba(56,189,248,0.14), transparent 70%); pointer-events: none;
  }
  .stat-card h4 { margin: 0; font-size: 11.5px; color: var(--muted); font-weight: 500; }
  .stat-card .val { margin: 7px 0 0; font-size: 21px; font-weight: 800; }
  .stat-card .sub { font-size: 11px; color: var(--muted); margin-top: 4px; }

  .btn {
    border: none; padding: 9px 15px; border-radius: 12px; cursor: pointer; font-size: 12.5px; font-weight: 700;
    display: inline-flex; align-items: center; gap: 6px; transition: 0.18s;
    color: #04111E; background: linear-gradient(135deg, #38BDF8, #0EA5E9);
    box-shadow: 0 4px 14px rgba(56, 189, 248, 0.22);
  }
  .btn:hover { transform: translateY(-1px); filter: brightness(1.06); }
  .btn-sm { padding: 6px 10px; font-size: 11.5px; border-radius: 9px; box-shadow: none; }
  .btn-success { background: linear-gradient(135deg, #10B981, #059669); color: #fff; box-shadow: 0 4px 14px rgba(16, 185, 129, 0.22); }
  .btn-danger { background: linear-gradient(135deg, #EF4444, #DC2626); color: #fff; box-shadow: none; }
  .btn-warning { background: linear-gradient(135deg, #F59E0B, #D97706); color: #090D16; box-shadow: none; }
  .btn-glass { background: rgba(148, 163, 184, 0.08); border: 1px solid var(--border-soft); color: var(--text); box-shadow: none; font-weight: 600; }
  .btn-glass:hover { background: rgba(56, 189, 248, 0.12); border-color: rgba(56, 189, 248, 0.35); }

  input, select, textarea {
    width: 100%; padding: 10px 12px; border-radius: 12px; border: 1px solid var(--border-soft);
    background: var(--input-bg); color: var(--text); font-size: 12.5px; margin-top: 5px; outline: none; transition: 0.15s;
  }
  input:focus, select:focus, textarea:focus { border-color: var(--cyan); box-shadow: 0 0 0 3px rgba(56, 189, 248, 0.14); }

  .filter-pills { display: flex; gap: 7px; flex-wrap: wrap; margin-bottom: 14px; }
  .pill {
    padding: 6px 13px; border-radius: 99px; font-size: 12px; font-weight: 600; cursor: pointer;
    background: rgba(148, 163, 184, 0.08); border: 1px solid var(--border-soft); color: var(--muted); transition: 0.15s;
  }
  .pill:hover { border-color: var(--cyan); color: var(--text); }
  .pill.active { background: linear-gradient(135deg, #38BDF8, #0284C7); color: #04111E; border-color: transparent; font-weight: 700; }

  .table-wrap { overflow-x: auto; padding-bottom: 170px; margin-bottom: -170px; }
  table { width: 100%; border-collapse: collapse; font-size: 12.5px; }
  th, td { padding: 11px 9px; text-align: right; border-bottom: 1px solid var(--border-soft); vertical-align: middle; }
  th { color: var(--muted); font-weight: 600; font-size: 11.5px; white-space: nowrap; }

  .badge { padding: 3px 9px; border-radius: 8px; font-size: 11px; font-weight: 700; display: inline-flex; align-items: center; gap: 4px; white-space: nowrap; }
  .badge-green { background: rgba(16, 185, 129, 0.15); color: #34D399; border: 1px solid rgba(16, 185, 129, 0.25); }
  .badge-red { background: rgba(239, 68, 68, 0.15); color: #F87171; border: 1px solid rgba(239, 68, 68, 0.25); }
  .badge-amber { background: rgba(245, 158, 11, 0.16); color: #FBBF24; border: 1px solid rgba(245, 158, 11, 0.25); }
  .badge-cyan { background: rgba(56, 189, 248, 0.15); color: #38BDF8; border: 1px solid rgba(56, 189, 248, 0.28); }
  .badge-purple { background: rgba(167, 139, 250, 0.15); color: #C4B5FD; border: 1px solid rgba(167, 139, 250, 0.25); }
  body.light .badge-cyan { color: #0369A1; }
  body.light .badge-green { color: #047857; }

  .pulse-dot { width: 7px; height: 7px; border-radius: 50%; background: #10B981; display: inline-block; box-shadow: 0 0 0 0 rgba(16,185,129,0.7); animation: pulse 1.6s infinite; }
  @keyframes pulse { 0% { box-shadow: 0 0 0 0 rgba(16,185,129,0.7); } 70% { box-shadow: 0 0 0 7px rgba(16,185,129,0); } 100% { box-shadow: 0 0 0 0 rgba(16,185,129,0); } }

  .prog-bar { width: 112px; height: 5px; background: rgba(148, 163, 184, 0.16); border-radius: 99px; overflow: hidden; margin-top: 5px; }
  .prog-fill { height: 100%; border-radius: 99px; }

  .dropdown { position: relative; display: inline-block; }
  .dropdown-menu {
    display: none; position: absolute; left: 0; top: 100%; margin-top: 4px; min-width: 210px;
    background: var(--card-solid); border: 1px solid var(--border); border-radius: 14px; padding: 6px;
    z-index: 95; box-shadow: 0 18px 40px rgba(0, 0, 0, 0.5);
  }
  .dropdown-menu.open { display: block; }
  .dropdown-item {
    display: flex; align-items: center; gap: 8px; width: 100%; padding: 8px 10px; border: none;
    background: transparent; color: var(--text); font-size: 12px; border-radius: 9px; cursor: pointer; text-align: right;
  }
  .dropdown-item:hover { background: rgba(56, 189, 248, 0.12); }
  .dropdown-item.danger { color: #F87171; }

  .bulk-bar {
    position: fixed; bottom: 20px; left: 50%; transform: translateX(-50%); background: var(--card-solid);
    border: 1px solid var(--cyan); padding: 11px 18px; border-radius: 16px; display: flex; align-items: center;
    gap: 10px; z-index: 95; box-shadow: 0 20px 44px rgba(0, 0, 0, 0.55); flex-wrap: wrap;
  }
  .toast-container { position: fixed; bottom: 20px; right: 20px; display: flex; flex-direction: column; gap: 8px; z-index: 220; }
  .toast {
    background: var(--card-solid); border: 1px solid var(--border); border-right: 4px solid var(--cyan);
    color: var(--text); padding: 11px 16px; border-radius: 13px; font-size: 12.5px; box-shadow: 0 12px 30px rgba(0,0,0,0.45); max-width: 340px;
  }
  .toast.success { border-right-color: var(--emerald); }
  .toast.error { border-right-color: var(--crimson); }

  .modal {
    display: none; position: fixed; inset: 0; background: rgba(2, 6, 23, 0.72); backdrop-filter: blur(8px);
    align-items: center; justify-content: center; z-index: 140; padding: 14px;
  }
  .modal.open { display: flex; }
  .modal-box {
    background: var(--card-solid); width: 100%; max-width: 640px; border-radius: 22px; padding: 22px 24px;
    border: 1px solid var(--border); max-height: 92vh; overflow-y: auto; box-shadow: 0 24px 64px rgba(0,0,0,0.6);
  }

  .form-group { margin-bottom: 13px; }
  .form-group label { font-size: 11.5px; color: var(--muted); display: block; font-weight: 500; }
  .form-hint { font-size: 11px; color: var(--muted); margin-top: 4px; line-height: 1.6; }
  .checkbox-group { display: flex; flex-wrap: wrap; gap: 7px; margin-top: 6px; }
  .checkbox-item {
    display: inline-flex; align-items: center; gap: 7px; background: rgba(148, 163, 184, 0.08);
    padding: 8px 12px; border-radius: 11px; border: 1px solid var(--border-soft); font-size: 12px; cursor: pointer;
  }
  .checkbox-item input { width: auto; margin: 0; }
  .grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 14px; }
  .grid-3 { display: grid; grid-template-columns: repeat(3, 1fr); gap: 12px; }
  .src-row { display: grid; grid-template-columns: 1fr 2fr 82px auto auto; gap: 9px; align-items: center; margin-bottom: 9px; background: var(--card-elev); padding: 10px; border-radius: 13px; border: 1px solid var(--border-soft); }
  .node-row { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 12px; border-radius: 13px; background: var(--card-elev); border: 1px solid var(--border-soft); margin-bottom: 7px; }
  .node-row.info-row { background: rgba(56, 189, 248, 0.1); border-color: rgba(56, 189, 248, 0.35); }

  /* Organized Settings Layout */
  .settings-shell { display: grid; grid-template-columns: 230px 1fr; gap: 18px; align-items: start; }
  .settings-nav {
    display: flex; flex-direction: column; gap: 6px; background: var(--card-elev);
    border: 1px solid var(--border-soft); border-radius: 16px; padding: 10px; position: sticky; top: 18px;
  }
  .settings-nav-btn {
    display: flex; align-items: center; gap: 10px; width: 100%; border: 1px solid transparent;
    background: transparent; color: var(--muted); padding: 11px 12px; border-radius: 12px;
    font-size: 12.5px; font-weight: 600; cursor: pointer; text-align: right; transition: 0.16s;
  }
  .settings-nav-btn:hover { background: var(--card-hover); color: var(--text); }
  .settings-nav-btn.active {
    background: linear-gradient(135deg, rgba(56, 189, 248, 0.18), rgba(2, 132, 199, 0.1));
    color: var(--cyan); border-color: rgba(56, 189, 248, 0.38); font-weight: 700;
  }
  body.light .settings-nav-btn.active { color: #0369A1; }
  .settings-panel {
    background: var(--card-elev); border: 1px solid var(--border); border-radius: 18px; padding: 20px;
  }
  .settings-panel-header {
    display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap;
    padding-bottom: 14px; margin-bottom: 16px; border-bottom: 1px solid var(--border-soft);
  }
  .settings-panel-header h3 { margin: 0; font-size: 15.5px; }
  .settings-panel-header p { margin: 4px 0 0; font-size: 12px; color: var(--muted); }
  .settings-subcard {
    background: var(--input-bg); border: 1px solid var(--border-soft); border-radius: 14px; padding: 15px; margin-bottom: 14px;
  }
  .settings-subcard-title {
    font-size: 12.5px; font-weight: 700; color: var(--text); margin: 0 0 11px; display: flex; align-items: center; gap: 7px;
  }
  .token-chips { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 7px; }
  .token-chip {
    border: 1px solid rgba(56, 189, 248, 0.3); background: rgba(56, 189, 248, 0.1); color: var(--cyan);
    font-family: 'JetBrains Mono', monospace; font-size: 11px; padding: 3px 8px; border-radius: 8px; cursor: pointer;
  }
  .token-chip:hover { background: rgba(56, 189, 248, 0.22); }
  body.light .token-chip { color: #0369A1; }
  .preview-strip {
    margin-top: 9px; padding: 9px 12px; border-radius: 10px; background: rgba(56, 189, 248, 0.08);
    border: 1px dashed rgba(56, 189, 248, 0.32); font-size: 12px; display: flex; align-items: center; gap: 8px; flex-wrap: wrap;
  }
  .settings-footer-bar {
    display: flex; justify-content: space-between; align-items: center; gap: 12px; flex-wrap: wrap;
    margin-top: 16px; padding-top: 14px; border-top: 1px solid var(--border-soft);
  }

  /* Per-User Server Picker */
  .server-picker-box {
    background: var(--card-elev); border: 1px solid var(--border); border-radius: 16px; padding: 14px; margin-bottom: 14px;
  }
  .seg-tabs { display: inline-flex; background: var(--input-bg); padding: 4px; border-radius: 11px; border: 1px solid var(--border-soft); gap: 4px; }
  .seg-btn { border: none; background: transparent; color: var(--muted); padding: 6px 12px; border-radius: 8px; font-size: 12px; font-weight: 600; cursor: pointer; }
  .seg-btn.active { background: linear-gradient(135deg, #38BDF8, #0284C7); color: #04111E; font-weight: 700; }
  .server-grid {
    display: grid; grid-template-columns: repeat(auto-fill, minmax(230px, 1fr)); gap: 7px;
    max-height: 230px; overflow-y: auto; margin-top: 10px; padding-left: 4px;
  }
  .srv-pick-item {
    display: flex; align-items: flex-start; gap: 8px; padding: 8px 10px; border-radius: 11px;
    background: var(--input-bg); border: 1px solid var(--border-soft); cursor: pointer; transition: 0.15s;
  }
  .srv-pick-item:hover { border-color: rgba(56, 189, 248, 0.45); }
  .srv-pick-item.selected { background: rgba(56, 189, 248, 0.12); border-color: var(--cyan); }
  .srv-pick-item input { width: auto; margin: 3px 0 0; flex-shrink: 0; }
  .srv-meta { min-width: 0; flex: 1; }
  .srv-title { font-size: 12px; font-weight: 700; display: flex; align-items: center; gap: 5px; flex-wrap: wrap; }
  .srv-remark { font-size: 10.5px; color: var(--muted); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; margin-top: 2px; }

  .announce-preview {
    background: linear-gradient(135deg, rgba(56, 189, 248, 0.14), rgba(16, 185, 129, 0.08));
    border: 1px solid rgba(56, 189, 248, 0.35); border-radius: 16px; padding: 14px 16px; margin-top: 10px;
  }
  .hidden { display: none !important; }
  @media (max-width: 960px) {
    .settings-shell { grid-template-columns: 1fr; }
    .settings-nav { position: static; flex-direction: row; overflow-x: auto; padding: 8px; }
    .settings-nav-btn { width: auto; white-space: nowrap; padding: 8px 12px; }
  }
  @media (max-width: 860px) {
    .sidebar { position: fixed; right: -285px; top: 0; bottom: 0; }
    .sidebar.open { right: 0; }
    .mobile-menu-btn { display: inline-flex; }
    .main { padding: 14px 12px; }
    .grid-2, .grid-3, .src-row { grid-template-columns: 1fr; }
  }
</style>
</head>
<body onclick="closeAllDropdowns()">

<div id="toastBox" class="toast-container"></div>

<!-- Login Gate -->
<div id="loginBox" style="min-height:100vh; display:flex; align-items:center; justify-content:center; padding:16px">
  <div class="glass-card" style="width:100%; max-width:410px; text-align:center; padding:32px 28px">
    <div class="brand-logo" style="margin:0 auto 14px; width:58px; height:58px; border-radius:18px">
      <svg width="32" height="32" viewBox="0 0 24 24" fill="none"><path d="M12 2L4 5.5V11.5C4 16.8 7.4 21.6 12 23C16.6 21.6 20 16.8 20 11.5V5.5L12 2Z" stroke="#04111E" stroke-width="2.1" fill="#E0F2FE" fill-opacity="0.25"/><path d="M13 7L8.5 13H12L11 17L15.5 11H12L13 7Z" fill="#04111E"/></svg>
    </div>
    <h2 class="brand-font" style="margin:0 0 4px; font-size:22px; letter-spacing:0.4px">Glory VPN Panel</h2>
    <p style="margin:0 0 22px; font-size:12px; color:var(--muted)">ورود مدیر کل (رمز ادمین) یا نماینده (<code dir="ltr">username:password</code>)</p>
    <div class="form-group">
      <input type="password" id="passInput" placeholder="رمز عبور یا نام‌کاربری:رمز نماینده..." onkeyup="if(event.key==='Enter') login()">
    </div>
    <button type="button" class="btn" style="width:100%; justify-content:center; padding:12px; font-size:13.5px" onclick="login()">🚀 ورود به داشبورد</button>
  </div>
</div>

<!-- Main App -->
<div id="app" class="layout hidden">
  <aside class="sidebar" id="sidebar">
    <div>
      <div class="brand-box">
        <div class="brand-logo">
          <svg width="24" height="24" viewBox="0 0 24 24" fill="none"><path d="M12 2L4 5.5V11.5C4 16.8 7.4 21.6 12 23C16.6 21.6 20 16.8 20 11.5V5.5L12 2Z" stroke="#04111E" stroke-width="2.2" fill="#E0F2FE" fill-opacity="0.25"/><path d="M13 7L8.5 13H12L11 17L15.5 11H12L13 7Z" fill="#04111E"/></svg>
        </div>
        <div>
          <strong id="sideBrand" class="brand-font" style="font-size:16px; display:block">Glory VPN</strong>
          <span id="sideRole" style="font-size:11px; color:var(--cyan)">پنل مدیریت کل · v9</span>
        </div>
      </div>

      <nav class="nav-list">
        <div class="nav-group-label">مدیریت اشتراک</div>
        <div class="nav-item active" onclick="switchTab('users', this)">
          <span class="nav-item-main">👥 مدیریت کاربران و حجم</span>
          <span class="nav-count" id="navOnlineBadge">0 آنلاین</span>
        </div>
        <div class="nav-item admin-only" onclick="switchTab('resellers', this)">
          <span class="nav-item-main">🤝 نمایندگان و حسابداری</span>
          <span class="nav-count" id="navResellerBadge">0</span>
        </div>
        <div class="nav-item reseller-only hidden" onclick="switchTab('reseller-brand', this)">
          <span class="nav-item-main">🎨 برند و لینک‌های من</span>
        </div>

        <div class="nav-group-label admin-only">شبکه و اپلیکیشن</div>
        <div class="nav-item admin-only" onclick="switchTab('sources', this)">
          <span class="nav-item-main">🌐 ساب مادر و لیست سرورها</span>
          <span class="nav-count" id="navServerBadge">0</span>
        </div>
        <div class="nav-item admin-only" onclick="switchTab('appmeta', this)">
          <span class="nav-item-main">📱 آپدیت و پیام به اپ</span>
        </div>

        <div class="nav-group-label admin-only">سیستم</div>
        <div class="nav-item admin-only" onclick="switchTab('settings', this)">
          <span class="nav-item-main">⚙️ تنظیمات و بکاپ</span>
        </div>
        <div class="nav-item admin-only" onclick="switchTab('logs', this)">
          <span class="nav-item-main">📜 لاگ تغییرات سیستم</span>
        </div>
      </nav>
    </div>

    <div style="display:flex; flex-direction:column; gap:7px; border-top:1px solid var(--border-soft); padding-top:13px; margin-top:12px">
      <label class="checkbox-item" style="justify-content:center; font-size:11.5px">
        <input type="checkbox" id="autoRefreshToggle" checked onchange="toggleAutoRefresh()"> 🔄 رفرش زنده (۳۰ ثانیه)
      </label>
      <button type="button" class="btn btn-glass" style="justify-content:center" onclick="toggleTheme()">🌓 تغییر تم تاریک / روشن</button>
      <button type="button" class="btn btn-danger" style="justify-content:center" onclick="logout()">🚪 خروج از حساب</button>
    </div>
  </aside>

  <main class="main">
    <div class="topbar">
      <div style="display:flex; align-items:center; gap:10px">
        <button type="button" class="btn btn-glass mobile-menu-btn" onclick="event.stopPropagation(); document.getElementById('sidebar').classList.toggle('open')">☰ منو</button>
        <div>
          <h2 id="pageTitle" style="margin:0; font-size:19px">مدیریت کاربران، حجم و دستگاه‌های آنلاین</h2>
          <span id="pageSubtitle" style="font-size:11.5px; color:var(--muted)">مدیریت یکپارچه اشتراک، محدودیت دستگاه همزمان، قطع از راه دور، سرور اختصاصی و آپدیت اپ</span>
        </div>
      </div>
      <div style="display:flex; gap:8px; flex-wrap:wrap">
        <button type="button" class="btn btn-success admin-only" onclick="refreshSources()">🔄 آپدیت ساب مادر</button>
        <button type="button" class="btn btn-glass" onclick="openUserModal('', true)">📦 ساخت گروهی</button>
        <button type="button" class="btn" onclick="openUserModal()">➕ کاربر جدید</button>
      </div>
    </div>

    <!-- Stats Cards -->
    <div class="stats">
      <div class="stat-card">
        <h4>کل کاربران / فعال</h4>
        <div class="val" id="statUsers">0 / 0</div>
        <div class="sub" id="statWaitingSub">۰ اکانت منتظر اتصال</div>
      </div>
      <div class="stat-card">
        <h4>کاربران آنلاین همین الان</h4>
        <div class="val" id="statOnline" style="color:var(--emerald)">0</div>
        <div class="sub" id="statOnlineDevices">۰ دستگاه متصل</div>
      </div>
      <div class="stat-card">
        <h4>در حال انقضا / اتمام حجم</h4>
        <div class="val" id="statNearExp" style="color:var(--amber)">0</div>
        <div class="sub">نیازمند پیگیری تمدید</div>
      </div>
      <div class="stat-card">
        <h4>مجموع فروش ثبت‌شده</h4>
        <div class="val" id="statRevenue" style="color:var(--cyan)">0 تومان</div>
        <div class="sub" id="statFourthSub">بر اساس پلن‌ها</div>
      </div>
    </div>

    <!-- TAB: USERS -->
    <div id="tab-users" class="glass-card">
      <div class="filter-pills">
        <div class="pill active" onclick="setFilter('all', this)">همه (<span id="cnt-all">0</span>)</div>
        <div class="pill" onclick="setFilter('online', this)">🟢 آنلاین الان (<span id="cnt-online">0</span>)</div>
        <div class="pill" onclick="setFilter('active', this)">✅ فعال (<span id="cnt-active">0</span>)</div>
        <div class="pill" onclick="setFilter('waiting', this)">⏳ منتظر اتصال (<span id="cnt-waiting">0</span>)</div>
        <div class="pill" onclick="setFilter('near', this)">🟡 در حال انقضا (<span id="cnt-near">0</span>)</div>
        <div class="pill" onclick="setFilter('expired', this)">🔴 منقضی / تمام‌شده (<span id="cnt-expired">0</span>)</div>
      </div>

      <div class="grid-2" style="margin-bottom:14px">
        <input type="text" id="searchInput" placeholder="🔍 جستجوی نام، یوزرنیم، آی‌پی، تماس یا نماینده..." oninput="renderUsers()">
        <select id="sortSelect" onchange="renderUsers()">
          <option value="newest">مرتب‌سازی: جدیدترین‌ها</option>
          <option value="online">ابتدا کاربران آنلاین</option>
          <option value="expiring">نزدیک‌ترین زمان انقضا</option>
          <option value="usage">بیشترین مصرف حجم</option>
        </select>
      </div>

      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th style="width:30px"><input type="checkbox" id="selectAllBox" onchange="toggleSelectAll(this.checked)"></th>
              <th>مشتری / حساب اپلیکیشن</th>
              <th>وضعیت</th>
              <th>حجم مصرفی</th>
              <th>اعتبار زمانی</th>
              <th>آنلاین / دستگاه و IP</th>
              <th>اقدام سریع</th>
            </tr>
          </thead>
          <tbody id="usersTable"></tbody>
        </table>
      </div>
    </div>

    <!-- TAB: SOURCES & NODE CATALOG -->
    <div id="tab-sources" class="glass-card hidden">
      <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:14px; flex-wrap:wrap; gap:10px">
        <div>
          <h3 style="margin:0">🔗 ساب‌لینک‌های مادر و اولویت‌بندی</h3>
          <span style="font-size:12px; color:var(--muted)">ساب مادر را وارد و ذخیره کنید تا همه سرورها شناسایی شده و در ساخت/ویرایش کاربر هم نمایش داده شوند.</span>
        </div>
        <button type="button" class="btn btn-sm" onclick="addSourceRow()">➕ افزودن پکیج</button>
      </div>
      <div id="sourcesList"></div>
      <button type="button" class="btn btn-success" style="margin-top:10px" onclick="saveSources()">💾 ذخیره و استخراج سرورها</button>

      <hr style="border-color:var(--border-soft); margin:22px 0">

      <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:14px; flex-wrap:wrap; gap:10px">
        <div>
          <h3 style="margin:0">🎛 سرورهای شناسایی‌شده (پیش‌فرض عمومی)</h3>
          <span style="font-size:12px; color:var(--muted)">ترتیب و وضعیت پیش‌فرض سرورها برای کاربرانی که حالت «همه سرورها» دارند.</span>
        </div>
        <div style="display:flex; gap:6px; flex-wrap:wrap">
          <button type="button" class="btn btn-sm btn-glass" onclick="toggleAllNodes(true)">✅ انتخاب همه</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="toggleAllNodes(false)">⬜ لغو همه</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="refreshSources()">🔍 استخراج مجدد</button>
        </div>
      </div>

      <div id="nodeCatalogList"></div>
      <button type="button" class="btn btn-success" style="margin-top:12px" onclick="saveNodeCatalog()">💾 ذخیره ترتیب و انتخاب عمومی</button>
    </div>

    <!-- TAB: APP UPDATES & ONE-TIME BROADCAST MESSAGES -->
    <div id="tab-appmeta" class="glass-card hidden">
      <h3 style="margin-top:0">⬇️ انتشار آپدیت درون‌برنامه‌ای (Android & Windows)</h3>
      <p style="font-size:12px; color:var(--muted); margin-top:-6px">شماره نسخه، کد نسخه (<code dir="ltr">VersionCode</code>) و لینک مستقیم <code dir="ltr">https://</code> فایل APK یا Setup.exe را ثبت کنید تا اپلیکیشن هشدار آپدیت نمایش دهد و مستقیم بدون نیاز به حذف نسخه قبلی دانلود و نصب کند.</p>

      <div class="grid-2">
        <div style="background:var(--card-elev); border:1px solid var(--border); border-radius:16px; padding:16px">
          <h4 style="margin:0 0 12px; color:var(--emerald)">🤖 نسخه اندروید (Android APK)</h4>
          <div class="grid-2">
            <div class="form-group"><label>نام نسخه (مثلاً 2.2.0)</label><input type="text" id="updAndroidVer" dir="ltr" placeholder="2.2.0"></div>
            <div class="form-group"><label>کد نسخه عددی (VersionCode)</label><input type="number" id="updAndroidCode" min="0" placeholder="4"></div>
          </div>
          <div class="form-group">
            <label>لینک مستقیم فایل APK (از GitHub Release با https://)</label>
            <input type="text" id="updAndroidUrl" dir="ltr" placeholder="https://github.com/user/repo/releases/download/v2.2.0/GloryVPN.apk">
          </div>
          <div class="form-group"><label>تغییرات این نسخه (Changelog)</label><textarea id="updAndroidLog" rows="3" placeholder="• مدیریت دستگاه‌های آنلاین و قطع از راه دور&#10;• افزودن لینک پشتیبانی و تمدید مستقیم"></textarea></div>
          <label class="checkbox-item"><input type="checkbox" id="updAndroidForce"> ⚠️ آپدیت اجباری (کاربر نتواند ببندد)</label>
        </div>

        <div style="background:var(--card-elev); border:1px solid var(--border); border-radius:16px; padding:16px">
          <h4 style="margin:0 0 12px; color:var(--cyan)">🖥 نسخه ویندوز (Windows x64)</h4>
          <div class="grid-2">
            <div class="form-group"><label>نام نسخه (مثلاً 2.2.0)</label><input type="text" id="updWinVer" dir="ltr" placeholder="2.2.0"></div>
            <div class="form-group"><label>کد نسخه عددی</label><input type="number" id="updWinCode" min="0" placeholder="4"></div>
          </div>
          <div class="form-group">
            <label>لینک مستقیم فایل Setup.exe یا ZIP (با https://)</label>
            <input type="text" id="updWinUrl" dir="ltr" placeholder="https://github.com/user/repo/releases/download/v2.2.0/GloryVPN-Setup.exe">
          </div>
          <div class="form-group"><label>تغییرات این نسخه (Changelog)</label><textarea id="updWinLog" rows="3" placeholder="• بازطراحی کامل هسته اتصال ویندوز (System Proxy + TUN)&#10;• مدیریت دستگاه‌های آنلاین و قطع از راه دور"></textarea></div>
          <label class="checkbox-item"><input type="checkbox" id="updWinForce"> ⚠️ آپدیت اجباری</label>
        </div>
      </div>

      <button type="button" class="btn btn-success" style="margin-top:14px" onclick="saveAppUpdates()">💾 ذخیره تنظیمات آپدیت اپ‌ها</button>

      <hr style="border-color:var(--border-soft); margin:24px 0">

      <h3 style="margin-top:0">📢 ارسال پیام همگانی یک‌بارمصرف + نوتیفیکیشن به کاربران</h3>
      <p style="font-size:12px; color:var(--muted); margin-top:-6px">هر پیامی که منتشر کنید، یک شناسه یکتا می‌گیرد و برای هر کاربر فقط <strong>یک بار</strong> پس از ورود به برنامه (و در صورت تیک نوتیفیکیشن، به‌صورت اعلان گوشی/ویندوز) نمایش داده می‌شود.</p>

      <div id="activeAnnounceBanner" class="announce-preview hidden" style="margin-bottom:14px">
        <div style="display:flex; justify-content:space-between; align-items:center; gap:10px; flex-wrap:wrap">
          <div>
            <span class="badge badge-cyan">پیام فعال فعلی</span>
            <strong id="activeAnnTitle" style="margin-right:8px"></strong>
            <div id="activeAnnBody" style="font-size:12.5px; color:var(--muted); margin-top:6px; white-space:pre-wrap"></div>
          </div>
          <button type="button" class="btn btn-sm btn-danger" onclick="clearAnnouncement()">🗑 حذف پیام فعال</button>
        </div>
      </div>

      <div class="grid-2">
        <div class="form-group"><label>عنوان پیام</label><input type="text" id="annTitle" placeholder="مثلاً: سرورهای جدید آلمان اضافه شد!"></div>
        <div class="form-group"><label>تنظیمات اعلان</label>
          <label class="checkbox-item" style="margin-top:5px"><input type="checkbox" id="annNotify" checked> 🔔 ارسال نوتیفیکیشن سیستمی روی اندروید و ویندوز</label>
        </div>
      </div>
      <div class="form-group"><label>متن کامل پیام</label><textarea id="annBody" rows="3" placeholder="متن اطلاعیه را اینجا بنویسید..."></textarea></div>
      <div class="grid-2">
        <div class="form-group"><label>متن دکمه داخل پیام (اختیاری)</label><input type="text" id="annActionLabel" placeholder="مثلاً: عضویت در کانال تلگرام"></div>
        <div class="form-group"><label>لینک دکمه (اختیاری — باید https:// باشد)</label><input type="text" id="annActionUrl" dir="ltr" placeholder="https://t.me/your_channel"></div>
      </div>
      <button type="button" class="btn" onclick="publishAnnouncement()">🚀 انتشار پیام جدید برای همه کاربران</button>
    </div>

    <!-- TAB: RESELLERS -->
    <div id="tab-resellers" class="glass-card hidden">
      <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:14px; flex-wrap:wrap; gap:10px">
        <div>
          <h3 style="margin:0">🤝 مدیریت نمایندگان و حسابداری</h3>
          <span style="font-size:12px; color:var(--muted)">محاسبه خودکار بدهی نماینده بر اساس تعداد اکانت × تعرفه همکاری</span>
        </div>
        <button type="button" class="btn" onclick="openResellerModal()">➕ نماینده جدید</button>
      </div>
      <div class="table-wrap">
        <table>
          <thead>
            <tr>
              <th>نام نماینده</th>
              <th>اطلاعات ورود</th>
              <th>تعداد کاربر (سقف)</th>
              <th>وضعیت مالی</th>
              <th>پکیج‌های مجاز</th>
              <th>عملیات</th>
            </tr>
          </thead>
          <tbody id="resellersTable"></tbody>
        </table>
      </div>
    </div>

    <!-- TAB: RESELLER SELF BRAND -->
    <div id="tab-reseller-brand" class="glass-card hidden">
      <h3 style="margin-top:0">🎨 تنظیم برند و لینک‌های اختصاصی مشتریان شما</h3>
      <p style="font-size:12px; color:var(--muted); margin-top:-6px">این لینک‌ها برای مشتریان اختصاصی شما داخل اپلیکیشن اندروید، ویندوز و صفحه وضعیت اشتراک نمایش داده می‌شوند.</p>
      <div class="grid-2">
        <div class="form-group"><label>نام برند شما روی سرورها</label><input type="text" id="resCustomBrand" placeholder="مثلاً: Glory Pro"></div>
        <div class="form-group"><label>آیدی تلگرام پشتیبانی (صفحه وب)</label><input type="text" id="resCustomSupport" dir="ltr" placeholder="@your_support"></div>
      </div>
      <div class="grid-2">
        <div class="form-group"><label>لینک مستقیم پشتیبانی در اپلیکیشن (https://)</label><input type="text" id="resCustomSupportUrl" dir="ltr" placeholder="https://t.me/your_support"></div>
        <div class="form-group"><label>لینک مستقیم تمدید اشتراک در اپلیکیشن (https://)</label><input type="text" id="resCustomRenewUrl" dir="ltr" placeholder="https://t.me/your_shop_bot"></div>
      </div>
      <div class="form-group"><label>پیام بالای صفحه وضعیت مشتریان شما</label><textarea id="resCustomNotice" rows="3"></textarea></div>
      <button type="button" class="btn btn-success" onclick="saveResellerSelfSettings()">💾 ذخیره برند و لینک‌های اختصاصی</button>
    </div>

    <!-- TAB: LOGS -->
    <div id="tab-logs" class="glass-card hidden">
      <h3 style="margin-top:0">📜 لاگ تغییرات اخیر ادمین و نمایندگان</h3>
      <div id="auditLogsBox" style="max-height:460px; overflow-y:auto"></div>
    </div>

    <!-- TAB: ORGANIZED SETTINGS MENU (v9) -->
    <div id="tab-settings" class="glass-card hidden">
      <div style="display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:12px; margin-bottom:18px">
        <div>
          <h3 style="margin:0; font-size:17px">⚙️ تنظیمات سیستم، لینک‌های اپلیکیشن و بکاپ</h3>
          <span style="font-size:12px; color:var(--muted)">بخش مورد نظر را از منوی کناری انتخاب کنید و در پایان دکمه ذخیره را بزنید.</span>
        </div>
        <button type="button" class="btn btn-success" onclick="saveSettings()">💾 ذخیره تمام تنظیمات</button>
      </div>

      <div class="settings-shell">
        <!-- Settings Sub-Menu -->
        <div class="settings-nav" id="settingsSubNav">
          <button type="button" class="settings-nav-btn active" onclick="switchSettingsSection('brand', this)">🏷 برند، پشتیبانی و تمدید</button>
          <button type="button" class="settings-nav-btn" onclick="switchSettingsSection('nodes', this)">🎛 نام‌گذاری و فیلتر سرورها</button>
          <button type="button" class="settings-nav-btn" onclick="switchSettingsSection('security', this)">🛡 امنیت، محدودیت و پاک‌سازی</button>
          <button type="button" class="settings-nav-btn" onclick="switchSettingsSection('telegram', this)">🤖 ربات هشدار تلگرام</button>
          <button type="button" class="settings-nav-btn" onclick="switchSettingsSection('backup', this)">💾 پشتیبان‌گیری و بازیابی</button>
        </div>

        <!-- Settings Content Panels -->
        <div>
          <!-- Section 1: Brand, In-App Support & Renew Links -->
          <div id="set-sec-brand" class="settings-panel">
            <div class="settings-panel-header">
              <div>
                <h3>🏷 هویت برند و لینک‌های مستقیم مشتری</h3>
                <p>لینک‌های پشتیبانی و تمدید اشتراک مستقیماً در منوی اپلیکیشن اندروید، ویندوز و بنر اتمام اشتراک نمایش داده می‌شوند.</p>
              </div>
              <span class="badge badge-cyan">همگام با اپلیکیشن</span>
            </div>

            <div class="settings-subcard">
              <div class="settings-subcard-title">✨ هویت برند</div>
              <div class="grid-2">
                <div class="form-group" style="margin-bottom:0">
                  <label>نام برند پیش‌فرض (در اپ، سرورها و صفحه مشتری)</label>
                  <input type="text" id="setBrand" placeholder="Glory VPN" oninput="updateNamePreview()">
                </div>
                <div class="form-group" style="margin-bottom:0">
                  <label>آیدی یا لینک تلگرام پشتیبانی (جایگزین خودکار)</label>
                  <input type="text" id="setSupportTg" dir="ltr" placeholder="@your_support" oninput="updateLinkBadges()">
                </div>
              </div>
            </div>

            <div class="settings-subcard">
              <div class="settings-subcard-title">🔗 لینک‌های مستقیم داخل اپلیکیشن (Android & Windows)</div>
              <div class="grid-2">
                <div class="form-group" style="margin-bottom:0">
                  <label style="display:flex; justify-content:space-between; align-items:center">
                    <span>💬 لینک مستقیم پشتیبانی (<code>supportUrl</code>)</span>
                    <span id="supportUrlStatus" class="badge badge-cyan" style="font-size:10px">اختیاری</span>
                  </label>
                  <input type="text" id="setSupportUrl" dir="ltr" placeholder="https://t.me/your_support" oninput="updateLinkBadges()">
                  <div class="form-hint">اگر خالی بماند، به‌صورت خودکار از «آیدی تلگرام پشتیبانی» بالا ساخته می‌شود.</div>
                </div>
                <div class="form-group" style="margin-bottom:0">
                  <label style="display:flex; justify-content:space-between; align-items:center">
                    <span>💳 لینک مستقیم تمدید / خرید (<code>renewUrl</code>)</span>
                    <span id="renewUrlStatus" class="badge badge-cyan" style="font-size:10px">اختیاری</span>
                  </label>
                  <input type="text" id="setRenewUrl" dir="ltr" placeholder="https://t.me/your_shop_bot" oninput="updateLinkBadges()">
                  <div class="form-hint">وقتی حجم یا زمان کاربر رو به اتمام باشد، دکمه «تمدید اشتراک» در اپ این لینک را باز می‌کند.</div>
                </div>
              </div>
            </div>

            <div class="settings-subcard" style="margin-bottom:0">
              <div class="settings-subcard-title">📢 اطلاعیه صفحه وضعیت اشتراک (مرورگر)</div>
              <div class="form-group" style="margin-bottom:0">
                <label>متن اطلاعیه ثابت در بالای صفحه وب <code dir="ltr">/sub/:token</code></label>
                <textarea id="setCustomerNotice" rows="3" placeholder="مثلاً: در صورت نیاز به راهنمای نصب، با پشتیبانی در ارتباط باشید."></textarea>
              </div>
            </div>
          </div>

          <!-- Section 2: Server Naming & Filtering -->
          <div id="set-sec-nodes" class="settings-panel hidden">
            <div class="settings-panel-header">
              <div>
                <h3>🎛 نام‌گذاری هوشمند، نود اطلاعات و فیلتر تبلیغات</h3>
                <p>ساختار نمایش نام سرورها در ساب‌لینک و اپلیکیشن را با متغیرهای آماده شخصی‌سازی کنید.</p>
              </div>
            </div>

            <div class="settings-subcard">
              <div class="settings-subcard-title">🏷 الگوی نام‌گذاری سرورها</div>
              <div class="form-group" style="margin-bottom:0">
                <label>قالب نام سرور (روی هر برچسب کلیک کنید تا اضافه شود)</label>
                <input type="text" id="setNameTemplate" dir="ltr" oninput="updateNamePreview()">
                <div class="token-chips">
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setNameTemplate', '{brand}', updateNamePreview)">{brand}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setNameTemplate', '{flag}', updateNamePreview)">{flag}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setNameTemplate', '{country_en}', updateNamePreview)">{country_en}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setNameTemplate', '{country_fa}', updateNamePreview)">{country_fa}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setNameTemplate', '{num}', updateNamePreview)">{num}</button>
                </div>
                <div class="preview-strip">
                  <span style="color:var(--muted)">پیش‌نمایش زنده:</span>
                  <strong id="namePreviewText" style="color:var(--cyan)"></strong>
                </div>
              </div>
            </div>

            <div class="settings-subcard">
              <div class="settings-subcard-title">📌 کانفیگ خالی اطلاعات مشتری (برای کلاینت‌های V2Ray)</div>
              <label class="checkbox-item" style="margin-bottom:10px"><input type="checkbox" id="setShowInfoNode"> نمایش کانفیگ خالی اطلاعات مشتری در لیست ساب‌لینک</label>
              <div class="form-group" style="margin-bottom:0">
                <label>قالب عنوان کانفیگ اطلاعات</label>
                <input type="text" id="setInfoNodeTemplate" oninput="updateInfoPreview()">
                <div class="token-chips">
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setInfoNodeTemplate', '{name}', updateInfoPreview)">{name}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setInfoNodeTemplate', '{expire}', updateInfoPreview)">{expire}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setInfoNodeTemplate', '{days}', updateInfoPreview)">{days}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setInfoNodeTemplate', '{volume}', updateInfoPreview)">{volume}</button>
                  <button type="button" class="token-chip" onclick="insertTemplateToken('setInfoNodeTemplate', '{brand}', updateInfoPreview)">{brand}</button>
                </div>
                <div class="preview-strip">
                  <span style="color:var(--muted)">پیش‌نمایش زنده:</span>
                  <strong id="infoPreviewText" style="color:var(--emerald)"></strong>
                </div>
              </div>
            </div>

            <div class="settings-subcard" style="margin-bottom:0">
              <div class="settings-subcard-title">🧹 فیلتر تبلیغات و آی‌پی تمیز</div>
              <div class="grid-2">
                <div class="form-group">
                  <label>آی‌پی تمیز کلادفلر (اختیاری — جایگزین سرورهای WS/gRPC)</label>
                  <input type="text" id="setCleanIP" dir="ltr" placeholder="مثلاً: 104.16.132.229">
                </div>
                <div class="form-group">
                  <label>کلمات مسدود سفارشی در نام سرورها (با ویرگول جدا کنید)</label>
                  <input type="text" id="setCustomBlockedWords" placeholder="@OldChannel, تست رایگان">
                </div>
              </div>
              <label class="checkbox-item"><input type="checkbox" id="setFilterAds"> حذف خودکار نودهای تبلیغاتی و اطلاع‌رسانی ساب مادر</label>
            </div>
          </div>

          <!-- Section 3: Security, Limits & Cleanup -->
          <div id="set-sec-security" class="settings-panel hidden">
            <div class="settings-panel-header">
              <div>
                <h3>🛡 امنیت ورود، محدودیت آی‌پی و پاک‌سازی خودکار</h3>
                <p>تنظیمات دسترسی پنل مدیریت، کنترل سوءاستفاده از ساب‌لینک و پاک‌سازی اکانت‌های منقضی‌شده.</p>
              </div>
            </div>

            <div class="settings-subcard">
              <div class="settings-subcard-title">🔐 دسترسی پنل مدیریت</div>
              <div class="grid-2">
                <div class="form-group" style="margin-bottom:0">
                  <label>مسیر مخفی پنل (Admin Path)</label>
                  <input type="text" id="setAdminPath" dir="ltr" placeholder="/admin">
                  <div class="form-hint">پس از تغییر، آدرس ورود به پنل بلافاصله به مسیر جدید منتقل می‌شود.</div>
                </div>
                <div class="form-group" style="margin-bottom:0">
                  <label>تغییر رمز عبور مدیر کل (خالی = بدون تغییر)</label>
                  <input type="password" id="setAdminPass" placeholder="رمز جدید را وارد کنید...">
                </div>
              </div>
            </div>

            <div class="settings-subcard" style="margin-bottom:0">
              <div class="settings-subcard-title">🚦 محدودیت‌ها و پاک‌سازی خودکار</div>
              <div class="grid-2">
                <div class="form-group">
                  <label>سقف IP روزانه ساب‌لینک (پیش‌فرض برای کاربران)</label>
                  <input type="number" id="setMaxIPs" min="1" max="50">
                  <div class="form-hint">محدودیت دستگاه همزمان اپلیکیشن به‌صورت مجزا در صفحه هر کاربر تنظیم می‌شود.</div>
                </div>
                <div class="form-group">
                  <label>حذف خودکار کاربران منقضی پس از چند روز (0 = خاموش)</label>
                  <input type="number" id="setAutoCleanup" min="0" max="365">
                  <div class="form-hint">در اجرای Cron روزانه کلادفلر، اکانت‌های قدیمی‌تر از این بازه حذف می‌شوند.</div>
                </div>
              </div>
              <label class="checkbox-item"><input type="checkbox" id="setAutoBan"> مسدودسازی خودکار کاربر در صورت عبور از سقف IP روزانه ساب‌لینک</label>
            </div>
          </div>

          <!-- Section 4: Telegram Bot Alerts -->
          <div id="set-sec-telegram" class="settings-panel hidden">
            <div class="settings-panel-header">
              <div>
                <h3>🤖 ربات هشدار و گزارش تلگرام</h3>
                <p>دریافت اعلان فوری در تلگرام هنگام مسدودسازی خودکار کاربران پرمصرف یا متخلف.</p>
              </div>
            </div>

            <div class="settings-subcard" style="margin-bottom:0">
              <div class="grid-2">
                <div class="form-group">
                  <label>Telegram Bot Token (از @BotFather)</label>
                  <input type="text" id="setTgToken" dir="ltr" placeholder="123456789:AAF...">
                </div>
                <div class="form-group">
                  <label>Admin Chat ID (عددی — از @userinfobot)</label>
                  <input type="text" id="setTgChatId" dir="ltr" placeholder="123456789">
                </div>
              </div>
              <div style="display:flex; align-items:center; gap:10px; flex-wrap:wrap">
                <button type="button" class="btn btn-glass btn-sm" onclick="testTelegram()">📨 ارسال پیام تست به تلگرام</button>
                <span style="font-size:11.5px; color:var(--muted)">حتماً قبل از تست، یک بار ربات را در تلگرام <code dir="ltr">/start</code> کرده باشید.</span>
              </div>
            </div>
          </div>

          <!-- Section 5: Backup & Restore -->
          <div id="set-sec-backup" class="settings-panel hidden">
            <div class="settings-panel-header">
              <div>
                <h3>💾 پشتیبان‌گیری کامل و بازیابی دیتابیس</h3>
                <p>خروجی کامل JSON شامل تمام کاربران، حجم مصرفی، ساب‌لینک‌های مادر، نمایندگان، تنظیمات و نسخه‌های آپدیت.</p>
              </div>
            </div>

            <div class="grid-2">
              <div class="settings-subcard" style="margin-bottom:0">
                <div class="settings-subcard-title">⬇️ دانلود فایل بکاپ</div>
                <p style="font-size:12px; color:var(--muted); margin:0 0 12px; line-height:1.7">یک فایل JSON امن از تمام اطلاعات فعلی پنل روی دستگاه شما ذخیره می‌شود.</p>
                <button type="button" class="btn" onclick="downloadBackup()">⬇️ دانلود بکاپ کامل (.json)</button>
              </div>
              <div class="settings-subcard" style="margin-bottom:0">
                <div class="settings-subcard-title">⬆️ بازگردانی فایل بکاپ</div>
                <p style="font-size:12px; color:var(--muted); margin:0 0 12px; line-height:1.7">فایل بکاپ قبلی را انتخاب کنید تا کاربران، تنظیمات و ساب‌های مادر بازیابی شوند.</p>
                <label class="btn btn-glass" style="cursor:pointer">⬆️ انتخاب و بازگردانی فایل JSON<input type="file" accept=".json" style="display:none" onchange="restoreBackup(event)"></label>
              </div>
            </div>
          </div>

          <div class="settings-footer-bar">
            <span style="font-size:11.5px; color:var(--muted)">💡 تغییر در هر یک از بخش‌های بالا با زدن دکمه ذخیره یک‌جا ثبت می‌شود.</span>
            <button type="button" class="btn btn-success" onclick="saveSettings()">💾 ذخیره تمام تنظیمات</button>
          </div>
        </div>
      </div>
    </div>
  </main>
</div>

<!-- Bulk Action Bar -->
<div id="bulkBar" class="bulk-bar hidden">
  <strong id="bulkCountText">0 کاربر انتخاب شد</strong>
  <button type="button" class="btn btn-sm btn-success" onclick="runBulkAction('renew30')">🔄 +۳۰ روز</button>
  <button type="button" class="btn btn-sm btn-glass" onclick="runBulkAction('resetUsage')">📊 ریست حجم</button>
  <button type="button" class="btn btn-sm btn-glass" onclick="runBulkAction('kickOnline')">⚡ قطع آنلاین‌ها</button>
  <button type="button" class="btn btn-sm btn-warning" onclick="runBulkAction('ban')">⛔ مسدود</button>
  <button type="button" class="btn btn-sm btn-glass" onclick="runBulkAction('unban')">✅ رفع مسدودی</button>
  <button type="button" class="btn btn-sm btn-danger" onclick="runBulkAction('delete')">🗑 حذف</button>
</div>

<!-- Create / Edit User Modal (With Volume + Device Limit + Per-User Server Picker) -->
<div id="userModal" class="modal">
  <div class="modal-box">
    <h3 style="margin-top:0" id="modalTitle">ساخت اشتراک جدید</h3>
    <input type="hidden" id="uToken">

    <div class="grid-2">
      <div class="form-group"><label>نام مشتری (نمایشی در اپ)</label><input type="text" id="uName" placeholder="مثلاً: علی محمدی"></div>
      <div class="form-group" id="bulkCountGroup" style="display:none"><label>تعداد اکانت (۲ تا ۵۰)</label><input type="number" id="uBulkCount" min="2" max="50" value="5"></div>
      <div class="form-group" id="contactGroup"><label>آیدی تلگرام یا موبایل (اختیاری)</label><input type="text" id="uContact" dir="ltr" placeholder="@username یا 0912..."></div>
    </div>

    <div class="grid-2">
      <div class="form-group"><label>نام کاربری اپلیکیشن (خالی = خودکار)</label><input type="text" id="uUsername" dir="ltr" placeholder="مثلاً: ali12"></div>
      <div class="form-group"><label>رمز عبور اپلیکیشن (خالی = خودکار)</label><input type="text" id="uPassword" dir="ltr" placeholder="مثلاً: 123456"></div>
    </div>

    <div class="grid-3">
      <div class="form-group">
        <label>حجم کل اشتراک (GB — 0=نامحدود)</label>
        <input type="number" id="uTotalGB" min="0" step="0.5" value="0" placeholder="0 = نامحدود">
        <div style="display:flex; gap:4px; margin-top:5px; flex-wrap:wrap">
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uTotalGB').value=0">∞</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uTotalGB').value=30">30G</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uTotalGB').value=50">50G</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uTotalGB').value=100">100G</button>
        </div>
      </div>
      <div class="form-group">
        <label>محدودیت دستگاه همزمان (0=نامحدود)</label>
        <input type="number" id="uMaxDevices" min="0" max="50" value="0" placeholder="مثلاً: 2">
        <div style="display:flex; gap:4px; margin-top:5px; flex-wrap:wrap">
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uMaxDevices').value=0">∞</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uMaxDevices').value=1">1</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uMaxDevices').value=2">2</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uMaxDevices').value=3">3</button>
        </div>
      </div>
      <div class="form-group" id="usedGbGroup">
        <label>مصرف فعلی (GB)</label>
        <input type="number" id="uUsedGB" min="0" step="0.01" value="0">
        <button type="button" class="btn btn-sm btn-glass" style="margin-top:5px" onclick="document.getElementById('uUsedGB').value=0">صفر کردن</button>
      </div>
    </div>

    <div class="grid-2">
      <div class="form-group"><label>قیمت فروش اشتراک (تومان)</label><input type="number" id="uPrice" min="0" step="1000" placeholder="150000"></div>
      <div class="form-group">
        <label>نحوه محاسبه زمان</label>
        <select id="uActivationMode" onchange="toggleActivationMode()">
          <option value="now">شروع اعتبار از همین لحظه</option>
          <option value="first_use">⏳ شروع اعتبار از اولین اتصال</option>
        </select>
      </div>
    </div>

    <div class="form-group" id="expireDateBox">
      <label>تاریخ و ساعت دقیق انقضا</label>
      <input type="datetime-local" id="uExpire">
      <div style="display:flex; gap:6px; margin-top:6px; flex-wrap:wrap">
        <button type="button" class="btn btn-sm btn-glass" onclick="addTime(2)">+۲ ساعت تست</button>
        <button type="button" class="btn btn-sm btn-glass" onclick="addTime(24*7)">+۷ روز</button>
        <button type="button" class="btn btn-sm btn-glass" onclick="addTime(24*30)">+۳۰ روز</button>
        <button type="button" class="btn btn-sm btn-glass" onclick="addTime(24*90)">+۳ ماه</button>
      </div>
    </div>

    <div class="form-group hidden" id="durationHoursBox">
      <label>مدت اعتبار پس از اولین اتصال (ساعت)</label>
      <input type="number" id="uDurationHours" min="1" value="720">
      <div style="display:flex; gap:6px; margin-top:6px">
        <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uDurationHours').value=2">۲ ساعت</button>
        <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uDurationHours').value=720">۳۰ روز (720h)</button>
        <button type="button" class="btn btn-sm btn-glass" onclick="document.getElementById('uDurationHours').value=2160">۹۰ روز (2160h)</button>
      </div>
    </div>

    <div class="grid-2">
      <div class="form-group"><label>سقف IP روزانه ساب‌لینک (خالی=پیش‌فرض)</label><input type="number" id="uMaxIPs" min="1" placeholder="پیش‌فرض"></div>
      <div class="form-group"><label>وضعیت</label><select id="uActive"><option value="true">✅ فعال</option><option value="false">⛔ مسدود</option></select></div>
    </div>

    <div class="form-group"><label>پکیج‌های مجاز (ساب‌لینک مادر)</label><div id="uGroups" class="checkbox-group"></div></div>

    <!-- Per-User Server Picker -->
    <div class="server-picker-box">
      <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; flex-wrap:wrap">
        <div>
          <strong style="font-size:13px">🎛 سرورهای اختصاصی این کاربر</strong>
          <span id="uSrvCountBadge" class="badge badge-cyan" style="margin-right:6px">همه سرورها</span>
        </div>
        <div class="seg-tabs">
          <button type="button" class="seg-btn active" id="srvModeAllBtn" onclick="setUserServerMode('all')">همه سرورها</button>
          <button type="button" class="seg-btn" id="srvModeCustomBtn" onclick="setUserServerMode('custom')">انتخاب دستی</button>
        </div>
      </div>

      <div id="uServerPickerWrap" class="hidden" style="margin-top:10px">
        <div style="display:flex; gap:6px; flex-wrap:wrap; align-items:center">
          <input type="text" id="uServerSearch" placeholder="🔍 فیلتر سرورها (کشور، پکیج، نام)..." style="flex:1; min-width:160px; margin-top:0" oninput="renderUserServerPicker()">
          <button type="button" class="btn btn-sm btn-glass" onclick="selectAllUserServers(true)">✅ همه</button>
          <button type="button" class="btn btn-sm btn-glass" onclick="selectAllUserServers(false)">⬜ هیچ‌کدام</button>
        </div>
        <div id="uServerPickerList" class="server-grid"></div>
      </div>
    </div>

    <div class="form-group"><label>یادداشت (اختیاری)</label><input type="text" id="uNote"></div>

    <div style="display:flex; gap:8px; justify-content:flex-end">
      <button type="button" class="btn btn-glass" onclick="closeModal('userModal')">انصراف</button>
      <button type="button" class="btn btn-success" onclick="saveUser()">💾 ذخیره کاربر</button>
    </div>
  </div>
</div>

<!-- Bulk Result Modal -->
<div id="bulkResultModal" class="modal" onclick="closeModal('bulkResultModal')">
  <div class="modal-box" onclick="event.stopPropagation()">
    <h3 style="margin-top:0">📦 لیست اشتراک‌های ساخته‌شده</h3>
    <textarea id="bulkResultText" rows="10" dir="ltr" readonly></textarea>
    <button type="button" class="btn" style="width:100%; justify-content:center; margin-top:10px" onclick="navigator.clipboard.writeText(document.getElementById('bulkResultText').value); showToast('تمام مشخصات کپی شدند!', 'success')">📋 کپی یک‌جا</button>
  </div>
</div>

<!-- Reseller Modal -->
<div id="resellerModal" class="modal">
  <div class="modal-box">
    <h3 style="margin-top:0" id="resModalTitle">افزودن نماینده جدید</h3>
    <input type="hidden" id="rId">
    <div class="grid-2">
      <div class="form-group"><label>نام نماینده</label><input type="text" id="rName"></div>
      <div class="form-group"><label>نام کاربری ورود</label><input type="text" id="rUser" dir="ltr"></div>
    </div>
    <div class="grid-2">
      <div class="form-group"><label>رمز عبور</label><input type="text" id="rPass" dir="ltr"></div>
      <div class="form-group"><label>سقف کاربر (0=نامحدود)</label><input type="number" id="rMaxUsers" min="0" value="50"></div>
    </div>
    <div class="grid-2">
      <div class="form-group"><label>تعرفه همکاری هر اکانت (تومان)</label><input type="number" id="rUnitPrice" min="0" step="1000" value="80000"></div>
      <div class="form-group"><label>مبلغ تسویه‌شده (تومان)</label><input type="number" id="rPaidAmount" min="0" step="1000" value="0"></div>
    </div>
    <div class="form-group"><label>پکیج‌های مجاز</label><div id="rGroups" class="checkbox-group"></div></div>
    <div class="grid-2">
      <div class="form-group"><label>وضعیت</label><select id="rActive"><option value="true">✅ فعال</option><option value="false">⛔ غیرفعال</option></select></div>
      <div class="form-group"><label>یادداشت / شماره تماس</label><input type="text" id="rNote"></div>
    </div>
    <div style="display:flex; gap:8px; justify-content:flex-end">
      <button type="button" class="btn btn-glass" onclick="closeModal('resellerModal')">انصراف</button>
      <button type="button" class="btn btn-success" onclick="saveReseller()">ذخیره نماینده</button>
    </div>
  </div>
</div>

<!-- Online Devices & IP History Modal -->
<div id="logModal" class="modal" onclick="closeModal('logModal')">
  <div class="modal-box" onclick="event.stopPropagation()">
    <div style="display:flex; justify-content:space-between; align-items:center; gap:8px; margin-bottom:12px">
      <h3 id="logTitle" style="margin:0">دستگاه‌های آنلاین و تاریخچه IP</h3>
      <button type="button" id="kickAllDevicesBtn" class="btn btn-sm btn-danger" onclick="kickUserDevices()">⚡ قطع همه دستگاه‌ها</button>
    </div>
    <div id="logContent" style="font-size:12.5px"></div>
    <button type="button" class="btn btn-glass" style="width:100%; justify-content:center; margin-top:14px" onclick="closeModal('logModal')">بستن</button>
  </div>
</div>

<!-- QR Modal -->
<div id="qrModal" class="modal" onclick="closeModal('qrModal')">
  <div class="modal-box" style="text-align:center; max-width:440px" onclick="event.stopPropagation()">
    <h3 id="qrTitle" style="margin-top:0">لینک اشتراک</h3>
    <div id="qrcode" style="background:#fff; padding:14px; display:inline-block; border-radius:16px; margin:10px 0"></div>
    <input type="text" id="qrUrl" readonly dir="ltr" style="margin-bottom:10px">
    <button type="button" class="btn" style="width:100%; justify-content:center" onclick="navigator.clipboard.writeText(document.getElementById('qrUrl').value); showToast('لینک اشتراک کپی شد!', 'success')">📋 کپی لینک اشتراک / ورود به اپ</button>
  </div>
</div>

<script>
let state = { role: 'admin', profile: {}, users: {}, presence: {}, sources: [], nodeCatalog: [], resellers: {}, auditLogs: [], appUpdates: {}, announcement: null, settings: {} };
let tokenPass = localStorage.getItem('admin_pass') || '';
let currentFilter = 'all';
let selectedTokens = new Set();
let autoRefreshTimer = null;
let userServerMode = 'all';
let selectedUserNodeFps = new Set();
let activeLogToken = '';

const TAB_META = {
  users: ['مدیریت کاربران، حجم و دستگاه‌های آنلاین', 'مدیریت یکپارچه اشتراک، محدودیت دستگاه همزمان، قطع از راه دور، سرور اختصاصی و تمدید'],
  sources: ['ساب‌لینک‌های مادر و کاتالوگ سرورها', 'مدیریت منابع مادر، اولویت‌بندی، استخراج خودکار نودها و ترتیب نمایش عمومی'],
  appmeta: ['آپدیت درون‌برنامه‌ای و پیام همگانی', 'انتشار نسخه جدید اندروید و ویندوز (دانلود مستقیم) و ارسال اطلاعیه یک‌بارمصرف با نوتیفیکیشن'],
  resellers: ['مدیریت نمایندگان و حسابداری', 'تعریف نماینده، پکیج‌های مجاز، سقف کاربر و محاسبه خودکار بدهی'],
  'reseller-brand': ['برند و لینک‌های اختصاصی من', 'شخصی‌سازی نام برند، لینک پشتیبانی و لینک تمدید برای مشتریان شما'],
  logs: ['لاگ تغییرات سیستم', 'تاریخچه عملیات ادمین و نمایندگان بر روی اشتراک‌ها و تنظیمات'],
  settings: ['تنظیمات سیستم و بکاپ', 'مدیریت دسته‌بندی‌شده برند، لینک‌های اپلیکیشن، نام‌گذاری سرورها، امنیت، تلگرام و بکاپ']
};

if (localStorage.getItem('theme') === 'light') document.body.classList.add('light');
if (tokenPass) loadData(true);

function esc(s) {
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
}

function fmtBytes(b) {
  const n = Math.max(0, Number(b || 0));
  if (n < 1024) return n + ' B';
  if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
  if (n < 1073741824) return (n / 1048576).toFixed(1) + ' MB';
  return (n / 1073741824).toFixed(2) + ' GB';
}

function showToast(msg, type = 'info') {
  const box = document.getElementById('toastBox');
  const el = document.createElement('div');
  el.className = 'toast ' + type;
  el.innerText = msg;
  box.appendChild(el);
  setTimeout(() => { el.style.opacity = '0'; setTimeout(() => el.remove(), 300); }, 3200);
}

function toggleTheme() {
  document.body.classList.toggle('light');
  localStorage.setItem('theme', document.body.classList.contains('light') ? 'light' : 'dark');
}

function toggleAutoRefresh() {
  clearInterval(autoRefreshTimer);
  if (document.getElementById('autoRefreshToggle').checked) {
    autoRefreshTimer = setInterval(() => {
      const anyModalOpen = document.querySelector('.modal.open');
      if (!document.hidden && !anyModalOpen && tokenPass) loadData(true);
    }, 30000);
  }
}

async function api(url, method = 'GET', body = null, silent = false) {
  const opts = {
    method, cache: 'no-store',
    headers: { 'Authorization': 'Bearer ' + tokenPass, 'Content-Type': 'application/json' }
  };
  if (body) opts.body = JSON.stringify(body);
  const res = await fetch(url + '?_t=' + Date.now(), opts);
  const text = await res.text();
  let data = {};
  try { data = JSON.parse(text); } catch (e) {}
  if (res.status === 401) {
    localStorage.removeItem('admin_pass');
    throw new Error('Unauthorized');
  }
  if (!res.ok) {
    const errMsg = data.error || text.slice(0, 200) || ('HTTP ' + res.status);
    if (!silent) showToast('❌ ' + errMsg, 'error');
    throw new Error(errMsg);
  }
  return data;
}

async function login() {
  tokenPass = document.getElementById('passInput').value.trim();
  if (!tokenPass) return showToast('لطفاً رمز عبور را وارد کنید', 'error');
  localStorage.setItem('admin_pass', tokenPass);
  await loadData();
  toggleAutoRefresh();
}

function logout() {
  localStorage.removeItem('admin_pass');
  location.reload();
}

async function loadData(silent = false) {
  try {
    state = await api('/api/data', 'GET', null, silent);
    document.getElementById('loginBox').classList.add('hidden');
    document.getElementById('app').classList.remove('hidden');

    const isAdmin = state.role === 'admin';
    document.querySelectorAll('.admin-only').forEach(el => isAdmin ? el.classList.remove('hidden') : el.classList.add('hidden'));
    document.querySelectorAll('.reseller-only').forEach(el => !isAdmin ? el.classList.remove('hidden') : el.classList.add('hidden'));

    document.getElementById('sideBrand').innerText = state.settings.brand || 'Glory VPN';
    document.getElementById('sideRole').innerText = isAdmin ? '👑 مدیر کل · نسخه v9' : ('🤝 نماینده: ' + state.profile.name);

    const srvBadge = document.getElementById('navServerBadge');
    if (srvBadge) srvBadge.innerText = String((state.nodeCatalog || []).filter(n => !n.isInfoNode).length);
    const resBadge = document.getElementById('navResellerBadge');
    if (resBadge) resBadge.innerText = String(Object.keys(state.resellers || {}).length);

    if (isAdmin) {
      const s = state.settings;
      document.getElementById('setBrand').value = s.brand || 'Glory VPN';
      document.getElementById('setNameTemplate').value = s.nameTemplate || '{brand} | {flag} {country_en} #{num}';
      document.getElementById('setShowInfoNode').checked = s.showInfoNode !== false;
      document.getElementById('setInfoNodeTemplate').value = s.infoNodeTemplate || '👤 {name} | ⏳ {expire}';
      document.getElementById('setFilterAds').checked = s.filterAds !== false;
      document.getElementById('setCustomBlockedWords').value = s.customBlockedWords || '';
      document.getElementById('setAdminPath').value = s.adminPath || '/admin';
      document.getElementById('setMaxIPs').value = s.maxDailyIPs || 3;
      document.getElementById('setAutoCleanup').value = s.autoCleanupDays || 0;
      document.getElementById('setCleanIP').value = s.cleanIP || '';
      document.getElementById('setAutoBan').checked = s.autoBan !== false;
      document.getElementById('setSupportUrl').value = s.supportUrl || '';
      document.getElementById('setRenewUrl').value = s.renewUrl || '';
      document.getElementById('setSupportTg').value = s.supportTg || '';
      document.getElementById('setCustomerNotice').value = s.customerNotice || '';
      document.getElementById('setTgToken').value = s.tgToken || '';
      document.getElementById('setTgChatId').value = s.tgChatId || '';
      updateNamePreview();
      updateInfoPreview();
      updateLinkBadges();
      renderAppMetaForm();
      renderResellers();
      renderSources();
      renderNodeCatalog();
      renderLogs();
    } else {
      document.getElementById('resCustomBrand').value = state.profile.customBrand || '';
      document.getElementById('resCustomSupport').value = state.profile.customSupport || '';
      document.getElementById('resCustomSupportUrl').value = state.profile.customSupportUrl || '';
      document.getElementById('resCustomRenewUrl').value = state.profile.customRenewUrl || '';
      document.getElementById('resCustomNotice').value = state.profile.customNotice || '';
    }
    renderUsers();
  } catch (e) {
    if (e.message === 'Unauthorized') showToast('اطلاعات ورود اشتباه است!', 'error');
  }
}

function switchSettingsSection(sectionKey, btnEl) {
  document.querySelectorAll('#settingsSubNav .settings-nav-btn').forEach(b => b.classList.remove('active'));
  if (btnEl) btnEl.classList.add('active');
  ['brand', 'nodes', 'security', 'telegram', 'backup'].forEach(k => {
    const panel = document.getElementById('set-sec-' + k);
    if (panel) panel.classList.toggle('hidden', k !== sectionKey);
  });
}

function insertTemplateToken(inputId, tokenStr, previewFn) {
  const input = document.getElementById(inputId);
  if (!input) return;
  const start = input.selectionStart != null ? input.selectionStart : input.value.length;
  const end = input.selectionEnd != null ? input.selectionEnd : input.value.length;
  const before = input.value.slice(0, start);
  const after = input.value.slice(end);
  const spacer = before && !before.endsWith(' ') ? ' ' : '';
  input.value = before + spacer + tokenStr + after;
  input.focus();
  if (typeof previewFn === 'function') previewFn();
}

function isClientValidHttpsOrHandle(raw) {
  const v = String(raw || '').trim();
  if (!v) return 'empty';
  if (/^@[a-zA-Z0-9_]{3,64}$/.test(v) || /^t\.me\/[a-zA-Z0-9_+/?=&.-]+$/i.test(v)) return 'ok';
  try {
    const u = new URL(v);
    return (u.protocol === 'https:' && u.hostname.includes('.')) ? 'ok' : 'invalid';
  } catch (e) {
    return 'invalid';
  }
}

function updateLinkBadges() {
  const supInput = document.getElementById('setSupportUrl');
  const tgInput = document.getElementById('setSupportTg');
  const renInput = document.getElementById('setRenewUrl');
  const supBadge = document.getElementById('supportUrlStatus');
  const renBadge = document.getElementById('renewUrlStatus');
  if (!supBadge || !renBadge) return;

  const supState = isClientValidHttpsOrHandle(supInput ? supInput.value : '');
  const tgState = isClientValidHttpsOrHandle(tgInput ? tgInput.value : '');
  if (supState === 'ok') {
    supBadge.className = 'badge badge-green';
    supBadge.innerText = '✓ فعال در اپ';
  } else if (supState === 'invalid') {
    supBadge.className = 'badge badge-red';
    supBadge.innerText = 'لینک نامعتبر';
  } else if (tgState === 'ok') {
    supBadge.className = 'badge badge-cyan';
    supBadge.innerText = 'خودکار از تلگرام';
  } else {
    supBadge.className = 'badge badge-amber';
    supBadge.innerText = 'تنظیم نشده';
  }

  const renState = isClientValidHttpsOrHandle(renInput ? renInput.value : '');
  if (renState === 'ok') {
    renBadge.className = 'badge badge-green';
    renBadge.innerText = '✓ فعال در اپ';
  } else if (renState === 'invalid') {
    renBadge.className = 'badge badge-red';
    renBadge.innerText = 'لینک نامعتبر';
  } else {
    renBadge.className = 'badge badge-amber';
    renBadge.innerText = 'تنظیم نشده';
  }
}

function renderAppMetaForm() {
  const a = (state.appUpdates && state.appUpdates.android) || {};
  const w = (state.appUpdates && state.appUpdates.windows) || {};
  document.getElementById('updAndroidVer').value = a.version || '';
  document.getElementById('updAndroidCode').value = a.versionCode || '';
  document.getElementById('updAndroidUrl').value = a.downloadUrl || '';
  document.getElementById('updAndroidLog').value = a.changelog || '';
  document.getElementById('updAndroidForce').checked = Boolean(a.force);

  document.getElementById('updWinVer').value = w.version || '';
  document.getElementById('updWinCode').value = w.versionCode || '';
  document.getElementById('updWinUrl').value = w.downloadUrl || '';
  document.getElementById('updWinLog').value = w.changelog || '';
  document.getElementById('updWinForce').checked = Boolean(w.force);

  const banner = document.getElementById('activeAnnounceBanner');
  if (state.announcement && state.announcement.id) {
    banner.classList.remove('hidden');
    document.getElementById('activeAnnTitle').innerText = state.announcement.title || '';
    document.getElementById('activeAnnBody').innerText = state.announcement.body || '';
  } else {
    banner.classList.add('hidden');
  }
}

async function saveAppUpdates() {
  await api('/api/app-meta/save', 'POST', {
    appUpdates: {
      android: {
        version: document.getElementById('updAndroidVer').value.trim(),
        versionCode: Number(document.getElementById('updAndroidCode').value || 0),
        downloadUrl: document.getElementById('updAndroidUrl').value.trim(),
        changelog: document.getElementById('updAndroidLog').value.trim(),
        force: document.getElementById('updAndroidForce').checked
      },
      windows: {
        version: document.getElementById('updWinVer').value.trim(),
        versionCode: Number(document.getElementById('updWinCode').value || 0),
        downloadUrl: document.getElementById('updWinUrl').value.trim(),
        changelog: document.getElementById('updWinLog').value.trim(),
        force: document.getElementById('updWinForce').checked
      }
    }
  });
  showToast('✅ تنظیمات آپدیت درون‌برنامه‌ای ذخیره شد', 'success');
  loadData(true);
}

async function publishAnnouncement() {
  const title = document.getElementById('annTitle').value.trim();
  const body = document.getElementById('annBody').value.trim();
  if (!title && !body) return showToast('عنوان یا متن پیام را وارد کنید', 'error');
  await api('/api/app-meta/save', 'POST', {
    announcement: {
      title,
      body,
      actionLabel: document.getElementById('annActionLabel').value.trim(),
      actionUrl: document.getElementById('annActionUrl').value.trim(),
      notify: document.getElementById('annNotify').checked
    }
  });
  document.getElementById('annTitle').value = '';
  document.getElementById('annBody').value = '';
  document.getElementById('annActionLabel').value = '';
  document.getElementById('annActionUrl').value = '';
  showToast('📢 پیام جدید با شناسه یکتا منتشر شد (هر کاربر ۱ بار می‌بیند)', 'success');
  loadData(true);
}

async function clearAnnouncement() {
  if (!confirm('پیام همگانی فعلی حذف شود؟')) return;
  await api('/api/app-meta/save', 'POST', { clearAnnouncement: true });
  showToast('🗑 پیام همگانی حذف شد', 'success');
  loadData(true);
}

function updateNamePreview() {
  const brand = document.getElementById('setBrand').value.trim();
  const tpl = document.getElementById('setNameTemplate').value.trim() || '{brand} | {flag} {country_en} #{num}';
  const preview = tpl
    .replace(/\{brand\}/gi, brand).replace(/\{flag\}/gi, '🇩🇪')
    .replace(/\{country_en\}/gi, 'Germany').replace(/\{country_fa\}/gi, 'آلمان').replace(/\{num\}/gi, '1')
    .replace(/\s*\|\s*\|\s*/g, ' | ').replace(/^\s*\|\s*/, '').replace(/\s*\|\s*$/, '').trim();
  document.getElementById('namePreviewText').innerText = preview;
}

function updateInfoPreview() {
  const brand = document.getElementById('setBrand').value.trim() || 'Glory VPN';
  const tpl = document.getElementById('setInfoNodeTemplate').value.trim() || '👤 {name} | ⏳ {expire}';
  document.getElementById('infoPreviewText').innerText = tpl
    .replace(/\{name\}/gi, 'علی محمدی').replace(/\{expire\}/gi, '1405/10/22')
    .replace(/\{days\}/gi, '28 روز').replace(/\{volume\}/gi, '12.4 GB / 50 GB').replace(/\{brand\}/gi, brand);
  renderNodeCatalog();
}

function switchTab(name, el) {
  document.querySelectorAll('.nav-item').forEach(t => t.classList.remove('active'));
  if (el) el.classList.add('active');
  ['users', 'sources', 'appmeta', 'resellers', 'reseller-brand', 'logs', 'settings'].forEach(id => {
    const node = document.getElementById('tab-' + id);
    if (node) node.classList.add('hidden');
  });
  const target = document.getElementById('tab-' + name);
  if (target) target.classList.remove('hidden');
  const meta = TAB_META[name];
  if (meta) {
    document.getElementById('pageTitle').innerText = meta[0];
    document.getElementById('pageSubtitle').innerText = meta[1];
  }
  document.getElementById('sidebar').classList.remove('open');
}

function setFilter(f, el) {
  currentFilter = f;
  document.querySelectorAll('.pill').forEach(p => p.classList.remove('active'));
  el.classList.add('active');
  renderUsers();
}

function timeAgo(ts) {
  if (!ts) return 'بدون اتصال';
  const diff = Math.floor((Date.now() - ts) / 60000);
  if (diff < 1) return 'همین الان';
  if (diff < 60) return diff + ' دقیقه پیش';
  if (diff < 1440) return Math.floor(diff / 60) + ' ساعت پیش';
  return Math.floor(diff / 1440) + ' روز پیش';
}

function renderUsers() {
  const q = document.getElementById('searchInput').value.toLowerCase().trim();
  const sortBy = document.getElementById('sortSelect').value;
  const tbody = document.getElementById('usersTable');
  tbody.innerHTML = '';

  const now = Date.now();
  const presence = state.presence || {};
  let list = Object.values(state.users || {});
  let cnt = { all: list.length, online: 0, active: 0, waiting: 0, near: 0, expired: 0 };
  let totalRev = 0;
  let totalOnlineDevices = 0;

  list.forEach(u => {
    totalRev += Number(u.price || 0);
    const onlineDevs = presence[u.token] || [];
    if (onlineDevs.length > 0) { cnt.online++; totalOnlineDevices += onlineDevs.length; }
    const isWait = u.activateOnFirstUse && !u.activatedAt;
    const isExp = !isWait && u.expireAt && now > u.expireAt;
    const overQ = Number(u.totalGB || 0) > 0 && Number(u.usedBytes || 0) >= Number(u.totalGB) * 1073741824;
    const isBan = u.active === false;
    if (isBan || isExp || overQ) cnt.expired++;
    else if (isWait) cnt.waiting++;
    else {
      cnt.active++;
      if ((u.expireAt && (u.expireAt - now <= 3 * 86400000)) || (Number(u.totalGB || 0) > 0 && Number(u.usedBytes || 0) >= Number(u.totalGB) * 1073741824 * 0.85)) {
        cnt.near++;
      }
    }
  });

  ['all', 'online', 'active', 'waiting', 'near', 'expired'].forEach(k => document.getElementById('cnt-' + k).innerText = cnt[k]);
  document.getElementById('statUsers').innerText = list.length + ' / ' + cnt.active;
  document.getElementById('statWaitingSub').innerText = cnt.waiting + ' اکانت منتظر اولین اتصال';
  document.getElementById('statOnline').innerText = cnt.online;
  document.getElementById('statOnlineDevices').innerText = totalOnlineDevices + ' دستگاه آنلاین در لحظه';
  const navOnline = document.getElementById('navOnlineBadge');
  if (navOnline) navOnline.innerText = cnt.online + ' آنلاین';
  document.getElementById('statNearExp').innerText = cnt.near;
  document.getElementById('statRevenue').innerText = totalRev.toLocaleString('fa-IR') + ' تومان';
  if (state.role !== 'admin') {
    const debt = Math.max(0, (list.length * Number(state.profile.unitPrice || 0)) - Number(state.profile.paidAmount || 0));
    document.getElementById('statFourthSub').innerText = 'مانده حساب همکاری: ' + debt.toLocaleString('fa-IR') + ' تومان';
  } else {
    document.getElementById('statFourthSub').innerText = Object.keys(state.resellers || {}).length + ' نماینده ثبت‌شده';
  }

  if (sortBy === 'newest') list.sort((a, b) => (b.createdAt || 0) - (a.createdAt || 0));
  else if (sortBy === 'online') list.sort((a, b) => ((presence[b.token] || []).length - (presence[a.token] || []).length) || ((b.createdAt || 0) - (a.createdAt || 0)));
  else if (sortBy === 'expiring') list.sort((a, b) => (a.expireAt || 9e15) - (b.expireAt || 9e15));
  else if (sortBy === 'usage') list.sort((a, b) => Number(b.usedBytes || 0) - Number(a.usedBytes || 0));

  list.forEach(u => {
    const onlineDevs = presence[u.token] || [];
    const isWait = u.activateOnFirstUse && !u.activatedAt;
    const isExp = !isWait && u.expireAt && now > u.expireAt;
    const overQ = Number(u.totalGB || 0) > 0 && Number(u.usedBytes || 0) >= Number(u.totalGB) * 1073741824;
    const isBan = u.active === false;
    const isNear = !isBan && !isExp && !overQ && !isWait && (
      (u.expireAt && (u.expireAt - now <= 3 * 86400000)) ||
      (Number(u.totalGB || 0) > 0 && Number(u.usedBytes || 0) >= Number(u.totalGB) * 1073741824 * 0.85)
    );

    if (currentFilter === 'online' && onlineDevs.length === 0) return;
    if (currentFilter === 'active' && (isBan || isExp || overQ || isWait)) return;
    if (currentFilter === 'waiting' && !isWait) return;
    if (currentFilter === 'near' && !isNear) return;
    if (currentFilter === 'expired' && !isBan && !isExp && !overQ) return;

    const resName = u.resellerId && u.resellerId !== 'admin' && state.resellers[u.resellerId] ? state.resellers[u.resellerId].name : 'مدیر کل';
    const ipMatch = onlineDevs.some(d => (d.ip || '').toLowerCase().includes(q)) || (u.dailyIPs || []).some(ip => ip.toLowerCase().includes(q));
    if (q && !(u.name || '').toLowerCase().includes(q) && !(u.username || '').toLowerCase().includes(q) && !(u.contact || '').toLowerCase().includes(q) && !(u.note || '').toLowerCase().includes(q) && !resName.toLowerCase().includes(q) && !ipMatch) return;

    let badge = '<span class="badge badge-green">● فعال</span>';
    if (isBan) badge = '<span class="badge badge-red">⛔ مسدود</span>';
    else if (overQ) badge = '<span class="badge badge-red">📊 اتمام حجم</span>';
    else if (isExp) badge = '<span class="badge badge-red">⏳ منقضی</span>';
    else if (isWait) badge = '<span class="badge badge-amber">⏳ منتظر اتصال</span>';
    else if (isNear) badge = '<span class="badge badge-amber">⏰ رو به اتمام</span>';

    const totalGB = Number(u.totalGB || 0);
    const usedBytes = Number(u.usedBytes || 0);
    let volCol = '<div class="mono" style="font-size:11.5px">' + fmtBytes(usedBytes) + '</div><div style="font-size:10.5px;color:var(--muted)">نامحدود</div>';
    if (totalGB > 0) {
      const pct = Math.min(100, Math.round((usedBytes / (totalGB * 1073741824)) * 100));
      const vColor = pct >= 95 ? 'var(--crimson)' : (pct >= 80 ? 'var(--amber)' : 'var(--cyan)');
      volCol = '<div class="mono" style="font-size:11.5px">' + fmtBytes(usedBytes) + ' / ' + totalGB + 'G</div><div class="prog-bar"><div class="prog-fill" style="width:' + pct + '%;background:' + vColor + '"></div></div>';
    }

    let timeCol = 'نامحدود';
    if (isWait) {
      timeCol = '<strong>' + Math.round((u.durationHours || 720) / 24) + ' روز</strong> <span style="font-size:11px;color:var(--muted)">از اولین اتصال</span>';
    } else if (u.expireAt) {
      const start = u.activatedAt || u.createdAt || (u.expireAt - 30 * 86400000);
      const pct = Math.min(100, Math.max(0, Math.round(((u.expireAt - now) / Math.max(1, u.expireAt - start)) * 100)));
      const barColor = pct > 30 ? 'var(--emerald)' : (pct > 10 ? 'var(--amber)' : 'var(--crimson)');
      const expStr = new Date(u.expireAt).toLocaleDateString('fa-IR');
      timeCol = '<div>' + expStr + '</div><div class="prog-bar"><div class="prog-fill" style="width:' + pct + '%;background:' + barColor + '"></div></div>';
    }

    const maxDev = Number(u.maxDevices || 0);
    const onlineBadge = onlineDevs.length > 0
      ? '<span class="badge badge-green" style="cursor:pointer" onclick="showLogs(\'' + esc(u.token) + '\')"><span class="pulse-dot"></span> ' + onlineDevs.length + (maxDev > 0 ? '/' + maxDev : '') + ' آنلاین</span>'
      : '<button type="button" class="btn btn-sm btn-glass" onclick="showLogs(\'' + esc(u.token) + '\')">آفلاین' + (maxDev > 0 ? ' (سقف ' + maxDev + ')' : '') + '</button>';
    const latestIp = onlineDevs[0] ? onlineDevs[0].ip : ((u.dailyIPs || [])[0] || '');
    const customSrvBadge = Array.isArray(u.allowedNodeFps) && u.allowedNodeFps.length > 0
      ? ' <span class="badge badge-cyan" style="font-size:10px">🎛 ' + u.allowedNodeFps.length + ' سرور</span>'
      : '';

    const checked = selectedTokens.has(u.token) ? 'checked' : '';
    const appCreds = u.username ? ('<code style="font-size:11px;color:var(--cyan)" dir="ltr">' + esc(u.username) + ':' + esc(u.password || '') + '</code>') : '';

    const tr = document.createElement('tr');
    tr.innerHTML =
      '<td><input type="checkbox" ' + checked + ' onchange="toggleSelectUser(\'' + esc(u.token) + '\', this.checked)"></td>' +
      '<td><strong>' + esc(u.name) + '</strong> <span class="badge badge-purple" style="font-size:10px">' + esc(resName) + '</span>' + customSrvBadge +
        '<div style="font-size:11px;color:var(--muted);margin-top:3px">' + appCreds + (u.contact ? ' | 📞 ' + esc(u.contact) : '') + '</div></td>' +
      '<td>' + badge + '</td>' +
      '<td>' + volCol + '</td>' +
      '<td>' + timeCol + '</td>' +
      '<td>' + onlineBadge +
        '<div style="font-size:10.5px;color:var(--muted);margin-top:4px">' + (latestIp ? '<code dir="ltr">' + esc(latestIp) + '</code> · ' : '') + timeAgo(onlineDevs[0] ? onlineDevs[0].lastSeen : u.lastUpdate) + '</div></td>' +
      '<td style="display:flex; gap:5px; align-items:center">' +
        '<button type="button" class="btn btn-sm" onclick="copySalesMsg(\'' + esc(u.token) + '\')">📋 فروش</button>' +
        '<button type="button" class="btn btn-sm btn-glass" onclick="showQR(\'' + esc(u.token) + '\')">QR</button>' +
        '<div class="dropdown" onclick="event.stopPropagation()">' +
          '<button type="button" class="btn btn-sm btn-glass" onclick="toggleDropdown(\'dd_' + esc(u.token) + '\')">⋮</button>' +
          '<div class="dropdown-menu" id="dd_' + esc(u.token) + '">' +
            '<button type="button" class="dropdown-item" onclick="openUserModal(\'' + esc(u.token) + '\')">✏️ ویرایش و انتخاب سرورها</button>' +
            '<button type="button" class="dropdown-item" onclick="copyAppLink(\'' + esc(u.token) + '\')">📱 کپی لینک ورود به اپ</button>' +
            '<button type="button" class="dropdown-item" onclick="quickRenew(\'' + esc(u.token) + '\')">🔄 تمدید سریع (+۳۰ روز)</button>' +
            '<button type="button" class="dropdown-item" onclick="quickResetUsage(\'' + esc(u.token) + '\')">📊 ریست حجم مصرفی</button>' +
            '<button type="button" class="dropdown-item" onclick="revokeToken(\'' + esc(u.token) + '\')">🔑 تغییر آنی لینک (Revoke)</button>' +
            '<button type="button" class="dropdown-item" onclick="toggleBan(\'' + esc(u.token) + '\')">' + (isBan ? '✅ رفع مسدودی' : '⛔ مسدود کردن') + '</button>' +
            '<button type="button" class="dropdown-item danger" onclick="deleteUser(\'' + esc(u.token) + '\')">🗑 حذف کاربر</button>' +
          '</div>' +
        '</div>' +
      '</td>';
    tbody.appendChild(tr);
  });
  updateBulkBar();
}

function toggleDropdown(id) {
  const el = document.getElementById(id);
  if (!el) return;
  const wasOpen = el.classList.contains('open');
  closeAllDropdowns();
  if (!wasOpen) el.classList.add('open');
}
function closeAllDropdowns() { document.querySelectorAll('.dropdown-menu').forEach(m => m.classList.remove('open')); }

function toggleSelectUser(tok, checked) {
  if (checked) selectedTokens.add(tok); else selectedTokens.delete(tok);
  updateBulkBar();
}
function toggleSelectAll(checked) {
  selectedTokens.clear();
  if (checked) Object.keys(state.users || {}).forEach(t => selectedTokens.add(t));
  renderUsers();
}
function updateBulkBar() {
  const bar = document.getElementById('bulkBar');
  if (selectedTokens.size > 0) {
    bar.classList.remove('hidden');
    document.getElementById('bulkCountText').innerText = selectedTokens.size + ' کاربر انتخاب شد';
  } else bar.classList.add('hidden');
}

async function runBulkAction(action) {
  closeAllDropdowns();
  if (action === 'delete' && !confirm('آیا از حذف ' + selectedTokens.size + ' کاربر مطمئن هستید؟')) return;
  await api('/api/user/bulk-action', 'POST', { tokens: Array.from(selectedTokens), action });
  selectedTokens.clear();
  document.getElementById('selectAllBox').checked = false;
  showToast('✅ عملیات گروهی انجام شد', 'success');
  loadData(true);
}

function copyAppLink(token) {
  closeAllDropdowns();
  navigator.clipboard.writeText(location.origin + '/sub/' + token);
  showToast('📱 لینک اشتراک / ورود به اپ کپی شد!', 'success');
}

function copySalesMsg(token) {
  const u = state.users[token];
  if (!u) return;
  const subUrl = location.origin + '/sub/' + token;
  const brand = state.settings.brand || 'Glory VPN';
  const expText = u.activateOnFirstUse ? (Math.round((u.durationHours || 720) / 24) + ' روز پس از اولین اتصال') : (u.expireAt ? new Date(u.expireAt).toLocaleDateString('fa-IR') : 'نامحدود');
  const volText = Number(u.totalGB || 0) > 0 ? (u.totalGB + ' گیگابایت') : 'نامحدود';
  const devText = Number(u.maxDevices || 0) > 0 ? (u.maxDevices + ' دستگاه همزمان') : 'نامحدود';
  const nl = String.fromCharCode(10);
  const credsLine = u.username ? (nl + '🔑 نام کاربری: ' + u.username + nl + '🔒 رمز عبور: ' + (u.password || '') + nl) : nl;
  const msg = '🚀 اشتراک اختصاصی ' + brand + nl + '👤 مشترک: ' + u.name + nl + '⏳ اعتبار: ' + expText + nl + '📊 حجم: ' + volText + ' | 📱 دستگاه: ' + devText + credsLine + nl + '🔗 لینک اشتراک / ورود خودکار:' + nl + subUrl;
  navigator.clipboard.writeText(msg);
  showToast('📋 پیام فروش کامل کپی شد!', 'success');
}

async function quickRenew(token) {
  closeAllDropdowns();
  await api('/api/user/bulk-action', 'POST', { tokens: [token], action: 'renew30' });
  showToast('🔄 اشتراک ۳۰ روز تمدید شد', 'success');
  loadData(true);
}

async function quickResetUsage(token) {
  closeAllDropdowns();
  await api('/api/user/bulk-action', 'POST', { tokens: [token], action: 'resetUsage' });
  showToast('📊 حجم مصرفی کاربر صفر شد', 'success');
  loadData(true);
}

async function revokeToken(token) {
  closeAllDropdowns();
  if (!confirm('لینک فعلی باطل و لینک جدید ساخته شود؟')) return;
  await api('/api/user/revoke', 'POST', { token });
  showToast('🔑 لینک جدید ساخته شد', 'success');
  loadData(true);
}

function toggleActivationMode() {
  const mode = document.getElementById('uActivationMode').value;
  document.getElementById('expireDateBox').classList.toggle('hidden', mode === 'first_use');
  document.getElementById('durationHoursBox').classList.toggle('hidden', mode !== 'first_use');
}

// Per-User Server Picker Logic
function setUserServerMode(mode) {
  userServerMode = mode;
  document.getElementById('srvModeAllBtn').classList.toggle('active', mode === 'all');
  document.getElementById('srvModeCustomBtn').classList.toggle('active', mode === 'custom');
  document.getElementById('uServerPickerWrap').classList.toggle('hidden', mode !== 'custom');
  updateUserServerBadge();
  if (mode === 'custom') renderUserServerPicker();
}

function getAvailableCatalogServers() {
  return (state.nodeCatalog || []).filter(n => !n.isInfoNode);
}

function updateUserServerBadge() {
  const badge = document.getElementById('uSrvCountBadge');
  const total = getAvailableCatalogServers().length;
  if (userServerMode === 'all') {
    badge.innerText = 'همه سرورها (' + total + ')';
  } else {
    badge.innerText = selectedUserNodeFps.size + ' از ' + total + ' سرور انتخاب شد';
  }
}

function renderUserServerPicker() {
  const box = document.getElementById('uServerPickerList');
  const q = (document.getElementById('uServerSearch').value || '').toLowerCase().trim();
  const servers = getAvailableCatalogServers();

  if (!servers.length) {
    box.innerHTML = '<div style="grid-column:1/-1; color:var(--muted); font-size:12px; padding:10px">هنوز سروری استخراج نشده است. ابتدا در بخش «ساب مادر و لیست سرورها» دکمه استخراج را بزنید.</div>';
    updateUserServerBadge();
    return;
  }

  const filtered = servers.filter(s => {
    if (!q) return true;
    return (s.countryEn || '').toLowerCase().includes(q) ||
      (s.countryFa || '').toLowerCase().includes(q) ||
      (s.rawRemark || '').toLowerCase().includes(q) ||
      (s.sourceName || '').toLowerCase().includes(q);
  });

  box.innerHTML = filtered.map((s) => {
    const isSel = selectedUserNodeFps.has(s.fp);
    return (
      '<label class="srv-pick-item ' + (isSel ? 'selected' : '') + '">' +
        '<input type="checkbox" ' + (isSel ? 'checked' : '') + ' data-fp="' + esc(s.fp) + '" onchange="toggleUserServerFp(this)">' +
        '<div class="srv-meta">' +
          '<div class="srv-title">' + esc(s.flag || '🌐') + ' ' + esc(s.countryFa || s.countryEn || 'سرور') +
            ' <span class="badge badge-purple" style="font-size:9.5px; padding:1px 6px">' + esc(s.sourceName || '') + '</span></div>' +
          '<div class="srv-remark" dir="ltr" title="' + esc(s.rawRemark || '') + '">' + esc(s.rawRemark || 'بدون نام') + '</div>' +
        '</div>' +
      '</label>'
    );
  }).join('');
  updateUserServerBadge();
}

function toggleUserServerFp(checkboxEl) {
  const fp = checkboxEl.dataset.fp;
  if (!fp) return;
  if (checkboxEl.checked) selectedUserNodeFps.add(fp);
  else selectedUserNodeFps.delete(fp);
  checkboxEl.closest('.srv-pick-item').classList.toggle('selected', checkboxEl.checked);
  updateUserServerBadge();
}

function selectAllUserServers(selectAll) {
  selectedUserNodeFps.clear();
  if (selectAll) getAvailableCatalogServers().forEach(s => selectedUserNodeFps.add(s.fp));
  renderUserServerPicker();
}

function openUserModal(token = '', isBulk = false) {
  closeAllDropdowns();
  const u = token
    ? state.users[token]
    : { name: '', username: '', password: '', contact: '', price: 0, totalGB: 0, usedBytes: 0, maxDevices: 0, expireAt: Date.now() + 30 * 86400000, active: true, groups: (state.sources || []).map(s => s.id), allowedNodeFps: null, note: '', maxIPs: '' };

  document.getElementById('modalTitle').innerText = isBulk ? '📦 ساخت گروهی اشتراک' : (token ? '✏️ ویرایش اشتراک و سرورها' : '➕ ساخت اشتراک جدید');
  document.getElementById('uToken').value = token;
  document.getElementById('uName').value = u.name || '';
  document.getElementById('uUsername').value = u.username || '';
  document.getElementById('uPassword').value = u.password || '';
  document.getElementById('uContact').value = u.contact || '';
  document.getElementById('uPrice').value = u.price || 0;
  document.getElementById('uTotalGB').value = u.totalGB || 0;
  document.getElementById('uMaxDevices').value = u.maxDevices || 0;
  document.getElementById('uUsedGB').value = token ? Number((Number(u.usedBytes || 0) / 1073741824).toFixed(3)) : 0;
  document.getElementById('usedGbGroup').style.display = token ? 'block' : 'none';
  document.getElementById('uMaxIPs').value = u.maxIPs || '';
  document.getElementById('uActive').value = String(u.active !== false);
  document.getElementById('uNote').value = u.note || '';

  document.getElementById('bulkCountGroup').style.display = isBulk ? 'block' : 'none';
  document.getElementById('contactGroup').style.display = isBulk ? 'none' : 'block';
  document.getElementById('uBulkCount').value = isBulk ? 5 : 1;

  document.getElementById('uActivationMode').value = u.activateOnFirstUse ? 'first_use' : 'now';
  document.getElementById('uDurationHours').value = u.durationHours || 720;
  toggleActivationMode();

  if (u.expireAt) document.getElementById('uExpire').value = new Date(u.expireAt - (new Date().getTimezoneOffset() * 60000)).toISOString().slice(0, 16);
  else document.getElementById('uExpire').value = '';

  const gBox = document.getElementById('uGroups');
  gBox.innerHTML = '';
  (state.sources || []).forEach(s => {
    const checked = (u.groups || []).includes(s.id) ? 'checked' : '';
    gBox.innerHTML += '<label class="checkbox-item"><input type="checkbox" value="' + esc(s.id) + '" ' + checked + '> ' + esc(s.name) + '</label>';
  });

  document.getElementById('uServerSearch').value = '';
  if (Array.isArray(u.allowedNodeFps) && u.allowedNodeFps.length > 0) {
    selectedUserNodeFps = new Set(u.allowedNodeFps);
    setUserServerMode('custom');
  } else {
    selectedUserNodeFps = new Set(getAvailableCatalogServers().filter(s => s.enabled !== false).map(s => s.fp));
    setUserServerMode('all');
  }

  document.getElementById('userModal').classList.add('open');
}

function addTime(hours) {
  const cur = document.getElementById('uExpire').value ? new Date(document.getElementById('uExpire').value).getTime() : Date.now();
  const base = Math.max(cur, Date.now());
  document.getElementById('uExpire').value = new Date(base + hours * 3600000 - (new Date().getTimezoneOffset() * 60000)).toISOString().slice(0, 16);
}

async function saveUser() {
  const name = document.getElementById('uName').value.trim();
  if (!name) return showToast('نام کاربر را وارد کنید', 'error');
  const tok = document.getElementById('uToken').value || null;
  const expVal = document.getElementById('uExpire').value;
  const groups = Array.from(document.querySelectorAll('#uGroups input:checked')).map(el => el.value);
  const activateOnFirstUse = document.getElementById('uActivationMode').value === 'first_use';

  if (userServerMode === 'custom' && selectedUserNodeFps.size === 0) {
    return showToast('در حالت انتخاب دستی، حداقل یک سرور را تیک بزنید (یا حالت «همه سرورها» را انتخاب کنید).', 'error');
  }

  const payload = {
    token: tok,
    bulkCount: Number(document.getElementById('uBulkCount').value || 1),
    name,
    username: document.getElementById('uUsername').value.trim(),
    password: document.getElementById('uPassword').value.trim(),
    contact: document.getElementById('uContact').value.trim(),
    price: Number(document.getElementById('uPrice').value || 0),
    totalGB: Number(document.getElementById('uTotalGB').value || 0),
    maxDevices: Number(document.getElementById('uMaxDevices').value || 0),
    allowedNodeFps: userServerMode === 'custom' ? Array.from(selectedUserNodeFps) : null,
    activateOnFirstUse,
    durationHours: Number(document.getElementById('uDurationHours').value || 720),
    expireAt: (!activateOnFirstUse && expVal) ? new Date(expVal).getTime() : null,
    maxIPs: document.getElementById('uMaxIPs').value || null,
    active: document.getElementById('uActive').value === 'true',
    groups,
    note: document.getElementById('uNote').value
  };
  if (tok) {
    payload.usedBytes = Math.max(0, Math.round(Number(document.getElementById('uUsedGB').value || 0) * 1073741824));
  }

  const res = await api('/api/user/save', 'POST', payload);
  closeModal('userModal');
  showToast('✅ اشتراک با موفقیت ذخیره شد', 'success');

  if (res.createdTokens && res.createdTokens.length > 1) {
    const nl = String.fromCharCode(10);
    document.getElementById('bulkResultText').value = res.createdTokens.map(x => x.name + ' (' + x.username + ':' + x.password + ') -> ' + location.origin + '/sub/' + x.token).join(nl);
    document.getElementById('bulkResultModal').classList.add('open');
  }
  loadData(true);
}

async function toggleBan(token) {
  closeAllDropdowns();
  const u = state.users[token];
  if (!u) return;
  const action = u.active === false ? 'unban' : 'ban';
  await api('/api/user/bulk-action', 'POST', { tokens: [token], action });
  showToast(action === 'unban' ? '✅ دسترسی کاربر وصل شد' : '⛔ دسترسی کاربر قطع شد', 'success');
  loadData(true);
}

async function deleteUser(token) {
  closeAllDropdowns();
  if (!confirm('این کاربر حذف شود؟')) return;
  await api('/api/user/bulk-action', 'POST', { tokens: [token], action: 'delete' });
  selectedTokens.delete(token);
  showToast('🗑 کاربر حذف شد', 'success');
  loadData(true);
}

function renderResellers() {
  const tbody = document.getElementById('resellersTable');
  tbody.innerHTML = '';
  const allUsers = Object.values(state.users || {});

  Object.values(state.resellers || {}).forEach(r => {
    const count = allUsers.filter(u => u.resellerId === r.id).length;
    const debt = Math.max(0, count * Number(r.unitPrice || 0) - Number(r.paidAmount || 0));
    const gNames = (r.groups || []).map(gid => {
      const s = (state.sources || []).find(x => x.id === gid);
      return s ? s.name : '';
    }).filter(Boolean).join('، ') || 'بدون پکیج';

    const tr = document.createElement('tr');
    tr.innerHTML =
      '<td><strong>' + esc(r.name) + '</strong> ' + (r.active === false ? '<span class="badge badge-red">مسدود</span>' : '') + '<div style="font-size:11px;color:var(--muted)">' + esc(r.note || '') + '</div></td>' +
      '<td><code dir="ltr">' + esc(r.username) + ':' + esc(r.password) + '</code></td>' +
      '<td>' + count + ' / ' + (r.maxUsers || '∞') + '</td>' +
      '<td><div>بدهی: <strong style="color:' + (debt > 0 ? '#F87171' : '#34D399') + '">' + debt.toLocaleString('fa-IR') + ' تومان</strong></div><small style="color:var(--muted)">تعرفه: ' + Number(r.unitPrice || 0).toLocaleString('fa-IR') + ' | تسویه: ' + Number(r.paidAmount || 0).toLocaleString('fa-IR') + '</small></td>' +
      '<td>' + esc(gNames) + '</td>' +
      '<td style="display:flex; gap:5px"><button type="button" class="btn btn-sm btn-glass" onclick="openResellerModal(\'' + esc(r.id) + '\')">✏️</button><button type="button" class="btn btn-sm btn-danger" onclick="deleteReseller(\'' + esc(r.id) + '\')">🗑</button></td>';
    tbody.appendChild(tr);
  });
}

function openResellerModal(id = '') {
  const r = id ? state.resellers[id] : { name: '', username: '', password: '', maxUsers: 50, unitPrice: 80000, paidAmount: 0, groups: (state.sources || []).map(s => s.id), active: true, note: '' };
  document.getElementById('resModalTitle').innerText = id ? 'ویرایش نماینده' : 'افزودن نماینده جدید';
  document.getElementById('rId').value = id;
  document.getElementById('rName').value = r.name || '';
  document.getElementById('rUser').value = r.username || '';
  document.getElementById('rPass').value = r.password || '';
  document.getElementById('rMaxUsers').value = r.maxUsers || 0;
  document.getElementById('rUnitPrice').value = r.unitPrice || 0;
  document.getElementById('rPaidAmount').value = r.paidAmount || 0;
  document.getElementById('rActive').value = String(r.active !== false);
  document.getElementById('rNote').value = r.note || '';

  const gBox = document.getElementById('rGroups');
  gBox.innerHTML = '';
  (state.sources || []).forEach(s => {
    const checked = (r.groups || []).includes(s.id) ? 'checked' : '';
    gBox.innerHTML += '<label class="checkbox-item"><input type="checkbox" value="' + esc(s.id) + '" ' + checked + '> ' + esc(s.name) + '</label>';
  });
  document.getElementById('resellerModal').classList.add('open');
}

async function saveReseller() {
  const name = document.getElementById('rName').value.trim();
  const username = document.getElementById('rUser').value.trim();
  const password = document.getElementById('rPass').value.trim();
  if (!name || !username || !password) return showToast('نام، نام کاربری و رمز نماینده الزامی است', 'error');
  const groups = Array.from(document.querySelectorAll('#rGroups input:checked')).map(el => el.value);

  await api('/api/reseller/save', 'POST', {
    id: document.getElementById('rId').value || null,
    name, username, password,
    maxUsers: Number(document.getElementById('rMaxUsers').value || 0),
    unitPrice: Number(document.getElementById('rUnitPrice').value || 0),
    paidAmount: Number(document.getElementById('rPaidAmount').value || 0),
    active: document.getElementById('rActive').value === 'true',
    groups, note: document.getElementById('rNote').value
  });
  closeModal('resellerModal');
  showToast('✅ اطلاعات نماینده ذخیره شد', 'success');
  loadData(true);
}

async function deleteReseller(id) {
  if (!confirm('این نماینده حذف شود؟')) return;
  await api('/api/reseller/delete', 'POST', { id });
  showToast('🗑 نماینده حذف شد', 'success');
  loadData(true);
}

async function saveResellerSelfSettings() {
  await api('/api/reseller/self-settings', 'POST', {
    customBrand: document.getElementById('resCustomBrand').value,
    customSupport: document.getElementById('resCustomSupport').value,
    customSupportUrl: document.getElementById('resCustomSupportUrl').value,
    customRenewUrl: document.getElementById('resCustomRenewUrl').value,
    customNotice: document.getElementById('resCustomNotice').value
  });
  showToast('✅ برند و لینک‌های اختصاصی شما ذخیره شد', 'success');
}

function renderSources() {
  const box = document.getElementById('sourcesList');
  box.innerHTML = '';
  (state.sources || []).forEach((s, idx) => {
    box.innerHTML +=
      '<div class="src-row" data-id="' + esc(s.id) + '">' +
        '<input type="text" class="src-name" placeholder="نام پکیج" value="' + esc(s.name || '') + '">' +
        '<input type="text" class="src-url" placeholder="لینک ساب مادر" dir="ltr" value="' + esc(s.url || '') + '">' +
        '<input type="number" class="src-prio" placeholder="اولویت" value="' + (s.priority || (idx + 1)) + '">' +
        '<label class="checkbox-item"><input type="checkbox" class="src-proxy" ' + (s.proxyMode ? 'checked' : '') + '> تونل CF</label>' +
        '<button type="button" class="btn btn-sm btn-danger" onclick="this.parentElement.remove()">حذف</button>' +
      '</div>';
  });
}

function addSourceRow() {
  const box = document.getElementById('sourcesList');
  const div = document.createElement('div');
  div.className = 'src-row';
  div.dataset.id = 'src_' + Date.now();
  div.innerHTML =
    '<input type="text" class="src-name" placeholder="نام پکیج">' +
    '<input type="text" class="src-url" placeholder="لینک ساب مادر" dir="ltr">' +
    '<input type="number" class="src-prio" placeholder="اولویت" value="1">' +
    '<label class="checkbox-item"><input type="checkbox" class="src-proxy"> تونل CF</label>' +
    '<button type="button" class="btn btn-sm btn-danger" onclick="this.parentElement.remove()">حذف</button>';
  box.appendChild(div);
}

async function saveSources() {
  const rows = document.querySelectorAll('#sourcesList .src-row');
  const updated = [];
  rows.forEach(row => {
    const name = row.querySelector('.src-name').value.trim();
    const url = row.querySelector('.src-url').value.trim();
    const priority = Number(row.querySelector('.src-prio').value || 99);
    const proxyMode = row.querySelector('.src-proxy').checked;
    if (name && url) updated.push({ id: row.dataset.id || ('src_' + Date.now()), name, url, priority, proxyMode });
  });
  state.sources = updated;
  await api('/api/sources/save', 'POST', { sources: state.sources });
  await refreshSources();
}

async function refreshSources() {
  const res = await api('/api/sources/refresh', 'POST');
  if (res.nodeCatalog) state.nodeCatalog = res.nodeCatalog;
  showToast('✅ ساب مادر آپدیت و سرورها استخراج شدند', 'success');
  renderNodeCatalog();
}

function renderNodeCatalog() {
  const box = document.getElementById('nodeCatalogList');
  if (!box) return;
  const list = state.nodeCatalog || [];
  if (!list.length) {
    box.innerHTML = '<div style="padding:14px;border-radius:12px;background:var(--card-elev);color:var(--muted);font-size:12.5px">ابتدا لینک ساب مادر را وارد و دکمه «ذخیره و استخراج سرورها» را بزنید.</div>';
    return;
  }
  const infoTpl = document.getElementById('setInfoNodeTemplate') ? document.getElementById('setInfoNodeTemplate').value : (state.settings.infoNodeTemplate || '');
  box.innerHTML = list.map((item, idx) => {
    const checked = item.enabled !== false ? 'checked' : '';
    const upDis = idx === 0 ? 'disabled style="opacity:0.35"' : '';
    const dnDis = idx === list.length - 1 ? 'disabled style="opacity:0.35"' : '';
    if (item.isInfoNode) {
      return '<div class="node-row info-row"><label style="display:flex;align-items:center;gap:10px;cursor:pointer;flex:1"><input type="checkbox" style="width:auto;margin:0" ' + checked + ' onchange="toggleCatalogItem(' + idx + ', this.checked)"><div><strong>📌 کانفیگ خالی اطلاعات مشتری</strong><div style="font-size:11px;color:var(--cyan)">' + esc(infoTpl) + '</div></div></label><div style="display:flex;gap:5px"><button type="button" class="btn btn-sm btn-glass" ' + upDis + ' onclick="moveCatalogItem(' + idx + ', -1)">⬆️</button><button type="button" class="btn btn-sm btn-glass" ' + dnDis + ' onclick="moveCatalogItem(' + idx + ', 1)">⬇️</button></div></div>';
    }
    return '<div class="node-row"><label style="display:flex;align-items:center;gap:10px;cursor:pointer;flex:1"><input type="checkbox" style="width:auto;margin:0" ' + checked + ' onchange="toggleCatalogItem(' + idx + ', this.checked)"><div><strong>' + esc(item.flag || '🌐') + ' ' + esc(item.countryEn || 'Server') + ' (' + esc(item.countryFa || 'سرور') + ')</strong> <span class="badge badge-purple" style="font-size:10px">' + esc(item.sourceName || '') + '</span><div style="font-size:11px;color:var(--muted)" dir="ltr">' + esc(item.rawRemark || '') + '</div></div></label><div style="display:flex;gap:5px"><button type="button" class="btn btn-sm btn-glass" ' + upDis + ' onclick="moveCatalogItem(' + idx + ', -1)">⬆️</button><button type="button" class="btn btn-sm btn-glass" ' + dnDis + ' onclick="moveCatalogItem(' + idx + ', 1)">⬇️</button></div></div>';
  }).join('');
}

function toggleCatalogItem(idx, checked) {
  if (state.nodeCatalog[idx]) {
    state.nodeCatalog[idx].enabled = checked;
    if (state.nodeCatalog[idx].isInfoNode) document.getElementById('setShowInfoNode').checked = checked;
  }
}
function toggleAllNodes(enabled) {
  (state.nodeCatalog || []).forEach(item => {
    item.enabled = enabled;
    if (item.isInfoNode) document.getElementById('setShowInfoNode').checked = enabled;
  });
  renderNodeCatalog();
}
function moveCatalogItem(idx, dir) {
  const target = idx + dir;
  if (target < 0 || target >= state.nodeCatalog.length) return;
  const tmp = state.nodeCatalog[idx];
  state.nodeCatalog[idx] = state.nodeCatalog[target];
  state.nodeCatalog[target] = tmp;
  renderNodeCatalog();
}
async function saveNodeCatalog() {
  await api('/api/nodes/save', 'POST', { nodeCatalog: state.nodeCatalog });
  showToast('✅ انتخاب و ترتیب عمومی سرورها ذخیره شد', 'success');
}

function renderLogs() {
  const box = document.getElementById('auditLogsBox');
  const logs = state.auditLogs || [];
  if (!logs.length) box.innerHTML = '<p style="color:var(--muted);font-size:12.5px">هنوز فعالیتی ثبت نشده است.</p>';
  else {
    box.innerHTML = logs.map(l =>
      '<div style="display:flex;justify-content:space-between;padding:10px;border-bottom:1px solid var(--border-soft);font-size:12.5px">' +
        '<span><strong style="color:var(--cyan)">' + esc(l.actor) + ':</strong> ' + esc(l.action) + '</span>' +
        '<small style="color:var(--muted)">' + new Date(l.time).toLocaleDateString('fa-IR') + ' - ' + new Date(l.time).toLocaleTimeString('fa-IR', { hour: '2-digit', minute: '2-digit' }) + '</small>' +
      '</div>'
    ).join('');
  }
}

async function saveSettings() {
  const oldPath = state.settings.adminPath || '/admin';
  const newPathRaw = document.getElementById('setAdminPath').value.trim() || '/admin';
  const newPath = newPathRaw.startsWith('/') ? newPathRaw : '/' + newPathRaw;
  const newPass = document.getElementById('setAdminPass').value.trim();

  const updated = {
    ...state.settings,
    brand: document.getElementById('setBrand').value.trim() || 'Glory VPN',
    nameTemplate: document.getElementById('setNameTemplate').value.trim() || '{brand} | {flag} {country_en} #{num}',
    showInfoNode: document.getElementById('setShowInfoNode').checked,
    infoNodeTemplate: document.getElementById('setInfoNodeTemplate').value.trim() || '👤 {name} | ⏳ {expire}',
    filterAds: document.getElementById('setFilterAds').checked,
    customBlockedWords: document.getElementById('setCustomBlockedWords').value.trim(),
    adminPath: newPath,
    adminPass: newPass || state.settings.adminPass || '',
    maxDailyIPs: Number(document.getElementById('setMaxIPs').value) || 3,
    autoCleanupDays: Number(document.getElementById('setAutoCleanup').value) || 0,
    cleanIP: document.getElementById('setCleanIP').value.trim(),
    autoBan: document.getElementById('setAutoBan').checked,
    supportUrl: document.getElementById('setSupportUrl').value.trim(),
    renewUrl: document.getElementById('setRenewUrl').value.trim(),
    supportTg: document.getElementById('setSupportTg').value.trim(),
    customerNotice: document.getElementById('setCustomerNotice').value.trim(),
    tgToken: document.getElementById('setTgToken').value.trim(),
    tgChatId: document.getElementById('setTgChatId').value.trim()
  };

  await api('/api/settings/save', 'POST', { settings: updated });
  if (newPass) { tokenPass = newPass; localStorage.setItem('admin_pass', newPass); }
  showToast('✅ تمام تنظیمات با موفقیت ذخیره شد', 'success');
  if (newPath !== oldPath) location.href = newPath;
  else loadData(true);
}

async function testTelegram() {
  const tgToken = document.getElementById('setTgToken').value.trim();
  const tgChatId = document.getElementById('setTgChatId').value.trim();
  if (!tgToken || !tgChatId) return showToast('ابتدا توکن و Chat ID را وارد کنید', 'error');
  await api('/api/telegram/test', 'POST', { settings: { tgToken, tgChatId } });
  showToast('📨 پیام تست ارسال شد', 'success');
}

function showLogs(token) {
  const u = state.users[token];
  if (!u) return;
  activeLogToken = token;
  document.getElementById('logTitle').innerText = 'دستگاه‌های آنلاین و IP: ' + u.name;
  const onlineDevs = (state.presence && state.presence[token]) || [];
  const hist = u.ipHistory || [];
  document.getElementById('kickAllDevicesBtn').style.display = onlineDevs.length > 0 ? 'inline-flex' : 'none';

  let html = '<h4 style="margin:0 0 8px; color:var(--emerald)">🟢 دستگاه‌های آنلاین همین لحظه (' + onlineDevs.length + (u.maxDevices ? ' / ' + u.maxDevices : '') + ')</h4>';
  if (!onlineDevs.length) {
    html += '<p style="color:var(--muted); margin:0 0 14px">در حال حاضر هیچ دستگاهی آنلاین نیست.</p>';
  } else {
    html += onlineDevs.map(d =>
      '<div style="display:flex;justify-content:space-between;align-items:center;padding:10px;border-radius:12px;background:var(--card-elev);border:1px solid var(--border);margin-bottom:8px;gap:8px">' +
        '<div><strong>' + (d.platform === 'windows' ? '🖥 ' : '📱 ') + esc(d.deviceName || 'Device') + '</strong> ' +
          (d.vpnConnected ? '<span class="badge badge-green">VPN متصل</span>' : '<span class="badge badge-amber">فقط اپ باز</span>') +
          '<div style="font-size:11px;color:var(--muted);margin-top:3px">آخرین سیگنال: ' + timeAgo(d.lastSeen) + (d.appVersion ? ' · v' + esc(d.appVersion) : '') + '</div></div>' +
        '<div style="display:flex;align-items:center;gap:6px"><code dir="ltr" style="color:var(--cyan)">' + esc(d.ip || '-') + '</code>' +
          '<button type="button" class="btn btn-sm btn-danger" onclick="kickUserDevices(\'' + esc(d.deviceId) + '\')">قطع</button></div>' +
      '</div>'
    ).join('');
  }

  html += '<h4 style="margin:14px 0 8px; color:var(--muted)">📜 تاریخچه IPهای امروز (' + hist.length + ')</h4>';
  if (!hist.length) html += '<p style="color:var(--muted);margin:0">امروز اتصال دیگری ثبت نشده است.</p>';
  else {
    html += hist.map(h =>
      '<div style="display:flex;justify-content:space-between;padding:8px;border-bottom:1px solid var(--border-soft)">' +
        '<span><strong>' + esc(h.app) + '</strong><br><small style="color:var(--muted)">' + new Date(h.time).toLocaleTimeString('fa-IR') + '</small></span>' +
        '<code dir="ltr" style="align-self:center">' + esc(h.ip) + '</code>' +
      '</div>'
    ).join('');
  }

  document.getElementById('logContent').innerHTML = html;
  document.getElementById('logModal').classList.add('open');
}

async function kickUserDevices(deviceId = '') {
  if (!activeLogToken) return;
  await api('/api/user/presence-clear', 'POST', { token: activeLogToken, deviceId });
  showToast('⚡ نشست آنلاین دستگاه قطع شد', 'success');
  await loadData(true);
  showLogs(activeLogToken);
}

function showQR(token) {
  const u = state.users[token];
  if (!u) return;
  const subUrl = location.origin + '/sub/' + token;
  document.getElementById('qrTitle').innerText = 'اشتراک: ' + u.name;
  document.getElementById('qrUrl').value = subUrl;
  const qrBox = document.getElementById('qrcode');
  qrBox.innerHTML = '';
  new QRCode(qrBox, { text: subUrl, width: 180, height: 180 });
  document.getElementById('qrModal').classList.add('open');
}

function closeModal(id) { document.getElementById(id).classList.remove('open'); }

function downloadBackup() {
  const blob = new Blob([JSON.stringify(state, null, 2)], { type: 'application/json' });
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = 'glory-vpn-backup-' + new Date().toISOString().slice(0, 10) + '.json';
  a.click();
}

function restoreBackup(e) {
  const file = e.target.files[0];
  if (!file) return;
  const reader = new FileReader();
  reader.onload = async (ev) => {
    await api('/api/restore', 'POST', JSON.parse(ev.target.result));
    showToast('✅ بکاپ بازگردانی شد', 'success');
    loadData(true);
  };
  reader.readAsText(file);
}
</script>
</body>
</html>`;
}
