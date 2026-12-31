const BASE_CSS = `
:root {
  --bg: #0b0c0f;
  --surface: #13151a;
  --surface-2: #191c24;
  --border: #252936;
  --text: #f3f4f6;
  --muted: #98a1b3;
  --accent: #e8b04b;
  --accent-ink: #111216;
  --ok: #2dd4bf;
  --ok-bg: rgba(45, 212, 191, 0.12);
  --warn: #f59e0b;
  --warn-bg: rgba(245, 158, 11, 0.13);
  --err: #f87171;
  --err-bg: rgba(248, 113, 113, 0.13);
  --info: #60a5fa;
  --info-bg: rgba(96, 165, 250, 0.13);
  --radius: 10px;
}
* { box-sizing: border-box; }
html, body {
  margin: 0;
  padding: 0;
  background: var(--bg);
  color: var(--text);
  font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Inter, sans-serif;
  line-height: 1.45;
  -webkit-font-smoothing: antialiased;
}
a { color: var(--accent); text-decoration: none; }
a:hover { text-decoration: underline; }
.mono { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 0.84em; }
.topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  background: rgba(11, 12, 15, 0.94);
  border-bottom: 1px solid var(--border);
  backdrop-filter: blur(8px);
}
.topbar-inner {
  max-width: 980px;
  margin: 0 auto;
  padding: 12px 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.brand {
  display: flex;
  align-items: center;
  gap: 9px;
  font-weight: 700;
  letter-spacing: 0.04em;
  font-size: 0.98rem;
  color: var(--text);
}
.brand-mark {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  background: var(--accent);
  color: var(--accent-ink);
  display: grid;
  place-items: center;
  font-size: 0.78rem;
  font-weight: 900;
}
.nav { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.nav a, .nav button {
  font-size: 0.86rem;
  font-weight: 600;
  color: var(--muted);
  padding: 6px 10px;
  border-radius: 7px;
  border: 1px solid transparent;
  background: transparent;
  cursor: pointer;
}
.nav a.active { color: var(--text); background: var(--surface-2); border-color: var(--border); }
.nav a:hover, .nav button:hover { color: var(--text); text-decoration: none; background: var(--surface); }
.wrap { max-width: 980px; margin: 0 auto; padding: 18px 16px 56px; }
h1 { font-size: 1.38rem; margin: 0 0 6px; letter-spacing: -0.015em; }
h2 { font-size: 1.05rem; margin: 0 0 10px; }
.sub { color: var(--muted); font-size: 0.9rem; margin: 0 0 18px; }
.card {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 16px;
  margin-bottom: 12px;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  flex-wrap: wrap;
}
.row { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.grid-2 { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 10px; }
.stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 10px;
  margin-bottom: 16px;
}
.stat {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 12px 14px;
}
.stat-label { font-size: 0.74rem; text-transform: uppercase; letter-spacing: 0.06em; color: var(--muted); }
.stat-val { font-size: 1.25rem; font-weight: 700; margin-top: 2px; font-variant-numeric: tabular-nums; }
.badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 8px;
  border-radius: 6px;
  font-size: 0.75rem;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.04em;
  border: 1px solid transparent;
}
.b-ok { background: var(--ok-bg); color: var(--ok); border-color: rgba(45, 212, 191, 0.25); }
.b-warn { background: var(--warn-bg); color: var(--warn); border-color: rgba(245, 158, 11, 0.25); }
.b-err { background: var(--err-bg); color: var(--err); border-color: rgba(248, 113, 113, 0.25); }
.b-info { background: var(--info-bg); color: var(--info); border-color: rgba(96, 165, 250, 0.25); }
.b-muted { background: var(--surface-2); color: var(--muted); border-color: var(--border); }
label { display: block; font-size: 0.82rem; color: var(--muted); margin-bottom: 5px; font-weight: 500; }
input, select, textarea {
  width: 100%;
  padding: 11px 12px;
  border-radius: 8px;
  border: 1px solid var(--border);
  background: var(--bg);
  color: var(--text);
  font-size: 0.96rem;
  outline: none;
}
input:focus, select:focus, textarea:focus { border-color: var(--accent); }
.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 10px 14px;
  border-radius: 8px;
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--text);
  font-size: 0.9rem;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
}
.btn:hover { border-color: #3a4154; text-decoration: none; }
.btn:disabled { opacity: 0.55; cursor: not-allowed; }
.btn-primary { background: var(--accent); color: var(--accent-ink); border-color: var(--accent); }
.btn-primary:hover { filter: brightness(1.06); }
.btn-danger { background: var(--err-bg); color: var(--err); border-color: rgba(248, 113, 113, 0.35); }
.btn-sm { padding: 7px 10px; font-size: 0.82rem; }
.tabs {
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 6px;
  margin-bottom: 14px;
  border-bottom: 1px solid var(--border);
}
.tab {
  padding: 8px 13px;
  border-radius: 7px;
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--muted);
  background: transparent;
  border: 1px solid transparent;
  cursor: pointer;
  white-space: nowrap;
}
.tab.active { background: var(--surface-2); color: var(--text); border-color: var(--border); }
.notice {
  border-radius: 8px;
  padding: 11px 13px;
  font-size: 0.86rem;
  margin-bottom: 14px;
  border: 1px solid var(--border);
  background: var(--surface-2);
  color: var(--muted);
}
.notice.err { background: var(--err-bg); border-color: rgba(248, 113, 113, 0.35); color: #fecaca; }
.notice.ok { background: var(--ok-bg); border-color: rgba(45, 212, 191, 0.35); color: #99f6e4; }
.notice.warn { background: var(--warn-bg); border-color: rgba(245, 158, 11, 0.35); color: #fde68a; }
.auth-box { max-width: 400px; margin: 48px auto; }
.file-meta { font-size: 0.82rem; color: var(--muted); margin-top: 6px; display: flex; gap: 10px; flex-wrap: wrap; }
.tag {
  font-size: 0.74rem;
  padding: 2px 7px;
  border-radius: 5px;
  background: var(--surface-2);
  border: 1px solid var(--border);
  color: #cbd5e1;
}
.hidden { display: none !important; }
.mt-8 { margin-top: 8px; }
.mt-12 { margin-top: 12px; }
.mb-12 { margin-bottom: 12px; }
.key-reveal {
  background: var(--bg);
  border: 1px solid var(--accent);
  border-radius: 8px;
  padding: 12px;
  word-break: break-all;
}
.empty { text-align: center; padding: 32px 16px; color: var(--muted); font-size: 0.92rem; }
@media (max-width: 560px) {
  .topbar-inner { padding: 10px 12px; }
  .wrap { padding: 14px 12px 48px; }
  .btn { width: auto; }
  .card-actions { width: 100%; }
  .card-actions .btn { flex: 1; }
}
`;

function layoutHtml(title: string, active: 'connect', bodyContent: string, scriptContent: string): string {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
  <title>${title} — SaltVault</title>
  <style>${BASE_CSS}</style>
</head>
<body>
  <header class="topbar">
    <div class="topbar-inner">
      <a class="brand" href="/connect">
        <span class="brand-mark">SV</span>
        <span>SALTVAULT</span>
      </a>
      <nav class="nav" aria-label="Primary">
        <a href="/connect" class="${active === 'connect' ? 'active' : ''}">Connect</a>
        <button id="btn-logout" class="hidden" type="button">Sign out</button>
      </nav>
    </div>
  </header>
  <main class="wrap">
    <section id="auth-gate" class="auth-box hidden">
      <div class="card">
        <h1>SaltVault Admin</h1>
        <p class="sub">Enter your admin password to manage Telegram session slots.</p>
        <div id="auth-err" class="notice err hidden"></div>
        <form id="auth-form">
          <label for="admin-pw">Admin password</label>
          <input id="admin-pw" type="password" autocomplete="current-password" required placeholder="Password" />
          <div class="mt-12">
            <button class="btn btn-primary" type="submit" style="width:100%">Unlock SaltVault</button>
          </div>
        </form>
      </div>
    </section>
    <section id="app-main" class="hidden">
      ${bodyContent}
    </section>
  </main>
  <script>
    function fmtBytes(n) {
      n = Number(n || 0);
      if (n < 1024) return n + ' B';
      const u = ['KB', 'MB', 'GB', 'TB'];
      let i = -1;
      do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
      return n.toFixed(n >= 100 ? 0 : n >= 10 ? 1 : 2) + ' ' + u[i];
    }
    function fmtTime(sec) {
      if (!sec) return '—';
      const d = new Date(Number(sec) * 1000);
      return d.toLocaleString(undefined, { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' });
    }
    function el(tag, attrs, children) {
      const node = document.createElement(tag);
      if (attrs) {
        for (const k of Object.keys(attrs)) {
          if (k === 'className') node.className = attrs[k];
          else if (k === 'text') node.textContent = attrs[k];
          else if (k.startsWith('on') && typeof attrs[k] === 'function') node.addEventListener(k.slice(2).toLowerCase(), attrs[k]);
          else if (attrs[k] !== null && attrs[k] !== undefined) node.setAttribute(k, String(attrs[k]));
        }
      }
      if (children) {
        for (const c of children) {
          if (c === null || c === undefined) continue;
          node.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
        }
      }
      return node;
    }
    async function apiFetch(url, opts) {
      const o = Object.assign({ headers: { 'content-type': 'application/json' }, credentials: 'same-origin' }, opts || {});
      const res = await fetch(url, o);
      const data = await res.json().catch(() => ({ ok: false, error: { message: 'Unexpected server response' } }));
      if (res.status === 401 && url !== '/api/admin/login' && url !== '/api/admin/me') {
        showAuthGate();
      }
      return { res, data };
    }
    function showAuthGate() {
      document.getElementById('auth-gate').classList.remove('hidden');
      document.getElementById('app-main').classList.add('hidden');
      document.getElementById('btn-logout').classList.add('hidden');
    }
    function showApp() {
      document.getElementById('auth-gate').classList.add('hidden');
      document.getElementById('app-main').classList.remove('hidden');
      document.getElementById('btn-logout').classList.remove('hidden');
    }
    document.getElementById('auth-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const errBox = document.getElementById('auth-err');
      errBox.classList.add('hidden');
      const pw = document.getElementById('admin-pw').value;
      const { res, data } = await apiFetch('/api/admin/login', {
        method: 'POST',
        body: JSON.stringify({ password: pw })
      });
      if (!res.ok || !data.ok) {
        errBox.textContent = (data.error && data.error.message) || 'Login failed.';
        errBox.classList.remove('hidden');
        return;
      }
      document.getElementById('admin-pw').value = '';
      showApp();
      if (typeof window.__svInit === 'function') window.__svInit();
    });
    document.getElementById('btn-logout').addEventListener('click', async () => {
      await apiFetch('/api/admin/logout', { method: 'POST' });
      showAuthGate();
    });
    (async () => {
      const { data } = await apiFetch('/api/admin/me', { method: 'GET' });
      if (data && data.authenticated) {
        showApp();
        if (typeof window.__svInit === 'function') window.__svInit();
      } else {
        showAuthGate();
      }
    })();
    ${scriptContent}
  </script>
</body>
</html>`;
}

export function renderConnectPage(): string {
  const body = `
    <div class="row" style="justify-content:space-between;align-items:flex-start;">
      <div>
        <h1>Telegram Connect</h1>
        <p class="sub">Sign in your second Telegram account into separate session slots. Each slot holds its own MTProto session encrypted in D1.</p>
      </div>
      <div class="row">
        <button id="btn-refresh-slots" class="btn btn-sm" type="button">Refresh</button>
        <button id="btn-add-slot" class="btn btn-sm btn-primary" type="button">+ Add Slot</button>
      </div>
    </div>
    <div class="notice warn">
      <strong>Account safety:</strong> Use your <strong>second</strong> Telegram account only. Separate slots prevent <span class="mono">AUTH_KEY_DUPLICATED</span> when tools run in parallel. Verification codes and 2FA passwords are encrypted transiently, wiped immediately after use, and never written to GitHub Actions logs or inputs.
    </div>
    <div id="connect-banner" class="notice hidden"></div>
    <div id="slots-container"></div>
  `;

  const script = `
    let activeJobBySlot = {};
    let pollTimer = null;

    function showBanner(msg, kind) {
      const b = document.getElementById('connect-banner');
      if (!msg) { b.classList.add('hidden'); return; }
      b.className = 'notice ' + (kind || '');
      b.textContent = msg;
      b.classList.remove('hidden');
    }

    function statusBadge(slot) {
      if (slot.status === 'connected') {
        if (slot.lease_state === 'flood_wait') return el('span', { className: 'badge b-err', text: 'Flood Wait' });
        if (slot.lease_state === 'leased') return el('span', { className: 'badge b-info', text: 'Leased' });
        if (slot.lease_state === 'cooldown') return el('span', { className: 'badge b-warn', text: 'Cooldown' });
        return el('span', { className: 'badge b-ok', text: 'Connected' });
      }
      if (slot.status === 'logging_in') return el('span', { className: 'badge b-warn', text: 'Logging In' });
      if (slot.status === 'error') return el('span', { className: 'badge b-err', text: 'Error' });
      if (slot.status === 'logged_out') return el('span', { className: 'badge b-muted', text: 'Logged Out' });
      return el('span', { className: 'badge b-muted', text: 'Empty' });
    }

    function humanJobStatus(status) {
      const map = {
        queued: 'Queued GitHub Actions runner...',
        starting: 'Starting GitHub Actions job...',
        requesting_code: 'Requesting Telegram verification code...',
        awaiting_code: 'Code sent! Check Telegram on your phone and enter it below.',
        verifying_code: 'Verifying code with Telegram...',
        awaiting_2fa: 'Two-step verification enabled. Enter your Telegram 2FA password below.',
        verifying_2fa: 'Verifying 2FA password...',
        completed: 'Connected! Encrypted session stored in D1.',
        failed: 'Login failed.',
        expired: 'Login timed out before completing.',
        cancelled: 'Login cancelled.'
      };
      return map[status] || status;
    }

    async function loadSlots() {
      const { res, data } = await apiFetch('/api/admin/slots');
      if (!res.ok || !data.ok) return;
      renderSlots(data.slots || []);
    }

    async function startLogin(slotId, phone, btn) {
      if (!phone) { showBanner('Enter your phone number in international format (e.g. +2348012345678).', 'err'); return; }
      btn.disabled = true;
      showBanner('');
      const { res, data } = await apiFetch('/api/connect/start', {
        method: 'POST',
        body: JSON.stringify({ slot_id: slotId, phone })
      });
      btn.disabled = false;
      if (!res.ok || !data.ok) {
        showBanner((data.error && data.error.message) || 'Could not start login.', 'err');
        return;
      }
      activeJobBySlot[slotId] = data.job;
      startPolling();
      loadSlots();
    }

    async function submitCode(slotId, jobId, code, btn) {
      btn.disabled = true;
      const { res, data } = await apiFetch('/api/connect/jobs/' + encodeURIComponent(jobId) + '/code', {
        method: 'POST',
        body: JSON.stringify({ code })
      });
      btn.disabled = false;
      if (!res.ok || !data.ok) {
        showBanner((data.error && data.error.message) || 'Could not submit code.', 'err');
        return;
      }
      activeJobBySlot[slotId] = data.job;
      loadSlots();
    }

    async function submit2fa(slotId, jobId, password, btn) {
      btn.disabled = true;
      const { res, data } = await apiFetch('/api/connect/jobs/' + encodeURIComponent(jobId) + '/2fa', {
        method: 'POST',
        body: JSON.stringify({ password })
      });
      btn.disabled = false;
      if (!res.ok || !data.ok) {
        showBanner((data.error && data.error.message) || 'Could not submit 2FA password.', 'err');
        return;
      }
      activeJobBySlot[slotId] = data.job;
      loadSlots();
    }

    async function cancelJob(slotId, jobId) {
      await apiFetch('/api/connect/jobs/' + encodeURIComponent(jobId) + '/cancel', { method: 'POST' });
      delete activeJobBySlot[slotId];
      loadSlots();
    }

    async function logoutSlot(slotId) {
      if (!confirm('Log out ' + slotId + '? This deletes its stored encrypted session from D1 and drops any active lease.')) return;
      const { res, data } = await apiFetch('/api/admin/slots/' + encodeURIComponent(slotId) + '/logout', { method: 'POST' });
      if (!res.ok || !data.ok) {
        showBanner((data.error && data.error.message) || 'Failed to log out slot.', 'err');
        return;
      }
      delete activeJobBySlot[slotId];
      showBanner(slotId + ' logged out and session cleared.', 'ok');
      loadSlots();
    }

    function renderSlots(slots) {
      const box = document.getElementById('slots-container');
      box.innerHTML = '';
      for (const s of slots) {
        const job = activeJobBySlot[s.id];
        const card = el('div', { className: 'card', 'data-slot-id': s.id });

        const titleWrap = el('div', {}, [
          el('div', { className: 'row' }, [
            el('strong', { text: s.label }),
            el('span', { className: 'mono', style: 'color:var(--muted)', text: s.id }),
            statusBadge(s)
          ]),
          s.status === 'connected'
            ? el('div', { className: 'file-meta' }, [
                el('span', { text: s.tg_username ? '@' + s.tg_username : ('ID ' + (s.tg_user_id || '?')) }),
                el('span', { text: s.tg_phone_masked || '' }),
                el('span', { text: (s.is_premium ? 'Premium' : 'Free') + ' · Max ' + fmtBytes(s.max_upload_bytes) + '/file' }),
                s.last_login_at ? el('span', { text: 'Logged in ' + fmtTime(s.last_login_at) }) : null
              ])
            : el('div', { className: 'file-meta' }, [
                el('span', { text: s.last_error ? ('Last error: ' + s.last_error) : 'Not connected yet.' })
              ])
        ]);

        const headActions = el('div', { className: 'row' });
        if (s.status === 'connected') {
          headActions.appendChild(el('button', {
            className: 'btn btn-sm btn-danger',
            type: 'button',
            text: 'Log out',
            onClick: () => logoutSlot(s.id)
          }));
        }

        card.appendChild(el('div', { className: 'card-head' }, [titleWrap, headActions]));

        if (s.lease_state === 'leased') {
          card.appendChild(el('div', { className: 'notice mt-12', text: 'Currently leased by ' + (s.lease_holder_label || 'tool') + ' until ' + fmtTime(s.lease_expires_at) + '.' }));
        }
        if (s.flood_wait_until) {
          card.appendChild(el('div', { className: 'notice err mt-12', text: 'Telegram flood wait active until ' + fmtTime(s.flood_wait_until) + '.' }));
        }

        // Interactive login state machine
        const flow = el('div', { className: 'mt-12' });
        if (job && ['queued','starting','requesting_code','awaiting_code','verifying_code','awaiting_2fa','verifying_2fa'].includes(job.status)) {
          flow.appendChild(el('div', { className: 'notice ' + (job.error_message ? 'err' : 'warn'), text: job.error_message || humanJobStatus(job.status) }));

          if (job.status === 'awaiting_code') {
            const codeInput = el('input', { type: 'text', inputMode: 'numeric', autocomplete: 'one-time-code', placeholder: '5-digit Telegram code' });
            const codeBtn = el('button', { className: 'btn btn-primary', type: 'button', text: 'Verify Code' });
            codeBtn.addEventListener('click', () => submitCode(s.id, job.id, codeInput.value.trim(), codeBtn));
            flow.appendChild(el('div', { className: 'row mt-8' }, [
              el('div', { style: 'flex:1;min-width:160px' }, [codeInput]),
              codeBtn,
              el('button', { className: 'btn btn-sm', type: 'button', text: 'Cancel', onClick: () => cancelJob(s.id, job.id) })
            ]));
          } else if (job.status === 'awaiting_2fa') {
            const pwInput = el('input', { type: 'password', autocomplete: 'off', placeholder: 'Telegram 2FA cloud password' });
            const pwBtn = el('button', { className: 'btn btn-primary', type: 'button', text: 'Submit 2FA' });
            pwBtn.addEventListener('click', () => submit2fa(s.id, job.id, pwInput.value, pwBtn));
            flow.appendChild(el('div', { className: 'row mt-8' }, [
              el('div', { style: 'flex:1;min-width:160px' }, [pwInput]),
              pwBtn,
              el('button', { className: 'btn btn-sm', type: 'button', text: 'Cancel', onClick: () => cancelJob(s.id, job.id) })
            ]));
          } else {
            flow.appendChild(el('button', { className: 'btn btn-sm', type: 'button', text: 'Cancel login', onClick: () => cancelJob(s.id, job.id) }));
          }
        } else {
          if (job && job.status === 'completed') {
            flow.appendChild(el('div', { className: 'notice ok', text: 'Connected successfully! Session is stored encrypted.' }));
          } else if (job && (job.status === 'failed' || job.status === 'expired')) {
            flow.appendChild(el('div', { className: 'notice err', text: (job.error_message || humanJobStatus(job.status)) }));
          }
          const phoneInput = el('input', {
            type: 'tel',
            placeholder: '+2348012345678',
            autocomplete: 'tel',
            'aria-label': 'Phone number for ' + s.label
          });
          const startBtn = el('button', {
            className: s.status === 'connected' ? 'btn' : 'btn btn-primary',
            type: 'button',
            text: s.status === 'connected' ? 'Re-login' : 'Send Code'
          });
          startBtn.addEventListener('click', () => startLogin(s.id, phoneInput.value.trim(), startBtn));
          flow.appendChild(el('div', { className: 'row' }, [
            el('div', { style: 'flex:1;min-width:180px' }, [phoneInput]),
            startBtn
          ]));
        }

        card.appendChild(flow);
        box.appendChild(card);
      }
    }

    function startPolling() {
      if (pollTimer) return;
      pollTimer = setInterval(async () => {
        const entries = Object.entries(activeJobBySlot).filter(([, j]) =>
          j && ['queued','starting','requesting_code','awaiting_code','verifying_code','awaiting_2fa','verifying_2fa'].includes(j.status)
        );
        if (entries.length === 0) {
          clearInterval(pollTimer);
          pollTimer = null;
          return;
        }
        let changed = false;
        for (const [slotId, job] of entries) {
          const { res, data } = await apiFetch('/api/connect/jobs/' + encodeURIComponent(job.id));
          if (res.ok && data.ok && data.job) {
            if (data.job.status !== job.status || data.job.error_message !== job.error_message) {
              activeJobBySlot[slotId] = data.job;
              changed = true;
            }
          }
        }
        if (changed) loadSlots();
      }, 2500);
    }

    document.getElementById('btn-refresh-slots').addEventListener('click', loadSlots);
    document.getElementById('btn-add-slot').addEventListener('click', async () => {
      const label = prompt('Label for new slot (e.g. Slot 4):');
      if (!label) return;
      const { res, data } = await apiFetch('/api/admin/slots', {
        method: 'POST',
        body: JSON.stringify({ label })
      });
      if (!res.ok || !data.ok) {
        showBanner((data.error && data.error.message) || 'Could not add slot.', 'err');
        return;
      }
      loadSlots();
    });

    window.__svInit = function() {
      loadSlots();
    };
  `;

  return layoutHtml('Connect', 'connect', body, script);
}

export function renderHomePage(retiredLibrary = false): string {
  const statusTag = retiredLibrary ? 'Retired Route (410 Gone)' : 'Control Plane';
  const heading = retiredLibrary ? 'Web file library retired' : 'SaltVault moved to Android';
  const desc = retiredLibrary
    ? 'The browser file manager has been retired because the SaltVault file index now lives directly inside each private Telegram channel.'
    : 'SaltVault is now a native Android app with background MTProto transfers, per-tool private channels, and Telegram-resident indexing.';
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
  <title>SaltVault</title>
  <style>${BASE_CSS}</style>
</head>
<body>
  <header class="topbar">
    <div class="topbar-inner">
      <a class="brand" href="/connect">
        <span class="brand-mark">SV</span>
        <span>SALTVAULT</span>
      </a>
      <nav class="nav" aria-label="Primary">
        <a href="/connect">Connect</a>
      </nav>
    </div>
  </header>
  <main class="wrap">
    <section class="auth-box" style="max-width:560px;margin:48px auto;">
      <div class="card">
        <div class="sub" style="margin:0 0 8px;text-transform:uppercase;letter-spacing:0.08em;font-size:12px;">${statusTag}</div>
        <h1 style="margin:0 0 10px;">${heading}</h1>
        <p class="sub" style="margin:0 0 20px;">${desc}</p>
        <div class="row" style="gap:10px;flex-wrap:wrap;">
          <a class="btn btn-primary" href="/connect">Open Connect (fallback)</a>
          <a class="btn" href="https://github.com/motionssalt/saltvault/releases">Android APK releases</a>
        </div>
        <p class="sub" style="margin:18px 0 0;font-size:12px;">
          This Worker handles session slots, encrypted keys, leases, and channel registry only. Zero file names, index rows, or file bytes pass through Cloudflare.
        </p>
      </div>
    </section>
  </main>
</body>
</html>`;
}
