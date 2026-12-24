# ShiftPlan Worker & Admin CLI Tools

**Quick start (all tools in one interactive menu):**
```bash
python3 tools/shiftplan_cli.py   # or ./tools/shiftplan_cli.sh / tools\shiftplan_cli.bat
```
Type `?N` inside the menu to see detailed descriptions and requirements for any tool.

All scripts read secrets from environment variables only (never hardcode or commit `ADMIN_TOKEN` or signing keys).

```bash
export SHIFTPLAN_WORKER_URL="https://shiftplan.az19602012.workers.dev"
export SHIFTPLAN_ADMIN_TOKEN="YOUR_STRONG_RANDOM_TOKEN"
```

## 1. Run all tests (no live Cloudflare account required)
```bash
python3 tools/worker_tool.py test
```
Runs:
- `node --test worker/tests/worker.test.mjs` (in-memory SQLite D1 shim via Node 22 `node:sqlite`)
- Python syntax checks for all new CLI scripts
- `python3 tools/verify_update_system.py --offline`

## 2. Local Worker + D1 dev server
```bash
cp worker/wrangler.toml.example worker/wrangler.toml
# Fill database_id in worker/wrangler.toml
python3 tools/worker_tool.py dev
```

## 3. Send, list, and revoke news / update messages
```bash
python3 tools/manage_messages.py list
python3 tools/manage_messages.py send \
  --type news \
  --title-en "Maintenance" --body-en "Short window tonight." \
  --title-uk "Технічні роботи" --body-uk "Коротке вікно ввечері." \
  --target-type all
python3 tools/manage_messages.py revoke <MESSAGE_UUID>
```
For `--type update`, `--url` must strictly start with `https://github.com/Lenstwim/shiftplan/releases/`.

## 4. List & delete registered devices
```bash
python3 tools/manage_devices.py list
python3 tools/manage_devices.py delete <DEVICE_UUID>
```

## 5. D1 backup & confirmed deploy
```bash
python3 tools/worker_tool.py backup-d1 --db-name shiftplan-db --out d1_backup.sql
python3 tools/worker_tool.py deploy
```

## 6. Cloudflare Web Dashboard Deployment Steps (without altering existing `/share`)
1. Open Cloudflare Dashboard → **Storage & Databases → D1** → select `shiftplan-db` → **Console**.
2. Paste and execute `worker/migrations/0001_devices_and_messages.sql` (uses `CREATE TABLE IF NOT EXISTS`, preserving your existing `shares` table untouched).
3. Open **Workers & Pages → shiftplan → Settings → Variables and Secrets** → add Secret `ADMIN_TOKEN` (32+ random characters).
4. Recommended extra protection: in **Zero Trust → Access → Applications**, create a Self-Hosted application protecting `shiftplan.az19602012.workers.dev/admin*` with your email allowlist.
5. Deploy `worker/src/index.js` + `worker/src/admin.js` + `worker/src/utils.js` (via `python3 tools/worker_tool.py deploy` after verifying locally).

## 7. Quick `curl` Verification Checks
```bash
# Health check
curl -sS https://shiftplan.az19602012.workers.dev/health

# Existing /share compatibility
curl -sS -X POST -H "Content-Type: application/json" -d '{"ok":true}' https://shiftplan.az19602012.workers.dev/share

# Register test device
curl -sS -X POST -H "Content-Type: application/json" \
  -d '{"manufacturer":"Test","model":"CLI","android_version":"15","app_version":"1.0.6"}' \
  https://shiftplan.az19602012.workers.dev/register

# Unauthorized admin check (expect HTTP 401)
curl -i -sS https://shiftplan.az19602012.workers.dev/admin/api/devices

# Authorized admin check
curl -sS -H "Authorization: Bearer $SHIFTPLAN_ADMIN_TOKEN" https://shiftplan.az19602012.workers.dev/admin/api/devices
```
