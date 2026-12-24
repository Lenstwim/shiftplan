import { ADMIN_CSP, SECURITY_HEADERS } from "./utils.js";

export function renderAdminHtml() {
  const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>ShiftPlan Admin</title>
<style>
  :root { --bg:#f4f7f6; --card:#fff; --ink:#17211f; --muted:#5c6b67; --primary:#0c6d5a; --danger:#b91c1c; --border:#d9e2df; }
  * { box-sizing:border-box; }
  body { margin:0; font:14px/1.45 system-ui,-apple-system,sans-serif; background:var(--bg); color:var(--ink); }
  header { background:#1e293b; color:#fff; padding:12px 20px; display:flex; justify-content:space-between; align-items:center; }
  header h1 { font-size:16px; margin:0; }
  main { max-width:1080px; margin:20px auto; padding:0 16px 40px; display:grid; gap:16px; }
  .card { background:var(--card); border:1px solid var(--border); border-radius:12px; padding:16px; }
  .row { display:flex; flex-wrap:wrap; gap:10px; align-items:center; }
  .grid { display:grid; grid-template-columns:repeat(auto-fit,minmax(220px,1fr)); gap:10px; }
  label { display:block; font-weight:600; font-size:12px; margin-bottom:4px; color:var(--muted); }
  input, select, textarea { width:100%; padding:8px 10px; border:1px solid var(--border); border-radius:8px; font:inherit; }
  textarea { min-height:76px; resize:vertical; }
  button { padding:8px 14px; border:1px solid var(--border); border-radius:8px; background:#fff; cursor:pointer; font:inherit; font-weight:600; }
  button.primary { background:var(--primary); color:#fff; border-color:var(--primary); }
  button.danger { background:var(--danger); color:#fff; border-color:var(--danger); }
  button:disabled { opacity:.55; cursor:not-allowed; }
  .tabs { display:flex; gap:6px; margin-bottom:10px; flex-wrap:wrap; }
  .tabs button.active { background:var(--primary); color:#fff; border-color:var(--primary); }
  .muted { color:var(--muted); font-size:12px; }
  .badge { display:inline-block; padding:2px 8px; border-radius:99px; font-size:11px; font-weight:600; background:#e2e8f0; }
  .badge.sent { background:#d1fae5; color:#065f46; }
  .badge.draft { background:#fef3c7; color:#92400e; }
  .badge.scheduled { background:#dbeafe; color:#1e40af; }
  .badge.revoked { background:#fee2e2; color:#991b1b; }
  table { width:100%; border-collapse:collapse; font-size:13px; }
  th, td { text-align:left; padding:8px 6px; border-bottom:1px solid var(--border); vertical-align:top; }
  .hidden { display:none !important; }
  .error { color:var(--danger); font-weight:600; }
  .preview { background:#f8fafc; border:1px dashed var(--border); border-radius:8px; padding:12px; }
</style>
</head>
<body>
<header>
  <h1>ShiftPlan · Admin</h1>
  <div class="row">
    <span id="authStatus" class="muted" style="color:#cbd5e1">Signed out</span>
    <button id="btnLogout" class="hidden">Sign out</button>
  </div>
</header>
<main>
  <section id="loginCard" class="card">
    <h2 style="margin-top:0">Admin Access</h2>
    <p class="muted">Token is held only in memory for this tab (never stored in localStorage).</p>
    <div class="row">
      <input id="tokenInput" type="password" placeholder="ADMIN_TOKEN" style="max-width:340px" autocomplete="off">
      <button id="btnLogin" class="primary">Unlock</button>
    </div>
    <p id="loginErr" class="error hidden"></p>
  </section>

  <div id="adminApp" class="hidden" style="display:grid;gap:16px">
    <section class="card">
      <div class="tabs">
        <button data-tab="compose" class="active">Compose</button>
        <button data-tab="messages">Messages</button>
        <button data-tab="devices">Devices</button>
        <button data-tab="audit">Audit Log</button>
      </div>

      <div id="tab-compose">
        <div class="row" style="margin-bottom:10px">
          <div style="flex:1;min-width:160px">
            <label>Template</label>
            <select id="tplSelect">
              <option value="">Custom</option>
              <option value="release_update">Release update</option>
              <option value="maintenance">Maintenance notice</option>
              <option value="tip">Feature tip</option>
            </select>
          </div>
          <div style="flex:1;min-width:140px">
            <label>Type</label>
            <select id="msgType">
              <option value="news">news</option>
              <option value="update">update (Lenstwim/shiftplan only)</option>
            </select>
          </div>
          <div style="flex:1;min-width:140px">
            <label>Target</label>
            <select id="targetType">
              <option value="all">All devices</option>
              <option value="version">App version</option>
              <option value="one">Single UUID</option>
              <option value="selected">Selected UUIDs (comma-sep)</option>
            </select>
          </div>
        </div>
        <div class="grid" style="margin-bottom:10px">
          <div><label>Target value</label><input id="targetValue" placeholder="e.g. 1.0.6 or UUID"></div>
          <div><label>URL (HTTPS; GitHub Releases for update)</label><input id="msgUrl" placeholder="https://github.com/Lenstwim/shiftplan/releases/..."></div>
          <div><label>Version code (optional)</label><input id="msgVersionCode" type="number" min="1"></div>
          <div><label>Send at (optional ISO)</label><input id="sendAt" placeholder="immediate if empty"></div>
          <div><label>Expires at (optional ISO)</label><input id="expiresAt" placeholder="optional"></div>
          <div style="display:flex;align-items:end"><label style="display:flex;gap:8px;align-items:center;color:var(--ink)"><input id="msgImportant" type="checkbox" style="width:auto"> Important</label></div>
        </div>
        <div class="tabs" id="langTabs">
          <button data-lang="uk" class="active">UK</button>
          <button data-lang="ru">RU</button>
          <button data-lang="en">EN</button>
          <button data-lang="cs">CS</button>
          <button data-lang="pl">PL</button>
        </div>
        <div style="margin-bottom:10px"><label id="titleLabel">Title (uk)</label><input id="msgTitle"></div>
        <div style="margin-bottom:10px"><label id="bodyLabel">Body (uk)</label><textarea id="msgBody"></textarea></div>
        <div class="preview" id="previewBox" style="margin-bottom:10px"></div>
        <div class="row">
          <button id="btnSaveDraft">Save draft</button>
          <button id="btnPreviewCount">Preview &amp; count recipients</button>
          <button id="btnSendMsg" class="primary">Send / Schedule</button>
          <span id="composeStatus" class="muted"></span>
        </div>
      </div>

      <div id="tab-messages" class="hidden">
        <div class="row" style="margin-bottom:8px;justify-content:space-between">
          <strong>Messages</strong><button id="btnRefreshMsgs">Refresh</button>
        </div>
        <div style="overflow:auto"><table id="msgsTable"></table></div>
      </div>

      <div id="tab-devices" class="hidden">
        <div class="row" style="margin-bottom:8px;justify-content:space-between">
          <strong>Registered Devices</strong><button id="btnRefreshDevices">Refresh</button>
        </div>
        <div style="overflow:auto"><table id="devicesTable"></table></div>
      </div>

      <div id="tab-audit" class="hidden">
        <div class="row" style="margin-bottom:8px;justify-content:space-between">
          <strong>Admin Audit Log</strong><button id="btnRefreshAudit">Refresh</button>
        </div>
        <div style="overflow:auto"><table id="auditTable"></table></div>
      </div>
    </section>
  </div>
</main>
<script src="/admin/app.js"></script>
</body>
</html>`;

  return new Response(html, {
    status: 200,
    headers: {
      "Content-Type": "text/html; charset=utf-8",
      "Content-Security-Policy": ADMIN_CSP,
      ...SECURITY_HEADERS,
    },
  });
}

export function renderAdminJs() {
  const js = `(() => {
  "use strict";
  let adminToken = "";
  let currentLang = "uk";
  let editingId = "";
  const titles = { uk: "", ru: "", en: "", cs: "", pl: "" };
  const bodies = { uk: "", ru: "", en: "", cs: "", pl: "" };
  const templates = {
    release_update: {
      type: "update",
      titles: { uk: "Доступне оновлення ShiftPlan", ru: "Доступно обновление ShiftPlan", en: "ShiftPlan update available", cs: "Je dostupná aktualizace ShiftPlan", pl: "Dostępna aktualizacja ShiftPlan" },
      bodies: { uk: "Вийшла нова версія в офіційних релізах GitHub.", ru: "Вышла новая версия в официальных релизах GitHub.", en: "A new signed release is available on GitHub Releases.", cs: "Nová podepsaná verze je na GitHub Releases.", pl: "Nowa podpisana wersja jest na GitHub Releases." }
    },
    maintenance: {
      type: "news",
      titles: { uk: "Технічні роботи", ru: "Технические работы", en: "Scheduled maintenance", cs: "Plánovaná údržba", pl: "Planowana konserwacja" },
      bodies: { uk: "Сервіс повідомлень може бути короткочасно недоступний. Ваш календар працює офлайн.", ru: "Сервис сообщений может быть краткосрочно недоступен. Календарь работает офлайн.", en: "The news service may be briefly unavailable. Your calendar works offline.", cs: "Služba zpráv může být krátce nedostupná. Kalendář funguje offline.", pl: "Usługa wiadomości może być chwilowo niedostępna. Kalendarz działa offline." }
    },
    tip: {
      type: "news",
      titles: { uk: "Корисна порада", ru: "Полезный совет", en: "ShiftPlan tip", cs: "Tip pro ShiftPlan", pl: "Wskazówka ShiftPlan" },
      bodies: { uk: "Налаштуйте день зарплати в розділі «Зарплата і податки», щоб бачити відлік на головному екрані.", ru: "Настройте день зарплаты в разделе «Зарплата и налоги», чтобы видеть отсчёт на главном экране.", en: "Set your payday under Salary & Taxes to see a countdown on the main screen.", cs: "Nastavte den výplaty v sekci Mzda a daně.", pl: "Ustaw dzień wypłaty w sekcji Wynagrodzenie i podatki." }
    }
  };

  const $ = (id) => document.getElementById(id);
  const el = (tag, text, cls) => {
    const node = document.createElement(tag);
    if (text !== undefined && text !== null) node.textContent = String(text);
    if (cls) node.className = cls;
    return node;
  };

  async function api(path, opts = {}) {
    const headers = Object.assign({ "Authorization": "Bearer " + adminToken }, opts.headers || {});
    if (opts.body !== undefined) headers["Content-Type"] = "application/json";
    const res = await fetch(path, Object.assign({}, opts, { headers }));
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || ("HTTP " + res.status));
    return data;
  }

  function saveLangFields() {
    titles[currentLang] = $("msgTitle").value;
    bodies[currentLang] = $("msgBody").value;
  }

  function loadLangFields() {
    $("titleLabel").textContent = "Title (" + currentLang + ")";
    $("bodyLabel").textContent = "Body (" + currentLang + ")";
    $("msgTitle").value = titles[currentLang] || "";
    $("msgBody").value = bodies[currentLang] || "";
    renderPreview();
  }

  function renderPreview() {
    const box = $("previewBox");
    box.replaceChildren();
    box.appendChild(el("strong", titles[currentLang] || "(untitled)"));
    box.appendChild(el("div", bodies[currentLang] || "(empty body)", "muted"));
  }

  function collectPayload(statusOverride) {
    saveLangFields();
    const rawSend = $("sendAt").value.trim();
    const parsedSend = rawSend ? Date.parse(rawSend) : Date.now();
    if (!Number.isFinite(parsedSend)) throw new Error("Invalid Send at date (use ISO format)");
    const rawExp = $("expiresAt").value.trim();
    const parsedExp = rawExp ? Date.parse(rawExp) : null;
    if (rawExp && !Number.isFinite(parsedExp)) throw new Error("Invalid Expires at date (use ISO format)");
    const payload = {
      id: editingId || undefined,
      type: $("msgType").value,
      titles: Object.assign({}, titles),
      bodies: Object.assign({}, bodies),
      url: $("msgUrl").value.trim(),
      version_code: $("msgVersionCode").value ? Number($("msgVersionCode").value) : null,
      target_type: $("targetType").value,
      target_value: $("targetValue").value.trim(),
      important: $("msgImportant").checked,
      status: statusOverride,
      send_at: parsedSend,
      expires_at: parsedExp,
      template_key: $("tplSelect").value
    };
    return payload;
  }

  async function refreshMessages() {
    const data = await api("/admin/api/messages");
    const t = $("msgsTable");
    t.replaceChildren();
    const hr = el("tr");
    ["ID", "Type", "Status", "Title (en/uk/ru)", "Target", "Deliv / Read", "Actions"].forEach((h) => hr.appendChild(el("th", h)));
    t.appendChild(hr);
    (data.messages || []).forEach((m) => {
      const tr = el("tr");
      tr.appendChild(el("td", m.id.slice(0, 8)));
      tr.appendChild(el("td", m.type + (m.important ? " ★" : "")));
      const st = el("td");
      const safeStatus = ["draft", "scheduled", "sent", "revoked"].includes(m.status) ? m.status : "";
      st.appendChild(el("span", m.status, safeStatus ? "badge " + safeStatus : "badge"));
      tr.appendChild(st);
      const tMap = m.titles || {};
      tr.appendChild(el("td", tMap.en || tMap.uk || tMap.ru || tMap.cs || tMap.pl || ""));
      tr.appendChild(el("td", m.target_type + (m.target_value ? ": " + m.target_value.slice(0, 24) : "")));
      tr.appendChild(el("td", (m.delivered_count || 0) + " / " + (m.read_count || 0)));
      const act = el("td");
      const editBtn = el("button", "Edit");
      editBtn.addEventListener("click", () => {
        editingId = m.id;
        $("msgType").value = m.type;
        $("msgUrl").value = m.url || "";
        $("msgVersionCode").value = m.version_code || "";
        $("targetType").value = m.target_type;
        $("targetValue").value = m.target_value || "";
        $("msgImportant").checked = !!m.important;
        ["uk", "ru", "en", "cs", "pl"].forEach((l) => {
          titles[l] = (m.titles && m.titles[l]) || "";
          bodies[l] = (m.bodies && m.bodies[l]) || "";
        });
        loadLangFields();
        switchTab("compose");
        $("composeStatus").textContent = "Editing " + m.id.slice(0, 8);
      });
      act.appendChild(editBtn);
      if (m.status !== "revoked") {
        const revBtn = el("button", "Revoke", "danger");
        revBtn.style.marginLeft = "4px";
        revBtn.addEventListener("click", async () => {
          if (!confirm("Revoke message " + m.id.slice(0, 8) + "?")) return;
          await api("/admin/api/messages/" + encodeURIComponent(m.id) + "/revoke", { method: "POST" });
          refreshMessages();
        });
        act.appendChild(revBtn);
      }
      tr.appendChild(act);
      t.appendChild(tr);
    });
  }

  async function refreshDevices() {
    const data = await api("/admin/api/devices");
    const t = $("devicesTable");
    t.replaceChildren();
    const hr = el("tr");
    ["UUID", "Device", "Android", "App", "Last seen", "Actions"].forEach((h) => hr.appendChild(el("th", h)));
    t.appendChild(hr);
    (data.devices || []).forEach((d) => {
      const tr = el("tr");
      tr.appendChild(el("td", d.uuid));
      tr.appendChild(el("td", [d.manufacturer, d.model, d.device_name].filter(Boolean).join(" · ")));
      tr.appendChild(el("td", d.android_version));
      tr.appendChild(el("td", d.app_version));
      tr.appendChild(el("td", new Date(d.last_seen).toISOString().slice(0, 16).replace("T", " ")));
      const act = el("td");
      const delBtn = el("button", "Delete", "danger");
      delBtn.addEventListener("click", async () => {
        if (!confirm("Delete device " + d.uuid + "?")) return;
        await api("/admin/api/devices/" + encodeURIComponent(d.uuid), { method: "DELETE" });
        refreshDevices();
      });
      act.appendChild(delBtn);
      tr.appendChild(act);
      t.appendChild(tr);
    });
  }

  async function refreshAudit() {
    const data = await api("/admin/api/audit");
    const t = $("auditTable");
    t.replaceChildren();
    const hr = el("tr");
    ["Time", "Action", "Target", "Summary"].forEach((h) => hr.appendChild(el("th", h)));
    t.appendChild(hr);
    (data.logs || []).forEach((l) => {
      const tr = el("tr");
      tr.appendChild(el("td", new Date(l.created_at).toISOString().slice(0, 19).replace("T", " ")));
      tr.appendChild(el("td", l.action));
      tr.appendChild(el("td", l.target_id));
      tr.appendChild(el("td", l.summary));
      t.appendChild(tr);
    });
  }

  function switchTab(name) {
    document.querySelectorAll("[data-tab]").forEach((b) => b.classList.toggle("active", b.dataset.tab === name));
    ["compose", "messages", "devices", "audit"].forEach((n) => $("tab-" + n).classList.toggle("hidden", n !== name));
    if (name === "messages") refreshMessages().catch(alert);
    if (name === "devices") refreshDevices().catch(alert);
    if (name === "audit") refreshAudit().catch(alert);
  }

  $("btnLogin").addEventListener("click", async () => {
    adminToken = $("tokenInput").value.trim();
    $("loginErr").classList.add("hidden");
    try {
      await api("/admin/api/devices");
      $("tokenInput").value = "";
      $("loginCard").classList.add("hidden");
      $("adminApp").classList.remove("hidden");
      $("btnLogout").classList.remove("hidden");
      $("authStatus").textContent = "Authenticated (in-memory)";
      loadLangFields();
    } catch (err) {
      adminToken = "";
      $("loginErr").textContent = err.message;
      $("loginErr").classList.remove("hidden");
    }
  });

  $("btnLogout").addEventListener("click", () => {
    adminToken = "";
    $("adminApp").classList.add("hidden");
    $("btnLogout").classList.add("hidden");
    $("loginCard").classList.remove("hidden");
    $("authStatus").textContent = "Signed out";
  });

  document.querySelectorAll("[data-tab]").forEach((b) => b.addEventListener("click", () => switchTab(b.dataset.tab)));
  document.querySelectorAll("[data-lang]").forEach((b) => b.addEventListener("click", () => {
    saveLangFields();
    currentLang = b.dataset.lang;
    document.querySelectorAll("[data-lang]").forEach((x) => x.classList.toggle("active", x.dataset.lang === currentLang));
    loadLangFields();
  }));
  $("msgTitle").addEventListener("input", () => { saveLangFields(); renderPreview(); });
  $("msgBody").addEventListener("input", () => { saveLangFields(); renderPreview(); });
  $("tplSelect").addEventListener("change", () => {
    const tpl = templates[$("tplSelect").value];
    if (!tpl) return;
    $("msgType").value = tpl.type;
    ["uk", "ru", "en", "cs", "pl"].forEach((l) => {
      titles[l] = tpl.titles[l] || "";
      bodies[l] = tpl.bodies[l] || "";
    });
    loadLangFields();
  });

  $("btnPreviewCount").addEventListener("click", async () => {
    const res = await api("/admin/api/messages/preview", {
      method: "POST",
      body: JSON.stringify(collectPayload("draft"))
    });
    $("composeStatus").textContent = "Estimated recipients: " + res.recipient_count;
  });

  $("btnSaveDraft").addEventListener("click", async () => {
    const res = await api("/admin/api/messages", {
      method: "POST",
      body: JSON.stringify(collectPayload("draft"))
    });
    editingId = res.id;
    $("composeStatus").textContent = "Saved draft " + res.id.slice(0, 8);
  });

  $("btnSendMsg").addEventListener("click", async () => {
    const preview = await api("/admin/api/messages/preview", {
      method: "POST",
      body: JSON.stringify(collectPayload("draft"))
    });
    const isScheduled = $("sendAt").value.trim() && Date.parse($("sendAt").value.trim()) > Date.now();
    if (!confirm((isScheduled ? "Schedule" : "Send") + " this message to " + preview.recipient_count + " device(s)?")) return;
    const payload = collectPayload(isScheduled ? "scheduled" : "sent");
    const res = await api("/admin/api/messages", { method: "POST", body: JSON.stringify(payload) });
    editingId = "";
    $("composeStatus").textContent = "Saved (" + res.status + ") " + res.id.slice(0, 8);
    refreshMessages().catch(() => {});
  });

  $("btnRefreshMsgs").addEventListener("click", () => refreshMessages().catch(alert));
  $("btnRefreshDevices").addEventListener("click", () => refreshDevices().catch(alert));
  $("btnRefreshAudit").addEventListener("click", () => refreshAudit().catch(alert));
})();`;

  return new Response(js, {
    status: 200,
    headers: {
      "Content-Type": "application/javascript; charset=utf-8",
      ...SECURITY_HEADERS,
    },
  });
}
