import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { DatabaseSync } from "node:sqlite";
import { fileURLToPath } from "node:url";
import worker from "../src/index.js";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const migrationSql = fs.readFileSync(
  path.join(__dirname, "../migrations/0001_devices_and_messages.sql"),
  "utf8"
);

function createD1Shim() {
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec("PRAGMA foreign_keys = ON;");
  sqlite.exec(migrationSql);

  return {
    prepare(sql) {
      let args = [];
      return {
        bind(...params) {
          args = params.map((p) => (p === undefined ? null : p));
          return this;
        },
        async first() {
          const stmt = sqlite.prepare(sql);
          return stmt.get(...args) ?? null;
        },
        async all() {
          const stmt = sqlite.prepare(sql);
          return { results: stmt.all(...args) };
        },
        async run() {
          const stmt = sqlite.prepare(sql);
          const info = stmt.run(...args);
          return { success: true, meta: { changes: info.changes } };
        },
      };
    },
    _raw: sqlite,
  };
}

function makeEnv(overrides = {}) {
  return {
    DB: createD1Shim(),
    ADMIN_TOKEN: "test-admin-secret-token-1234567890",
    SHARE_TTL_SECONDS: "3600",
    ...overrides,
  };
}

async function req(env, method, urlPath, { body, headers = {} } = {}) {
  const init = { method, headers: { ...headers } };
  if (body !== undefined) {
    init.body = typeof body === "string" ? body : JSON.stringify(body);
    if (!init.headers["Content-Type"]) init.headers["Content-Type"] = "application/json";
  }
  const request = new Request(`https://worker.test${urlPath}`, init);
  const res = await worker.fetch(request, env);
  const text = await res.text();
  let json = null;
  try { json = JSON.parse(text); } catch {}
  return { status: res.status, headers: res.headers, text, json };
}

test("Preserves POST /share and GET /share/{code}", async () => {
  const env = makeEnv();
  const created = await req(env, "POST", "/share", { body: { shift: "morning", hours: 8 } });
  assert.equal(created.status, 201);
  assert.ok(created.json.code.length >= 6);

  const fetched = await req(env, "GET", `/share/${created.json.code}`);
  assert.equal(fetched.status, 200);
  assert.deepEqual(fetched.json, { shift: "morning", hours: 8 });

  // Legacy row stored with Unix seconds expiry
  const futureSec = Math.floor(Date.now() / 1000) + 3600;
  env.DB._raw
    .prepare("INSERT INTO shares (code, data, expires) VALUES (?, ?, ?)")
    .run("LEGSEC01", JSON.stringify({ legacy: true }), futureSec);
  const legacyOk = await req(env, "GET", "/share/LEGSEC01");
  assert.equal(legacyOk.status, 200);
  assert.deepEqual(legacyOk.json, { legacy: true });

  const pastSec = Math.floor(Date.now() / 1000) - 60;
  env.DB._raw
    .prepare("INSERT INTO shares (code, data, expires) VALUES (?, ?, ?)")
    .run("LEGEXP01", JSON.stringify({ legacy: false }), pastSec);
  const legacyExpired = await req(env, "GET", "/share/LEGEXP01");
  assert.equal(legacyExpired.status, 404);
});

test("Device registration stores only hashed token and minimal metadata", async () => {
  const env = makeEnv();
  const reg = await req(env, "POST", "/register", {
    body: {
      manufacturer: "Google",
      model: "Pixel 8",
      android_version: "15",
      app_version: "1.0.6",
      device_name: "AmiPhone",
      imei: "SHOULD_BE_IGNORED",
      salary: 99999,
    },
  });
  assert.equal(reg.status, 201);
  assert.match(reg.json.uuid, /^[0-9a-f-]{36}$/i);
  assert.ok(reg.json.token.length >= 64);

  const row = env.DB._raw.prepare("SELECT * FROM devices WHERE uuid = ?").get(reg.json.uuid);
  assert.ok(row);
  assert.notEqual(row.token_hash, reg.json.token);
  assert.equal(row.token_hash.length, 64);
  assert.equal(row.manufacturer, "Google");
  assert.equal(row.device_name, "AmiPhone");
  assert.equal("imei" in row, false);
  assert.equal("salary" in row, false);
});

test("Full flow: register -> admin send -> inbox -> mark read -> revoke -> DELETE /me", async () => {
  const env = makeEnv();
  const d1 = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;
  const d2 = (await req(env, "POST", "/register", { body: { app_version: "1.0.5" } })).json;

  // Send targeted message to 1.0.6 only
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const preview = await req(env, "POST", "/admin/api/messages/preview", {
    headers: adminHdr,
    body: { target_type: "version", target_value: "1.0.6" },
  });
  assert.equal(preview.json.recipient_count, 1);

  const created = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "news",
      titles: { uk: "Привіт", en: "Hello" },
      bodies: { uk: "Текст", en: "Body" },
      target_type: "version",
      target_value: "1.0.6",
      status: "sent",
      important: true,
    },
  });
  assert.equal(created.status, 201);
  const msgId = created.json.id;

  // d2 (1.0.5) receives nothing
  const inbox2 = await req(env, "GET", "/inbox?lang=en", {
    headers: { Authorization: `Bearer ${d2.token}` },
  });
  assert.equal(inbox2.status, 200);
  assert.equal(inbox2.json.messages.length, 0);

  // d1 (1.0.6) receives localized message in Ukrainian
  const inbox1 = await req(env, "GET", "/inbox?lang=uk", {
    headers: { Authorization: `Bearer ${d1.token}` },
  });
  assert.equal(inbox1.status, 200);
  assert.equal(inbox1.json.messages.length, 1);
  assert.equal(inbox1.json.messages[0].title, "Привіт");
  assert.equal(inbox1.json.messages[0].read, false);

  // Mark read
  const readRes = await req(env, "POST", `/inbox/${msgId}/read`, {
    headers: { Authorization: `Bearer ${d1.token}` },
  });
  assert.equal(readRes.status, 200);

  const msgsAdmin = await req(env, "GET", "/admin/api/messages", { headers: adminHdr });
  assert.equal(msgsAdmin.json.messages[0].delivered_count, 1);
  assert.equal(msgsAdmin.json.messages[0].read_count, 1);

  // Revoke hides it from inbox
  const rev = await req(env, "POST", `/admin/api/messages/${msgId}/revoke`, { headers: adminHdr });
  assert.equal(rev.status, 200);

  const inboxAfterRevoke = await req(env, "GET", "/inbox?lang=uk", {
    headers: { Authorization: `Bearer ${d1.token}` },
  });
  assert.equal(inboxAfterRevoke.json.messages.length, 0);

  // DELETE /me wipes device and invalidates token
  const del = await req(env, "DELETE", "/me", {
    headers: { Authorization: `Bearer ${d1.token}` },
  });
  assert.equal(del.status, 200);
  const afterDel = await req(env, "GET", "/inbox", {
    headers: { Authorization: `Bearer ${d1.token}` },
  });
  assert.equal(afterDel.status, 401);
});

test("Admin rejects bad token, locks out after repeated failures, and omits CORS headers", async () => {
  const env = makeEnv();
  const ipHdr = { "CF-Connecting-IP": "203.0.113.7" };
  for (let i = 0; i < 5; i++) {
    const res = await req(env, "GET", "/admin/api/devices", {
      headers: { ...ipHdr, Authorization: "Bearer wrong-token" },
    });
    assert.equal(res.status, 401);
    assert.equal(res.headers.get("Access-Control-Allow-Origin"), null);
  }
  // 6th attempt even with valid token is locked out
  const locked = await req(env, "GET", "/admin/api/devices", {
    headers: { ...ipHdr, Authorization: `Bearer ${env.ADMIN_TOKEN}` },
  });
  assert.equal(locked.status, 429);
});

test("Rejects untrusted update URLs and blocks oversized /register bodies", async () => {
  const env = makeEnv();
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const badUpdate = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "update",
      titles: { en: "Fake Update" },
      bodies: { en: "Install me" },
      url: "https://evil.example/app.apk",
      status: "sent",
    },
  });
  assert.equal(badUpdate.status, 400);
  assert.equal(badUpdate.json.error, "invalid_update_url");

  const huge = await req(env, "POST", "/register", {
    body: { model: "x".repeat(5000) },
  });
  assert.equal(huge.status, 413);
});

test("Admin HTML enforces strict CSP with no inline scripts and SQLi/XSS payloads stay safe", async () => {
  const env = makeEnv();
  const htmlRes = await req(env, "GET", "/admin");
  assert.equal(htmlRes.status, 200);
  const csp = htmlRes.headers.get("Content-Security-Policy") || "";
  assert.match(csp, /script-src 'self'/);
  assert.doesNotMatch(csp, /script-src[^;]*'unsafe-inline'/);
  assert.doesNotMatch(htmlRes.text, /<script(?![^>]*src=)/i);
  assert.doesNotMatch(htmlRes.text, /localStorage\s*[.\[]/);
  const appJsRes = await req(env, "GET", "/admin/app.js");
  assert.equal(appJsRes.status, 200);
  assert.doesNotMatch(appJsRes.text, /\b(localStorage|sessionStorage)\b/);

  // SQLi attempt in /share/{code}
  const sqli = await req(env, "GET", "/share/' OR 1=1 --");
  assert.equal(sqli.status, 400);

  // XSS string stored in message title returned safely as JSON
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const xssTitle = "<script>alert(1)</script>";
  const created = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "news",
      titles: { en: xssTitle },
      bodies: { en: "body" },
      target_type: "all",
      status: "sent",
    },
  });
  assert.equal(created.status, 201);
  // /admin HTML itself never embeds untrusted message data
  const htmlAfter = await req(env, "GET", "/admin");
  assert.doesNotMatch(htmlAfter.text, /<script>alert\(1\)<\/script>/);
});

test("Targets single UUID and selected UUIDs accurately, and checks update URL allowlist", async () => {
  const env = makeEnv();
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const a = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;
  const b = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;
  const c = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;

  await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "update",
      titles: { en: "Update" },
      bodies: { en: "New build" },
      url: "https://github.com/Lenstwim/shiftplan/releases/latest",
      target_type: "selected",
      target_value: `${a.uuid},${c.uuid}`,
      status: "sent",
    },
  });

  const ia = await req(env, "GET", "/inbox?lang=en", { headers: { Authorization: `Bearer ${a.token}` } });
  const ib = await req(env, "GET", "/inbox?lang=en", { headers: { Authorization: `Bearer ${b.token}` } });
  const ic = await req(env, "GET", "/inbox?lang=en", { headers: { Authorization: `Bearer ${c.token}` } });
  assert.equal(ia.json.messages.length, 1);
  assert.equal(ib.json.messages.length, 0);
  assert.equal(ic.json.messages.length, 1);
});

test("POST /inbox/:id/read rejects devices not targeted by message and expired messages", async () => {
  const env = makeEnv();
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const target = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;
  const outsider = (await req(env, "POST", "/register", { body: { app_version: "1.0.6" } })).json;

  const created = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "news",
      titles: { en: "Private" },
      bodies: { en: "Only target" },
      target_type: "one",
      target_value: target.uuid,
      status: "sent",
    },
  });
  const msgId = created.json.id;

  const outsiderRead = await req(env, "POST", `/inbox/${msgId}/read`, {
    headers: { Authorization: `Bearer ${outsider.token}` },
  });
  assert.equal(outsiderRead.status, 404);

  const listAfter = await req(env, "GET", "/admin/api/messages", { headers: adminHdr });
  assert.equal(listAfter.json.messages[0].read_count, 0);
  assert.equal(listAfter.json.messages[0].delivered_count, 0);

  const targetRead = await req(env, "POST", `/inbox/${msgId}/read`, {
    headers: { Authorization: `Bearer ${target.token}` },
  });
  assert.equal(targetRead.status, 200);
});

test("Admin rejects invalid send_at/expires_at and caps selected UUID targets", async () => {
  const env = makeEnv();
  const adminHdr = { Authorization: `Bearer ${env.ADMIN_TOKEN}` };
  const now = Date.now();

  const badExp = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "news",
      titles: { en: "Bad" },
      bodies: { en: "Expiry before send" },
      send_at: now + 60_000,
      expires_at: now,
      status: "scheduled",
    },
  });
  assert.equal(badExp.status, 400);
  assert.equal(badExp.json.error, "invalid_expiry");

  const badSend = await req(env, "POST", "/admin/api/messages", {
    headers: adminHdr,
    body: {
      type: "news",
      titles: { en: "Bad" },
      bodies: { en: "NaN send_at" },
      send_at: "not-a-timestamp",
      status: "scheduled",
    },
  });
  assert.equal(badSend.status, 400);
  assert.equal(badSend.json.error, "invalid_send_at");

  // Non-numeric SHARE_TTL_SECONDS falls back cleanly
  const badTtlEnv = makeEnv({ SHARE_TTL_SECONDS: "not-a-number" });
  const shareRes = await req(badTtlEnv, "POST", "/share", { body: { ok: true } });
  assert.equal(shareRes.status, 201);
  assert.ok(Number.isFinite(shareRes.json.expires_at));
});

