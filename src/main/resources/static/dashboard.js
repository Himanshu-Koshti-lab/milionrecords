(() => {
  'use strict';

  const REFRESH_MS = 2000;

  /** Every status maps to one reserved status color, an icon and a label: never color alone. */
  const STATUS = {
    COMPLETE:    { kind: 'good',     icon: '✓', label: 'Complete' },
    COMPLETED:   { kind: 'good',     icon: '✓', label: 'Completed' },
    INTERRUPTED: { kind: 'critical', icon: '✕', label: 'Interrupted' },
    FAILED:      { kind: 'critical', icon: '✕', label: 'Failed' },
    IN_PROGRESS: { kind: 'running',  icon: '',  label: 'In progress' }, // icon is a CSS spinner
    START:       { kind: 'pending',  icon: '○', label: 'Starting' },
    NOT_STARTED: { kind: 'pending',  icon: '○', label: 'Waiting' },
  };
  const statusOf = s => STATUS[s] || { kind: 'pending', icon: '?', label: s || 'Unknown' };

  const COUNT_KEY = 'millionRecords.studentCount';
  const THREADS_KEY = 'millionRecords.threads';
  const VIRTUAL_KEY = 'millionRecords.virtualThreads';

  const state = {
    selectedId: null,   // null = follow the latest run
    defaultCount: 100000,
    maxCount: 2000000,
    defaultThreads: 5,
    maxThreads: 100,
    defaultVirtual: false,
    poolSize: 10,
    masters: [],
    subs: [],
    running: false,
    stopping: false,
    timer: null,
  };

  const $ = id => document.getElementById(id);
  const el = (tag, attrs = {}, ...children) => {
    const n = document.createElement(tag);
    for (const [k, v] of Object.entries(attrs)) {
      if (k === 'text') n.textContent = v;
      else if (k === 'dataset') Object.assign(n.dataset, v);
      else n.setAttribute(k, v);
    }
    n.append(...children);
    return n;
  };
  const svgEl = (tag, attrs = {}) => {
    const n = document.createElementNS('http://www.w3.org/2000/svg', tag);
    for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
    return n;
  };

  // ---------------------------------------------------------------- formatting
  const nf = new Intl.NumberFormat();
  const parseTime = s => (s ? new Date(s) : null); // server sends local date-times
  const fmtTime = d => (d ? d.toLocaleTimeString([], { hour12: false }) : '–');
  const fmtDateTime = d => (d ? `${d.toLocaleDateString([], { month: 'short', day: 'numeric' })} ${fmtTime(d)}` : '–');
  function fmtDuration(ms) {
    if (ms == null || ms < 0) return '–';
    const s = ms / 1000;
    if (s < 10) return `${s.toFixed(1)} s`;
    if (s < 60) return `${Math.round(s)} s`;
    const m = Math.floor(s / 60), rs = Math.round(s % 60);
    if (m < 60) return rs ? `${m}m ${rs}s` : `${m}m`;
    const h = Math.floor(m / 60), rm = m % 60;
    return rm ? `${h}h ${rm}m` : `${h}h`;
  }
  const fmtTick = s => (s < 60 ? `${s}s` : s < 3600 ? `${s / 60}m` : `${s / 3600}h`);
  const spanMs = (start, end) => (start ? (end || new Date()) - start : null);

  function chip(status) {
    const st = statusOf(status);
    const icon = st.kind === 'running'
      ? el('span', { class: 'ico spin', 'aria-hidden': 'true' })
      : el('span', { class: 'ico', 'aria-hidden': 'true', text: st.icon });
    return el('span', { class: 'chip', dataset: { kind: st.kind } }, icon, st.label);
  }

  // ---------------------------------------------------------------- data
  async function getJson(url) {
    const r = await fetch(url, { cache: 'no-store' });
    if (!r.ok) throw new Error(`${url}: HTTP ${r.status}`);
    return r.json();
  }

  async function refresh() {
    try {
      const [status, masters] = await Promise.all([getJson('batch-status'), getJson('getMasterTable')]);
      state.running = status.running;
      state.stopping = Boolean(status.stopping);
      state.masters = masters;
      const master = selectedMaster();
      state.subs = master ? await getJson(`fetch-subBatchData?masterId=${encodeURIComponent(master.masterId)}`) : [];
      render();
      setIndicator(state.running ? 'true' : 'false',
        state.stopping ? 'Stopping…' : state.running ? 'Batch running' : 'Idle');
      $('last-update').textContent = fmtTime(new Date());
    } catch (e) {
      console.error(e);
      setIndicator('error', 'Server unreachable');
    }
  }

  function selectedMaster() {
    if (!state.masters.length) return null;
    if (state.selectedId != null) {
      const m = state.masters.find(x => x.masterId === state.selectedId);
      if (m) return m;
      state.selectedId = null;
    }
    return state.masters[0];
  }

  function schedule() {
    clearTimeout(state.timer);
    if ($('auto-refresh').checked) state.timer = setTimeout(async () => { await refresh(); schedule(); }, REFRESH_MS);
  }

  // ---------------------------------------------------------------- render
  function setIndicator(running, label) {
    const ind = $('run-indicator');
    ind.dataset.running = running;
    ind.querySelector('.label').textContent = label;
    $('trigger').disabled = running === 'true';
    const canStop = running === 'true' && !state.stopping;
    $('stop').disabled = !canStop;
    $('stop-all').disabled = !canStop;
  }

  function render() {
    const master = selectedMaster();
    renderHeader(master);
    renderTiles(master);
    renderProgress(master);
    renderTimeline(master);
    renderSubTable();
    renderHistory(master);
  }

  /** "5 platform threads", "40 virtual threads". */
  function threadsLabel(m) {
    return `${m.threads} ${m.virtualThreads ? 'virtual' : 'platform'} thread${m.threads === 1 ? '' : 's'}`;
  }

  function renderHeader(master) {
    const statusEl = $('master-status');
    if (!master) {
      $('master-title').textContent = 'No batch yet';
      $('master-subtitle').textContent = 'Start a run with “Run batch now”, or wait for the scheduler.';
      statusEl.hidden = true;
      return;
    }
    const latest = master.masterId === state.masters[0].masterId;
    $('master-title').textContent = `Run #${master.masterId}`;
    $('master-subtitle').textContent = [
      `Started ${fmtDateTime(parseTime(master.startTime))}`,
      master.requestedCount != null && `${nf.format(master.requestedCount)} students requested`,
      master.threads != null && threadsLabel(master),
      latest ? (state.selectedId == null ? 'following the latest run' : 'latest run') : 'past run',
    ].filter(Boolean).join(' · ');
    statusEl.replaceWith(Object.assign(chip(master.status), { id: 'master-status' }));
  }

  function counts() {
    const c = { good: 0, critical: 0, running: 0, pending: 0, students: 0, done: 0 };
    for (const s of state.subs) {
      const k = statusOf(s.status).kind;
      c[k]++;
      c.students += s.studentCount;
      if (k === 'good') c.done += s.studentCount;
    }
    return c;
  }

  function renderTiles(master) {
    if (!master) {
      for (const id of ['t-processed', 't-subs', 't-duration', 't-attempts']) $(id).textContent = '–';
      for (const id of ['t-processed-sub', 't-subs-sub', 't-duration-sub', 't-attempts-sub']) $(id).textContent = '';
      return;
    }
    const c = counts();
    const total = master.totalSubBatches ?? state.subs.length;
    const start = parseTime(master.startTime), end = parseTime(master.endTime);
    const active = !end && (master.status === 'IN_PROGRESS' || master.status === 'START');

    $('t-processed').textContent = nf.format(c.done);
    $('t-processed-sub').textContent = c.students ? `of ${nf.format(c.students)} students` : '';
    $('t-subs').textContent = `${c.good} / ${total}`;
    $('t-subs-sub').textContent = [
      c.running && `${c.running} running`, c.critical && `${c.critical} failed`, c.pending && `${c.pending} waiting`,
    ].filter(Boolean).join(' · ') || (total ? 'all done' : '');
    $('t-duration').textContent = fmtDuration(spanMs(start, end));
    $('t-duration-sub').textContent = end ? `finished ${fmtTime(end)}` : (active ? 'running…' : '');
    const attempts = master.attempts ?? 1;
    $('t-attempts').textContent = nf.format(attempts);
    $('t-attempts-sub').textContent = attempts > 1 ? 'resumed after a failure' : 'first run';
  }

  function renderProgress(master) {
    const c = counts();
    const pct = c.students ? Math.round((c.done / c.students) * 1000) / 10 : 0;
    const bar = $('progress');
    bar.setAttribute('aria-valuenow', String(pct));
    bar.dataset.failed = String(!!master && master.status === 'INTERRUPTED');
    $('progress-fill').style.width = `${pct}%`;
    $('progress-pct').textContent = master ? `${pct}% · ${nf.format(c.done)} / ${nf.format(c.students)} students` : '';

    const legend = $('legend');
    legend.replaceChildren(...[
      ['good', 'Completed', c.good], ['running', 'In progress', c.running],
      ['pending', 'Waiting', c.pending], ['critical', 'Failed', c.critical],
    ].map(([kind, label, n]) => el('span', { class: 'key' },
      el('span', { class: 'sw', dataset: { kind }, 'aria-hidden': 'true' }),
      `${label} (${n})`)));

    const cells = $('cells');
    cells.classList.toggle('dense', state.subs.length > 120);
    cells.replaceChildren(...state.subs.map(s => {
      const st = statusOf(s.status);
      const cell = el('div', {
        class: 'cell', dataset: { kind: st.kind }, tabindex: '0',
        'aria-label': `Sub-batch ${s.batchNumber}: ${st.label}`, text: String(s.batchNumber),
      });
      bindTooltip(cell, () => subTooltip(s));
      return cell;
    }));
  }

  function renderTimeline(master) {
    const box = $('timeline');
    const rows = state.subs;
    const width = Math.max(box.clientWidth, 320);
    // Up to 60 sub-batches get labelled 18 px rows (scrolling if needed). More than that, e.g. 1,000 at
    // 2M students, are squeezed into one screenful: an unlabelled waterfall that shows the whole run at once.
    const labelled = rows.length <= 60;
    const ROW = labelled ? 18 : 300 / rows.length;
    const BAR = labelled ? 10 : Math.max(ROW * 0.8, 0.75);
    const TOP = 22, LEFT = labelled ? 44 : 12, RIGHT = 12;
    const svg = svgEl('svg', { width, height: Math.max(TOP + rows.length * ROW + 8, 60), role: 'img',
      'aria-label': 'Timeline of sub-batch start and end times' });

    const starts = rows.map(s => parseTime(s.startTime)).filter(Boolean);
    if (!master || !starts.length) {
      const t = svgEl('text', { x: 0, y: 30, class: 'empty' });
      t.textContent = master ? 'No sub-batch has started yet.' : 'No runs yet.';
      svg.append(t);
      box.replaceChildren(svg);
      return;
    }
    const now = new Date();
    const t0 = Math.min(...starts.map(Number));
    const t1 = Math.max(...rows.map(s => Number(parseTime(s.endTime) || (s.startTime ? now : 0))), t0 + 1000);
    const plotW = width - LEFT - RIGHT;
    const x = t => LEFT + ((t - t0) / (t1 - t0)) * plotW;

    // ticks: elapsed time since the first sub-batch started
    const spanS = (t1 - t0) / 1000;
    const step = [1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200]
      .find(s => spanS / s <= 6) || 14400;
    for (let s = 0; s <= spanS + 1e-9; s += step) {
      const xx = x(t0 + s * 1000);
      svg.append(svgEl('line', { x1: xx, x2: xx, y1: TOP - 4, y2: TOP + rows.length * ROW, class: 'gridline' }));
      const label = svgEl('text', { x: xx, y: 12, 'text-anchor': s === 0 ? 'start' : 'middle', class: 'tick-label' });
      label.textContent = s === 0 ? fmtTime(new Date(t0)) : `+${fmtTick(s)}`;
      svg.append(label);
    }
    svg.append(svgEl('line', { x1: LEFT, x2: LEFT, y1: TOP - 4, y2: TOP + rows.length * ROW, class: 'baseline' }));

    rows.forEach((s, i) => {
      const y = TOP + i * ROW;
      if (labelled) {
        const lbl = svgEl('text', { x: LEFT - 8, y: y + ROW / 2 + 4, 'text-anchor': 'end', class: 'row-label' });
        lbl.textContent = `#${s.batchNumber}`;
        svg.append(lbl);
      }
      const start = parseTime(s.startTime);
      if (start) {
        const end = parseTime(s.endTime) || now;
        const x1 = x(+start), x2 = Math.max(x(+end), x1 + 4);
        const color = `var(--st-${statusOf(s.status).kind})`;
        svg.append(svgEl('rect', { x: x1, y: y + (ROW - BAR) / 2, width: x2 - x1, height: BAR, rx: Math.min(4, BAR / 2), fill: color }));
      }
      // full-row hit target, larger than the mark
      const hit = svgEl('rect', { x: 0, y, width, height: ROW, class: 'hit' });
      bindTooltip(hit, () => subTooltip(s));
      svg.append(hit);
    });
    box.replaceChildren(svg);
  }

  function renderSubTable() {
    const body = $('subs-body');
    $('subs-count').textContent = state.subs.length ? `${state.subs.length} total` : '';
    if (!state.subs.length) {
      body.replaceChildren(el('tr', { class: 'empty-row' }, el('td', { colspan: '5', text: 'No sub-batches' })));
      return;
    }
    body.replaceChildren(...state.subs.map(s => {
      const start = parseTime(s.startTime), end = parseTime(s.endTime);
      return el('tr', {},
        el('td', { text: `#${s.batchNumber}` }),
        el('td', {}, chip(s.status)),
        el('td', { class: 'num', text: nf.format(s.studentCount) }),
        el('td', { text: fmtTime(start) }),
        el('td', { class: 'num', text: start ? fmtDuration(spanMs(start, end)) + (end ? '' : ' …') : '–' }));
    }));
  }

  function renderHistory(selected) {
    const body = $('history-body');
    if (!state.masters.length) {
      body.replaceChildren(el('tr', { class: 'empty-row' }, el('td', { colspan: '7', text: 'No runs yet' })));
      return;
    }
    body.replaceChildren(...state.masters.map((m, i) => {
      const start = parseTime(m.startTime), end = parseTime(m.endTime);
      const row = el('tr', { tabindex: '0', 'aria-selected': String(selected && m.masterId === selected.masterId) },
        el('td', { text: `#${m.masterId}${i === 0 ? ' (latest)' : ''}` }),
        el('td', {}, chip(m.status)),
        el('td', { class: 'num', text: String(m.attempts ?? 1) }),
        el('td', { class: 'num', text: (m.processedCount != null ? nf.format(m.processedCount) : '–')
          + (m.requestedCount != null ? ` / ${nf.format(m.requestedCount)}` : '') }),
        el('td', { text: m.threads != null ? `${m.threads}${m.virtualThreads ? ' virtual' : ''}` : '–' }),
        el('td', { text: fmtDateTime(start) }),
        el('td', { class: 'num', text: fmtDuration(spanMs(start, end)) }));
      const select = () => {
        state.selectedId = i === 0 ? null : m.masterId; // clicking the latest goes back to following it
        refresh();
      };
      row.addEventListener('click', select);
      row.addEventListener('keydown', e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); select(); } });
      return row;
    }));
  }

  // ---------------------------------------------------------------- tooltip
  const tip = $('tooltip');
  function subTooltip(s) {
    const start = parseTime(s.startTime), end = parseTime(s.endTime);
    const row = (k, v) => el('div', { class: 'tt-row' }, k, el('b', { text: v }));
    return [
      el('div', { class: 'tt-title' }, `Sub-batch #${s.batchNumber}`, chip(s.status)),
      row('Students', nf.format(s.studentCount)),
      row('Started', fmtTime(start)),
      row('Finished', end ? fmtTime(end) : (start ? 'running…' : '–')),
      row('Duration', start ? fmtDuration(spanMs(start, end)) : '–'),
    ];
  }
  function bindTooltip(node, content) {
    const show = e => {
      tip.replaceChildren(...content());
      tip.hidden = false;
      const r = e.type === 'focus' ? node.getBoundingClientRect() : { left: e.clientX, top: e.clientY, right: e.clientX, bottom: e.clientY };
      const w = tip.offsetWidth, h = tip.offsetHeight;
      let left = r.right + 12, top = r.bottom + 12;
      if (left + w > innerWidth - 8) left = r.left - w - 12;
      if (top + h > innerHeight - 8) top = r.top - h - 12;
      tip.style.left = `${Math.max(8, left)}px`;
      tip.style.top = `${Math.max(8, top)}px`;
    };
    const hide = () => { tip.hidden = true; };
    node.addEventListener('mousemove', show);
    node.addEventListener('focus', show);
    node.addEventListener('mouseleave', hide);
    node.addEventListener('blur', hide);
  }

  // ---------------------------------------------------------------- actions
  let toastTimer;
  function toast(msg) {
    const t = $('toast');
    t.textContent = msg;
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => { t.hidden = true; }, 3500);
  }

  // ---------------------------------------------------------------- student count
  const countInput = $('student-count');

  /** The count typed in the field, or null if it is not a whole number between 1 and the server's maximum. */
  function readCount() {
    const raw = countInput.value.trim();
    const n = Number(raw);
    return raw !== '' && Number.isInteger(n) && n >= 1 && n <= state.maxCount ? n : null;
  }

  function validateCount() {
    const ok = readCount() != null;
    countInput.setAttribute('aria-invalid', String(!ok));
    $('count-hint').textContent = ok ? `max ${nf.format(state.maxCount)}` : `1 to ${nf.format(state.maxCount)}`;
    return ok;
  }

  // ---------------------------------------------------------------- threads
  const threadsInput = $('threads');
  const virtualInput = $('virtual-threads');

  /** The threads typed in the field, or null if not a whole number between 1 and the server's maximum. */
  function readThreads() {
    const raw = threadsInput.value.trim();
    const n = Number(raw);
    return raw !== '' && Number.isInteger(n) && n >= 1 && n <= state.maxThreads ? n : null;
  }

  function validateThreads() {
    const n = readThreads();
    const ok = n != null;
    threadsInput.setAttribute('aria-invalid', String(!ok));
    const hint = $('threads-hint');
    hint.classList.toggle('warn', ok && n > state.poolSize);
    hint.textContent = !ok ? `1 to ${state.maxThreads}`
      : n > state.poolSize ? `${state.poolSize} DB connections: ${n - state.poolSize} will wait`
      : `max ${state.maxThreads} · ${state.poolSize} DB connections`;
    return ok;
  }

  async function loadSettings() {
    try {
      const s = await getJson('batch-settings');
      state.defaultCount = s.defaultStudentCount;
      state.maxCount = s.maxStudentCount;
      state.defaultThreads = s.defaultThreads ?? state.defaultThreads;
      state.maxThreads = s.maxThreads ?? state.maxThreads;
      state.defaultVirtual = s.defaultVirtualThreads ?? state.defaultVirtual;
      state.poolSize = s.connectionPoolSize ?? state.poolSize;
    } catch (e) {
      console.error(e); // keep the built-in defaults
    }
    countInput.max = String(state.maxCount);
    const saved = Number(localStorage.getItem(COUNT_KEY));
    countInput.value = String(Number.isInteger(saved) && saved >= 1 && saved <= state.maxCount ? saved : state.defaultCount);
    validateCount();

    threadsInput.max = String(state.maxThreads);
    const savedThreads = Number(localStorage.getItem(THREADS_KEY));
    threadsInput.value = String(Number.isInteger(savedThreads) && savedThreads >= 1 && savedThreads <= state.maxThreads
      ? savedThreads : state.defaultThreads);
    const savedVirtual = localStorage.getItem(VIRTUAL_KEY);
    virtualInput.checked = savedVirtual == null ? state.defaultVirtual : savedVirtual === 'true';
    validateThreads();
  }

  countInput.addEventListener('input', validateCount);
  threadsInput.addEventListener('input', validateThreads);

  $('run-form').addEventListener('submit', async e => {
    e.preventDefault();
    const count = readCount();
    if (!validateCount()) {
      toast(`Enter a whole number of students from 1 to ${nf.format(state.maxCount)}.`);
      countInput.focus();
      return;
    }
    const threads = readThreads();
    if (!validateThreads()) {
      toast(`Enter a whole number of threads from 1 to ${state.maxThreads}.`);
      threadsInput.focus();
      return;
    }
    const virtual = virtualInput.checked;
    localStorage.setItem(COUNT_KEY, String(count));
    localStorage.setItem(THREADS_KEY, String(threads));
    localStorage.setItem(VIRTUAL_KEY, String(virtual));
    $('trigger').disabled = true;
    try {
      const q = new URLSearchParams({ count, threads, virtualThreads: virtual });
      const r = await fetch(`trigger-scheduler?${q}`, { method: 'POST' });
      const body = await r.json().catch(() => ({}));
      toast(body.message || (r.ok ? 'Batch triggered.' : `Could not trigger (HTTP ${r.status})`));
      state.selectedId = null;
    } catch (e) {
      toast('Server unreachable.');
    }
    setTimeout(refresh, 400);
  });

  // ---------------------------------------------------------------- stop
  async function stopRun(now) {
    if (now && !confirm('Stop all now? Running sub-batches are interrupted. The run can be resumed later.')) return;
    $('stop').disabled = $('stop-all').disabled = true;
    try {
      const r = await fetch(`stop-batch?now=${now}`, { method: 'POST' });
      const body = await r.json().catch(() => ({}));
      toast(body.message || (r.ok ? 'Stopping.' : `Could not stop (HTTP ${r.status})`));
    } catch (e) {
      toast('Server unreachable.');
    }
    setTimeout(refresh, 300);
  }
  $('stop').addEventListener('click', () => stopRun(false));
  $('stop-all').addEventListener('click', () => stopRun(true));

  $('auto-refresh').addEventListener('change', () => { refresh(); schedule(); });
  window.addEventListener('resize', () => renderTimeline(selectedMaster()));

  loadSettings().then(refresh).then(schedule);
})();
