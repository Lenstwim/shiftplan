import { renderAdminHtml, renderAdminJs } from "./admin.js";
import {
  DAY_MS,
  checkRateLimit,
  clearRateLimit,
  constantTimeEqual,
  extractBearerToken,
  generateRandomToken,
  generateShareCode,
  getClientIpHash,
  isValidSafeHttpsUrl,
  isValidUpdateUrl,
  isValidUuid,
  jsonResponse,
  normalizeLangMap,
  pickLocalized,
  readBoundedJson,
  recordAuthFailure,
  sanitizeSelectedUuidList,
  sanitizeText,
  sha256Hex,
  targetMatchesDevice,
  writeAuditLog,
} from "./utils.js";

const MAX_SHARE_BYTES = 128 * 1024;
const MAX_REGISTER_BYTES = 4 * 1024;
const MAX_ADMIN_BYTES = 32 * 1024;
const ADMIN_MAX_FAILURES = 5;
const ADMIN_LOCK_MS = 15 * 60 * 1000;
const REGISTER_MAX_PER_HOUR = 30;
const HOUR_MS = 60 * 60 * 1000;

async function authenticateDevice(request, db) {
  const token = extractBearerToken(request);
  if (!token || token.length < 32 || token.length > 128) return null;
  const tokenHash = await sha256Hex(token);
  const device = await db
    .prepare(
      "SELECT uuid, token_hash, manufacturer, model, android_version, app_version, device_name, first_seen, last_seen, revoked " +
        "FROM devices WHERE token_hash = ? AND revoked = 0"
    )
    .bind(tokenHash)
    .first();
  if (!device) return null;
  if (!constantTimeEqual(device.token_hash, tokenHash)) return null;
  return device;
}

async function authenticateAdmin(request, env, db, now) {
  const ipHash = await getClientIpHash(request);
  const lockKey = `admin_auth:${ipHash}`;
  const existing = await db
    .prepare("SELECT locked_until FROM rate_limits WHERE rate_key = ?")
    .bind(lockKey)
    .first();
  if (existing && existing.locked_until > now) {
    return { ok: false, response: jsonResponse({ error: "too_many_attempts" }, 429) };
  }

  const expected = String(env.ADMIN_TOKEN || "");
  if (!expected || expected.length < 16) {
    return { ok: false, response: jsonResponse({ error: "admin_not_configured" }, 503) };
  }
  const provided = extractBearerToken(request);
  if (!provided || !constantTimeEqual(provided, expected)) {
    await recordAuthFailure(db, lockKey, ADMIN_MAX_FAILURES, ADMIN_LOCK_MS, ADMIN_LOCK_MS, now);
    await writeAuditLog(db, "auth_failed", "", "Invalid admin token attempt", ipHash, now);
    return { ok: false, response: jsonResponse({ error: "unauthorized" }, 401) };
  }
  await clearRateLimit(db, lockKey);
  return { ok: true, ipHash };
}

async function countMatchingDevices(db, targetType, targetValue) {
  const rows = await db
    .prepare("SELECT uuid, app_version FROM devices WHERE revoked = 0")
    .all();
  const list = rows.results || [];
  let count = 0;
  for (const d of list) {
    if (targetMatchesDevice(targetType, targetValue, d)) count++;
  }
  return count;
}

async function promoteScheduledMessages(db, now) {
  await db
    .prepare("UPDATE messages SET status = 'sent', updated_at = ? WHERE status = 'scheduled' AND send_at <= ?")
    .bind(now, now)
    .run();
}

export default {
  async fetch(request, env) {
    const db = env.DB;
    const url = new URL(request.url);
    const path = url.pathname;
    const method = request.method.toUpperCase();
    const now = Date.now();

    // Preserved ShiftPlan /share endpoints (no regressions)
    if (method === "POST" && path === "/share") {
      const ipHash = await getClientIpHash(request);
      const rl = await checkRateLimit(db, `share:${ipHash}`, 40, HOUR_MS, now);
      if (!rl.allowed) {
        return jsonResponse({ error: "rate_limited" }, 429, { "Retry-After": String(rl.retryAfterSec) });
      }
      const parsed = await readBoundedJson(request, MAX_SHARE_BYTES);
      if (parsed.error) return jsonResponse({ error: parsed.error }, parsed.status);
      const code = generateShareCode(8);
      const parsedTtl = Number(env.SHARE_TTL_SECONDS);
      const ttlSec = Math.max(60, Math.min(30 * 24 * 3600, Number.isFinite(parsedTtl) ? parsedTtl : 604800));
      const expiresAt = now + ttlSec * 1000;
      await db
        .prepare("INSERT INTO shares (code, data, expires) VALUES (?, ?, ?)")
        .bind(code, JSON.stringify(parsed.data), expiresAt)
        .run();
      return jsonResponse({ code, expires_at: expiresAt }, 201);
    }

    if (method === "GET" && path.startsWith("/share/")) {
      const code = path.slice("/share/".length).trim();
      if (!/^[A-Za-z0-9_-]{4,32}$/.test(code)) {
        return jsonResponse({ error: "invalid_code" }, 400);
      }
      const row = await db
        .prepare("SELECT data, expires FROM shares WHERE code = ?")
        .bind(code)
        .first();
      const expiresMs = row && row.expires < 1e12 ? row.expires * 1000 : row?.expires;
      if (!row || expiresMs < now) {
        return jsonResponse({ error: "not_found" }, 404);
      }
      let payload;
      try {
        payload = JSON.parse(row.data);
      } catch {
        return jsonResponse({ error: "corrupt_share" }, 500);
      }
      return jsonResponse(payload, 200);
    }

    // Health check
    if (method === "GET" && path === "/health") {
      return jsonResponse({ ok: true, service: "shiftplan" });
    }

    // Device registration (explicit user consent required on client; minimal metadata only)
    if (method === "POST" && path === "/register") {
      const ipHash = await getClientIpHash(request);
      const rl = await checkRateLimit(db, `register:${ipHash}`, REGISTER_MAX_PER_HOUR, HOUR_MS, now);
      if (!rl.allowed) {
        return jsonResponse({ error: "rate_limited" }, 429, { "Retry-After": String(rl.retryAfterSec) });
      }
      const parsed = await readBoundedJson(request, MAX_REGISTER_BYTES);
      if (parsed.error) return jsonResponse({ error: parsed.error }, parsed.status);

      // Explicitly pick ONLY allowed metadata fields; ignore any unexpected fields
      const manufacturer = sanitizeText(parsed.data.manufacturer, 64);
      const model = sanitizeText(parsed.data.model, 80);
      const androidVersion = sanitizeText(parsed.data.android_version, 24);
      const appVersion = sanitizeText(parsed.data.app_version, 32);
      const deviceName = sanitizeText(parsed.data.device_name, 64);

      const uuid = crypto.randomUUID();
      const token = generateRandomToken(32);
      const tokenHash = await sha256Hex(token);

      await db
        .prepare(
          "INSERT INTO devices (uuid, token_hash, manufacturer, model, android_version, app_version, device_name, first_seen, last_seen, revoked) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)"
        )
        .bind(uuid, tokenHash, manufacturer, model, androidVersion, appVersion, deviceName, now, now)
        .run();

      return jsonResponse({ uuid, token }, 201);
    }

    // Fetch device inbox (Bearer device token; updates last_seen max once per 24h)
    if (method === "GET" && path === "/inbox") {
      const device = await authenticateDevice(request, db);
      if (!device) return jsonResponse({ error: "unauthorized" }, 401);

      const lang = sanitizeText(url.searchParams.get("lang") || "en", 8).toLowerCase();
      const appVersionHeader = sanitizeText(request.headers.get("X-App-Version") || "", 32);
      if (now - device.last_seen >= DAY_MS || (appVersionHeader && appVersionHeader !== device.app_version)) {
        const nextAppVer = appVersionHeader || device.app_version;
        await db
          .prepare("UPDATE devices SET last_seen = ?, app_version = ? WHERE uuid = ?")
          .bind(now, nextAppVer, device.uuid)
          .run();
        device.app_version = nextAppVer;
      }

      await promoteScheduledMessages(db, now);

      const msgRows = await db
        .prepare(
          "SELECT m.id, m.type, m.title_json, m.body_json, m.url, m.version_code, m.target_type, m.target_value, " +
            "m.important, m.send_at, m.expires_at, d.read_at " +
            "FROM messages m " +
            "LEFT JOIN message_deliveries d ON d.message_id = m.id AND d.device_uuid = ? " +
            "WHERE m.status = 'sent' AND m.send_at <= ? AND (m.expires_at IS NULL OR m.expires_at > ?) " +
            "ORDER BY m.important DESC, m.send_at DESC LIMIT 50"
        )
        .bind(device.uuid, now, now)
        .all();

      const items = [];
      for (const row of msgRows.results || []) {
        if (!targetMatchesDevice(row.target_type, row.target_value, device)) continue;

        await db
          .prepare(
            "INSERT INTO message_deliveries (message_id, device_uuid, delivered_at, read_at) VALUES (?, ?, ?, NULL) " +
              "ON CONFLICT(message_id, device_uuid) DO NOTHING"
          )
          .bind(row.id, device.uuid, now)
          .run();

        let titleMap = {};
        let bodyMap = {};
        try { titleMap = JSON.parse(row.title_json); } catch {}
        try { bodyMap = JSON.parse(row.body_json); } catch {}

        // Enforce official GitHub Releases restriction for update messages
        if (row.type === "update" && row.url && !isValidUpdateUrl(row.url)) {
          continue;
        }

        items.push({
          id: row.id,
          type: row.type,
          title: pickLocalized(titleMap, lang),
          body: pickLocalized(bodyMap, lang),
          url: row.url || "",
          version_code: row.version_code ?? null,
          important: !!row.important,
          send_at: row.send_at,
          expires_at: row.expires_at ?? null,
          read: row.read_at !== null && row.read_at !== undefined,
        });
      }

      return jsonResponse({ uuid: device.uuid, messages: items });
    }

    // Mark inbox message as read
    const readMatch = method === "POST" ? path.match(/^\/inbox\/([0-9a-f-]{36})\/read$/i) : null;
    if (readMatch) {
      const device = await authenticateDevice(request, db);
      if (!device) return jsonResponse({ error: "unauthorized" }, 401);
      const messageId = readMatch[1];
      if (!isValidUuid(messageId)) return jsonResponse({ error: "invalid_id" }, 400);

      const msg = await db
        .prepare(
          "SELECT id, target_type, target_value, send_at, expires_at FROM messages WHERE id = ? AND status = 'sent'"
        )
        .bind(messageId)
        .first();
      if (!msg || msg.send_at > now || (msg.expires_at !== null && msg.expires_at <= now)) {
        return jsonResponse({ error: "not_found" }, 404);
      }
      if (!targetMatchesDevice(msg.target_type, msg.target_value, device)) {
        return jsonResponse({ error: "not_found" }, 404);
      }

      await db
        .prepare(
          "INSERT INTO message_deliveries (message_id, device_uuid, delivered_at, read_at) VALUES (?, ?, ?, ?) " +
            "ON CONFLICT(message_id, device_uuid) DO UPDATE SET read_at = COALESCE(read_at, excluded.read_at)"
        )
        .bind(messageId, device.uuid, now, now)
        .run();

      return jsonResponse({ ok: true, id: messageId });
    }

    // Delete device & its delivery records ("Delete my data")
    if (method === "DELETE" && path === "/me") {
      const device = await authenticateDevice(request, db);
      if (!device) return jsonResponse({ error: "unauthorized" }, 401);
      await db.prepare("DELETE FROM message_deliveries WHERE device_uuid = ?").bind(device.uuid).run();
      await db.prepare("DELETE FROM devices WHERE uuid = ?").bind(device.uuid).run();
      return jsonResponse({ ok: true, deleted: device.uuid });
    }

    // Admin UI (zero third-party scripts, strict CSP, no CORS)
    if (method === "GET" && (path === "/admin" || path === "/admin/")) {
      return renderAdminHtml();
    }
    if (method === "GET" && path === "/admin/app.js") {
      return renderAdminJs();
    }

    // Admin API (strict constant-time token check, lockout, audit log, NO CORS)
    if (path.startsWith("/admin/api/")) {
      const auth = await authenticateAdmin(request, env, db, now);
      if (!auth.ok) return auth.response;
      const adminRl = await checkRateLimit(db, `admin_api:${auth.ipHash}`, 300, HOUR_MS, now);
      if (!adminRl.allowed) {
        return jsonResponse({ error: "rate_limited" }, 429, { "Retry-After": String(adminRl.retryAfterSec) });
      }

      if (method === "GET" && path === "/admin/api/devices") {
        const rows = await db
          .prepare(
            "SELECT uuid, manufacturer, model, android_version, app_version, device_name, first_seen, last_seen, revoked " +
              "FROM devices ORDER BY last_seen DESC LIMIT 500"
          )
          .all();
        return jsonResponse({ devices: rows.results || [] });
      }

      const delDeviceMatch = method === "DELETE" ? path.match(/^\/admin\/api\/devices\/([0-9a-f-]{36})$/i) : null;
      if (delDeviceMatch) {
        const uuid = delDeviceMatch[1];
        await db.prepare("DELETE FROM message_deliveries WHERE device_uuid = ?").bind(uuid).run();
        await db.prepare("DELETE FROM devices WHERE uuid = ?").bind(uuid).run();
        await writeAuditLog(db, "device_delete", uuid, "Deleted device record", auth.ipHash, now);
        return jsonResponse({ ok: true, deleted: uuid });
      }

      if (method === "GET" && path === "/admin/api/audit") {
        const rows = await db
          .prepare("SELECT id, action, target_id, summary, created_at FROM admin_audit_log ORDER BY id DESC LIMIT 200")
          .all();
        return jsonResponse({ logs: rows.results || [] });
      }

      if (method === "GET" && path === "/admin/api/messages") {
        await promoteScheduledMessages(db, now);
        const rows = await db
          .prepare(
            "SELECT m.*, " +
              "(SELECT COUNT(*) FROM message_deliveries d WHERE d.message_id = m.id) AS delivered_count, " +
              "(SELECT COUNT(*) FROM message_deliveries d WHERE d.message_id = m.id AND d.read_at IS NOT NULL) AS read_count " +
              "FROM messages m ORDER BY m.created_at DESC LIMIT 200"
          )
          .all();
        const messages = (rows.results || []).map((m) => ({
          id: m.id,
          type: m.type,
          titles: safeParseJson(m.title_json, {}),
          bodies: safeParseJson(m.body_json, {}),
          url: m.url,
          version_code: m.version_code,
          target_type: m.target_type,
          target_value: m.target_value,
          status: m.status,
          important: !!m.important,
          send_at: m.send_at,
          expires_at: m.expires_at,
          template_key: m.template_key,
          created_at: m.created_at,
          updated_at: m.updated_at,
          revoked_at: m.revoked_at,
          delivered_count: m.delivered_count || 0,
          read_count: m.read_count || 0,
        }));
        return jsonResponse({ messages });
      }

      if (method === "POST" && path === "/admin/api/messages/preview") {
        const parsed = await readBoundedJson(request, MAX_ADMIN_BYTES);
        if (parsed.error) return jsonResponse({ error: parsed.error }, parsed.status);
        const targetType = ["all", "version", "one", "selected"].includes(parsed.data.target_type)
          ? parsed.data.target_type
          : "all";
        const rawTarget = sanitizeText(parsed.data.target_value || "", 4000);
        const targetValue = targetType === "selected" ? sanitizeSelectedUuidList(rawTarget, 100) : rawTarget.slice(0, 1000);
        const recipientCount = await countMatchingDevices(db, targetType, targetValue);
        return jsonResponse({ recipient_count: recipientCount, target_type: targetType });
      }

      if (method === "POST" && path === "/admin/api/messages") {
        const parsed = await readBoundedJson(request, MAX_ADMIN_BYTES);
        if (parsed.error) return jsonResponse({ error: parsed.error }, parsed.status);
        const d = parsed.data;
        const type = d.type === "update" ? "update" : "news";
        const urlVal = sanitizeText(d.url || "", 500);
        if (type === "update" && !isValidUpdateUrl(urlVal)) {
          return jsonResponse({ error: "invalid_update_url" }, 400);
        }
        if (type !== "update" && !isValidSafeHttpsUrl(urlVal)) {
          return jsonResponse({ error: "invalid_url" }, 400);
        }
        const titles = normalizeLangMap(d.titles ?? d.title, false);
        const bodies = normalizeLangMap(d.bodies ?? d.body, true);
        if (Object.keys(titles).length === 0 || Object.keys(bodies).length === 0) {
          return jsonResponse({ error: "missing_title_or_body" }, 400);
        }
        const targetType = ["all", "version", "one", "selected"].includes(d.target_type) ? d.target_type : "all";
        const rawTarget = sanitizeText(d.target_value || "", 4000);
        const targetValue = targetType === "selected" ? sanitizeSelectedUuidList(rawTarget, 100) : rawTarget.slice(0, 1000);
        const status = ["draft", "scheduled", "sent"].includes(d.status) ? d.status : "draft";
        const hasSendAt = d.send_at !== null && d.send_at !== undefined && d.send_at !== "";
        if (hasSendAt && !Number.isFinite(Number(d.send_at))) {
          return jsonResponse({ error: "invalid_send_at" }, 400);
        }
        const sendAt = hasSendAt ? Number(d.send_at) : now;
        const hasExpiresAt = d.expires_at !== null && d.expires_at !== undefined && d.expires_at !== "";
        if (hasExpiresAt && !Number.isFinite(Number(d.expires_at))) {
          return jsonResponse({ error: "invalid_expiry" }, 400);
        }
        const expiresAt = hasExpiresAt ? Number(d.expires_at) : null;
        if (expiresAt !== null && expiresAt <= sendAt) {
          return jsonResponse({ error: "invalid_expiry" }, 400);
        }
        const versionCode = d.version_code !== null && d.version_code !== undefined && Number.isFinite(Number(d.version_code))
          ? Math.max(1, Math.floor(Number(d.version_code)))
          : null;
        const important = d.important ? 1 : 0;
        const templateKey = sanitizeText(d.template_key || "", 40);
        const id = d.id && isValidUuid(d.id) ? d.id : crypto.randomUUID();
        const effectiveStatus = status === "scheduled" && sendAt <= now ? "sent" : status;

        await db
          .prepare(
            "INSERT INTO messages (id, type, title_json, body_json, url, version_code, target_type, target_value, status, important, send_at, expires_at, template_key, created_at, updated_at) " +
              "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
              "ON CONFLICT(id) DO UPDATE SET type=excluded.type, title_json=excluded.title_json, body_json=excluded.body_json, url=excluded.url, " +
              "version_code=excluded.version_code, target_type=excluded.target_type, target_value=excluded.target_value, status=excluded.status, " +
              "important=excluded.important, send_at=excluded.send_at, expires_at=excluded.expires_at, template_key=excluded.template_key, updated_at=excluded.updated_at"
          )
          .bind(
            id,
            type,
            JSON.stringify(titles),
            JSON.stringify(bodies),
            urlVal,
            versionCode,
            targetType,
            targetValue,
            effectiveStatus,
            important,
            sendAt,
            expiresAt,
            templateKey,
            now,
            now
          )
          .run();

        await writeAuditLog(
          db,
          d.id ? "message_update" : "message_create",
          id,
          `type=${type} status=${effectiveStatus} target=${targetType}`,
          auth.ipHash,
          now
        );
        return jsonResponse({ id, status: effectiveStatus }, d.id ? 200 : 201);
      }

      const revokeMatch = method === "POST" ? path.match(/^\/admin\/api\/messages\/([0-9a-f-]{36})\/revoke$/i) : null;
      if (revokeMatch) {
        const id = revokeMatch[1];
        await db
          .prepare("UPDATE messages SET status = 'revoked', revoked_at = ?, updated_at = ? WHERE id = ?")
          .bind(now, now, id)
          .run();
        await writeAuditLog(db, "message_revoke", id, "Message revoked", auth.ipHash, now);
        return jsonResponse({ ok: true, id, status: "revoked" });
      }

      return jsonResponse({ error: "not_found" }, 404);
    }

    return jsonResponse({ error: "not_found" }, 404);
  },
};

function safeParseJson(raw, fallback) {
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}
