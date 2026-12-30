/* Xổ Số Chín Đức — Phòng tường thuật trực tiếp (/truc-tiep/)
   Kiến trúc:
   - Smart Client Polling: URL sạch live/{mn|mt|mb}.json (KHÔNG ?t=Date.now(), KHÔNG cache:'no-store') để tận dụng
     CloudFront Edge Cache (s-maxage=3). Tự dừng khi ẩn tab (visibilitychange), khi WAITING > 2 phút, hoặc khi FINALIZED.
   - Vá DOM cục bộ theo [data-station][data-prize][data-slot] (CLS = 0, không mất filter 2/3 số cuối hay bảng loto).
   - Hiệu ứng quay số ngẫu nhiên client-side 100% theo thứ tự mở thưởng chuẩn; tôn trọng prefers-reduced-motion.
   - Âm thanh 3 cấp bằng Web Audio API (mặc định TẮT, lưu localStorage).
   - Dò vé trực tiếp (Live Ticket Watch) + cảnh báo đỏ cố định nếu có đính chính sau khi người dùng đã bấm In vé dò.
   - Tích hợp sẵn chế độ mô phỏng ?demoLive=1 để kiểm thử trực tiếp trên trình duyệt không cần chờ 16h15 hay AWS. */
(function () {
  'use strict';

  var root = document.querySelector('[data-live-app]');
  if (!root) return;

  var $ = function (sel, r) { return (r || document).querySelector(sel); };
  var $$ = function (sel, r) { return Array.prototype.slice.call((r || document).querySelectorAll(sel)); };
  var el = function (tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  };

  var BASE_PATH = root.getAttribute('data-base-path') || '../';
  var REDUCE_MOTION = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  var POLL_MS = 4500;
  var PRE_DRAW_POLL_LEAD_SEC = 90;
  var PRE_DRAW_STOP_POLL_SEC = 120;
  var SOUND_KEY = 'xscd.live.sound';
  var MOTION_KEY = 'xscd.live.motion';
  var WATCH_KEY = 'xscd.live.watch.v1';
  var PRINT_TS_PREFIX = 'xscd.live.printed.';

  var REGIONS = {
    MN: { code: 'MN', title: 'Miền Nam', startHour: 16, startMin: 15, endHour: 16, endMin: 50, json: 'live/mn.json' },
    MT: { code: 'MT', title: 'Miền Trung', startHour: 17, startMin: 15, endHour: 17, endMin: 50, json: 'live/mt.json' },
    MB: { code: 'MB', title: 'Miền Bắc', startHour: 18, startMin: 15, endHour: 18, endMin: 50, json: 'live/mb.json' }
  };

  var SPECS = {
    MULTI: [
      { code: 'G8', name: 'Giải tám', count: 1, len: 2 },
      { code: 'G7', name: 'Giải bảy', count: 1, len: 3 },
      { code: 'G6', name: 'Giải sáu', count: 3, len: 4 },
      { code: 'G5', name: 'Giải năm', count: 1, len: 4 },
      { code: 'G4', name: 'Giải tư', count: 7, len: 5 },
      { code: 'G3', name: 'Giải ba', count: 2, len: 5 },
      { code: 'G2', name: 'Giải nhì', count: 1, len: 5 },
      { code: 'G1', name: 'Giải nhất', count: 1, len: 5 },
      { code: 'DB', name: 'Giải Đặc biệt', count: 1, len: 6 }
    ],
    MB: [
      { code: 'DB', name: 'Giải Đặc biệt', count: 1, len: 5 },
      { code: 'G1', name: 'Giải nhất', count: 1, len: 5 },
      { code: 'G2', name: 'Giải nhì', count: 2, len: 5 },
      { code: 'G3', name: 'Giải ba', count: 6, len: 5 },
      { code: 'G4', name: 'Giải tư', count: 4, len: 4 },
      { code: 'G5', name: 'Giải năm', count: 6, len: 4 },
      { code: 'G6', name: 'Giải sáu', count: 3, len: 3 },
      { code: 'G7', name: 'Giải bảy', count: 4, len: 2 }
    ]
  };
  var DRAW_ORDER = {
    MULTI: ['G8', 'G7', 'G6', 'G5', 'G4', 'G3', 'G2', 'G1', 'DB'],
    MB: ['G1', 'G2', 'G3', 'G4', 'G5', 'G6', 'G7', 'DB']
  };
  var PRIZE_NAMES = {
    DB: 'Giải Đặc biệt', G1: 'Giải nhất', G2: 'Giải nhì', G3: 'Giải ba',
    G4: 'Giải tư', G5: 'Giải năm', G6: 'Giải sáu', G7: 'Giải bảy', G8: 'Giải tám'
  };

  /* ---------- Đọc lịch quay 7 ngày & mã đài từ DOM ẩn do server sinh ---------- */
  var SCHEDULE = {};
  $$('[data-live-schedule] li', root).forEach(function (li) {
    var dow = parseInt(li.getAttribute('data-dow'), 10);
    if (!dow) return;
    SCHEDULE[dow] = {
      weekday: li.getAttribute('data-weekday') || '',
      mb: li.getAttribute('data-mb') || 'Hà Nội',
      mt: (li.getAttribute('data-mt') || '').split('|').filter(Boolean),
      mn: (li.getAttribute('data-mn') || '').split('|').filter(Boolean)
    };
  });
  var STATION_CODES = {};
  $$('[data-live-codes] li', root).forEach(function (li) {
    var name = li.getAttribute('data-name');
    var code = li.getAttribute('data-code');
    if (name && code) STATION_CODES[name] = code;
  });

  /* ---------- Đồng hồ giờ Việt Nam (Asia/Ho_Chi_Minh) ---------- */
  function vnNowParts() {
    var now = new Date();
    try {
      var fmt = new Intl.DateTimeFormat('en-GB', {
        timeZone: 'Asia/Ho_Chi_Minh',
        year: 'numeric', month: '2-digit', day: '2-digit',
        hour: '2-digit', minute: '2-digit', second: '2-digit',
        weekday: 'short', hour12: false
      });
      var parts = {};
      fmt.formatToParts(now).forEach(function (p) { parts[p.type] = p.value; });
      var mapDow = { Mon: 1, Tue: 2, Wed: 3, Thu: 4, Fri: 5, Sat: 6, Sun: 7 };
      var hh = parseInt(parts.hour, 10);
      if (hh === 24) hh = 0;
      return {
        year: parseInt(parts.year, 10),
        month: parseInt(parts.month, 10),
        day: parseInt(parts.day, 10),
        hour: hh,
        minute: parseInt(parts.minute, 10),
        second: parseInt(parts.second, 10),
        dow: mapDow[parts.weekday] || 1,
        iso: parts.year + '-' + parts.month + '-' + parts.day,
        displayDate: parts.day + '/' + parts.month + '/' + parts.year,
        hms: ('0' + hh).slice(-2) + ':' + parts.minute + ':' + parts.second
      };
    } catch (e) {
      var utc = now.getTime() + now.getTimezoneOffset() * 60000;
      var vn = new Date(utc + 7 * 3600000);
      var jsDay = vn.getDay();
      var dow = jsDay === 0 ? 7 : jsDay;
      var y = vn.getFullYear(), m = ('0' + (vn.getMonth() + 1)).slice(-2), d = ('0' + vn.getDate()).slice(-2);
      var h = ('0' + vn.getHours()).slice(-2), mi = ('0' + vn.getMinutes()).slice(-2), s = ('0' + vn.getSeconds()).slice(-2);
      return {
        year: y, month: vn.getMonth() + 1, day: vn.getDate(),
        hour: vn.getHours(), minute: vn.getMinutes(), second: vn.getSeconds(),
        dow: dow, iso: y + '-' + m + '-' + d, displayDate: d + '/' + m + '/' + y,
        hms: h + ':' + mi + ':' + s
      };
    }
  }

  function weekdayLabel(dow) {
    return (SCHEDULE[dow] && SCHEDULE[dow].weekday) || ['', 'Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy', 'Chủ Nhật'][dow] || '';
  }

  function scheduledStationsFor(region, dow) {
    var row = SCHEDULE[dow];
    if (region === 'MB') return [{ name: 'Miền Bắc', code: 'XSMB', issuer: row ? row.mb : 'Hà Nội' }];
    var names = row ? (region === 'MT' ? row.mt : row.mn) : [];
    return names.map(function (n) { return { name: n, code: STATION_CODES[n] || '' }; });
  }

  function secondsUntilDraw(region, vn) {
    var cfg = REGIONS[region];
    var curSec = vn.hour * 3600 + vn.minute * 60 + vn.second;
    var startSec = cfg.startHour * 3600 + cfg.startMin * 60;
    return startSec - curSec;
  }

  function defaultRegionByVnTime(vn) {
    var minOfDay = vn.hour * 60 + vn.minute;
    if (minOfDay < 16 * 60 + 50) return 'MN';
    if (minOfDay < 17 * 60 + 50) return 'MT';
    return 'MB';
  }

  /* ---------- Web Audio API 3 cấp (thuần JS, không mp3) ---------- */
  var audioCtx = null;
  var soundEnabled = false;
  try { soundEnabled = window.localStorage.getItem(SOUND_KEY) === '1'; } catch (e) { soundEnabled = false; }

  function ensureAudio() {
    if (!soundEnabled) return null;
    try {
      var Ctx = window.AudioContext || window.webkitAudioContext;
      if (!Ctx) return null;
      if (!audioCtx) audioCtx = new Ctx();
      if (audioCtx.state === 'suspended') audioCtx.resume();
      return audioCtx;
    } catch (e) { return null; }
  }

  function playTone(ctx, freq, startOffset, duration, type, peakGain) {
    var osc = ctx.createOscillator();
    var gain = ctx.createGain();
    osc.type = type || 'sine';
    osc.frequency.setValueAtTime(freq, ctx.currentTime + startOffset);
    gain.gain.setValueAtTime(0.0001, ctx.currentTime + startOffset);
    gain.gain.exponentialRampToValueAtTime(peakGain || 0.14, ctx.currentTime + startOffset + 0.02);
    gain.gain.exponentialRampToValueAtTime(0.0001, ctx.currentTime + startOffset + duration);
    osc.connect(gain);
    gain.connect(ctx.destination);
    osc.start(ctx.currentTime + startOffset);
    osc.stop(ctx.currentTime + startOffset + duration + 0.02);
  }

  function playSound(level) {
    var ctx = ensureAudio();
    if (!ctx) return;
    if (level === 'normal') {
      playTone(ctx, 880, 0, 0.16, 'sine', 0.11);
      playTone(ctx, 1320, 0.07, 0.22, 'sine', 0.09);
    } else if (level === 'special') {
      playTone(ctx, 523.25, 0, 0.45, 'triangle', 0.14);
      playTone(ctx, 659.25, 0.1, 0.45, 'triangle', 0.14);
      playTone(ctx, 783.99, 0.2, 0.55, 'triangle', 0.15);
      playTone(ctx, 1046.5, 0.3, 0.75, 'sine', 0.16);
    } else if (level === 'correction') {
      playTone(ctx, 660, 0, 0.14, 'square', 0.09);
      playTone(ctx, 660, 0.2, 0.18, 'square', 0.09);
    }
  }

  /* ---------- Trạng thái ứng dụng ---------- */
  var qs = window.URLSearchParams ? new URLSearchParams(window.location.search) : null;
  var DEMO_MODE = qs && (qs.get('demoLive') === '1' || qs.get('demoLive') === 'true');
  var requestedRegion = qs ? (qs.get('region') || '').trim().toUpperCase() : '';
  var activeRegion = REGIONS[requestedRegion] ? requestedRegion : defaultRegionByVnTime(vnNowParts());

  var digitMode = 0;           // 0 = Đầy đủ, 2 = 2 số cuối, 3 = 3 số cuối
  var pollTimer = null;
  var pendingRequest = null;
  var confirmed = false;
  var errorText = 'Chưa thể tải dữ liệu mở thưởng. Vui lòng thử lại.';
  var countdownTimer = null;
  var spinTimer = null;
  var demoTimer = null;
  var currentPayload = null;
  var renderedSkeletonKey = '';
  var previousSlots = {};      // key "station|prize|slot" -> value
  var knownCorrectionKeys = {};
  var notifiedWins = {};
  var tabPhases = { MN: 'WAITING', MT: 'WAITING', MB: 'WAITING' };

  /* ---------- DOM References ---------- */
  var statusBox = $('[data-live-status]', root);
  var statusMsg = $('[data-live-status-msg]', root);
  var statusMeta = $('[data-live-status-meta]', root);
  var countEl = $('[data-live-count]', root);
  var blocksEl = $('[data-live-blocks]', root);
  var waitingCard = $('[data-live-waiting-card]', root);
  var countdownLabel = $('[data-live-countdown-label]', root);
  var countdownEl = $('[data-live-countdown]', root);
  var waitingList = $('[data-live-waiting-list]', root);
  var liveCard = $('[data-live-card]', root);
  var cardTitle = $('[data-live-card-title]', root);
  var cardSub = $('[data-live-card-sub]', root);
  var pillEl = $('[data-live-pill]', root);
  var updatedEl = $('[data-live-updated]', root);
  var tableWrap = $('[data-live-table-wrap]', root);
  var corrBox = $('[data-live-corrections]', root);
  var corrList = $('[data-live-corrections-list]', root);
  var lotoBody = $('[data-live-loto-body]', root);
  var printHint = $('[data-live-print-hint]', root);
  var printAlert = $('[data-live-print-alert]', root);
  var printAlertDetail = $('[data-live-print-alert-detail]', root);
  var clockEl = $('[data-live-clock]', root);

  /* ---------- Nút âm thanh & Nút hiệu ứng lồng cầu ---------- */
  var soundBtn = $('[data-live-sound]', root);
  var soundLbl = $('[data-live-sound-label]', root);
  function renderSoundBtn() {
    if (!soundBtn) return;
    soundBtn.classList.toggle('is-on', soundEnabled);
    soundBtn.setAttribute('aria-pressed', soundEnabled ? 'true' : 'false');
    if (soundLbl) soundLbl.textContent = soundEnabled ? 'Âm thanh: Bật' : 'Âm thanh: Tắt';
  }

  var motionEnabled = true;
  try {
    var savedMotion = window.localStorage.getItem(MOTION_KEY);
    if (savedMotion === '0') motionEnabled = false;
  } catch (e) {}
  var motionBtn = $('[data-live-motion]', root);
  var motionLbl = $('[data-live-motion-label]', root);
  function renderMotionBtn() {
    root.setAttribute('data-motion', motionEnabled ? 'on' : 'off');
    if (!motionBtn) return;
    motionBtn.classList.toggle('is-on', motionEnabled);
    motionBtn.setAttribute('aria-pressed', motionEnabled ? 'true' : 'false');
    if (motionLbl) motionLbl.textContent = motionEnabled ? 'Hiệu ứng: Bật' : 'Hiệu ứng: Tắt';
  }
  renderMotionBtn();
  if (motionBtn) {
    motionBtn.addEventListener('click', function () {
      motionEnabled = !motionEnabled;
      try { window.localStorage.setItem(MOTION_KEY, motionEnabled ? '1' : '0'); } catch (e) {}
      renderMotionBtn();
      if (motionEnabled) startSpinnerLoop();
      else if (spinTimer) { clearInterval(spinTimer); spinTimer = null; }
    });
  }
  if (soundBtn) {
    soundBtn.addEventListener('click', function () {
      soundEnabled = !soundEnabled;
      try { window.localStorage.setItem(SOUND_KEY, soundEnabled ? '1' : '0'); } catch (e) {}
      renderSoundBtn();
      if (soundEnabled) playSound('normal');
    });
  }
  renderSoundBtn();

  /* ---------- Chế độ xem số (Đầy đủ / 2 số cuối / 3 số cuối) ---------- */
  function formatDisplayedNumber(full) {
    if (!full) return '';
    return (digitMode && full.length > digitMode) ? full.slice(-digitMode) : full;
  }

  function applyDigitModeToTable() {
    $$('.n[data-n]', tableWrap).forEach(function (node) {
      node.textContent = formatDisplayedNumber(node.getAttribute('data-n'));
    });
  }

  $$('[data-live-view]', root).forEach(function (btn) {
    btn.addEventListener('click', function () {
      digitMode = parseInt(btn.getAttribute('data-live-view'), 10) || 0;
      $$('[data-live-view]', root).forEach(function (b) {
        var on = b === btn;
        b.classList.toggle('is-on', on);
        b.setAttribute('aria-pressed', on ? 'true' : 'false');
      });
      applyDigitModeToTable();
    });
  });

  /* ---------- Cảnh báo & lưu timestamp khi bấm In vé dò ---------- */
  function printStorageKey(region, dateIso) {
    return PRINT_TS_PREFIX + region + '.' + dateIso;
  }

  function hmsToSeconds(hms) {
    var m = /^(\d{2}):(\d{2}):(\d{2})$/.exec(String(hms || '').trim());
    if (!m) return -1;
    return parseInt(m[1], 10) * 3600 + parseInt(m[2], 10) * 60 + parseInt(m[3], 10);
  }

  var printBtn = $('[data-live-print]', root);
  if (printBtn) {
    printBtn.addEventListener('click', function () {
      var vn = vnNowParts();
      var dateIso = (currentPayload && currentPayload.date) || vn.iso;
      var phase = (currentPayload && currentPayload.phase) || 'WAITING';
      try {
        window.sessionStorage.setItem(printStorageKey(activeRegion, dateIso), vn.hms);
      } catch (e) {}
      if (printHint) {
        if (phase === 'LIVE') {
          printHint.textContent = 'Lưu ý: Đang tường thuật trực tiếp (chưa quay xong). Nếu có đính chính sau thời điểm in (' + vn.hms + '), trang sẽ báo đỏ để bạn in lại.';
          printHint.hidden = false;
        } else if (phase === 'VERIFYING') {
          printHint.textContent = 'Lưu ý: Đã đủ giải nhưng đang rà soát lần cuối. Nếu có số đính chính sau ' + vn.hms + ', trang sẽ cảnh báo đỏ ngay lập tức.';
          printHint.hidden = false;
        } else {
          printHint.hidden = true;
        }
      }
    });
  }

  var dismissAlertBtn = $('[data-live-reprint-dismiss]', root);
  if (dismissAlertBtn) {
    dismissAlertBtn.addEventListener('click', function () {
      if (printAlert) printAlert.hidden = true;
    });
  }

  function checkPostPrintCorrections(payload) {
    if (!printAlert || !payload || !payload.corrections || !payload.corrections.length) {
      if (printAlert) printAlert.hidden = true;
      return;
    }
    var printedHms = null;
    try { printedHms = window.sessionStorage.getItem(printStorageKey(payload.region, payload.date)); } catch (e) {}
    if (!printedHms) {
      printAlert.hidden = true;
      return;
    }
    var printedSec = hmsToSeconds(printedHms);
    var newer = payload.corrections.filter(function (c) {
      return hmsToSeconds(c.at) > printedSec;
    });
    if (!newer.length) {
      printAlert.hidden = true;
      return;
    }
    var last = newer[newer.length - 1];
    if (printAlertDetail) {
      printAlertDetail.textContent = last.station + ' · ' + last.prize + ' (lô ' + last.slot + '): '
        + last.oldValue + ' → ' + last.newValue + ' lúc ' + last.at + ' (bạn đã in lúc ' + printedHms + ').';
    }
    printAlert.hidden = false;
  }

  /* ---------- Dựng khung bảng 1 lần khi đổi miền / danh sách đài (CLS = 0) ---------- */
  function buildSkeletonPayload(region) {
    var vn = vnNowParts();
    var sts = scheduledStationsFor(region, vn.dow);
    var mb = region === 'MB';
    var specs = mb ? SPECS.MB : SPECS.MULTI;
    return {
      schemaVersion: 1,
      revision: 0,
      date: vn.iso,
      weekday: weekdayLabel(vn.dow),
      region: region,
      phase: 'WAITING',
      drawStartTime: ('0' + REGIONS[region].startHour).slice(-2) + ':' + ('0' + REGIONS[region].startMin).slice(-2),
      updatedAt: null,
      updatedAtDisplay: null,
      totalSlots: sts.length * (mb ? 27 : 18),
      filledSlots: 0,
      stations: sts.map(function (s) {
        var prizes = {};
        specs.forEach(function (sp) {
          var arr = [];
          for (var i = 0; i < sp.count; i++) arr.push(null);
          prizes[sp.code] = arr;
        });
        return { name: s.name, code: s.code, issuer: s.issuer || null, prizes: prizes };
      }),
      corrections: []
    };
  }

  function ensureTableSkeleton(payload) {
    var mb = payload.region === 'MB';
    var key = payload.region + '|' + payload.date + '|' + payload.stations.map(function (s) { return s.name; }).join(',');
    if (renderedSkeletonKey === key) return;
    renderedSkeletonKey = key;
    previousSlots = {};
    knownCorrectionKeys = {};

    var specs = mb ? SPECS.MB : SPECS.MULTI;
    var table = el('table', mb ? 'rt rt--mb' : 'rt rt--multi');
    var cap = el('caption', 'sr-only', 'Bảng trực tiếp ' + REGIONS[payload.region].title);
    table.appendChild(cap);

    if (!mb) {
      var thead = el('thead');
      var htr = el('tr');
      var corner = el('th', 'corner', 'Giải');
      corner.scope = 'col';
      htr.appendChild(corner);
      payload.stations.forEach(function (st, colIdx) {
        var th = el('th');
        th.scope = 'col';
        th.setAttribute('data-col', String(colIdx));
        th.setAttribute('data-name', st.name);
        th.appendChild(el('span', 'st-name', st.name));
        if (st.code) {
          var sm = el('small', 'st-code', st.code);
          sm.hidden = true;
          sm.setAttribute('aria-hidden', 'true');
          th.appendChild(sm);
        }
        htr.appendChild(th);
      });
      thead.appendChild(htr);
      table.appendChild(thead);
    }

    var tbody = el('tbody');
    specs.forEach(function (sp) {
      var tr = el('tr', sp.code === 'DB' ? 'is-special' : '');
      tr.setAttribute('data-prize', sp.code);
      var th = el('th');
      th.scope = 'row';
      th.appendChild(el('span', 'lbl-long', sp.name));
      var shortLbl = el('span', 'lbl-short', sp.code === 'DB' ? 'ĐB' : sp.code);
      shortLbl.setAttribute('aria-hidden', 'true');
      th.appendChild(shortLbl);
      tr.appendChild(th);

      payload.stations.forEach(function (st, colIdx) {
        var td = el('td');
        if (!mb) td.setAttribute('data-col', String(colIdx));
        var ul = el('ul', mb ? 'nums' : 'nums nums--col');
        for (var i = 0; i < sp.count; i++) {
          var li = el('li', 'live-slot is-waiting');
          li.setAttribute('data-station', st.name);
          li.setAttribute('data-prize', sp.code);
          li.setAttribute('data-slot', String(i + 1));
          li.setAttribute('data-len', String(sp.len));
          var spn = el('span', 'live-spinner');
          spn.setAttribute('aria-hidden', 'true');
          spn.appendChild(el('span', 'live-spinner__core'));
          li.appendChild(spn);
          li.appendChild(el('span', 'live-spinner-text', 'Chờ'));
          ul.appendChild(li);
        }
        td.appendChild(ul);
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    });
    table.appendChild(tbody);

    tableWrap.textContent = '';
    tableWrap.appendChild(table);
    if (printBtn) printBtn.hidden = false;

    /* Tạo trước các ô của Block Progress Bar (tối đa 54 ô vuông gọn đẹp) */
    var totalBlocks = Math.min(Math.max(payload.totalSlots || 18, 18), 54);
    blocksEl.textContent = '';
    for (var b = 0; b < totalBlocks; b++) {
      blocksEl.appendChild(el('span', 'live-block'));
    }

    /* Cập nhật dropdown đài trong Live Ticket Watch */
    syncWatchStationSelect(payload);
  }

  /* ---------- Vá DOM cục bộ theo [data-station][data-prize][data-slot] ---------- */
  function patchBoard(payload, allowEffects) {
    currentPayload = payload;
    ensureTableSkeleton(payload);

    var mb = payload.region === 'MB';
    var displayDate = formatIsoToDisplay(payload.date);
    var vn = vnNowParts();
    var issuerText = '';
    if (mb) {
      var st0 = payload.stations[0];
      var iss = (st0 && st0.issuer) || (SCHEDULE[vn.dow] && SCHEDULE[vn.dow].mb) || '';
      if (iss) issuerText = ' · Đài ' + iss;
    }

    liveCard.setAttribute('data-region', payload.region);
    liveCard.setAttribute('data-name', REGIONS[payload.region].title);
    cardTitle.textContent = 'Trực tiếp Xổ số ' + REGIONS[payload.region].title;
    cardSub.textContent = (payload.weekday || weekdayLabel(vn.dow)) + ', ' + displayDate + issuerText;

    /* Map các đính chính theo khóa station|prize|slot */
    var corrMap = {};
    (payload.corrections || []).forEach(function (c) {
      corrMap[c.station + '|' + c.prize + '|' + c.slot] = c;
    });

    var newNormal = 0;
    var newSpecial = 0;
    var newCorrections = 0;

    payload.stations.forEach(function (st) {
      var prizes = st.prizes || {};
      var order = mb ? DRAW_ORDER.MB : DRAW_ORDER.MULTI;
      var spinningSlotFound = false;

      order.forEach(function (code) {
        var vals = prizes[code] || [];
        var specList = mb ? SPECS.MB : SPECS.MULTI;
        var sp = specList.filter(function (x) { return x.code === code; })[0];
        if (!sp) return;

        for (var idx = 0; idx < sp.count; idx++) {
          var slotNum = idx + 1;
          var key = st.name + '|' + code + '|' + slotNum;
          var val = (idx < vals.length && vals[idx] != null && vals[idx] !== '') ? String(vals[idx]) : null;
          var li = tableWrap.querySelector(
            'li[data-station="' + cssEsc(st.name) + '"][data-prize="' + code + '"][data-slot="' + slotNum + '"]'
          );
          if (!li) continue;

          var prevVal = Object.prototype.hasOwnProperty.call(previousSlots, key) ? previousSlots[key] : null;
          var corr = corrMap[key] || null;

          if (val !== null) {
            var changedVal = prevVal !== val;
            if (changedVal || !li.classList.contains('is-filled')) {
              li.classList.remove('is-waiting', 'is-spinning');
              li.classList.add('is-filled');
              li.textContent = '';

              var numSpan = el('span', 'n', formatDisplayedNumber(val));
              numSpan.setAttribute('data-n', val);
              li.appendChild(numSpan);

              if (allowEffects && prevVal === null && payload.revision > 0) {
                li.classList.add('is-new');
                if (code === 'DB') li.classList.add('is-new-special');
                (function (targetLi) {
                  setTimeout(function () {
                    targetLi.classList.remove('is-new', 'is-new-special');
                  }, code === 'DB' ? 4200 : 3000);
                })(li);
                if (code === 'DB') newSpecial++;
                else newNormal++;
              }
            }
            if (corr) {
              applyCorrectedStyle(li, corr);
              var cKey = key + '|' + corr.newValue + '|' + corr.at;
              if (allowEffects && !knownCorrectionKeys[cKey]) {
                newCorrections++;
              }
              knownCorrectionKeys[cKey] = true;
            }
            previousSlots[key] = val;
          } else {
            // Slot chưa có số: nếu đang LIVE và là slot trống đầu tiên của đài theo thứ tự quay → SPINNING
            var shouldSpin = (payload.phase === 'LIVE') && !spinningSlotFound;
            if (shouldSpin) {
              spinningSlotFound = true;
              if (!li.classList.contains('is-spinning')) {
                li.classList.remove('is-waiting', 'is-filled', 'is-new', 'is-new-special', 'is-corrected');
                li.classList.add('is-spinning');
                li.removeAttribute('title');
                li.textContent = '';
                var reels = el('span', 'live-spin-reels');
                reels.setAttribute('aria-hidden', 'true');
                for (var dIdx = 0; dIdx < sp.len; dIdx++) {
                  reels.appendChild(el('span', 'live-digit-ball', String(Math.floor(Math.random() * 10))));
                }
                li.appendChild(reels);
                li.appendChild(el('span', 'live-spin-reduced', 'Đang quay...'));
              }
            } else {
              if (!li.classList.contains('is-waiting')) {
                li.classList.remove('is-spinning', 'is-filled', 'is-new', 'is-new-special', 'is-corrected');
                li.classList.add('is-waiting');
                li.removeAttribute('title');
                li.textContent = '';
                var s = el('span', 'live-spinner');
                s.setAttribute('aria-hidden', 'true');
                s.appendChild(el('span', 'live-spinner__core'));
                li.appendChild(s);
                li.appendChild(el('span', 'live-spinner-text', 'Chờ'));
              }
            }
            previousSlots[key] = null;
          }
        }
      });
    });

    /* Cập nhật tiến độ, banner 4 pha, lịch sử đính chính, loto và dò vé */
    renderStatusAndProgress(payload);
    renderCorrectionsList(payload.corrections || []);
    updateLiveLoto(payload);
    evaluateWatchedTickets(payload, allowEffects);
    checkPostPrintCorrections(payload);
    updateTabDot(payload.region, payload.phase);

    /* Phát âm thanh ưu tiên: đính chính > ĐB/hoàn tất > giải thường */
    if (allowEffects) {
      if (newCorrections > 0) {
        playSound('correction');
      } else if (newSpecial > 0 || (payload.phase === 'FINALIZED' && newNormal > 0)) {
        playSound('special');
      } else if (newNormal > 0) {
        playSound('normal');
      }
    }
  }

  function applyCorrectedStyle(li, corr) {
    li.classList.add('is-corrected');
    var tip = 'Đã chỉnh: ' + corr.oldValue + ' → ' + corr.newValue + ' lúc ' + corr.at;
    li.setAttribute('title', tip);
    li.setAttribute('aria-label', corr.newValue + ' (' + tip + ')');
    if (!$('.live-corr-badge', li)) {
      li.appendChild(el('span', 'live-corr-badge', 'Đã chỉnh'));
    }
  }

  function renderStatusAndProgress(payload) {
    var phase = payload.phase || 'WAITING';
    statusBox.setAttribute('data-phase', phase);

    var msgMap = {
      LOADING: 'Đang tải dữ liệu mở thưởng…',
      ERROR: errorText,
      CONNECTING: 'Đang cập nhật kết quả trực tiếp…',
      WAITING: '⏳ Chưa tới giờ mở thưởng ' + REGIONS[payload.region].title + ' (' + payload.drawStartTime + ') — Bảng sẽ tự động mở khi quay.',
      LIVE: '🔴 Đang tường thuật trực tiếp... Kết quả tự cập nhật không cần tải lại trang (F5)',
      VERIFYING: '🟡 Đã quay đủ giải — Đang rà soát lần cuối trước khi chốt sổ',
      FINALIZED: '🟢 Đã kết thúc & chốt kết quả — Có thể in vé dò an toàn'
    };
    statusMsg.textContent = msgMap[phase] || msgMap.WAITING;
    statusMeta.textContent = payload.updatedAtDisplay
      ? ('Cập nhật: ' + payload.updatedAtDisplay + ' · Phiên bản #' + (payload.revision || 0))
      : ('Lịch quay: ' + payload.drawStartTime + ' hằng ngày');

    /* Pill trên thẻ */
    var pillMap = {
      LOADING: ['Đang tải…', 'status-pill--unknown'],
      ERROR: ['Chưa tải được', 'status-pill--unknown'],
      CONNECTING: ['Đang cập nhật', 'status-pill--pending'],
      WAITING: ['Đang chờ', 'status-pill--unknown'],
      LIVE: ['Đang quay trực tiếp', 'status-pill--pending'],
      VERIFYING: ['Đang rà soát', 'status-pill--pending'],
      FINALIZED: ['Đã chốt kết quả', 'status-pill--done']
    };
    var p = pillMap[phase] || pillMap.WAITING;
    pillEl.className = 'status-pill ' + p[1];
    pillEl.textContent = p[0];
    updatedEl.textContent = payload.updatedAtDisplay
      ? ('Cập nhật ' + payload.updatedAtDisplay)
      : phase === 'WAITING' ? 'Chờ đến giờ quay' : '';

    /* Block Progress Bar */
    var total = payload.totalSlots || 1;
    var filled = payload.filledSlots || 0;
    countEl.textContent = filled + ' / ' + total + ' lô';
    blocksEl.setAttribute('aria-valuemax', String(total));
    blocksEl.setAttribute('aria-valuenow', String(filled));
    var blocks = $$('.live-block', blocksEl);
    var lit = Math.round((filled / total) * blocks.length);
    var headIdx = (phase === 'LIVE' && lit < blocks.length) ? lit : -1;
    blocks.forEach(function (b, idx) {
      b.classList.toggle('is-filled', idx < lit);
      b.classList.toggle('is-head', idx === headIdx);
    });

    /* Khối chờ giờ quay */
    waitingCard.hidden = phase !== 'WAITING';
    if (phase === 'WAITING' && waitingList) {
      waitingList.textContent = '';
      payload.stations.forEach(function (st) {
        var label = (payload.region === 'MB' && st.issuer) ? ('Miền Bắc (' + st.issuer + ')') : st.name;
        waitingList.appendChild(el('li', null, label));
      });
    }
  }

  function renderCorrectionsList(corrections) {
    if (!corrBox || !corrList) return;
    if (!corrections.length) {
      corrBox.hidden = true;
      return;
    }
    corrList.textContent = '';
    corrections.slice().reverse().forEach(function (c) {
      corrList.appendChild(el('li', null,
        c.at + ' · ' + c.station + ' — ' + (PRIZE_NAMES[c.prize] || c.prize)
        + ' (lô ' + c.slot + '): ' + c.oldValue + ' → ' + c.newValue));
    });
    corrBox.hidden = false;
  }

  function updateTabDot(region, phase) {
    tabPhases[region] = phase;
    var dot = $('[data-tab-dot="' + region + '"]', root);
    if (!dot) return;
    dot.className = 'live-dot ' + (
      phase === 'LIVE' ? 'live-dot--live'
      : phase === 'VERIFYING' ? 'live-dot--verify'
      : phase === 'FINALIZED' ? 'live-dot--done'
      : 'live-dot--wait'
    );
  }

  /* ---------- Bảng Loto đầu–đuôi trực tiếp (cập nhật real-time, không đóng lại) ---------- */
  function updateLiveLoto(payload) {
    if (!lotoBody) return;
    var stations = payload.stations || [];
    var heads = stations.map(function () {
      var a = [];
      for (var d = 0; d < 10; d++) a.push([]);
      return a;
    });
    var any = false;
    stations.forEach(function (st, sIdx) {
      var prizes = st.prizes || {};
      Object.keys(prizes).forEach(function (code) {
        (prizes[code] || []).forEach(function (num) {
          if (!num || num.length < 2) return;
          var tail2 = num.slice(-2);
          var head = parseInt(tail2.charAt(0), 10);
          if (!isNaN(head)) {
            heads[sIdx][head].push(tail2.charAt(1));
            any = true;
          }
        });
      });
    });

    if (!any) {
      lotoBody.textContent = '';
      lotoBody.appendChild(el('p', 'muted', 'Bảng loto sẽ tự cập nhật ngay khi có giải đầu tiên.'));
      return;
    }

    var table = el('table', 'lt');
    var thead = el('thead');
    var hr = el('tr');
    hr.appendChild(el('th', null, 'Đầu'));
    stations.forEach(function (st) {
      var th = el('th', null, stations.length > 1 ? st.name : 'Đuôi');
      th.scope = 'col';
      hr.appendChild(th);
    });
    thead.appendChild(hr);
    table.appendChild(thead);

    var tbody = el('tbody');
    for (var d = 0; d < 10; d++) {
      var tr = el('tr');
      var th = el('th', null, String(d));
      th.scope = 'row';
      tr.appendChild(th);
      stations.forEach(function (st, sIdx) {
        var tails = heads[sIdx][d].slice().sort();
        tr.appendChild(el('td', tails.length ? null : 'is-empty', tails.length ? tails.join(', ') : '—'));
      });
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);
    lotoBody.textContent = '';
    lotoBody.appendChild(table);
  }

  /* ---------- Dò vé trực tiếp (Live Ticket Watch) ---------- */
  var watchForm = $('[data-watch-form]', root);
  var watchSelect = $('[data-watch-station]', root);
  var watchInput = $('[data-watch-number]', root);
  var watchErr = $('[data-watch-err]', root);
  var watchList = $('[data-watch-list]', root);

  function loadWatchedTickets() {
    try {
      var raw = window.localStorage.getItem(WATCH_KEY);
      var parsed = raw ? JSON.parse(raw) : [];
      return Array.isArray(parsed) ? parsed : [];
    } catch (e) { return []; }
  }

  function saveWatchedTickets(list) {
    try { window.localStorage.setItem(WATCH_KEY, JSON.stringify(list)); } catch (e) {}
  }

  function syncWatchStationSelect(payload) {
    if (!watchSelect) return;
    watchSelect.textContent = '';
    var allOpt = el('option', null, 'Tất cả đài (' + REGIONS[payload.region].title + ')');
    allOpt.value = '__ALL__';
    watchSelect.appendChild(allOpt);
    (payload.stations || []).forEach(function (st) {
      var o = el('option', null, st.name);
      o.value = st.name;
      watchSelect.appendChild(o);
    });
    if (watchInput) {
      watchInput.placeholder = payload.region === 'MB' ? 'VD: 12345 (5 chữ số)' : 'VD: 123456 (6 chữ số)';
    }
  }

  if (watchForm) {
    watchForm.addEventListener('submit', function (e) {
      e.preventDefault();
      if (watchErr) watchErr.hidden = true;
      var num = watchInput.value.trim();
      var needLen = activeRegion === 'MB' ? 5 : 6;
      if (!/^\d+$/.test(num) || num.length !== needLen) {
        if (watchErr) {
          watchErr.textContent = 'Vé ' + REGIONS[activeRegion].title + ' cần nhập đủ ' + needLen + ' chữ số.';
          watchErr.hidden = false;
        }
        watchInput.focus();
        return;
      }
      var list = loadWatchedTickets().filter(function (t) { return t.date === vnNowParts().iso; });
      list.push({
        id: Date.now().toString(36) + Math.random().toString(36).slice(2, 6),
        region: activeRegion,
        station: watchSelect ? watchSelect.value : '__ALL__',
        date: vnNowParts().iso,
        number: num
      });
      saveWatchedTickets(list);
      watchInput.value = '';
      if (currentPayload) evaluateWatchedTickets(currentPayload, true);
    });
  }

  function evaluateWatchedTickets(payload, allowNotify) {
    if (!watchList) return;
    var tickets = loadWatchedTickets().filter(function (t) { return t.region === payload.region && t.date === payload.date; });
    watchList.textContent = '';
    if (!tickets.length) {
      watchList.appendChild(el('li', 'muted', 'Chưa có vé nào được theo dõi cho ' + REGIONS[payload.region].title + '.'));
      return;
    }

    var newlyMatchedAny = false;
    tickets.forEach(function (t) {
      var hits = [];
      (payload.stations || []).forEach(function (st) {
        if (t.station !== '__ALL__' && t.station !== st.name) return;
        var prizes = st.prizes || {};
        Object.keys(prizes).forEach(function (code) {
          (prizes[code] || []).forEach(function (val) {
            if (!val) return;
            window.xscdMatchTicket(payload.region, t.number, code, val).forEach(function (match) {
              hits.push({ station: st.name, prize: match, value: val });
            });
          });
        });
      });

      var li = el('li', 'live-watch__item' + (hits.length ? ' is-win' : ''));
      var left = el('div', 'live-watch__ticket');
      left.appendChild(el('span', 'live-watch__num', t.number));
      left.appendChild(el('span', 'live-watch__st', t.station === '__ALL__' ? 'Tất cả đài' : t.station));

      var stText;
      if (hits.length) {
        stText = formatIsoToDisplay(payload.date) + ' · Đối chiếu tham khảo: ' + hits.map(function (h) {
          return ({CHECK:'Trùng dãy đặc biệt, cần kiểm tra ký hiệu chính thức', AUX:'Giải phụ đặc biệt', KK:'Giải khuyến khích'}[h.prize] || PRIZE_NAMES[h.prize] || h.prize) + ' (' + h.station + ': ' + h.value + ')';
        }).join(', ');
        hits.forEach(function (h) {
          var wKey = t.id + '|' + h.station + '|' + h.prize + '|' + h.value;
          if (allowNotify && !notifiedWins[wKey]) {
            newlyMatchedAny = true;
            notifiedWins[wKey] = true;
          }
        });
      } else {
        stText = formatIsoToDisplay(payload.date) + ' · ' + (payload.phase === 'FINALIZED' ? 'Không trùng số' : 'Đang chờ đối chiếu...');
      }
      left.appendChild(el('span', 'live-watch__status', stText));
      li.appendChild(left);

      var del = el('button', 'live-watch__del', 'Xóa');
      del.type = 'button';
      del.addEventListener('click', function () {
        var rest = loadWatchedTickets().filter(function (x) { return x.id !== t.id; });
        saveWatchedTickets(rest);
        evaluateWatchedTickets(payload, false);
      });
      li.appendChild(del);
      watchList.appendChild(li);
    });

    if (newlyMatchedAny) {
      playSound('special');
      if (navigator.vibrate) {
        try { navigator.vibrate([120, 60, 120]); } catch (e) {}
      }
    }
  }

  /* ---------- Hiệu ứng quay số ngẫu nhiên client-side ---------- */
  function randomDigits(len) {
    var s = '';
    for (var i = 0; i < len; i++) s += Math.floor(Math.random() * 10);
    return s;
  }

  function startSpinnerLoop() {
    if (!motionEnabled || spinTimer) return;
    spinTimer = setInterval(function () {
      if (document.hidden || !motionEnabled) return;
      var balls = $$('.live-slot.is-spinning .live-digit-ball', tableWrap);
      for (var i = 0; i < balls.length; i++) {
        balls[i].textContent = String(Math.floor(Math.random() * 10));
      }
    }, 75);
  }

  /* ---------- Smart Client Polling (tôn trọng tuyệt đối CloudFront Edge Cache) ---------- */
  function stopPolling() {
    if (pollTimer) { clearTimeout(pollTimer); pollTimer = null; }
  }

  function scheduleNextPoll(delayMs) {
    stopPolling();
    if (DEMO_MODE || document.hidden) return;
    pollTimer = setTimeout(fetchCurrentRegion, delayMs);
  }

  function validSlots(data, region) {
    if (!Array.isArray(data.stations) || !data.stations.length) return false;
    var specs = region === 'MB' ? SPECS.MB : SPECS.MULTI;
    var filled = 0, total = 0;
    var names = new Set();
    for (var st of data.stations) {
      if (!st || !st.name || !st.prizes || names.has(st.name)) return false;
      names.add(st.name);
      for (var sp of specs) {
        total += sp.count;
        var values = st.prizes[sp.code] || [];
        if (!Array.isArray(values) || values.length > sp.count) return false;
        for (var n of values) {
          if (n == null || n === '') continue;
          if (typeof n !== 'string' || n.length !== sp.len || !/^\d+$/.test(n)) return false;
          filled++;
        }
      }
    }
    return total === data.totalSlots && filled === data.filledSlots &&
      (data.phase !== 'FINALIZED' || filled === total);
  }

  function fetchCurrentRegion() {
    if (DEMO_MODE || pendingRequest || document.hidden) return;
    stopPolling();
    var region = activeRegion;
    var today = vnNowParts().iso;
    var request = pendingRequest = new AbortController();
    var timeout = setTimeout(function () { request.abort(); }, 15000);
    fetch(BASE_PATH + REGIONS[region].json, {
      headers: { Accept: 'application/json' }, signal: request.signal
    }).then(function (resp) {
      if (resp.status === 404) return undefined;
      if (!resp.ok) throw new Error('HTTP ' + resp.status);
      return resp.json();
    }).then(function (data) {
      if (pendingRequest !== request || today !== vnNowParts().iso) return;
      var before = secondsUntilDraw(region, vnNowParts()) > 0;
      if ((data === undefined || (data && data.region === region && /^\d{4}-\d\d-\d\d$/.test(data.date) && data.date < today)) && before && !confirmed) {
        data = buildSkeletonPayload(region);
      }
      if (!data || data.region !== region || data.date !== today ||
          !validSlots(data, region) ||
          !['WAITING','LIVE','VERIFYING','FINALIZED'].includes(data.phase)) {
        throw new Error('Invalid draw');
      }
      if (confirmed && ((data.revision || 0) < (currentPayload.revision || 0) ||
          (data.phase === 'WAITING' && currentPayload.filledSlots))) throw new Error('Old revision');
      if (data.phase === 'WAITING' && !before) data.phase = 'CONNECTING';
      patchBoard(data, true);
      confirmed = true;
      decideNextPoll(data);
    }).catch(function () {
      if (pendingRequest !== request || today !== vnNowParts().iso) return;
      if (confirmed && (currentPayload.filledSlots || currentPayload.phase === 'LIVE')) {
        statusMeta.textContent = 'Chưa cập nhật được. Đang giữ kết quả gần nhất.';
      } else {
        currentPayload.phase = 'ERROR';
        renderStatusAndProgress(currentPayload);
      }
      var left = secondsUntilDraw(region, vnNowParts());
      scheduleNextPoll(left > PRE_DRAW_STOP_POLL_SEC ? (left - PRE_DRAW_POLL_LEAD_SEC) * 1000 : left < -3600 ? 60000 : POLL_MS);
    }).finally(function () {
      clearTimeout(timeout);
      if (pendingRequest === request) pendingRequest = null;
    });
  }

  function decideNextPoll(data) {
    stopPolling();
    if (DEMO_MODE || document.hidden) return;
    var phase = (data && data.phase) || 'WAITING';
    if (phase === 'FINALIZED') {
      // Đã chốt sổ hoàn toàn → DỪNG POLL 100%
      return;
    }
    if (phase === 'LIVE' || phase === 'VERIFYING') {
      scheduleNextPoll(POLL_MS);
      return;
    }
    // Pha WAITING: nếu còn > 2 phút nữa mới tới giờ quay thì DỪNG POLL, chỉ chạy countdown local tới -90s
    var secLeft = secondsUntilDraw(activeRegion, vnNowParts());
    if (secLeft > PRE_DRAW_STOP_POLL_SEC) {
      return;
    }
    scheduleNextPoll(secLeft >= -3600 ? POLL_MS : 60000);
  }

  /* ---------- Đồng hồ VN & Countdown mỗi 1 giây ---------- */
  function tickClockAndCountdown() {
    var vn = vnNowParts();
    if (clockEl) {
      clockEl.textContent = weekdayLabel(vn.dow) + ', ' + vn.displayDate + ' · ' + vn.hms + ' (giờ VN)';
    }

    if (!DEMO_MODE && currentPayload && currentPayload.date !== vn.iso) {
      tabPhases = {};
      selectRegion(activeRegion, false);
    }
    /* Cập nhật chấm trạng thái nhanh theo khung giờ cho các tab chưa mở */
    ['MN', 'MT', 'MB'].forEach(function (r) {
      if (r === activeRegion || tabPhases[r] === 'FINALIZED' || tabPhases[r] === 'VERIFYING') return;
      var cfg = REGIONS[r];
      var m = vn.hour * 60 + vn.minute;
      var start = cfg.startHour * 60 + cfg.startMin;
      var end = cfg.endHour * 60 + cfg.endMin;
      if (m >= start && m <= end) updateTabDot(r, 'LIVE');
      else if (m > end) updateTabDot(r, 'UNKNOWN');
      else updateTabDot(r, 'WAITING');
    });

    if (DEMO_MODE) return;

    var secLeft = secondsUntilDraw(activeRegion, vn);
    var phase = (currentPayload && currentPayload.phase) || 'WAITING';
    if (phase === 'WAITING' && countdownEl) {
      if (secLeft > 0) {
        if (countdownLabel) countdownLabel.textContent = 'Đếm ngược tới giờ mở thưởng ' + REGIONS[activeRegion].title + ' (' + REGIONS[activeRegion].startHour + ':' + REGIONS[activeRegion].startMin + ')';
        countdownEl.textContent = formatCountdown(secLeft);
        // Sát giờ quay (-90s) và chưa có pollTimer → tự kích hoạt poll
        if (secLeft <= PRE_DRAW_POLL_LEAD_SEC && !pollTimer && !document.hidden) {
          fetchCurrentRegion();
        }
      } else {
        currentPayload.phase = 'CONNECTING';
        renderStatusAndProgress(currentPayload);
        if (countdownLabel) countdownLabel.textContent = 'Đã đến giờ mở thưởng ' + REGIONS[activeRegion].title;
        countdownEl.textContent = 'Đang kết nối trường quay...';
        if (!pollTimer && !document.hidden) {
          fetchCurrentRegion();
        }
      }
    }
  }

  function formatCountdown(totalSec) {
    var h = Math.floor(totalSec / 3600);
    var m = Math.floor((totalSec % 3600) / 60);
    var s = totalSec % 60;
    return ('0' + h).slice(-2) + ':' + ('0' + m).slice(-2) + ':' + ('0' + s).slice(-2);
  }

  /* ---------- Chuyển tab miền ---------- */
  function selectRegion(region, pushUrl) {
    if (!REGIONS[region]) return;
    if (pendingRequest) pendingRequest.abort();
    pendingRequest = null;
    confirmed = false;
    activeRegion = region;
    stopPolling();
    if (demoTimer) { clearInterval(demoTimer); demoTimer = null; }
    renderedSkeletonKey = '';
    currentPayload = null;
    if (printHint) printHint.hidden = true;
    if (printAlert) printAlert.hidden = true;

    $$('[data-live-tab]', root).forEach(function (btn) {
      var on = btn.getAttribute('data-live-tab') === region;
      btn.classList.toggle('is-active', on);
      btn.setAttribute('aria-selected', on ? 'true' : 'false');
    });

    if (pushUrl && window.history && history.replaceState && window.URL) {
      var url = new URL(window.location.href);
      url.searchParams.set('region', region);
      var homeLink = document.querySelector('a[data-nav="HOME"]');
      if (url.protocol !== 'file:' && homeLink && /\/$/.test(homeLink.getAttribute('href'))) {
        url.pathname = url.pathname.replace(/\/index\.html$/, '/');
      }
      history.replaceState(null, '', url.pathname + url.search + url.hash);
    }

    var skel = buildSkeletonPayload(region);
    if (!DEMO_MODE) skel.phase = 'LOADING';
    patchBoard(skel, false);

    if (DEMO_MODE) {
      startDemoSimulation(region);
    } else {
      fetchCurrentRegion();
    }
  }

  $$('[data-live-tab]', root).forEach(function (btn) {
    btn.addEventListener('click', function () {
      var r = btn.getAttribute('data-live-tab');
      if (r && r !== activeRegion) selectRegion(r, true);
    });
  });

  window.addEventListener('online', function () {
    if (!DEMO_MODE && (!currentPayload || currentPayload.phase !== 'FINALIZED')) fetchCurrentRegion();
  });
  window.addEventListener('popstate', function () {
    var r = (new URLSearchParams(location.search).get('region') || '').toUpperCase();
    if (!REGIONS[r]) r = defaultRegionByVnTime(vnNowParts());
    if (r !== activeRegion) selectRegion(r, false);
  });

  /* ---------- visibilitychange: tạm dừng khi ẩn tab, fetch ngay khi quay lại ---------- */
  document.addEventListener('visibilitychange', function () {
    if (DEMO_MODE) return;
    if (document.hidden) {
      stopPolling();
    } else if (currentPayload && currentPayload.date !== vnNowParts().iso) {
      selectRegion(activeRegion, false);
    } else if (!currentPayload || currentPayload.phase !== 'FINALIZED') {
      fetchCurrentRegion();
    }
  });

  /* ---------- Chế độ Mô phỏng Local (?demoLive=1) ---------- */
  function startDemoSimulation(region) {
    var demoBar = $('[data-live-demo-bar]', root);
    var demoStatus = $('[data-live-demo-status]', root);
    if (demoBar) demoBar.hidden = false;

    var state = buildSkeletonPayload(region);
    var mb = region === 'MB';
    var order = mb ? DRAW_ORDER.MB : DRAW_ORDER.MULTI;
    var specs = mb ? SPECS.MB : SPECS.MULTI;
    var steps = [];

    // Xây dựng danh sách lần lượt từng slot theo đúng thứ tự quay
    order.forEach(function (code) {
      var sp = specs.filter(function (x) { return x.code === code; })[0];
      for (var slotIdx = 0; slotIdx < sp.count; slotIdx++) {
        state.stations.forEach(function (st, stIdx) {
          steps.push({ stIdx: stIdx, station: st.name, code: code, slotIdx: slotIdx, len: sp.len });
        });
      }
    });

    var stepPtr = 0;
    var correctedOnce = false;
    var verifyingTicks = 0;

    state.phase = 'LIVE';
    state.revision = 1;
    state.updatedAtDisplay = vnNowParts().hms;
    patchBoard(state, false);
    if (demoStatus) demoStatus.textContent = 'Đang mô phỏng quay ' + REGIONS[region].title + ' (mỗi 1.5 giây ra 1 lô, sẽ tự giả lập đính chính số ở G6/G4).';

    demoTimer = setInterval(function () {
      var vn = vnNowParts();

      // Sau khi qua khoảng 8 lô, giả lập 1 tình huống đính chính ở G6 (hoặc G4 nếu MB)
      if (!correctedOnce && stepPtr >= Math.min(10, steps.length - 2)) {
        correctedOnce = true;
        var targetPrize = mb ? 'G4' : 'G6';
        var st0 = state.stations[0];
        var arr = st0.prizes[targetPrize];
        if (arr && arr[0]) {
          var oldVal = arr[0];
          var lastDigit = String((parseInt(oldVal.slice(-1), 10) + 1) % 10);
          var newVal = oldVal.slice(0, -1) + lastDigit;
          arr[0] = newVal;
          state.corrections.push({
            station: st0.name,
            prize: targetPrize,
            slot: 1,
            oldValue: oldVal,
            newValue: newVal,
            at: vn.hms
          });
          state.revision++;
          state.updatedAtDisplay = vn.hms;
          if (demoStatus) demoStatus.textContent = 'Mô phỏng ĐÍNH CHÍNH: ' + st0.name + ' ' + targetPrize + ' lô 1 (' + oldVal + ' → ' + newVal + ')!';
          patchBoard(state, true);
          return;
        }
      }

      if (stepPtr < steps.length) {
        var cur = steps[stepPtr++];
        state.stations[cur.stIdx].prizes[cur.code][cur.slotIdx] = randomDigits(cur.len);
        state.filledSlots++;
        state.revision++;
        state.updatedAtDisplay = vn.hms;
        if (stepPtr >= steps.length) {
          state.phase = 'VERIFYING';
          if (demoStatus) demoStatus.textContent = 'Đã quay đủ 100% lô — Đang ở pha VERIFYING (rà soát 4.5s trước khi chốt FINALIZED)...';
        }
        patchBoard(state, true);
      } else if (state.phase === 'VERIFYING') {
        verifyingTicks++;
        if (verifyingTicks >= 3) {
          state.phase = 'FINALIZED';
          state.revision++;
          state.updatedAtDisplay = vn.hms;
          if (demoStatus) demoStatus.textContent = 'Hoàn tất mô phỏng — Miền đã chuyển sang FINALIZED (dừng poll).';
          patchBoard(state, true);
          clearInterval(demoTimer);
          demoTimer = null;
        }
      }
    }, 1500);
  }

  var demoRestartBtn = $('[data-live-demo-restart]', root);
  if (demoRestartBtn) {
    demoRestartBtn.addEventListener('click', function () {
      if (DEMO_MODE) selectRegion(activeRegion, false);
    });
  }

  /* ---------- Tiện ích nhỏ ---------- */
  function formatIsoToDisplay(iso) {
    var m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(String(iso || ''));
    return m ? (m[3] + '/' + m[2] + '/' + m[1]) : String(iso || '');
  }

  function cssEsc(str) {
    if (window.CSS && CSS.escape) return CSS.escape(str);
    return String(str).replace(/["\\]/g, '\\$&');
  }

  /* ---------- Khởi động ---------- */
  startSpinnerLoop();
  countdownTimer = setInterval(tickClockAndCountdown, 1000);
  selectRegion(activeRegion, false);
  tickClockAndCountdown();
})();
