'use strict';
/* ALT Bank UI. Security notes: every dynamic value is inserted with textContent (no innerHTML => no XSS sink);
   the token lives in sessionStorage (cleared when the tab closes); the server enforces every rule - this UI only
   hides what a role cannot use. */
const API = '/api/v1';
const root = document.getElementById('app');
const state = { session: JSON.parse(sessionStorage.getItem('alt.session') || 'null'), view: 'accounts' };

function h(tag, attrs, ...kids) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs || {})) {
    if (k === 'class') el.className = v;
    else if (k.startsWith('on')) el.addEventListener(k.slice(2), v);
    else if (v === true) el.setAttribute(k, '');
    else if (v !== false && v != null) el.setAttribute(k, v);
  }
  for (const kid of kids.flat()) if (kid != null) el.append(kid.nodeType ? kid : document.createTextNode(String(kid)));
  return el;
}
const money = (v) => v == null ? '' : new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR' }).format(v);
const when = (v) => v ? new Date(v).toLocaleString() : '';
const newTxnId = () => 'TXN' + Date.now().toString(36).toUpperCase() + Math.random().toString(36).slice(2, 6).toUpperCase();

async function api(path, { method = 'GET', body, headers = {} } = {}) {
  const h2 = { Accept: 'application/json', ...headers };
  if (body) h2['Content-Type'] = 'application/json';
  if (state.session) h2.Authorization = 'Bearer ' + state.session.accessToken;
  let res;
  try { res = await fetch(API + path, { method, headers: h2, body: body ? JSON.stringify(body) : undefined }); }
  catch (e) { return { ok: false, status: 0, data: { message: 'Network error' } }; }
  let data = null;
  try { data = await res.json(); } catch (e) { /* empty body */ }
  if (res.status === 401 && state.session) { logout(); }
  return { ok: res.ok, status: res.status, data, replay: res.headers.get('Idempotent-Replay') === 'true' };
}
function logout() { sessionStorage.removeItem('alt.session'); state.session = null; render(); }
const role = () => state.session && state.session.role;
const isStaff = () => ['BANK_EMPLOYEE', 'ADMIN'].includes(role());
const canReport = () => ['ADMIN', 'AUDITOR'].includes(role());

function table(cols, rows) {
  const head = h('tr', {}, cols.map(c => h('th', {}, c.label)));
  const body = rows.map(r => h('tr', {}, cols.map(c => {
    const v = c.get ? c.get(r) : r[c.key];
    if (c.badge) return h('td', {}, v ? h('span', { class: 'badge ' + v }, v) : '');
    return h('td', { class: c.num ? 'num' : '' }, c.fmt ? c.fmt(v) : (v == null ? '' : v));
  })));
  return h('div', { class: 'table-wrap' }, h('table', {}, h('thead', {}, head), h('tbody', {}, body.length ? body : h('tr', {}, h('td', { colspan: cols.length, class: 'muted' }, 'No rows')))));
}
function autoTable(rows) {
  if (!rows.length) return table([{ label: 'Result' }], []);
  const keys = Object.keys(rows[0]);
  return table(keys.map(k => ({ label: k.replace(/_/g, ' '), get: r => r[k], num: typeof rows[0][k] === 'number' || /amount|count|occurrences/.test(k) })), rows);
}
const txnCols = [
  { label: 'Transaction', key: 'transactionId' }, { label: 'Type', key: 'type' }, { label: 'Status', key: 'status', badge: true },
  { label: 'Amount', key: 'amount', num: true, fmt: money }, { label: 'From', key: 'sourceAccount' }, { label: 'To', key: 'destinationAccount' },
  { label: 'Reason', key: 'failureReason' }, { label: 'Created', key: 'createdAt', fmt: when }, { label: 'ms', key: 'durationMs', num: true },
];

/* ------------------------------------------------------------ login */
async function renderLogin() {
  const err = h('p', { class: 'error', role: 'alert' });
  const user = h('input', { id: 'u', autocomplete: 'username', required: true });
  const pass = h('input', { id: 'p', type: 'password', autocomplete: 'current-password', required: true });
  const demo = h('div', { class: 'demo' });
  const form = h('form', { class: 'stack', onsubmit: async (e) => {
    e.preventDefault(); err.textContent = '';
    const r = await api('/auth/login', { method: 'POST', body: { username: user.value, password: pass.value } });
    if (!r.ok) { err.textContent = r.data?.message || 'Sign-in failed'; return; }
    state.session = r.data; sessionStorage.setItem('alt.session', JSON.stringify(r.data));
    state.view = isStaff() ? 'staff' : canReport() ? 'reports' : 'accounts'; render();
  } }, h('label', { for: 'u' }, 'Username', user), h('label', { for: 'p' }, 'Password', pass), h('button', { class: 'primary', type: 'submit' }, 'Sign in'), err);
  root.replaceChildren(h('div', { class: 'login' },
    h('section', { class: 'login-brand' }, h('div', { class: 'mark' }, 'ALT'), h('h1', {}, 'ALT Bank'), h('p', {}, 'Every rupee moves exactly once, and leaves a trail.')),
    h('section', { class: 'login-form' }, h('h2', {}, 'Sign in'), form, demo)));
  const d = await api('/system/demo-users');
  if (d.ok && Array.isArray(d.data)) {
    demo.append(h('p', { class: 'muted' }, 'Demo logins (development profile only)'));
    d.data.forEach(u => demo.append(h('button', { class: 'ghost', type: 'button', onclick: () => { user.value = u.username; pass.value = u.password; } }, `${u.username} - ${u.role}`)));
  }
}

/* ------------------------------------------------------------ views */
async function viewAccounts(main) {
  main.append(h('h2', {}, 'Your accounts'));
  const r = await api('/accounts/mine');
  if (!r.ok) return main.append(h('p', { class: 'error' }, r.data?.message || 'Could not load accounts'));
  if (!r.data.length) return main.append(h('p', { class: 'muted' }, isStaff() ? 'Staff users have no personal accounts. Use "Customers & accounts".' : 'No accounts yet.'));
  main.append(h('div', { class: 'grid' }, r.data.map(a => h('article', { class: 'card acct' },
    h('div', { class: 'no' }, `${a.accountType} - ${a.accountNumber}`), h('div', { class: 'bal' }, money(a.balance)),
    h('span', { class: 'badge ' + a.status }, a.status)))));
}

async function viewMove(main) {
  main.append(h('h2', {}, 'Move money'));
  let kind = 'deposit'; let txnId = newTxnId();
  const mine = (await api('/accounts/mine')).data || [];
  const out = h('div');
  const tabs = h('div', { class: 'tabs' });
  const formHost = h('div');
  const draw = () => {
    tabs.replaceChildren(...['deposit', 'withdraw', 'transfer'].map(k => h('button', { class: 'ghost', type: 'button', 'aria-pressed': String(k === kind), onclick: () => { kind = k; draw(); } }, k[0].toUpperCase() + k.slice(1))));
    const acctField = (id, label) => mine.length && !isStaff()
      ? h('label', { for: id }, label, h('select', { id }, mine.map(a => h('option', { value: a.accountNumber }, `${a.accountNumber} (${money(a.balance)})`))))
      : h('label', { for: id }, label, h('input', { id, placeholder: 'ALT1000000001', required: true }));
    const idInput = h('input', { id: 'tid', value: txnId, required: true, pattern: '[A-Za-z0-9_-]{6,64}' });
    const amount = h('input', { id: 'amt', inputmode: 'decimal', placeholder: '0.00', required: true });
    const channel = h('select', { id: 'chn' }, ['INTERNET_BANKING', 'MOBILE_BANKING', 'ATM', 'BRANCH'].map(c => h('option', { value: c }, c)));
    const fields = [];
    if (kind === 'transfer') fields.push(acctField('src', 'From account'), h('label', { for: 'dst' }, 'To account', h('input', { id: 'dst', placeholder: 'ALT1000000003', required: true })));
    else if (kind === 'withdraw') fields.push(acctField('src', 'Account'));
    else fields.push(acctField('dst', 'Account'));
    const form = h('form', { class: 'stack', onsubmit: async (e) => {
      e.preventDefault(); out.replaceChildren();
      const body = { transactionId: idInput.value.trim(), amount: Number(amount.value), channel: channel.value };
      if (!/^-?\d+(\.\d+)?$/.test(amount.value.trim())) { out.append(h('p', { class: 'error' }, 'Enter a numeric amount')); return; }
      if (kind !== 'deposit') body.sourceAccount = form.querySelector('#src').value.trim();
      if (kind !== 'withdraw') body.destinationAccount = form.querySelector('#dst').value.trim();
      const r = await api('/transactions/' + kind, { method: 'POST', body });
      const status = r.ok ? 'SUCCESS' : (r.data?.transactionStatus || 'FAILED');
      out.append(h('div', { class: 'result ' + status }, h('strong', {}, status), r.replay ? ' (idempotent replay - no second effect)' : '', h('div', {}, r.ok ? `${money(r.data.amount)} processed` : (r.data?.message || 'Request failed')),
        h('div', { class: 'muted' }, `ID ${body.transactionId}`, r.data?.code ? ` - ${r.data.code}` : '', r.data?.correlationId ? ` - corr ${r.data.correlationId}` : '')));
      if (kind === 'transfer' || kind === 'withdraw' || kind === 'deposit') viewHint.textContent = 'Submit again with the same ID to see idempotency; use "New ID" for a fresh transaction.';
    } }, ...fields,
      h('label', { for: 'amt' }, 'Amount (INR)', amount), h('label', { for: 'chn' }, 'Channel', channel),
      h('div', { class: 'row' }, h('label', { for: 'tid' }, 'Transaction ID (idempotency key)', idInput),
        h('button', { class: 'ghost', type: 'button', onclick: () => { txnId = newTxnId(); idInput.value = txnId; } }, 'New ID')),
      h('button', { class: 'primary', type: 'submit' }, 'Submit'));
    formHost.replaceChildren(form);
  };
  const viewHint = h('p', { class: 'muted' });
  draw();
  main.append(tabs, formHost, out, viewHint);
}

async function viewHistory(main) {
  main.append(h('h2', {}, 'Transaction history'));
  const mine = (await api('/accounts/mine')).data || [];
  const host = h('div');
  const acct = mine.length ? h('select', { id: 'hacct' }, mine.map(a => h('option', { value: a.accountNumber }, a.accountNumber))) : h('input', { id: 'hacct', placeholder: 'ALT1000000001' });
  const load = async () => {
    const r = await api(`/accounts/${encodeURIComponent(acct.value.trim())}/transactions?size=50`);
    host.replaceChildren(r.ok ? table(txnCols, r.data) : h('p', { class: 'error' }, r.data?.message || 'Could not load history'));
  };
  const idBox = h('input', { id: 'lookup', placeholder: 'Transaction ID' }); const detail = h('div');
  main.append(h('div', { class: 'row' }, h('label', { for: 'hacct' }, 'Account', acct), h('button', { class: 'primary', onclick: load }, 'Load')), host,
    h('h3', {}, 'Look up a transaction'),
    h('div', { class: 'row' }, h('label', { for: 'lookup' }, 'Transaction ID', idBox), h('button', { class: 'ghost', onclick: async () => {
      const r = await api('/transactions/' + encodeURIComponent(idBox.value.trim()));
      detail.replaceChildren(r.ok ? table(txnCols, [r.data]) : h('p', { class: 'error' }, r.data?.message || 'Not found'));
      if (canReport() && r.ok) { const a = await api(`/transactions/${encodeURIComponent(idBox.value.trim())}/audit`); if (a.ok) detail.append(h('h3', {}, 'Audit trail'), autoTable(a.data)); }
    } }, 'Find')), detail);
  if (mine.length) load();
}

async function viewStaff(main) {
  main.append(h('h2', {}, 'Customers & accounts'));
  const msg = h('p', { role: 'status' });
  const f = (id, label, attrs = {}) => h('label', { for: id }, label, h('input', { id, ...attrs }));
  const custForm = h('form', { class: 'stack', onsubmit: async (e) => {
    e.preventDefault(); const v = (id) => custForm.querySelector('#' + id).value.trim();
    const r = await api('/customers', { method: 'POST', body: { firstName: v('fn'), lastName: v('ln'), email: v('em'), phone: v('ph') || null, initialPassword: custForm.querySelector('#pw').value } });
    msg.className = r.ok ? '' : 'error'; msg.textContent = r.ok ? `Created ${r.data.customerNumber} (login ${r.data.username})` : (r.data?.details?.join('; ') || r.data?.message);
  } }, h('h3', {}, 'New customer'), f('fn', 'First name', { required: true }), f('ln', 'Last name', { required: true }), f('em', 'Email (login)', { type: 'email', required: true }),
    f('ph', 'Phone'), f('pw', 'Initial password (12+ chars, mixed case, digit)', { type: 'password', required: true, autocomplete: 'new-password' }), h('button', { class: 'primary' }, 'Create customer'));
  const acctForm = h('form', { class: 'stack', onsubmit: async (e) => {
    e.preventDefault();
    const r = await api('/accounts', { method: 'POST', body: { customerNumber: acctForm.querySelector('#cn').value.trim(), accountType: acctForm.querySelector('#at').value } });
    msg.className = r.ok ? '' : 'error'; msg.textContent = r.ok ? `Opened ${r.data.accountNumber}` : (r.data?.details?.join('; ') || r.data?.message);
  } }, h('h3', {}, 'Open account'), f('cn', 'Customer number', { placeholder: 'CUST100001', required: true }),
    h('label', { for: 'at' }, 'Type', h('select', { id: 'at' }, h('option', { value: 'SAVINGS' }, 'SAVINGS'), h('option', { value: 'CURRENT' }, 'CURRENT'))), h('button', { class: 'primary' }, 'Open account'));
  const stForm = h('form', { class: 'stack', onsubmit: async (e) => {
    e.preventDefault();
    const r = await api(`/accounts/${encodeURIComponent(stForm.querySelector('#sa').value.trim())}/status`, { method: 'PATCH', body: { status: stForm.querySelector('#ss').value } });
    msg.className = r.ok ? '' : 'error'; msg.textContent = r.ok ? 'Status updated' : (r.data?.message || 'Failed');
  } }, h('h3', {}, 'Change account status'), f('sa', 'Account number', { required: true }),
    h('label', { for: 'ss' }, 'Status', h('select', { id: 'ss' }, ['ACTIVE', 'INACTIVE', 'CLOSED'].map(s => h('option', { value: s }, s)))), h('button', { class: 'primary' }, 'Update'));
  main.append(h('div', { class: 'grid' }, custForm, acctForm, stForm), msg);
}

async function viewReports(main) {
  main.append(h('h2', {}, 'Reports'));
  const host = h('div');
  const s = await api('/reports/summary');
  if (s.ok) main.append(h('div', { class: 'stats' }, [['Customers', s.data.total_customers], ['Accounts', s.data.total_accounts], ['Transactions', s.data.total_transactions],
    ['Successful', s.data.successful], ['Failed', s.data.failed], ['Rejected', s.data.rejected], ['Volume', money(s.data.successful_volume)]].map(([k, v]) => h('div', { class: 'card stat' }, h('b', {}, v), k))));
  const reports = [['Top 10 accounts', '/reports/top-accounts'], ['Failed by reason', '/reports/failed-transactions'], ['Daily volume by type', '/reports/daily-volume'],
    ['Accounts with > 10 transactions', '/reports/busy-accounts?minTransactions=10'], ['Recent failures', '/reports/recent-failures?limit=20']];
  const cust = h('input', { id: 'rc', placeholder: 'CUST100001' });
  main.append(h('div', { class: 'row' }, reports.map(([label, path]) => h('button', { class: 'ghost', onclick: async () => {
    const r = await api(path); host.replaceChildren(h('h3', {}, label), r.ok ? autoTable(r.data) : h('p', { class: 'error' }, r.data?.message || 'Failed'));
  } }, label)), h('label', { for: 'rc' }, 'Customer history', cust), h('button', { class: 'ghost', onclick: async () => {
    const r = await api(`/reports/customers/${encodeURIComponent(cust.value.trim())}/history`); host.replaceChildren(h('h3', {}, 'Customer history'), r.ok ? autoTable(r.data) : h('p', { class: 'error' }, r.data?.message || 'Failed'));
  } }, 'Load')), host);
}

/* ------------------------------------------------------------ shell */
function render() {
  if (!state.session) return renderLogin();
  const items = [['accounts', 'Accounts', true], ['move', 'Move money', role() !== 'AUDITOR'], ['history', 'History', true], ['staff', 'Customers & accounts', isStaff()], ['reports', 'Reports & audit', canReport()]].filter(i => i[2]);
  if (!items.some(i => i[0] === state.view)) state.view = items[0][0];
  const main = h('main');
  const nav = h('nav', { class: 'rail', 'aria-label': 'Main' }, h('div', { class: 'brand' }, 'ALT Bank'),
    items.map(([id, label]) => h('button', { 'aria-current': id === state.view ? 'page' : null, onclick: () => { state.view = id; render(); } }, label)),
    h('div', { class: 'who' }, h('div', {}, state.session.username), h('div', {}, state.session.role), h('button', { class: 'ghost', onclick: logout }, 'Sign out')));
  root.replaceChildren(h('div', { class: 'shell' }, nav, main));
  ({ accounts: viewAccounts, move: viewMove, history: viewHistory, staff: viewStaff, reports: viewReports })[state.view](main);
}
render();
