export const SUPPORTED_LANGS = ["uk", "ru", "en", "cs", "pl"];
export const OFFICIAL_UPDATE_PREFIX = "https://github.com/Lenstwim/shiftplan/releases/";
export const DAY_MS = 24 * 60 * 60 * 1000;

export const SECURITY_HEADERS = {
  "X-Content-Type-Options": "nosniff",
  "X-Frame-Options": "DENY",
  "Referrer-Policy": "no-referrer",
  "Cache-Control": "no-store",
};

export const ADMIN_CSP =
  "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";

export function jsonResponse(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      ...SECURITY_HEADERS,
      ...extraHeaders,
    },
  });
}

export function escapeHtml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

export function sanitizeText(value, maxLen = 200) {
  if (typeof value !== "string") return "";
  // Strip ASCII control characters except newline/tab where needed by caller
  return value.replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "").trim().slice(0, maxLen);
}

export function sanitizeMultiline(value, maxLen = 4000) {
  if (typeof value !== "string") return "";
  return value
    .replace(/\r\n/g, "\n")
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "")
    .trim()
    .slice(0, maxLen);
}

export function isValidUuid(value) {
  return typeof value === "string" &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

export function isValidUpdateUrl(url) {
  if (typeof url !== "string" || !url) return false;
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" &&
      parsed.hostname === "github.com" &&
      parsed.href.startsWith(OFFICIAL_UPDATE_PREFIX) &&
      !parsed.href.includes("..");
  } catch {
    return false;
  }
}

export function isValidSafeHttpsUrl(url) {
  if (!url) return true;
  if (typeof url !== "string") return false;
  try {
    const parsed = new URL(url);
    return parsed.protocol === "https:" && parsed.username === "" && parsed.password === "";
  } catch {
    return false;
  }
}

export async function sha256Hex(input) {
  const bytes = new TextEncoder().encode(String(input));
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function constantTimeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const enc = new TextEncoder();
  const ab = enc.encode(a);
  const bb = enc.encode(b);
  const len = Math.max(ab.length, bb.length);
  let diff = ab.length ^ bb.length;
  for (let i = 0; i < len; i++) {
    diff |= (ab[i] ?? 0) ^ (bb[i] ?? 0);
  }
  return diff === 0;
}

export function generateRandomToken(byteLength = 32) {
  const buf = new Uint8Array(byteLength);
  crypto.getRandomValues(buf);
  return [...buf].map((b) => b.toString(16).padStart(2, "0")).join("");
}

export function generateShareCode(length = 8) {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const buf = new Uint8Array(length);
  crypto.getRandomValues(buf);
  let out = "";
  for (let i = 0; i < length; i++) {
    out += alphabet[buf[i] % alphabet.length];
  }
  return out;
}

export async function readBoundedJson(request, maxBytes) {
  const declared = Number(request.headers.get("content-length") || "0");
  if (declared > maxBytes) {
    return { error: "payload_too_large", status: 413 };
  }
  const reader = request.body?.getReader();
  if (!reader) {
    return { error: "invalid_json", status: 400 };
  }
  const chunks = [];
  let total = 0;
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    total += value.byteLength;
    if (total > maxBytes) {
      await reader.cancel();
      return { error: "payload_too_large", status: 413 };
    }
    chunks.push(value);
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    merged.set(c, offset);
    offset += c.byteLength;
  }
  try {
    const text = new TextDecoder().decode(merged);
    const data = JSON.parse(text);
    if (!data || typeof data !== "object" || Array.isArray(data)) {
      return { error: "invalid_json", status: 400 };
    }
    return { data };
  } catch {
    return { error: "invalid_json", status: 400 };
  }
}

export function extractBearerToken(request) {
  const auth = request.headers.get("Authorization") || "";
  if (!auth.startsWith("Bearer ")) return "";
  return auth.slice(7).trim();
}

export function normalizeLangMap(input, multiline = false) {
  const out = {};
  if (typeof input === "string") {
    const clean = multiline ? sanitizeMultiline(input, 4000) : sanitizeText(input, 200);
    if (clean) out.en = clean;
    return out;
  }
  if (!input || typeof input !== "object") return out;
  for (const lang of SUPPORTED_LANGS) {
    const val = input[lang];
    if (typeof val === "string") {
      const clean = multiline ? sanitizeMultiline(val, 4000) : sanitizeText(val, 200);
      if (clean) out[lang] = clean;
    }
  }
  return out;
}

export function pickLocalized(map, requestedLang) {
  if (!map || typeof map !== "object") return "";
  const pref = SUPPORTED_LANGS.includes(requestedLang) ? requestedLang : "en";
  if (map[pref]) return map[pref];
  for (const lang of ["uk", "ru", "en", "cs", "pl"]) {
    if (map[lang]) return map[lang];
  }
  return "";
}

export function targetMatchesDevice(targetType, targetValue, device) {
  switch (targetType) {
    case "all":
      return true;
    case "version": {
      const wanted = String(targetValue || "").trim();
      return wanted !== "" && String(device.app_version || "").trim() === wanted;
    }
    case "one":
      return String(targetValue || "").trim().toLowerCase() === String(device.uuid).toLowerCase();
    case "selected": {
      const list = String(targetValue || "")
        .split(",")
        .map((s) => s.trim().toLowerCase())
        .filter(Boolean);
      return list.includes(String(device.uuid).toLowerCase());
    }
    default:
      return false;
  }
}

export function sanitizeSelectedUuidList(raw, maxCount = 100) {
  if (typeof raw !== "string") return "";
  const seen = new Set();
  const out = [];
  for (const part of raw.split(",")) {
    const cleaned = part.trim().toLowerCase();
    if (!isValidUuid(cleaned) || seen.has(cleaned)) continue;
    seen.add(cleaned);
    out.push(cleaned);
    if (out.length >= maxCount) break;
  }
  return out.join(",");
}

export async function getClientIpHash(request) {
  const cfIp = request.headers.get("CF-Connecting-IP");
  const xff = request.headers.get("X-Forwarded-For");
  const ip = (cfIp || (xff ? xff.split(",")[0] : "") || "unknown").trim();
  return (await sha256Hex(`ip:${ip}`)).slice(0, 32);
}

export async function checkRateLimit(db, key, maxRequests, windowMs, now = Date.now()) {
  const row = await db
    .prepare("SELECT window_start, count, locked_until FROM rate_limits WHERE rate_key = ?")
    .bind(key)
    .first();

  if (row && row.locked_until > now) {
    return { allowed: false, retryAfterSec: Math.ceil((row.locked_until - now) / 1000) };
  }

  if (!row || now - row.window_start >= windowMs) {
    await db
      .prepare(
        "INSERT INTO rate_limits (rate_key, window_start, count, locked_until) VALUES (?, ?, 1, 0) " +
          "ON CONFLICT(rate_key) DO UPDATE SET window_start = excluded.window_start, count = 1, locked_until = 0"
      )
      .bind(key, now)
      .run();
    return { allowed: true, remaining: maxRequests - 1 };
  }

  const nextCount = row.count + 1;
  await db
    .prepare("UPDATE rate_limits SET count = ? WHERE rate_key = ?")
    .bind(nextCount, key)
    .run();

  if (nextCount > maxRequests) {
    const retryAfterSec = Math.max(1, Math.ceil((row.window_start + windowMs - now) / 1000));
    return { allowed: false, retryAfterSec };
  }
  return { allowed: true, remaining: Math.max(0, maxRequests - nextCount) };
}

export async function recordAuthFailure(db, key, maxAttempts, lockMs, windowMs, now = Date.now()) {
  const row = await db
    .prepare("SELECT window_start, count, locked_until FROM rate_limits WHERE rate_key = ?")
    .bind(key)
    .first();

  if (!row || now - row.window_start >= windowMs) {
    await db
      .prepare(
        "INSERT INTO rate_limits (rate_key, window_start, count, locked_until) VALUES (?, ?, 1, 0) " +
          "ON CONFLICT(rate_key) DO UPDATE SET window_start = excluded.window_start, count = 1, locked_until = 0"
      )
      .bind(key, now)
      .run();
    return;
  }

  const nextCount = row.count + 1;
  const lockedUntil = nextCount >= maxAttempts ? now + lockMs : 0;
  await db
    .prepare("UPDATE rate_limits SET count = ?, locked_until = ? WHERE rate_key = ?")
    .bind(nextCount, lockedUntil, key)
    .run();
}

export async function clearRateLimit(db, key) {
  await db.prepare("DELETE FROM rate_limits WHERE rate_key = ?").bind(key).run();
}

export async function writeAuditLog(db, action, targetId, summary, ipHash, now = Date.now()) {
  await db
    .prepare(
      "INSERT INTO admin_audit_log (action, target_id, summary, ip_hash, created_at) VALUES (?, ?, ?, ?, ?)"
    )
    .bind(
      sanitizeText(action, 64),
      sanitizeText(targetId, 80),
      sanitizeText(summary, 300),
      sanitizeText(ipHash, 32),
      now
    )
    .run();
}
