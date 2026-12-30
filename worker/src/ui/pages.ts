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

function layoutHtml(title: string, active: 'connect' | 'library', bodyContent: string, scriptContent: string): string {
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
      <a class="brand" href="/library">
        <span class="brand-mark">SV</span>
        <span>SALTVAULT</span>
      </a>
      <nav class="nav" aria-label="Primary">
        <a href="/library" class="${active === 'library' ? 'active' : ''}">Library</a>
        <a href="/connect" class="${active === 'connect' ? 'active' : ''}">Connect</a>
        <button id="btn-logout" class="hidden" type="button">Sign out</button>
      </nav>
    </div>
  </header>
  <main class="wrap">
    <section id="auth-gate" class="auth-box hidden">
      <div class="card">
        <h1>SaltVault Admin</h1>
        <p class="sub">Enter your admin password to manage ${active === 'connect' ? 'Telegram session slots' : 'files, spaces, and API keys'}.</p>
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

export function renderLibraryPage(): string {
  const body = `
    <div class="row" style="justify-content:space-between;align-items:flex-start;">
      <div>
        <h1>SaltVault Library</h1>
        <p class="sub">Control plane index only — files open natively in Telegram, never streamed through this Worker.</p>
      </div>
      <a class="btn btn-sm" href="/connect">Manage Logins</a>
    </div>

    <div class="stats" id="stats-row">
      <div class="stat"><div class="stat-label">Files Ready</div><div class="stat-val" id="st-files">—</div></div>
      <div class="stat"><div class="stat-label">Indexed Size</div><div class="stat-val" id="st-bytes">—</div></div>
      <div class="stat"><div class="stat-label">Slots Free</div><div class="stat-val" id="st-slots">—</div></div>
      <div class="stat"><div class="stat-label">Channels Today</div><div class="stat-val" id="st-cap">—</div></div>
    </div>

    <div class="tabs" role="tablist">
      <button class="tab active" data-tab="files" type="button">Files</button>
      <button class="tab" data-tab="spaces" type="button">Spaces</button>
      <button class="tab" data-tab="keys" type="button">API Keys</button>
      <button class="tab" data-tab="slots" type="button">Slots</button>
    </div>

    <div id="lib-banner" class="notice hidden"></div>

    <section id="tab-files">
      <div class="card">
        <div class="row">
          <div style="flex:2;min-width:170px">
            <input id="search-q" type="search" placeholder="Search name, caption, tag..." aria-label="Search files" />
          </div>
          <div style="flex:1;min-width:130px">
            <select id="filter-space" aria-label="Filter by space"><option value="">All spaces</option></select>
          </div>
          <div style="flex:1;min-width:120px">
            <select id="filter-status" aria-label="Filter by status">
              <option value="ready">Ready</option>
              <option value="all">All statuses</option>
              <option value="delete_requested">Delete pending</option>
              <option value="uploading">Uploading</option>
            </select>
          </div>
          <button id="btn-search" class="btn btn-primary" type="button">Search</button>
        </div>
      </div>
      <div id="files-list"></div>
    </section>

    <section id="tab-spaces" class="hidden">
      <div class="card">
        <h2>Attach Existing Channel or Group</h2>
        <p class="sub" style="margin-bottom:10px">Attach an existing private Telegram channel/group without counting toward the daily new-channel limit.</p>
        <form id="attach-space-form" class="grid-2">
          <div><label for="sp-name">Space name</label><input id="sp-name" required placeholder="e.g. renders" /></div>
          <div><label for="sp-chan">Channel / group ID</label><input id="sp-chan" required placeholder="e.g. 2145678901 or -100..." /></div>
          <div><label for="sp-kind">Type</label><select id="sp-kind"><option value="channel">Private channel</option><option value="supergroup">Supergroup</option><option value="group">Group</option></select></div>
          <div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit" style="width:100%">Attach Space</button></div>
        </form>
      </div>
      <div id="spaces-list"></div>
    </section>

    <section id="tab-keys" class="hidden">
      <div class="card">
        <h2>Create Per-Tool API Key</h2>
        <p class="sub" style="margin-bottom:10px">Give each trusted tool its own revocable key. Note: space restrictions and quotas are enforced by the client and index, not by Telegram.</p>
        <form id="create-key-form" class="grid-2">
          <div><label for="key-label">Tool label</label><input id="key-label" required placeholder="e.g. video-editor-gha" /></div>
          <div><label for="key-spaces">Allowed spaces (comma-sep, optional)</label><input id="key-spaces" placeholder="All spaces" /></div>
          <div><label for="key-quota">Quota in GB (optional)</label><input id="key-quota" type="number" min="1" step="1" placeholder="Unlimited" /></div>
          <div style="display:flex;align-items:flex-end"><button class="btn btn-primary" type="submit" style="width:100%">Generate Key</button></div>
        </form>
        <div id="new-key-box" class="hidden mt-12 key-reveal">
          <div style="font-size:0.82rem;color:var(--accent);font-weight:700;margin-bottom:6px">Copy this API key now — it will never be shown again:</div>
          <div class="mono" id="new-key-val" style="margin-bottom:8px"></div>
          <button id="btn-copy-key" class="btn btn-sm btn-primary" type="button">Copy Key</button>
        </div>
      </div>
      <div id="keys-list"></div>
    </section>

    <section id="tab-slots" class="hidden">
      <div class="notice">
        Sessions stay encrypted in D1 and are only leased over HTTPS to one client at a time. To log in or log out a slot, open <a href="/connect">Connect</a>.
      </div>
      <div id="lib-slots-list"></div>
    </section>
  `;

  const script = `
    function showLibBanner(msg, kind) {
      const b = document.getElementById('lib-banner');
      if (!msg) { b.classList.add('hidden'); return; }
      b.className = 'notice ' + (kind || '');
      b.textContent = msg;
      b.classList.remove('hidden');
    }

    function fileStatusBadge(st) {
      if (st === 'ready') return el('span', { className: 'badge b-ok', text: 'Ready' });
      if (st === 'delete_requested') return el('span', { className: 'badge b-err', text: 'Delete pending' });
      if (st === 'uploading') return el('span', { className: 'badge b-warn', text: 'Uploading' });
      if (st === 'deleted') return el('span', { className: 'badge b-muted', text: 'Deleted' });
      return el('span', { className: 'badge b-err', text: st });
    }

    async function loadOverview() {
      const { res, data } = await apiFetch('/api/admin/overview');
      if (!res.ok || !data.ok) return;
      const fs = data.files_summary || {};
      const slots = data.slots || [];
      const free = slots.filter((s) => s.lease_state === 'free').length;
      const conn = slots.filter((s) => s.status === 'connected').length;
      const cap = data.daily_channels || { created_today: 0, limit_per_day: 5 };
      document.getElementById('st-files').textContent = String(fs.ready_files || 0);
      document.getElementById('st-bytes').textContent = fmtBytes(fs.ready_bytes || 0);
      document.getElementById('st-slots').textContent = free + ' / ' + conn;
      document.getElementById('st-cap').textContent = cap.created_today + ' / ' + cap.limit_per_day;
      renderLibSlots(slots);
    }

    async function loadSpaces() {
      const { res, data } = await apiFetch('/api/admin/spaces');
      if (!res.ok || !data.ok) return;
      const spaces = data.spaces || [];
      const sel = document.getElementById('filter-space');
      const cur = sel.value;
      sel.innerHTML = '';
      sel.appendChild(el('option', { value: '', text: 'All spaces' }));
      for (const s of spaces) {
        sel.appendChild(el('option', { value: s.slug, text: s.name }));
      }
      sel.value = cur;

      const list = document.getElementById('spaces-list');
      list.innerHTML = '';
      if (spaces.length === 0) {
        list.appendChild(el('div', { className: 'card empty', text: 'No spaces yet. Create one from the CLI or attach an existing Telegram channel above.' }));
        return;
      }
      for (const s of spaces) {
        list.appendChild(el('div', { className: 'card' }, [
          el('div', { className: 'card-head' }, [
            el('div', {}, [
              el('div', { className: 'row' }, [
                el('strong', { text: s.name }),
                el('span', { className: 'mono', style: 'color:var(--muted)', text: s.slug }),
                el('span', { className: 'badge ' + (s.status === 'ready' ? 'b-ok' : 'b-warn'), text: s.status }),
                s.attached_existing ? el('span', { className: 'badge b-info', text: 'Attached' }) : null
              ]),
              el('div', { className: 'file-meta' }, [
                el('span', { text: s.file_count + ' files' }),
                el('span', { text: fmtBytes(s.total_bytes) }),
                el('span', { className: 'mono', text: 'Channel ' + (s.tg_channel_id || 'pending') }),
                el('span', { text: s.tg_kind })
              ])
            ])
          ])
        ]));
      }
    }

    async function loadFiles() {
      const q = document.getElementById('search-q').value.trim();
      const sp = document.getElementById('filter-space').value;
      const st = document.getElementById('filter-status').value;
      const params = new URLSearchParams();
      if (q) params.set('q', q);
      if (sp) params.set('space', sp);
      if (st) params.set('status', st);
      params.set('limit', '100');

      const { res, data } = await apiFetch('/api/admin/files?' + params.toString());
      if (!res.ok || !data.ok) return;
      const files = data.files || [];
      const list = document.getElementById('files-list');
      list.innerHTML = '';
      if (files.length === 0) {
        list.appendChild(el('div', { className: 'card empty', text: 'No matching files found.' }));
        return;
      }
      for (const f of files) {
        const actions = el('div', { className: 'row card-actions' });
        if (f.telegram_url && f.telegram_url.startsWith('https://t.me/c/')) {
          actions.appendChild(el('a', {
            className: 'btn btn-sm btn-primary',
            href: f.telegram_url,
            target: '_blank',
            rel: 'noopener noreferrer',
            text: 'Open in Telegram'
          }));
        }
        if (f.status === 'ready') {
          const delBtn = el('button', {
            className: 'btn btn-sm btn-danger',
            type: 'button',
            text: 'Request Delete'
          });
          delBtn.addEventListener('click', async () => {
            if (!confirm('Request deletion of "' + f.name + '"? The next client using a leased slot (or delete job) will remove the message(s) from Telegram.')) return;
            const r = await apiFetch('/api/admin/files/' + encodeURIComponent(f.id), { method: 'DELETE' });
            if (r.res.ok) {
              showLibBanner('Delete requested for ' + f.name + '.', 'warn');
              loadFiles();
              loadOverview();
            }
          });
          actions.appendChild(delBtn);
        }

        const tagsRow = el('div', { className: 'row mt-8' });
        for (const t of (f.tags || [])) tagsRow.appendChild(el('span', { className: 'tag', text: '#' + t }));

        list.appendChild(el('div', { className: 'card' }, [
          el('div', { className: 'card-head' }, [
            el('div', { style: 'min-width:0;flex:1' }, [
              el('div', { className: 'row' }, [
                el('strong', { style: 'word-break:break-word', text: f.name }),
                fileStatusBadge(f.status)
              ]),
              el('div', { className: 'file-meta' }, [
                el('span', { text: f.space_name || f.space_slug || f.space_id }),
                el('span', { text: fmtBytes(f.total_size) }),
                f.part_count > 1 ? el('span', { text: f.part_count + ' parts' }) : el('span', { text: '1 msg' }),
                el('span', { className: 'mono', title: f.sha256, text: 'sha256:' + (f.sha256 || '').slice(0, 12) }),
                el('span', { text: fmtTime(f.created_at) })
              ]),
              (f.tags && f.tags.length > 0) ? tagsRow : null
            ]),
            actions
          ])
        ]));
      }
    }

    async function loadKeys() {
      const { res, data } = await apiFetch('/api/admin/api-keys');
      if (!res.ok || !data.ok) return;
      const keys = data.api_keys || [];
      const list = document.getElementById('keys-list');
      list.innerHTML = '';
      if (keys.length === 0) {
        list.appendChild(el('div', { className: 'card empty', text: 'No API keys created yet.' }));
        return;
      }
      for (const k of keys) {
        const revBtn = !k.revoked_at
          ? el('button', {
              className: 'btn btn-sm btn-danger',
              type: 'button',
              text: 'Revoke',
              onClick: async () => {
                if (!confirm('Revoke API key "' + k.label + '"?')) return;
                await apiFetch('/api/admin/api-keys/' + encodeURIComponent(k.id), { method: 'DELETE' });
                loadKeys();
              }
            })
          : null;
        list.appendChild(el('div', { className: 'card' }, [
          el('div', { className: 'card-head' }, [
            el('div', {}, [
              el('div', { className: 'row' }, [
                el('strong', { text: k.label }),
                el('span', { className: 'mono', style: 'color:var(--muted)', text: k.key_prefix + '...' }),
                el('span', { className: 'badge ' + (k.revoked_at ? 'b-err' : 'b-ok'), text: k.revoked_at ? 'Revoked' : 'Active' })
              ]),
              el('div', { className: 'file-meta' }, [
                el('span', { text: 'Spaces: ' + (k.allowed_spaces ? k.allowed_spaces.join(', ') : 'All') }),
                el('span', { text: 'Quota: ' + (k.quota_bytes ? fmtBytes(k.quota_bytes) : 'Unlimited') }),
                el('span', { text: 'Last used: ' + fmtTime(k.last_used_at) })
              ])
            ]),
            revBtn
          ])
        ]));
      }
    }

    function renderLibSlots(slots) {
      const list = document.getElementById('lib-slots-list');
      list.innerHTML = '';
      for (const s of slots) {
        const cls = s.lease_state === 'free' ? 'b-ok' : s.lease_state === 'leased' ? 'b-info' : s.lease_state === 'cooldown' ? 'b-warn' : s.lease_state === 'flood_wait' ? 'b-err' : 'b-muted';
        const forceBtn = s.lease_state === 'leased'
          ? el('button', {
              className: 'btn btn-sm btn-danger',
              type: 'button',
              text: 'Force Release',
              onClick: async () => {
                if (!confirm('Force release ' + s.id + '? A safety cooldown of ' + s.safety_cooldown_sec + 's will apply to avoid AUTH_KEY_DUPLICATED.')) return;
                await apiFetch('/api/admin/slots/' + encodeURIComponent(s.id) + '/force-release', { method: 'POST' });
                loadOverview();
              }
            })
          : null;
        list.appendChild(el('div', { className: 'card' }, [
          el('div', { className: 'card-head' }, [
            el('div', {}, [
              el('div', { className: 'row' }, [
                el('strong', { text: s.label }),
                el('span', { className: 'mono', style: 'color:var(--muted)', text: s.id }),
                el('span', { className: 'badge ' + cls, text: s.status === 'connected' ? s.lease_state : s.status })
              ]),
              el('div', { className: 'file-meta' }, [
                el('span', { text: s.tg_username ? '@' + s.tg_username : (s.tg_phone_masked || 'Not signed in') }),
                el('span', { text: (s.is_premium ? 'Premium' : 'Free') + ' · Max ' + fmtBytes(s.max_upload_bytes) }),
                s.lease_holder_label ? el('span', { text: 'Holder: ' + s.lease_holder_label + ' until ' + fmtTime(s.lease_expires_at) }) : null,
                s.cooldown_until ? el('span', { text: 'Cooldown until ' + fmtTime(s.cooldown_until) }) : null,
                s.flood_wait_until ? el('span', { text: 'Flood wait until ' + fmtTime(s.flood_wait_until) }) : null
              ])
            ]),
            forceBtn
          ])
        ]));
      }
    }

    document.querySelectorAll('.tab').forEach((btn) => {
      btn.addEventListener('click', () => {
        document.querySelectorAll('.tab').forEach((b) => b.classList.remove('active'));
        btn.classList.add('active');
        const target = btn.getAttribute('data-tab');
        ['files', 'spaces', 'keys', 'slots'].forEach((t) => {
          document.getElementById('tab-' + t).classList.toggle('hidden', t !== target);
        });
        if (target === 'files') loadFiles();
        if (target === 'spaces') loadSpaces();
        if (target === 'keys') loadKeys();
        if (target === 'slots') loadOverview();
      });
    });

    document.getElementById('btn-search').addEventListener('click', loadFiles);
    document.getElementById('filter-space').addEventListener('change', loadFiles);
    document.getElementById('filter-status').addEventListener('change', loadFiles);
    document.getElementById('search-q').addEventListener('keydown', (e) => { if (e.key === 'Enter') loadFiles(); });

    document.getElementById('attach-space-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const name = document.getElementById('sp-name').value.trim();
      const tg_channel_id = document.getElementById('sp-chan').value.trim();
      const tg_kind = document.getElementById('sp-kind').value;
      const { res, data } = await apiFetch('/api/admin/spaces/attach', {
        method: 'POST',
        body: JSON.stringify({ name, tg_channel_id, tg_kind })
      });
      if (!res.ok || !data.ok) {
        showLibBanner((data.error && data.error.message) || 'Attach failed.', 'err');
        return;
      }
      document.getElementById('sp-name').value = '';
      document.getElementById('sp-chan').value = '';
      showLibBanner('Space "' + name + '" attached.', 'ok');
      loadSpaces();
    });

    document.getElementById('create-key-form').addEventListener('submit', async (ev) => {
      ev.preventDefault();
      const label = document.getElementById('key-label').value.trim();
      const spRaw = document.getElementById('key-spaces').value.trim();
      const qGb = document.getElementById('key-quota').value.trim();
      const allowed_spaces = spRaw ? spRaw.split(',').map((s) => s.trim()).filter(Boolean) : null;
      const quota_bytes = qGb ? Number(qGb) * 1024 * 1024 * 1024 : null;
      const { res, data } = await apiFetch('/api/admin/api-keys', {
        method: 'POST',
        body: JSON.stringify({ label, allowed_spaces, quota_bytes })
      });
      if (!res.ok || !data.ok) {
        showLibBanner((data.error && data.error.message) || 'Key creation failed.', 'err');
        return;
      }
      document.getElementById('key-label').value = '';
      document.getElementById('key-spaces').value = '';
      document.getElementById('key-quota').value = '';
      document.getElementById('new-key-val').textContent = data.api_key.raw_key;
      document.getElementById('new-key-box').classList.remove('hidden');
      loadKeys();
    });

    document.getElementById('btn-copy-key').addEventListener('click', async () => {
      const val = document.getElementById('new-key-val').textContent;
      try {
        await navigator.clipboard.writeText(val);
        document.getElementById('btn-copy-key').textContent = 'Copied!';
        setTimeout(() => { document.getElementById('btn-copy-key').textContent = 'Copy Key'; }, 1600);
      } catch {}
    });

    window.__svInit = function() {
      loadOverview();
      loadSpaces();
      loadFiles();
    };
  `;

  return layoutHtml('Library', 'library', body, script);
}
