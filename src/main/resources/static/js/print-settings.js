/* Xổ Số Chín Đức — trang Cài đặt vé dò (cai-dat-in.html).
   Không đăng nhập, không gọi máy chủ: cấu hình nằm trong localStorage và có thể chia sẻ bằng URL (#config=...).
   Preview dùng ĐÚNG hàm dựng vé / tờ A4 của bản in thật (print-core.js) + CSS .pt / .print-sheet trong styles.css,
   chỉ thu nhỏ bằng transform; "In thử" in cùng cấu hình đó bằng cùng hàm in. */
(function () {
  'use strict';

  var P = window.XSCDPrint;
  var root = document.querySelector('[data-ps]');
  if (!P || !root) return;

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };

  /* Tạo phần tử: h('div', {class:'x', 'data-a':'1'}, 'chữ' | node | [..]) — chỉ dùng textContent, không bao giờ innerHTML. */
  function h(tag, attrs) {
    var n = document.createElement(tag);
    Object.keys(attrs || {}).forEach(function (k) {
      var v = attrs[k];
      if (v === false || v == null) return;
      if (k === 'class') n.className = v; else n.setAttribute(k, v === true ? '' : v);
    });
    for (var i = 2; i < arguments.length; i++) {
      var c = arguments[i];
      if (c == null || c === false) continue;
      if (Array.isArray(c)) c.forEach(function (x) { if (x != null) n.appendChild(typeof x === 'string' ? document.createTextNode(x) : x); });
      else n.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
    }
    return n;
  }

  var uid = 0;
  var nextId = function (p) { uid++; return p + uid; };

  /* ---------- Lịch mở thưởng: ưu tiên lịch thật do máy chủ đưa vào trang ---------- */
  function readSchedule() {
    var ul = $('[data-schedule]');
    if (!ul) return null;
    var out = { south: {}, central: {}, north: {} }, found = 0;
    $$('li', ul).forEach(function (li) {
      var wk = P.weekdayKeyOf(li.getAttribute('data-weekday'));
      if (!wk) return;
      var split = function (v) { return String(v || '').split('|').map(function (x) { return P.cleanLine(x, 40); }).filter(Boolean); };
      out.south[wk] = split(li.getAttribute('data-mn'));
      out.central[wk] = split(li.getAttribute('data-mt'));
      out.north[wk] = split(li.getAttribute('data-mb'));
      found++;
    });
    return found >= 5 ? out : null;
  }
  var SCHEDULE = readSchedule() || P.DEFAULT_SCHEDULE;
  P.setSchedule(SCHEDULE);
  var strict = { schedule: SCHEDULE };

  /* ---------- Trạng thái ---------- */
  var todayKey = P.WEEKDAYS[(new Date().getDay() + 6) % 7].key;
  var local = P.loadConfig(strict);                // cấu hình đã lưu trên máy này
  var state = {
    config: P.cloneConfig(local.config),
    saved: JSON.stringify(local.config),           // bản đã lưu (để biết có thay đổi chưa lưu)
    source: 'local',                               // 'local' | 'share'
    pv: { region: 'MN', size: 4, wk: todayKey, zoomSingle: false }
  };
  var serialize = function (c) { return JSON.stringify(P.sanitizeConfig(c, strict).config); };

  /* ---------- Lịch sử Undo / Redo (tối đa 50 bước, gom nhóm thông minh khi kéo thanh trượt) ---------- */
  var MAX_HIST = 50;
  var hist = { past: [], future: [], lastSnap: serialize(state.config), timer: 0 };
  var undoBtn = $('[data-ps-undo]'), redoBtn = $('[data-ps-redo]');

  function updateHistButtons() {
    if (undoBtn) undoBtn.disabled = hist.past.length === 0;
    if (redoBtn) redoBtn.disabled = hist.future.length === 0;
  }
  function pushHistoryNow() {
    clearTimeout(hist.timer);
    var cur = serialize(state.config);
    if (cur === hist.lastSnap) return;
    hist.past.push(hist.lastSnap);
    if (hist.past.length > MAX_HIST) hist.past.shift();
    hist.future = [];
    hist.lastSnap = cur;
    updateHistButtons();
  }
  function scheduleHistory() {
    clearTimeout(hist.timer);
    hist.timer = setTimeout(pushHistoryNow, 320);
  }
  function resetHistory() {
    clearTimeout(hist.timer);
    hist.past = [];
    hist.future = [];
    hist.lastSnap = serialize(state.config);
    updateHistButtons();
  }
  function doUndo() {
    pushHistoryNow();
    if (!hist.past.length) return;
    hist.future.push(hist.lastSnap);
    var prev = hist.past.pop();
    hist.lastSnap = prev;
    state.config = JSON.parse(prev);
    syncForm(); refreshBar(); renderPreview(); updateHistButtons();
    toast('Đã hoàn tác (Undo).');
  }
  function doRedo() {
    if (!hist.future.length) return;
    hist.past.push(hist.lastSnap);
    var next = hist.future.pop();
    hist.lastSnap = next;
    state.config = JSON.parse(next);
    syncForm(); refreshBar(); renderPreview(); updateHistButtons();
    toast('Đã làm lại (Redo).');
  }
  if (undoBtn) undoBtn.addEventListener('click', doUndo);
  if (redoBtn) redoBtn.addEventListener('click', doRedo);
  document.addEventListener('keydown', function (e) {
    if (!(e.ctrlKey || e.metaKey)) return;
    var tag = (e.target && e.target.tagName) ? e.target.tagName.toUpperCase() : '';
    if (tag === 'INPUT' || tag === 'TEXTAREA') return;   // giữ nguyên Ctrl+Z mặc định khi đang gõ chữ/CSS
    var k = e.key.toLowerCase();
    if (k === 'z' && !e.shiftKey) { e.preventDefault(); doUndo(); }
    else if (k === 'y' || (k === 'z' && e.shiftKey)) { e.preventDefault(); doRedo(); }
  });

  /* ---------- Thông báo nhỏ ---------- */
  var toastEl = $('[data-ps-toast]'), toastTimer = 0;
  function toast(msg, kind) {
    toastEl.textContent = msg;
    toastEl.className = 'ps-toast' + (kind ? ' is-' + kind : '');
    toastEl.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { toastEl.hidden = true; }, 3200);
  }

  var noticeEl = $('[data-ps-notice]');
  function showNotice(kind, parts, actions) {
    noticeEl.textContent = '';
    noticeEl.className = 'ps-notice is-' + kind;
    parts.forEach(function (p) { noticeEl.appendChild(p); });
    if (actions && actions.length) {
      var row = h('div', { class: 'ps-notice__actions' });
      actions.forEach(function (a) { row.appendChild(a); });
      noticeEl.appendChild(row);
    }
    noticeEl.hidden = false;
  }
  function hideNotice() { noticeEl.hidden = true; noticeEl.textContent = ''; }

  /* ---------- Tab 1: Thông tin đại lý (3 dòng × 3 miền) ---------- */
  var LINES = [
    { key: 'line1', fmt: 'fmt1', label: 'Dòng 1 · Tên đại lý', ph: 'Nhập tùy ý, ví dụ: ĐẠI LÝ VÉ SỐ CHÍN ĐỨC' },
    { key: 'line2', fmt: 'fmt2', label: 'Dòng 2 · Nội dung dưới tên đại lý', ph: 'Nhập tùy ý: số điện thoại, địa chỉ, lời giới thiệu…' },
    { key: 'line3', fmt: 'fmt3', label: 'Dòng 3 · Chân vé dò', ph: '' }
  ];

  function buildAgency() {
    var host = $('[data-ps-agency]');
    P.REGIONS.forEach(function (R, ri) {
      var card = h('details', { class: 'ps-card', open: true, 'data-region': R.code });
      card.appendChild(h('summary', { class: 'ps-card__title' }, R.title));
      var body = h('div', { class: 'ps-card__body' });
      LINES.forEach(function (L) {
        var id = nextId('ps-in-');
        var input = h('input', { id: id, type: 'text', class: 'ps-input', maxlength: String(P.MAX_LINE), autocomplete: 'off', spellcheck: 'false',
          'data-agency': R.key, 'data-line': L.key,
          placeholder: L.key === 'line3' ? 'Để trống = giữ chân vé mặc định (' + P.sourceLine() + ')' : L.ph });
        /* 3 lựa chọn kiểu chữ cho cả dòng: Đậm · Nghiêng · Đậm + nghiêng. Nút đang chọn sáng đỏ; bấm lại để bỏ (về kiểu mặc định). */
        var fmt = h('span', { class: 'ps-fmt', role: 'group', 'aria-label': 'Kiểu chữ ' + L.label, 'data-fmt-group': R.key + ':' + L.fmt },
          h('button', { type: 'button', class: 'ps-fmt__btn', 'data-fmt': 'b', 'aria-pressed': 'false', 'aria-label': 'In đậm', title: 'In đậm' }, h('b', null, 'B')),
          h('button', { type: 'button', class: 'ps-fmt__btn', 'data-fmt': 'i', 'aria-pressed': 'false', 'aria-label': 'In nghiêng', title: 'In nghiêng' }, h('i', null, 'I')),
          h('button', { type: 'button', class: 'ps-fmt__btn', 'data-fmt': 'bi', 'aria-pressed': 'false', 'aria-label': 'In đậm và nghiêng', title: 'In đậm và nghiêng' }, h('b', null, h('i', null, 'BI'))));
        body.appendChild(h('div', { class: 'ps-field' },
          h('label', { for: id, class: 'ps-field__label' }, L.label),
          h('div', { class: 'ps-field__row' }, input, fmt)));
      });
      body.appendChild(h('button', { type: 'button', class: 'ps-link', 'data-copy-all': R.key }, 'Dùng nội dung này cho cả 3 miền'));
      card.appendChild(body);
      host.appendChild(card);
    });
  }

  /* Một hàng chọn preset (miền × loại bản in) dùng chung cho tab Bố cục và tab Font & cỡ chữ. kind: 'layout' | 'typo' */
  function presetRow(R, S, kind) {
    var id = nextId('ps-sel-'), list = kind === 'layout' ? P.LAYOUT_PRESETS : P.TYPO_PRESETS;
    var a = { id: id, class: 'ps-select', 'data-size': S.key, 'data-code': R.code, 'data-n': String(S.n) };
    a[kind === 'layout' ? 'data-layout' : 'data-typo'] = R.key;
    var sel = h('select', a);
    list.forEach(function (p) { sel.appendChild(h('option', { value: p.id }, p.name)); });
    return h('div', { class: 'ps-row' },
      h('label', { for: id, class: 'ps-row__label' }, S.label),
      h('div', { class: 'ps-row__ctl' },
        sel,
        h('button', { type: 'button', class: 'ps-eye', 'data-view': R.code + ':' + S.n, 'aria-label': 'Xem trước ' + R.title + ' ' + S.label, title: 'Xem trước' },
          h('span', { class: 'sr-only' }, 'Xem trước'))));
  }

  /* ---------- Tab 2: Bố cục bản in (9 dropdown preset bố cục + đảo giải Miền Bắc) ---------- */
  function buildLayout() {
    var host = $('[data-ps-layout]');
    P.REGIONS.forEach(function (R) {
      var card = h('details', { class: 'ps-card', open: true, 'data-region': R.code });
      card.appendChild(h('summary', { class: 'ps-card__title' }, R.title));
      var body = h('div', { class: 'ps-card__body' });
      P.SIZES.forEach(function (S) { body.appendChild(presetRow(R, S, 'layout')); });
      if (R.code === 'MB') {
        var cid = nextId('ps-chk-');
        body.appendChild(h('label', { class: 'ps-check', for: cid },
          h('input', { type: 'checkbox', id: cid, 'data-reverse': R.key }),
          h('span', null, 'Đảo thứ tự giải từ ĐB → G8 thành G8 → ĐB')));
      }
      card.appendChild(body);
      host.appendChild(card);
    });
  }

  /* ---------- Tab 3A: Bộ Tinh Chỉnh Trực Quan VIP (font, cỡ chữ từng vùng, độ đậm, căn lề, viền, nền) ---------- */
  var VIP_SLIDERS = [
    { key: 'headScale',  label: 'Cỡ chữ Đầu vé (Đại lý & SĐT)', min: 0.55, max: 1.35, step: 0.05, def: 1.00, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'hdScale',    label: 'Cỡ chữ Tên tỉnh / Đài',        min: 0.55, max: 1.25, step: 0.05, def: 0.78, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'numScale',   label: 'Cỡ chữ Số giải thường (G7–G1)',min: 0.70, max: 1.35, step: 0.02, def: 1.00, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'dbScale',    label: 'Cỡ chữ Giải Đặc Biệt',         min: 0.90, max: 2.10, step: 0.05, def: 1.35, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'g8Scale',    label: 'Cỡ chữ Giải Tám',              min: 1.10, max: 2.60, step: 0.05, def: 1.50, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'labelScale', label: 'Cỡ chữ Nhãn giải (Tám, 100N, ĐB)',  min: 0.40, max: 1.05, step: 0.05, def: 0.80, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'footScale',  label: 'Cỡ chữ Chân vé',               min: 0.50, max: 1.20, step: 0.05, def: 0.72, fmt: function (v) { return Math.round(v * 100) + '%'; } },
    { key: 'letterSpacing', label: 'Giãn cách giữa các chữ số', min: -0.03, max: 0.10, step: 0.01, def: 0.00, fmt: function (v) { return (v > 0 ? '+' : '') + v.toFixed(2) + 'em'; } },
    { key: 'outerBorder', label: 'Độ dày khung viền ngoài',     min: 0.00, max: 1.50, step: 0.10, def: 0.30, fmt: function (v) { return v.toFixed(1) + ' mm'; } },
    { key: 'innerBorder', label: 'Độ dày đường kẻ ô bảng',      min: 0.00, max: 0.60, step: 0.05, def: 0.25, fmt: function (v) { return v.toFixed(2) + ' mm'; } }
  ];

  var VIP_SELECTS = [
    { key: 'font', label: 'Họ font chữ', options: P.FONT_FAMILIES.map(function (f) { return { v: f.id, t: f.name }; }) },
    { key: 'numWeight', label: 'Độ đậm số thường', options: [
      { v: '', t: 'Theo mẫu' }, { v: '400', t: 'Thường (400)' }, { v: '500', t: 'Vừa (500)' },
      { v: '600', t: 'Hơi đậm (600)' }, { v: '700', t: 'Đậm (700)' }, { v: '800', t: 'Rất đậm (800)' }, { v: '900', t: 'Siêu đậm (900)' }
    ] },
    { key: 'dbWeight', label: 'Độ đậm Giải ĐB & G8', options: [
      { v: '', t: 'Theo mẫu' }, { v: '600', t: 'Hơi đậm (600)' }, { v: '700', t: 'Đậm (700)' }, { v: '800', t: 'Rất đậm (800)' }, { v: '900', t: 'Siêu đậm (900)' }
    ] },
    { key: 'align', label: 'Căn lề dãy số', options: [
      { v: '', t: 'Theo mẫu' }, { v: 'left', t: 'Căn trái' }, { v: 'center', t: 'Căn giữa' }, { v: 'right', t: 'Căn phải' }
    ] },
    { key: 'altBg', label: 'Nền hàng xen kẽ', options: [
      { v: '', t: 'Theo mẫu' }, { v: 'none', t: 'Trắng trơn (tiết kiệm mực)' }, { v: 'light', t: 'Xám nhẹ' }, { v: 'medium', t: 'Xám vừa' }
    ] },
    { key: 'headBg', label: 'Nền tiêu đề tên đài', options: [
      { v: '', t: 'Theo mẫu' }, { v: 'none', t: 'Nền trắng chữ đen' }, { v: 'light', t: 'Nền xám nhạt' }, { v: 'dark', t: 'Nền đen chữ trắng' }
    ] },
    { key: 'labelStyle', label: 'Kiểu nhãn giải', options: [
      { v: '', t: 'Mặc định' }, { v: 'name', t: 'Tên giải (Tám, Bảy… ĐB)' }, { v: 'money', t: 'Tiền thưởng (100N, 200N… 2Tỷ)' }
    ] }
  ];

  function currentCustomTarget() {
    var R = P.regionByCode(state.pv.region) || P.REGIONS[0];
    var S = P.sizeByN(state.pv.size) || P.SIZES[0];
    if (!state.config.customStyle) state.config.customStyle = P.defaultConfig().customStyle;
    if (!state.config.customStyle[R.key]) state.config.customStyle[R.key] = { fourA4: {}, sixA4: {}, oneA4: {} };
    if (!state.config.customStyle[R.key][S.key]) state.config.customStyle[R.key][S.key] = {};
    return { R: R, S: S, obj: state.config.customStyle[R.key][S.key] };
  }

  function buildVipTuner() {
    var host = $('[data-ps-vip-tuner]');
    if (!host) return;
    var card = h('details', { class: 'ps-card', open: true });
    card.appendChild(h('summary', { class: 'ps-card__title' }, 'Tinh chỉnh cỡ chữ, font & đường kẻ (Trực quan)'));
    var body = h('div', { class: 'ps-card__body' });

    var targetBar = h('div', { class: 'ps-vip-target' },
      h('div', { 'data-vip-seg-region': true }),
      h('div', { 'data-vip-seg-size': true }));
    body.appendChild(targetBar);

    var quickActions = h('div', { class: 'ps-vip-actions' },
      h('button', { type: 'button', class: 'ps-vip-chip ps-vip-chip--gold', 'data-vip-balance': true }, '✨ Cân bằng tỷ lệ chữ đẹp'),
      h('button', { type: 'button', class: 'ps-vip-chip', 'data-vip-copy-sizes': true }, 'Áp dụng cho cả 4/6/1'),
      h('button', { type: 'button', class: 'ps-vip-chip', 'data-vip-copy-regions': true }, 'Áp dụng cho cả 3 miền'),
      h('button', { type: 'button', class: 'ps-vip-chip', 'data-vip-clear': true }, 'Đặt lại mục này'));
    body.appendChild(quickActions);

    body.appendChild(h('p', { class: 'ps-vip-subhead' }, 'Font chữ, độ đậm, căn lề & màu nền'));
    var selGrid = h('div', { class: 'ps-vip-grid' });
    VIP_SELECTS.forEach(function (S) {
      var id = nextId('ps-vs-');
      var sel = h('select', { id: id, class: 'ps-select ps-select--sm', 'data-vip-select': S.key });
      S.options.forEach(function (op) { sel.appendChild(h('option', { value: op.v }, op.t)); });
      selGrid.appendChild(h('div', { class: 'ps-field' }, h('label', { for: id, class: 'ps-field__label' }, S.label), sel));
    });
    body.appendChild(selGrid);

    body.appendChild(h('p', { class: 'ps-vip-subhead' }, 'Cỡ chữ từng khu vực & độ dày đường kẻ'));
    var slGrid = h('div', { class: 'ps-vip-grid' });
    VIP_SLIDERS.forEach(function (S) {
      var id = nextId('ps-vr-');
      var valSpan = h('span', { class: 'ps-slider__val', 'data-vip-val': S.key }, 'Mặc định');
      var inp = h('input', { id: id, type: 'range', min: String(S.min), max: String(S.max), step: String(S.step), value: String(S.def), 'data-vip-range': S.key });
      slGrid.appendChild(h('div', { class: 'ps-slider' },
        h('div', { class: 'ps-slider__head' }, h('label', { for: id, class: 'ps-slider__lbl' }, S.label), valSpan),
        inp));
    });
    body.appendChild(slGrid);

    card.appendChild(body);
    host.appendChild(card);
  }

  /* ---------- Tab 3B: CSS Bảng In Vé Dò (4/A4, 6/A4, 1/A4 — giống ảnh đại lý) ---------- */
  function buildCustomCss() {
    var host = $('[data-ps-custom-css]');
    if (!host) return;
    var card = h('details', { class: 'ps-card', open: true });
    card.appendChild(h('summary', { class: 'ps-card__title' }, 'CSS Bảng In Vé Dò (4/A4 · 6/A4 · 1/A4)'));
    var body = h('div', { class: 'ps-card__body' });

    P.SIZES.forEach(function (S) {
      var tag = S.label.replace('Mẫu ', '');
      var sel = h('select', { class: 'ps-select ps-select--sm', 'data-css-tpl': S.key, 'data-css-n': String(S.n), 'aria-label': 'Chọn mẫu CSS cho ' + tag });
      P.CSS_TEMPLATES.forEach(function (tpl) { sel.appendChild(h('option', { value: tpl.id }, tpl.name)); });
      var area = h('textarea', { class: 'ps-css-area', spellcheck: 'false', 'data-css-area': S.key, 'data-css-n': String(S.n),
        placeholder: '.bangkqxs { font-family: Arial, Helvetica, sans-serif; }\n/* Tự nhập CSS cho bản in ' + tag + ' hoặc chọn mẫu ở trên */' });
      body.appendChild(h('div', { class: 'ps-css-block' },
        h('div', { class: 'ps-css-head' }, h('span', { class: 'ps-css-tag' }, tag), sel),
        area));
    });
    body.appendChild(h('p', { class: 'ps-css-hint' }, 'Gợi ý class: .bangkqxs (toàn vé), .pt__title (tên đại lý), .pt__sub (dòng phụ), .pt__hd (tên đài), .pt__n (số các giải), .pt__val--db .pt__n (Giải ĐB), .pt__val--g8 .pt__n (Giải 8), .pt__foot (chân vé).'));
    card.appendChild(body);
    host.appendChild(card);
  }

  /* ---------- Tab 3C: Preset nhanh theo miền ---------- */
  function buildTypography() {
    var host = $('[data-ps-typography]');
    P.REGIONS.forEach(function (R) {
      var card = h('details', { class: 'ps-card', 'data-region': R.code });
      card.appendChild(h('summary', { class: 'ps-card__title' }, R.title));
      var body = h('div', { class: 'ps-card__body' });
      P.SIZES.forEach(function (S) { body.appendChild(presetRow(R, S, 'typo')); });
      card.appendChild(body);
      host.appendChild(card);
    });
  }

  /* ---------- Thứ tự đài theo thứ ---------- */
  function orderOf(R, W) {   // trạng thái hiện tại của một thứ: {mode:'default'|'none'|'custom', perm:[..]}
    var base = P.scheduleFor(R.key, W.key, SCHEDULE);
    var cur = state.config.stationOrder[R.key] ? state.config.stationOrder[R.key][W.key] : undefined;
    if (cur === null) return { mode: 'none' };
    if (!Array.isArray(cur)) return { mode: 'default' };
    var byKey = {}; base.forEach(function (b, i) { byKey[P.stationKey(b)] = i + 1; });
    var perm = cur.map(function (n) { return byKey[P.stationKey(n)]; });
    return { mode: 'custom', perm: perm };
  }

  function buildStations() {
    var host = $('[data-ps-stations]');
    P.REGIONS.forEach(function (R) {
      var card = h('details', { class: 'ps-card ps-card--fold', 'data-region': R.code });
      card.appendChild(h('summary', { class: 'ps-card__title' }, R.title));
      var body = h('div', { class: 'ps-card__body' });

      if (R.code === 'MB') {
        body.appendChild(h('p', { class: 'ps-note' }, 'Miền Bắc mỗi ngày chỉ có một đài nên không có gì để sắp xếp. Thứ tự các giải của Miền Bắc đổi ở ô “Đảo thứ tự giải” trong mục Xổ Số Miền Bắc phía trên.'));
      } else {
        P.WEEKDAYS.forEach(function (W) {
          var names = P.scheduleFor(R.key, W.key, SCHEDULE);
          var row = h('div', { class: 'ps-day', 'data-day': W.key });
          row.appendChild(h('p', { class: 'ps-day__name' }, W.label));
          if (names.length < 2) {
            row.appendChild(h('p', { class: 'ps-day__stations' }, names.length ? names[0] + ' (chỉ có một đài)' : 'Chưa có lịch'));
          } else {
            var id = nextId('ps-ord-');
            var list = h('ol', { class: 'ps-day__list' });
            names.forEach(function (n, i) { list.appendChild(h('li', null, h('span', { class: 'ps-day__no' }, String(i + 1)), n)); });
            var sel = h('select', { id: id, class: 'ps-select', 'data-order': R.key, 'data-day': W.key, 'aria-label': 'Thứ tự đài ' + W.label + ' ' + R.title });
            P.permutations(names.length).forEach(function (perm, pi) {
              sel.appendChild(h('option', { value: perm.join(',') }, P.permLabel(perm) + (pi === 0 ? ' *' : '')));
            });
            sel.appendChild(h('option', { value: 'none' }, 'Bỏ'));
            row.appendChild(list);
            row.appendChild(h('div', { class: 'ps-day__ctl' }, sel));
            row.appendChild(h('p', { class: 'ps-day__result', 'data-result': R.key + ':' + W.key }));
          }
          body.appendChild(row);
        });
      }
      card.appendChild(body);
      host.appendChild(card);
    });
  }

  /* ---------- Đồng bộ giá trị từ state lên form ---------- */
  function syncForm() {
    var cfg = state.config;
    $$('[data-agency]').forEach(function (i) {
      var v = cfg.agencyInfo[i.getAttribute('data-agency')][i.getAttribute('data-line')];
      if (document.activeElement !== i || i.value !== v) i.value = v;
    });
    $$('[data-fmt-group]').forEach(function (g) {
      var parts = g.getAttribute('data-fmt-group').split(':'), cur = cfg.agencyInfo[parts[0]][parts[1]] || '';
      $$('[data-fmt]', g).forEach(function (b) { var on = b.getAttribute('data-fmt') === cur; b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false'); });
      var inp = g.parentNode.querySelector('[data-agency]'); if (cur) inp.setAttribute('data-fmt', cur); else inp.removeAttribute('data-fmt');
    });
    $$('select[data-layout]').forEach(function (s) {
      var id = cfg.printLayouts[s.getAttribute('data-layout')][s.getAttribute('data-size')];
      s.value = id;
      if (s.value !== id) s.value = P.DEFAULT_LAYOUT;
    });
    $$('select[data-typo]').forEach(function (s) {
      var id = cfg.typography[s.getAttribute('data-typo')][s.getAttribute('data-size')];
      s.value = id;
      if (s.value !== id) s.value = P.DEFAULT_TYPO;
    });
    $$('[data-reverse]').forEach(function (c) { c.checked = !!cfg.printLayouts[c.getAttribute('data-reverse')].reversePrizeOrder; });
    $$('select[data-order]').forEach(function (s) {
      var R = P.regionByKey(s.getAttribute('data-order')), W = P.weekdayByKey(s.getAttribute('data-day'));
      var o = orderOf(R, W);
      var ident = P.scheduleFor(R.key, W.key, SCHEDULE).map(function (_, i) { return i + 1; }).join(',');
      s.value = o.mode === 'none' ? 'none' : (o.mode === 'custom' ? o.perm.join(',') : ident);
    });
    syncVipUI();
    syncResultsOnly();
  }

  function syncVipUI() {
    var rHost = $('[data-vip-seg-region]'), sHost = $('[data-vip-seg-size]');
    if (rHost) {
      rHost.textContent = '';
      rHost.appendChild(seg('Chọn miền chỉnh', P.REGIONS.map(function (R) { return { v: R.code, t: R.short }; }), state.pv.region, 'data-pv-region'));
    }
    if (sHost) {
      sHost.textContent = '';
      sHost.appendChild(seg('Chọn khổ giấy chỉnh', P.SIZES.map(function (S) { return { v: S.n, t: S.label.replace('Mẫu ', '') }; }), state.pv.size, 'data-pv-size'));
    }
    var cur = currentCustomTarget().obj;
    VIP_SELECTS.forEach(function (S) {
      var el = $('[data-vip-select="' + S.key + '"]');
      if (el) el.value = cur[S.key] || '';
    });
    VIP_SLIDERS.forEach(function (S) {
      var inp = $('[data-vip-range="' + S.key + '"]');
      var lbl = $('[data-vip-val="' + S.key + '"]');
      var hasVal = cur[S.key] != null;
      if (inp) inp.value = String(hasVal ? cur[S.key] : S.def);
      if (lbl) lbl.textContent = hasVal ? S.fmt(cur[S.key]) : 'Mặc định (' + S.fmt(S.def) + ')';
    });
    var cssMap = state.config.customCss || {};
    $$('[data-css-area]').forEach(function (ta) {
      var k = ta.getAttribute('data-css-area'), v = cssMap[k] || '';
      if (document.activeElement !== ta || ta.value !== v) ta.value = v;
    });
  }

  /* ---------- Tab ---------- */
  var mqDesktop = window.matchMedia('(min-width: 1024px)');
  var tabs = $$('[data-ps-tab]');
  function setTab(name, focus) {
    if (name === 'preview' && mqDesktop.matches) name = 'layout';
    root.setAttribute('data-tab', name);
    tabs.forEach(function (t) {
      var on = t.getAttribute('data-ps-tab') === name;
      t.classList.toggle('is-on', on);
      t.setAttribute('aria-selected', on ? 'true' : 'false');
      t.tabIndex = on ? 0 : -1;
      if (on && focus) t.focus();
    });
    $$('[data-ps-panel]').forEach(function (p) { p.hidden = p.getAttribute('data-ps-panel') !== name; });
    if (name === 'preview') requestAnimationFrame(fitPreview);
  }
  function onMq() {
    var cur = root.getAttribute('data-tab');
    if (mqDesktop.matches && cur === 'preview') setTab('layout'); else setTab(cur);
    fitPreview();
  }
  if (mqDesktop.addEventListener) mqDesktop.addEventListener('change', onMq); else mqDesktop.addListener(onMq);

  tabs.forEach(function (t) {
    t.addEventListener('click', function () { setTab(t.getAttribute('data-ps-tab')); });
    t.addEventListener('keydown', function (e) {
      if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft' && e.key !== 'Home' && e.key !== 'End') return;
      var vis = tabs.filter(function (x) { return x.offsetParent !== null; });
      var i = vis.indexOf(t);
      var j = e.key === 'Home' ? 0 : (e.key === 'End' ? vis.length - 1 : (i + (e.key === 'ArrowRight' ? 1 : -1) + vis.length) % vis.length);
      e.preventDefault();
      setTab(vis[j].getAttribute('data-ps-tab'), true);
    });
  });

  /* ---------- Preview ---------- */
  var pvCtl = $('[data-ps-pv-ctl]'), pvPage = $('[data-ps-page]'), pvStage = $('[data-ps-stage]'), pvNote = $('[data-ps-pv-note]');
  var pvTimer = 0;

  function seg(label, items, current, attr) {
    var wrap = h('div', { class: 'ps-seg', role: 'group', 'aria-label': label });
    items.forEach(function (it) {
      var on = String(it.v) === String(current), a = { type: 'button', class: 'ps-seg__btn' + (on ? ' is-on' : ''), 'aria-pressed': on ? 'true' : 'false' };
      a[attr] = String(it.v);
      wrap.appendChild(h('button', a, it.t));
    });
    return wrap;
  }

  function buildPreviewControls() {
    pvCtl.textContent = '';
    pvCtl.appendChild(seg('Miền', P.REGIONS.map(function (R) { return { v: R.code, t: R.short }; }), state.pv.region, 'data-pv-region'));
    pvCtl.appendChild(seg('Loại bản in', P.SIZES.map(function (S) { return { v: S.n, t: S.label.replace('Mẫu ', '') }; }), state.pv.size, 'data-pv-size'));
    pvCtl.appendChild(seg('Chế độ xem', [{ v: '0', t: 'Cả tờ A4' }, { v: '1', t: 'Phóng to 1 vé' }], state.pv.zoomSingle ? '1' : '0', 'data-pv-zoom'));
    var id = 'ps-pv-day';
    var sel = h('select', { id: id, class: 'ps-select ps-select--sm', 'data-pv-day': true });
    P.WEEKDAYS.forEach(function (W) { sel.appendChild(h('option', { value: W.key }, W.long)); });
    sel.value = state.pv.wk;
    pvCtl.appendChild(h('div', { class: 'ps-pv-day' }, h('label', { for: id }, 'Ngày mẫu'), sel));
  }

  function renderPreview() {
    var R = P.regionByCode(state.pv.region), S = P.sizeByN(state.pv.size);
    var data = P.sampleData(R.code, state.pv.wk, SCHEDULE);
    var sheet = P.buildSheet(data, S.n, state.config);
    sheet.classList.add('is-preview');
    pvPage.textContent = '';
    pvPage.appendChild(sheet);

    $$('[data-pv-region]', pvCtl).forEach(function (b) { var on = b.getAttribute('data-pv-region') === R.code; b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false'); });
    $$('[data-pv-size]', pvCtl).forEach(function (b) { var on = b.getAttribute('data-pv-size') === String(S.n); b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false'); });
    $$('[data-pv-zoom]', pvCtl).forEach(function (b) { var on = b.getAttribute('data-pv-zoom') === (state.pv.zoomSingle ? '1' : '0'); b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false'); });
    pvStage.classList.toggle('is-zoom-single', !!state.pv.zoomSingle);
    var dsel = $('[data-pv-day]', pvCtl); if (dsel) dsel.value = state.pv.wk;
    syncVipUI();

    var st = P.resolveSettings(state.config, R.code, S.n);
    pvNote.textContent = '';
    pvNote.appendChild(h('span', null, R.title + ' · ' + S.label + ' — kiểu: '));
    pvNote.appendChild(h('strong', null, st.layout.name));
    pvNote.appendChild(h('span', null, ' · font: '));
    pvNote.appendChild(h('strong', null, st.typography.name));
    pvNote.appendChild(h('span', { class: 'ps-preview__sample' }, ' · Số trên vé là số mẫu ngẫu nhiên, chỉ để xem bố cục. Bản in thật dùng kết quả của thẻ bạn bấm In.'));
    fitPreview();
  }
  function schedulePreview() { clearTimeout(pvTimer); pvTimer = setTimeout(renderPreview, 90); }

  /* Thu nhỏ tờ A4 vừa bề rộng khung và nằm trọn trong chiều cao thực tế của khung Preview (không bị trôi hay cắt). */
  var barEl = $('[data-ps-bar]');
  function syncBarHeight() {
    if (barEl) root.style.setProperty('--ps-bar-h', barEl.offsetHeight + 'px');
  }
  function fitPreview() {
    syncBarHeight();
    var sheet = pvPage.firstChild;
    if (!sheet) return;
    var w = sheet.offsetWidth, hh = sheet.offsetHeight;
    var box = pvStage.parentNode, bs = window.getComputedStyle(box);
    var avail = box.clientWidth - parseFloat(bs.paddingLeft) - parseFloat(bs.paddingRight);
    if (!w || !avail) return;
    var s = avail / w;
    if (mqDesktop.matches) {
      var titleH = ($('#ps-preview-title') ? $('#ps-preview-title').offsetHeight : 22);
      var ctlH = pvCtl ? pvCtl.offsetHeight : 36;
      var noteH = pvNote ? pvNote.offsetHeight : 20;
      var padV = parseFloat(bs.paddingTop) + parseFloat(bs.paddingBottom) + 22;
      var maxH = Math.max(360, box.clientHeight - titleH - ctlH - noteH - padV);
      s = Math.min(s, maxH / hh);
    }
    pvPage.style.transform = 'scale(' + s.toFixed(4) + ')';
    pvStage.style.width = Math.floor(w * s) + 'px';
    pvStage.style.height = Math.floor(hh * s) + 'px';
  }
  window.addEventListener('resize', fitPreview);
  if (window.ResizeObserver) {
    new ResizeObserver(fitPreview).observe($('[data-ps-preview] .ps-preview__box'));
    if (barEl) new ResizeObserver(fitPreview).observe(barEl);
  }

  function focusPreview(code, n) {
    if (code) state.pv.region = code;
    if (n) state.pv.size = n;
  }

  /* ---------- Trạng thái lưu / thanh trên ---------- */
  var stateEl = $('[data-ps-state]'), saveBtn = $('[data-ps-save]');
  function refreshBar() {
    var dirty = serialize(state.config) !== state.saved;
    var txt = state.source === 'share' ? 'Đang xem cấu hình được chia sẻ — chưa lưu vào máy này'
      : (dirty ? 'Có thay đổi chưa lưu' : (local.source === 'default' && !state.savedOnce ? 'Đang dùng cấu hình mặc định' : 'Đã lưu trên trình duyệt này'));
    stateEl.textContent = txt;
    stateEl.setAttribute('data-dirty', dirty || state.source === 'share' ? 'true' : 'false');
    saveBtn.classList.toggle('is-attn', dirty || state.source === 'share');
  }

  function changed(opts) {
    if (!opts || !opts.noHistory) scheduleHistory();
    refreshBar();
    syncResultsOnly();
    if (!opts || !opts.noPreview) schedulePreview();
  }
  function syncResultsOnly() { /* cập nhật dòng "Trên vé: …" của thứ tự đài */
    $$('select[data-order]').forEach(function (s) {
      var R = P.regionByKey(s.getAttribute('data-order')), W = P.weekdayByKey(s.getAttribute('data-day'));
      var names = P.scheduleFor(R.key, W.key, SCHEDULE), o = orderOf(R, W);
      var out = $('[data-result="' + R.key + ':' + W.key + '"]');
      var perm = o.mode === 'custom' ? o.perm : names.map(function (_, i) { return i + 1; });
      if (out) out.textContent = (o.mode === 'none' ? 'Giữ thứ tự mặc định: ' : 'Trên vé: ') + perm.map(function (p) { return names[p - 1]; }).join(' → ');
    });
  }

  /* ---------- Sự kiện form ---------- */
  root.addEventListener('input', function (e) {
    var i = e.target.closest && e.target.closest('[data-agency]');
    if (i) {
      state.config.agencyInfo[i.getAttribute('data-agency')][i.getAttribute('data-line')] = P.cleanLine(i.value);
      focusPreview(P.regionByKey(i.getAttribute('data-agency')).code);
      changed(); return;
    }
    var vr = e.target.closest && e.target.closest('[data-vip-range]');
    if (vr) {
      var k = vr.getAttribute('data-vip-range'), v = parseFloat(vr.value);
      currentCustomTarget().obj[k] = v;
      var spec = VIP_SLIDERS.filter(function (s) { return s.key === k; })[0];
      var lbl = $('[data-vip-val="' + k + '"]');
      if (lbl && spec) lbl.textContent = spec.fmt(v);
      changed(); return;
    }
    var ca = e.target.closest && e.target.closest('[data-css-area]');
    if (ca) {
      var ck = ca.getAttribute('data-css-area');
      if (!state.config.customCss) state.config.customCss = { fourA4: '', sixA4: '', oneA4: '' };
      state.config.customCss[ck] = P.sanitizeCss(ca.value);
      focusPreview(null, parseInt(ca.getAttribute('data-css-n'), 10));
      changed(); return;
    }
  });

  root.addEventListener('change', function (e) {
    var t = e.target;
    var sel = t.closest && t.closest('select[data-layout]');
    if (sel) {
      state.config.printLayouts[sel.getAttribute('data-layout')][sel.getAttribute('data-size')] = sel.value;
      focusPreview(sel.getAttribute('data-code'), parseInt(sel.getAttribute('data-n'), 10));
      changed(); return;
    }
    var tsel = t.closest && t.closest('select[data-typo]');
    if (tsel) {
      state.config.typography[tsel.getAttribute('data-typo')][tsel.getAttribute('data-size')] = tsel.value;
      focusPreview(tsel.getAttribute('data-code'), parseInt(tsel.getAttribute('data-n'), 10));
      changed(); return;
    }
    var chk = t.closest && t.closest('[data-reverse]');
    if (chk) {
      state.config.printLayouts[chk.getAttribute('data-reverse')].reversePrizeOrder = chk.checked;
      focusPreview('MB');
      changed(); return;
    }
    var ord = t.closest && t.closest('select[data-order]');
    if (ord) {
      var R = P.regionByKey(ord.getAttribute('data-order')), W = P.weekdayByKey(ord.getAttribute('data-day'));
      var names = P.scheduleFor(R.key, W.key, SCHEDULE), store = state.config.stationOrder[R.key];
      if (ord.value === 'none') store[W.key] = null;
      else {
        var perm = ord.value.split(',').map(Number);
        if (perm.every(function (p, i) { return p === i + 1; })) delete store[W.key];       // trùng mặc định (*)
        else store[W.key] = perm.map(function (p) { return names[p - 1]; });
      }
      state.pv.region = R.code; state.pv.wk = W.key;
      changed(); return;
    }
    var pd = t.closest && t.closest('[data-pv-day]');
    if (pd) { state.pv.wk = pd.value; renderPreview(); return; }
    var vs = t.closest && t.closest('[data-vip-select]');
    if (vs) {
      var vk = vs.getAttribute('data-vip-select'), cur = currentCustomTarget().obj;
      if (vs.value) cur[vk] = vs.value; else delete cur[vk];
      changed(); return;
    }
    var ct = t.closest && t.closest('[data-css-tpl]');
    if (ct && ct.value) {
      var tpl = P.CSS_TEMPLATES.filter(function (x) { return x.id === ct.value; })[0];
      var szKey = ct.getAttribute('data-css-tpl');
      if (tpl) {
        if (!state.config.customCss) state.config.customCss = { fourA4: '', sixA4: '', oneA4: '' };
        state.config.customCss[szKey] = tpl.css;
        focusPreview(null, parseInt(ct.getAttribute('data-css-n'), 10));
        syncVipUI(); changed();
        toast(tpl.id === 'clear' ? 'Đã xóa CSS mục này.' : 'Đã áp dụng mẫu CSS: ' + tpl.name);
      }
      ct.value = '';
    }
  });

  root.addEventListener('click', function (e) {
    var t = e.target;
    var fmt = t.closest && t.closest('.ps-fmt__btn');
    if (fmt) {
      var gp = fmt.parentNode.getAttribute('data-fmt-group').split(':'), want = fmt.getAttribute('data-fmt');
      var store = state.config.agencyInfo[gp[0]];
      store[gp[1]] = store[gp[1]] === want ? '' : want;    // bấm lại nút đang sáng = bỏ chọn
      focusPreview(P.regionByKey(gp[0]).code);
      syncForm(); changed(); return;
    }

    if (t.closest && t.closest('[data-ps-restore-saved]')) {
      if (!window.confirm('Khôi phục toàn bộ cài đặt về trạng thái đã lưu gần nhất trên trình duyệt này?')) return;

      useLocal();
      return;
    }

    var all = t.closest && t.closest('[data-copy-all]');
    if (all) {
      var from = state.config.agencyInfo[all.getAttribute('data-copy-all')];
      P.REGIONS.forEach(function (R) { state.config.agencyInfo[R.key] = { line1: from.line1, line2: from.line2, line3: from.line3, fmt1: from.fmt1, fmt2: from.fmt2, fmt3: from.fmt3 }; });
      syncForm(); changed(); toast('Đã dùng nội dung này cho cả 3 miền.'); return;
    }
    var eye = t.closest && t.closest('[data-view]');
    if (eye) {
      var parts = eye.getAttribute('data-view').split(':');
      focusPreview(parts[0], parseInt(parts[1], 10));
      renderPreview();
      if (!mqDesktop.matches) { setTab('preview'); window.scrollTo(0, 0); }
      return;
    }
    var pr = t.closest && t.closest('[data-pv-region]');
    if (pr) { state.pv.region = pr.getAttribute('data-pv-region'); renderPreview(); return; }
    var ps = t.closest && t.closest('[data-pv-size]');
    if (ps) { state.pv.size = parseInt(ps.getAttribute('data-pv-size'), 10); renderPreview(); return; }
    var pz = t.closest && t.closest('[data-pv-zoom]');
    if (pz) { state.pv.zoomSingle = pz.getAttribute('data-pv-zoom') === '1'; renderPreview(); return; }

    if (t.closest && t.closest('[data-vip-balance]')) {
      var cur = currentCustomTarget();
      state.config.customStyle[cur.R.key][cur.S.key] = {
        font: 'arial', headScale: 0.78, hdScale: 0.96, numScale: 1.06, dbScale: 1.38, g8Scale: 1.58,
        labelScale: 0.80, footScale: 0.86, numWeight: '700', dbWeight: '800', letterSpacing: 0.01
      };
      syncVipUI(); changed();
      toast('Đã cân bằng tỷ lệ chữ hài hòa cho ' + cur.R.short + ' · ' + cur.S.label + '!', 'ok');
      return;
    }
    if (t.closest && t.closest('[data-vip-copy-sizes]')) {
      var cur2 = currentCustomTarget();
      var snap = JSON.parse(JSON.stringify(cur2.obj));
      P.SIZES.forEach(function (S) { state.config.customStyle[cur2.R.key][S.key] = JSON.parse(JSON.stringify(snap)); });
      changed(); toast('Đã áp dụng tinh chỉnh cho cả 3 khổ 4/6/1 của ' + cur2.R.short + '.'); return;
    }
    if (t.closest && t.closest('[data-vip-copy-regions]')) {
      var cur3 = currentCustomTarget();
      var snap2 = JSON.parse(JSON.stringify(cur3.obj));
      P.REGIONS.forEach(function (R) {
        P.SIZES.forEach(function (S) { state.config.customStyle[R.key][S.key] = JSON.parse(JSON.stringify(snap2)); });
      });
      changed(); toast('Đã áp dụng tinh chỉnh cho cả 3 miền và cả 3 khổ giấy!'); return;
    }
    if (t.closest && t.closest('[data-vip-clear]')) {
      var cur4 = currentCustomTarget();
      state.config.customStyle[cur4.R.key][cur4.S.key] = {};
      syncVipUI(); changed(); toast('Đã xóa tinh chỉnh riêng của ' + cur4.R.short + ' · ' + cur4.S.label + '.'); return;
    }
    if (t.closest && t.closest('[data-ps-reset]')) {
      if (!window.confirm('Đặt lại toàn bộ cài đặt về mặc định? (Chưa ghi đè bản đã lưu cho tới khi bạn bấm Lưu cấu hình.)')) return;
      state.config = P.defaultConfig();
      syncForm(); changed(); toast('Đã đặt lại về mặc định. Bấm Lưu cấu hình để áp dụng.');
    }
  });

  /* ---------- Lưu ---------- */
  function clearHash() {
    if (!window.location.hash) return;
    try { history.replaceState(null, '', window.location.pathname + window.location.search); } catch (e) { /* bỏ qua */ }
  }

  function save() {
    if (!P.saveConfig(state.config)) {
      toast('Không lưu được: trình duyệt đang chặn lưu trữ cục bộ (chế độ riêng tư?).', 'error');
      return;
    }
    local = P.loadConfig(strict);
    state.saved = JSON.stringify(local.config);
    state.savedOnce = true;
    state.source = 'local';
    clearHash();
    hideNotice();
    refreshBar();
    toast('Đã lưu cấu hình trên trình duyệt này.', 'ok');   // ở lại đúng tab đang mở, giữ nguyên dữ liệu đang nhập
  }
  $('[data-ps-save]').addEventListener('click', save);

  /* ---------- In thử: dùng chính cấu hình Preview, không lưu gì ---------- */
  $('[data-ps-print]').addEventListener('click', function () {
    var data = P.sampleData(state.pv.region, state.pv.wk, SCHEDULE);
    var sheet = P.buildSheet(data, state.pv.size, state.config);
    if (sheet) P.printSheetNode(sheet);
  });

  /* ---------- Chia sẻ ---------- */
  var dlg = $('[data-ps-share-dialog]'), urlIn = $('[data-ps-share-url]'), msg = $('[data-ps-share-msg]');
  function shareUrl() { return window.location.href.split('#')[0] + '#config=' + P.encodeConfig(state.config); }
  $('[data-ps-share]').addEventListener('click', function () {
    urlIn.value = shareUrl();
    msg.textContent = '';
    if (dlg.showModal) dlg.showModal(); else dlg.setAttribute('open', '');
    urlIn.focus(); urlIn.select();
  });
  $('[data-ps-share-close]').addEventListener('click', function () { dlg.close(); });
  dlg.addEventListener('click', function (e) { if (e.target === dlg) dlg.close(); });
  urlIn.addEventListener('focus', function () { urlIn.select(); });
  $('[data-ps-share-copy]').addEventListener('click', function () {
    var text = urlIn.value, done = function (ok) {
      msg.textContent = ok ? 'Đã sao chép liên kết.' : 'Chưa sao chép được — hãy chọn liên kết ở trên và sao chép thủ công.';
      msg.className = 'ps-share__msg' + (ok ? ' is-ok' : ' is-error');
      if (ok) toast('Đã sao chép liên kết chia sẻ.', 'ok');
    };
    var fallback = function () {
      try { urlIn.focus(); urlIn.select(); done(document.execCommand('copy')); } catch (e) { done(false); }
    };
    if (navigator.clipboard && navigator.clipboard.writeText) navigator.clipboard.writeText(text).then(function () { done(true); }, fallback);
    else fallback();
  });

  /* ---------- Nhận liên kết chia sẻ ---------- */
  function useLocal() {
    local = P.loadConfig(strict);
    state.config = P.cloneConfig(local.config);
    state.saved = JSON.stringify(local.config);
    state.source = 'local';
    clearHash();
    hideNotice();
    syncForm(); refreshBar(); renderPreview(); pushHistoryNow();
    toast('Đã quay về cấu hình đã lưu trên máy này.');
  }

  function applyHash() {
    var enc = P.parseShareHash(window.location.hash);
    if (enc === null) return false;
    var res = P.decodeConfig(enc, strict);
    if (!res.ok) {
      showNotice('error', [h('p', null, [h('strong', null, 'Liên kết chia sẻ không dùng được. '), res.error + ' Đang hiển thị cấu hình đã lưu trên máy này.'])]);
      clearHash();
      return true;
    }
    state.config = res.config;
    state.source = 'share';
    var parts = [h('p', null, [h('strong', null, 'Bạn đang xem cấu hình được chia sẻ qua liên kết. '),
      'Cấu hình này chưa được lưu: bấm “Lưu cấu hình” để dùng trên máy này, hoặc quay về cấu hình đã lưu trước đó. Cấu hình trên thiết bị của người gửi không bị ảnh hưởng.'])];
    if (res.issues && res.issues.length) {
      var ul = h('ul', { class: 'ps-notice__list' });
      res.issues.slice(0, 5).forEach(function (m) { ul.appendChild(h('li', null, m)); });
      parts.push(h('p', null, 'Một số mục trong liên kết không hợp lệ và đã được thay bằng giá trị mặc định:'));
      parts.push(ul);
    }
    var back = h('button', { type: 'button', class: 'ps-btn ps-btn--ghost', 'data-ps-use-local': true }, 'Dùng cấu hình đã lưu trên máy này');
    back.addEventListener('click', useLocal);
    showNotice('info', parts, [back]);
    syncForm(); refreshBar(); renderPreview();
    return true;
  }
  window.addEventListener('hashchange', applyHash);

  /* ---------- Xuất / Nhập file JSON ---------- */
  var expBtn = $('[data-ps-export]'), impBtn = $('[data-ps-import]'), impFile = $('[data-ps-import-file]');
  if (expBtn) expBtn.addEventListener('click', function () {
    var clean = P.sanitizeConfig(state.config, strict).config;
    var blob = new Blob([JSON.stringify(clean, null, 2)], { type: 'application/json;charset=utf-8' });
    var a = document.createElement('a');
    a.href = URL.createObjectURL(blob);
    a.download = 'cau-hinh-ve-do-chinduc.json';
    a.click();
    toast('Đã tải xuống file cấu hình JSON.', 'ok');
  });
  if (impBtn && impFile) {
    impBtn.addEventListener('click', function () { impFile.value = ''; impFile.click(); });
    impFile.addEventListener('change', function () {
      var f = impFile.files && impFile.files[0];
      if (!f) return;
      var reader = new FileReader();
      reader.onload = function () {
        try {
          var parsed = JSON.parse(String(reader.result || ''));
          var res = P.sanitizeConfig(parsed, strict);
          state.config = res.config;
          syncForm(); changed();
          toast('Đã nạp cấu hình từ file JSON. Bấm "Lưu cấu hình" để ghi lại.', 'ok');
        } catch (err) {
          toast('File JSON không hợp lệ hoặc bị hỏng.', 'error');
        }
      };
      reader.readAsText(f, 'utf-8');
    });
  }

  /* ---------- Khởi tạo ---------- */
  buildAgency();
  buildLayout();
  buildVipTuner();
  buildCustomCss();
  buildTypography();
  buildStations();
  buildPreviewControls();

  if (local.source === 'legacy') {
    showNotice('info', [h('p', null, 'Đã chuyển tên đại lý và số điện thoại bạn nhập trước đây sang cài đặt mới (dòng 1 và dòng 2 của cả 3 miền). Bấm “Lưu cấu hình” để giữ lại.')]);
    state.saved = '';   // coi như chưa lưu dạng mới
  } else if (local.issues && local.issues.length) {
    showNotice('info', [h('p', null, 'Cấu hình đã lưu có mục không còn dùng (ví dụ mẫu cũ đã bỏ), đã chuyển sang mẫu mặc định. Bấm “Lưu cấu hình” để giữ lại.')]);
  }

  syncForm();
  resetHistory();
  setTab('agency');   // 4 tab: agency · layout · typography · preview (preview ẩn trên máy tính)
  var hadHash = applyHash();
  if (!hadHash) { refreshBar(); renderPreview(); }

  if (document.fonts && document.fonts.ready) document.fonts.ready.then(fitPreview);
  P.warmFonts().then(function () { schedulePreview(); });
})();
