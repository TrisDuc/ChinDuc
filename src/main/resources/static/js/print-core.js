/* Xổ Số Chín Đức — lõi in vé dò, DÙNG CHUNG cho bản in thật (print.js) và trang Cài đặt vé dò (print-settings.js).
   Một nơi duy nhất dựng HTML của vé (buildTicket) và tờ A4 (buildSheet) nên Preview và bản in thật luôn là cùng một cấu trúc + cùng CSS (.pt trong styles.css).

   Gồm:
   - Cấu hình (version 1): thông tin đại lý theo miền, preset từng miền × loại bản in, đảo giải Miền Bắc, thứ tự đài theo thứ.
   - localStorage (đọc / ghi / chuyển dữ liệu cũ) và mã hóa Base64URL để chia sẻ qua URL (#config=...), có kiểm tra kỹ dữ liệu đầu vào.
   - 27 preset kiểu trình bày + bộ lọc theo miền / loại bản in.
   - Cú pháp [b] [i] xử lý an toàn (chỉ dựng bằng DOM + textContent, không bao giờ gán innerHTML).
   Tệp này chạy được cả trong Node (kiểm thử), phần dựng DOM cần trình duyệt. */
(function (root, factory) {
  var api = factory(root);
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.XSCDPrint = api;
})(typeof self !== 'undefined' ? self : this, function (win) {
  'use strict';

  var CONFIG_VERSION = 1;
  var STORE_CONFIG = 'xscd.print.config';   // cấu hình mới (JSON, có version)
  var STORE_AGENT = 'xscd.print.agent';     // dữ liệu cũ {name, phone}: chỉ đọc để chuyển sang cấu hình mới
  var MAX_LINE = 80;                        // tối đa ký tự mỗi dòng thông tin (tính cả thẻ [b] [i])
  var MAX_SHARE_LEN = 20000;                // giới hạn độ dài dữ liệu trong URL chia sẻ

  /* ---------- Danh mục cố định ---------- */
  /* Thứ tự hiển thị các miền trong giao diện cài đặt: Nam → Trung → Bắc (theo mục 5 của yêu cầu).
     Muốn đổi thứ tự chỉ cần sắp lại mảng này. */
  var REGIONS = [
    { code: 'MN', key: 'south', title: 'Xổ Số Miền Nam', short: 'Miền Nam' },
    { code: 'MT', key: 'central', title: 'Xổ Số Miền Trung', short: 'Miền Trung' },
    { code: 'MB', key: 'north', title: 'Xổ Số Miền Bắc', short: 'Miền Bắc' }
  ];
  var SIZES = [
    { n: 4, key: 'fourA4', label: 'Mẫu 4/A4' },
    { n: 6, key: 'sixA4', label: 'Mẫu 6/A4' },
    { n: 1, key: 'oneA4', label: 'Mẫu 1/A4' }
  ];
  var WEEKDAYS = [
    { key: 'T2', label: 'Thứ 2', long: 'Thứ Hai', short: 'T.Hai' },
    { key: 'T3', label: 'Thứ 3', long: 'Thứ Ba', short: 'T.Ba' },
    { key: 'T4', label: 'Thứ 4', long: 'Thứ Tư', short: 'T.Tư' },
    { key: 'T5', label: 'Thứ 5', long: 'Thứ Năm', short: 'T.Năm' },
    { key: 'T6', label: 'Thứ 6', long: 'Thứ Sáu', short: 'T.Sáu' },
    { key: 'T7', label: 'Thứ 7', long: 'Thứ Bảy', short: 'T.Bảy' },
    { key: 'CN', label: 'Chủ Nhật', long: 'Chủ Nhật', short: 'C.Nhật' }
  ];
  var DEFAULT_AGENT = { line1: 'Đại lý vé số Chín Đức', line2: '0916798177' };   // như bản in trước đây

  /* Lịch dự phòng, chỉ dùng khi trang cài đặt không nhận được lịch từ máy chủ (biến `schedule` của Thymeleaf).
     Khi render có `schedule` thì lịch thật của site luôn được ưu tiên (xem print-settings.js). */
  var DEFAULT_SCHEDULE = {
    south: {
      T2: ['TP.HCM', 'Đồng Tháp', 'Cà Mau'], T3: ['Bến Tre', 'Vũng Tàu', 'Bạc Liêu'], T4: ['Đồng Nai', 'Cần Thơ', 'Sóc Trăng'],
      T5: ['Tây Ninh', 'An Giang', 'Bình Thuận'], T6: ['Vĩnh Long', 'Bình Dương', 'Trà Vinh'],
      T7: ['TP.HCM', 'Long An', 'Hậu Giang', 'Bình Phước'], CN: ['Tiền Giang', 'Kiên Giang', 'Đà Lạt']
    },
    central: {
      T2: ['Thừa Thiên Huế', 'Phú Yên'], T3: ['Đắk Lắk', 'Quảng Nam'], T4: ['Đà Nẵng', 'Khánh Hòa'],
      T5: ['Bình Định', 'Quảng Trị', 'Quảng Bình'], T6: ['Gia Lai', 'Ninh Thuận'],
      T7: ['Đà Nẵng', 'Quảng Ngãi', 'Đắk Nông'], CN: ['Kon Tum', 'Thừa Thiên Huế', 'Khánh Hòa']
    },
    north: { T2: ['Hà Nội'], T3: ['Quảng Ninh'], T4: ['Bắc Ninh'], T5: ['Hà Nội'], T6: ['Hải Phòng'], T7: ['Nam Định'], CN: ['Thái Bình'] }
  };
  var schedule = DEFAULT_SCHEDULE;

  function setSchedule(s) { schedule = s || DEFAULT_SCHEDULE; }
  function getSchedule() { return schedule; }

  /* ---------- Tiện ích chuỗi ---------- */
  function fold(text) {
    var t = String(text == null ? '' : text).toLowerCase().replace(/đ/g, 'd');
    if (t.normalize) t = t.normalize('NFD').replace(/[\u0300-\u036f]/g, '');
    return t.replace(/\s+/g, ' ').trim();
  }
  /* Khóa so khớp tên đài: bỏ dấu, bỏ "TP.", gộp vài cách viết khác nhau của cùng một đài. */
  var STATION_ALIAS = { 'ho chi minh': 'hcm', 'thua thien hue': 'hue', 'ba ria vung tau': 'vung tau', 'dac lac': 'dak lak', 'dac nong': 'dak nong' };
  function stationKey(name) {
    var k = fold(name).replace(/\./g, ' ').replace(/^(thanh pho|tp)\s+/, '').replace(/\s+/g, ' ').trim();
    return STATION_ALIAS[k] || k;
  }
  function cleanLine(v, max) {
    var s = String(v == null ? '' : v).replace(/[\u0000-\u001F\u007F]/g, ' ').replace(/\s+/g, ' ').trim();
    if (s.normalize) s = s.normalize('NFC');
    return s.slice(0, max || MAX_LINE);
  }
  function isObj(v) { return v !== null && typeof v === 'object' && !Array.isArray(v); }
  function has(o, k) { return Object.prototype.hasOwnProperty.call(o, k); }
  function regionByCode(code) { return REGIONS.filter(function (r) { return r.code === code; })[0] || null; }
  function regionByKey(key) { return REGIONS.filter(function (r) { return r.key === key; })[0] || null; }
  function sizeByN(n) { return SIZES.filter(function (s) { return s.n === n; })[0] || null; }
  function weekdayKeyOf(text) {
    var f = fold(text);
    var map = { 'thu hai': 'T2', 'thu ba': 'T3', 'thu tu': 'T4', 'thu nam': 'T5', 'thu sau': 'T6', 'thu bay': 'T7', 'chu nhat': 'CN',
      't.hai': 'T2', 't.ba': 'T3', 't.tu': 'T4', 't.nam': 'T5', 't.sau': 'T6', 't.bay': 'T7', 'c.nhat': 'CN', 't2': 'T2', 't3': 'T3', 't4': 'T4', 't5': 'T5', 't6': 'T6', 't7': 'T7', 'cn': 'CN' };
    return has(map, f) ? map[f] : '';
  }
  function weekdayByKey(key) { return WEEKDAYS.filter(function (w) { return w.key === key; })[0] || null; }

  /* ---------- Cú pháp [b] [i] ---------- */
  /* Trả về danh sách đoạn {t, b, i}. Thẻ không khớp được bỏ qua; ký tự < > & chỉ là chữ thường vì không bao giờ đi qua innerHTML. */
  function parseMarkup(text) {
    var s = String(text == null ? '' : text);
    var re = /\[(\/?)([bi])\]/gi, out = [], b = 0, i = 0, last = 0, m;
    while ((m = re.exec(s))) {
      if (m.index > last) out.push({ t: s.slice(last, m.index), b: b > 0, i: i > 0 });
      var open = !m[1], k = m[2].toLowerCase();
      if (k === 'b') b = open ? b + 1 : Math.max(0, b - 1); else i = open ? i + 1 : Math.max(0, i - 1);
      last = re.lastIndex;
    }
    if (last < s.length) out.push({ t: s.slice(last), b: b > 0, i: i > 0 });
    return out;
  }
  function plainText(text) { return parseMarkup(text).map(function (p) { return p.t; }).join(''); }

  function el(tag, cls, text) {
    var n = win.document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = String(text).normalize('NFC');   // dấu tiếng Việt luôn ở dạng dựng sẵn
    return n;
  }
  /* Gắn nội dung có [b] [i] vào node bằng DOM thuần (textContent), không có đường nào chèn HTML. */
  function appendMarkup(node, text) {
    parseMarkup(text).forEach(function (p) {
      if (!p.t) return;
      var leaf = win.document.createTextNode(p.t.normalize ? p.t.normalize('NFC') : p.t);
      if (p.i) { var iEl = el('i'); iEl.appendChild(leaf); leaf = iEl; }
      if (p.b) { var bEl = el('b'); bEl.appendChild(leaf); leaf = bEl; }
      node.appendChild(leaf);
    });
    return node;
  }

  /* ---------- Preset ----------
     Mỗi preset = bộ biến CSS (vars, đọc bởi .pt trong styles.css) + tuỳ chọn cấu trúc (o, đọc bởi buildTicket).
       o.head 'center' · o.dateRow 'above'|'below' · o.labw (±cqw) · o.headh/title/sub/date (cỡ phần đầu) · o.tiers · o.loto · o.twoCol
     regions / sizes: nơi preset được phép xuất hiện; null = mọi miền / mọi loại. Chỉ đưa vào danh sách khi CSS + logic đã có cho tổ hợp đó. */
  var TIMES = '"Times New Roman", Times, "Liberation Serif", "Noto Serif", serif';
  var ARIAL = 'Arial, "Liberation Sans", Helvetica, "Noto Sans", sans-serif';
  var SC = ['MN', 'MT'];
  var RIGHT = { '--just': 'flex-end', '--ta': 'right', '--padr': '2.4cqw' };
  function merge(a, b) { var o = {}, k; for (k in a) if (has(a, k)) o[k] = a[k]; for (k in b) if (has(b, k)) o[k] = b[k]; return o; }

  var ARIAL_ALL = { '--ff-n': ARIAL, '--ff-h': ARIAL, '--ff-l': ARIAL, '--ff-db': ARIAL, '--ff-g8': ARIAL, '--w-db': '700', '--w-g8': '700' };

  var PRESETS = [
    /* Nhóm A — Mẫu thiết kế */
    { id: 'default', name: 'Default', group: 'A', vars: {}, o: {} },
    { id: 'elegant', name: 'Mẫu Thanh Lịch', group: 'A',
      vars: { '--bw': '.15mm', '--ow': '.45mm', '--ic': '#333', '--ff-n': TIMES, '--ff-db': TIMES, '--ff-l': TIMES, '--st-l': 'italic', '--s-n': '.88', '--w-g8': '700', '--ff-g8': TIMES,
        '--hd-bg': '#f4f4f4', '--alt-bg': '#fafafa', '--hd-rule': '.6mm' },
      o: { head: 'center' } },
    { id: 'minimal', name: 'Mẫu Tối Giản', group: 'A',
      vars: { '--vw': '0mm', '--hw': '.12mm', '--ow': '0mm', '--ic': '#555', '--w-db': '700', '--w-g8': '700', '--ff-g8': 'var(--sans)', '--hd-rule': '.12mm' }, o: {} },
    { id: 'frame', name: 'Mẫu Khung Viền', group: 'A',
      vars: { '--ow': '.9mm', '--rad': '2.5mm', '--bw': '.2mm', '--hd-bg': '#efefef' }, o: {} },
    { id: 'bigtext', name: 'Mẫu Chữ Lớn', group: 'A',
      vars: { '--s-n': '.96', '--s-db': '1.35', '--s-g8': '2.1', '--w-n': '600', '--w-l': '700', '--s-l': '.58' },
      o: { headh: 17, title: 4.6, sub: 3.5, date: 7.6 } },
    { id: 'balanced', name: 'Mẫu Cân Đối', group: 'A',
      vars: { '--alt-bg': '#efefef', '--lab-bg': '#f6f6f6', '--bw': '.2mm', '--w-db': '800' }, o: {} },
    { id: 'central', name: 'Mẫu Miền Trung', group: 'A', regions: ['MT'],
      vars: { '--hd-bg': '#e6e6e6', '--db-bg': '#ececec', '--ow': '.55mm', '--w-l': '700', '--s-g8': '1.8' }, o: { labw: -1 } },
    { id: 'dateBelow', name: 'Thứ Ngày dưới tỉnh', group: 'A', vars: {}, o: { dateRow: 'below' } },
    { id: 'dateAbove', name: 'Thứ Ngày trên tỉnh', group: 'A', vars: {}, o: { dateRow: 'above' } },

    /* Nhóm B — Font và cách hiển thị giải */
    { id: 'noBold', name: 'Bỏ in đậm các giải', group: 'B',
      vars: { '--w-n': '400', '--w-db': '400', '--w-g8': '400', '--ff-g8': TIMES }, o: {} },
    { id: 'rightSC', name: 'Canh phải các giải Miền Nam - Trung', group: 'B', regions: SC, vars: RIGHT, o: {} },
    { id: 'timesCss', name: 'Font Times New Roman + chỉnh CSS các giải', group: 'B',
      vars: { '--ff-n': TIMES, '--ff-db': TIMES, '--ff-g8': TIMES, '--ff-l': TIMES, '--w-n': '700', '--w-db': '700', '--w-g8': '700', '--w-l': '700', '--s-n': '.95', '--n-ls': '.02em' }, o: {} },
    { id: 'arial', name: 'Font Arial', group: 'B', vars: ARIAL_ALL, o: {} },
    { id: 'arialLarge', name: 'Font Arial Size lớn (24px)', group: 'B', sizes: [4, 1],
      vars: merge(ARIAL_ALL, { '--s-n': '1', '--s-db': '1.4', '--s-g8': '2.3', '--n-ls': '0em' }), o: {} },
    { id: 'arialRight', name: 'Font Arial + canh phải các giải', group: 'B', regions: SC, vars: merge(ARIAL_ALL, RIGHT), o: {} },
    { id: 'arial22', name: 'Font Arial + chỉnh size số lớn hơn (22px)', group: 'B',
      vars: merge(ARIAL_ALL, { '--s-n': '.96', '--s-db': '1.3', '--s-g8': '2.2', '--n-ls': '.015em' }), o: {} },
    { id: 'arialCss', name: 'Font Arial + chỉnh CSS các giải', group: 'B',
      vars: merge(ARIAL_ALL, { '--w-n': '600', '--w-db': '800', '--w-g8': '800', '--w-l': '700', '--ic': '#222' }), o: {} },
    { id: 'loto7', name: 'Mẫu 4 bảng Loto 7 (Đẹp)', group: 'B', sizes: [4],
      vars: merge(ARIAL_ALL, { '--s-n': '.85', '--w-db': '700' }), o: { loto: true, labw: -1 } },

    /* Nhóm C — Mẫu thiết kế mới */
    { id: 'press', name: 'Mẫu Báo Chí', group: 'C',
      vars: { '--ff-n': TIMES, '--ff-l': TIMES, '--ff-db': TIMES, '--ff-g8': TIMES, '--w-g8': '700', '--vw': '0mm', '--hw': '.15mm', '--hd-rule': '.9mm', '--ft-rule': '.9mm' },
      o: { head: 'center' } },
    { id: 'tiered', name: 'Mẫu Đường Kẻ Phân Tầng', group: 'C', vars: { '--bw': '.15mm', '--tw': '.8mm' }, o: { tiers: true } },
    { id: 'numberFrame', name: 'Mẫu Khung Số Nổi Bật', group: 'C',
      vars: { '--dbbox': '.5mm', '--g8box': '.4mm', '--dbw': 'auto', '--dbnw': 'auto', '--dbpad': '2.5cqw', '--g8w': 'auto', '--g8nw': 'auto', '--g8pad': '2cqw', '--dbrad': '1mm' }, o: {} },
    { id: 'grid', name: 'Mẫu Lưới Hiện Đại', group: 'C',
      vars: { '--ic': '#9a9a9a', '--bw': '.2mm', '--ff-h': ARIAL, '--ff-n': ARIAL, '--ff-l': ARIAL, '--lab-bg': '#f0f0f0', '--w-l': '600' }, o: {} },
    { id: 'contrast', name: 'Mẫu Chữ Đậm Tương Phản', group: 'C',
      vars: { '--hd-bg': '#000', '--hd-ink': '#fff', '--db-bg': '#000', '--db-ink': '#fff', '--lab-bg': '#e8e8e8', '--w-l': '800', '--w-n': '600', '--w-db': '900', '--w-g8': '900' }, o: {} },
    { id: 'compact', name: 'Mẫu Compact Tiết Kiệm Giấy', group: 'C',
      vars: { '--s-n': '.95', '--hw': '.15mm' }, o: { labw: -2, headh: 11, title: 3.3, sub: 2.5, date: 5.4 } },
    { id: 'bigNum', name: 'Mẫu Số Lớn Dễ Đọc', group: 'C',
      vars: { '--s-n': '1', '--s-db': '1.5', '--s-g8': '2.4', '--w-n': '500', '--w-db': '800', '--w-g8': '900', '--n-ls': '.02em' }, o: { labw: -2 } },
    { id: 'twoCol', name: 'Mẫu Bảng Hai Cột', group: 'C', regions: ['MB'], sizes: [4, 1], vars: {}, o: { twoCol: true, labw: -4 } },
    { id: 'ledger', name: 'Mẫu Sổ Kẻ Ngang', group: 'C',
      vars: { '--vw': '0mm', '--hw': '.3mm', '--ow': '.6mm', '--alt-bg': '#f2f2f2', '--ff-l': TIMES, '--w-l': '700', '--ff-n': TIMES, '--s-n': '.92' }, o: {} },
    { id: 'darkLabel', name: 'Mẫu Nhãn Giải Nền Đen', group: 'C',
      vars: { '--lab-bg': '#161616', '--lab-ink': '#fff', '--w-l': '700', '--s-l': '.52', '--ic': '#333' }, o: {} },
    { id: 'double', name: 'Mẫu Viền Đôi Cao Cấp', group: 'C',
      vars: { '--ostyle': 'double', '--ow': '1.1mm', '--bw': '.2mm', '--ff-h': TIMES, '--hd-rule': '.5mm', '--ft-rule': '.5mm' }, o: { head: 'center' } }
  ];
  var PRESET_MAP = {};
  PRESETS.forEach(function (p) { PRESET_MAP[p.id] = p; });

  function getPreset(id) { return has(PRESET_MAP, id) ? PRESET_MAP[id] : PRESET_MAP['default']; }
  function presetAllowed(p, regionCode, size) {
    return (!p.regions || p.regions.indexOf(regionCode) >= 0) && (!p.sizes || p.sizes.indexOf(size) >= 0);
  }
  /* Danh sách preset hợp lệ cho một ô (miền × loại bản in), đúng thứ tự khai báo. */
  function presetsFor(regionCode, size) { return PRESETS.filter(function (p) { return presetAllowed(p, regionCode, size); }); }

  /* ---------- Cấu hình ---------- */
  function defaultConfig() {
    var agency = function () { return { line1: DEFAULT_AGENT.line1, line2: DEFAULT_AGENT.line2, line3: '' }; };
    var layout = function () { return { fourA4: 'default', sixA4: 'default', oneA4: 'default' }; };
    var north = layout(); north.reversePrizeOrder = false;   // chỉ Miền Bắc có tuỳ chọn đảo thứ tự giải
    return {
      version: CONFIG_VERSION,
      agencyInfo: { south: agency(), central: agency(), north: agency() },
      printLayouts: { south: layout(), central: layout(), north: north },
      stationOrder: { south: {}, central: {}, north: {} }
    };
  }
  function cloneConfig(c) { return JSON.parse(JSON.stringify(c)); }

  function permutations(n) {   // hoán vị 1..n theo thứ tự từ điển (đầu tiên = thứ tự mặc định)
    var out = [], used = [], cur = [];
    (function rec() {
      if (cur.length === n) { out.push(cur.slice()); return; }
      for (var i = 1; i <= n; i++) {
        if (used[i]) continue;
        used[i] = true; cur.push(i); rec(); cur.pop(); used[i] = false;
      }
    })();
    return out;
  }
  function permLabel(p) { return p.join(' → '); }

  function scheduleFor(regionKey, wk, sched) {
    var s = sched || schedule;
    return (s && s[regionKey] && s[regionKey][wk]) ? s[regionKey][wk] : [];
  }

  /* Chuẩn hóa cấu hình bất kỳ (từ localStorage hoặc URL) về đúng cấu trúc đã định nghĩa. Không bao giờ ném lỗi.
     opts.schedule: nếu có thì kiểm tra thứ tự đài phải là hoán vị đúng của đài trong lịch (dùng ở trang cài đặt / khi nhận link);
     không có thì chỉ kiểm tra hình dạng dữ liệu (trang kết quả không có lịch). Trả {config, issues[]}. */
  function sanitizeConfig(raw, opts) {
    opts = opts || {};
    var out = defaultConfig(), issues = [];
    if (!isObj(raw)) return { config: out, issues: ['Dữ liệu cấu hình không hợp lệ.'] };

    REGIONS.forEach(function (R) {
      var a = isObj(raw.agencyInfo) && isObj(raw.agencyInfo[R.key]) ? raw.agencyInfo[R.key] : null;
      if (a) ['line1', 'line2', 'line3'].forEach(function (k) {
        if (typeof a[k] === 'string') out.agencyInfo[R.key][k] = cleanLine(a[k]);
        else if (has(a, k)) issues.push('Bỏ qua ' + k + ' của ' + R.short + ' vì sai kiểu dữ liệu.');
      });

      var L = isObj(raw.printLayouts) && isObj(raw.printLayouts[R.key]) ? raw.printLayouts[R.key] : null;
      if (L) {
        SIZES.forEach(function (S) {
          if (!has(L, S.key)) return;
          var id = L[S.key];
          if (typeof id === 'string' && has(PRESET_MAP, id) && presetAllowed(PRESET_MAP[id], R.code, S.n)) out.printLayouts[R.key][S.key] = id;
          else issues.push('Preset của ' + R.short + ' · ' + S.label + ' không hợp lệ, dùng Default.');
        });
        if (R.code === 'MB' && L.reversePrizeOrder === true) out.printLayouts[R.key].reversePrizeOrder = true;
      }

      var O = isObj(raw.stationOrder) && isObj(raw.stationOrder[R.key]) ? raw.stationOrder[R.key] : null;
      if (O && R.code !== 'MB') WEEKDAYS.forEach(function (W) {
        if (!has(O, W.key)) return;
        var v = O[W.key];
        if (v === null) { out.stationOrder[R.key][W.key] = null; return; }   // "Bỏ": dùng thứ tự mặc định
        if (!Array.isArray(v) || v.length < 2 || v.length > 8) { issues.push('Thứ tự đài ' + W.label + ' (' + R.short + ') không hợp lệ.'); return; }
        var names = [], seen = {}, bad = false;
        v.forEach(function (n) {
          if (typeof n !== 'string') { bad = true; return; }
          var nm = cleanLine(n, 40), k = stationKey(nm);
          if (!k || seen[k]) { bad = true; return; }
          seen[k] = true; names.push(nm);
        });
        if (bad) { issues.push('Thứ tự đài ' + W.label + ' (' + R.short + ') không hợp lệ.'); return; }
        if (opts.schedule) {
          var base = scheduleFor(R.key, W.key, opts.schedule);
          var byKey = {}; base.forEach(function (b) { byKey[stationKey(b)] = b; });
          var same = base.length === names.length && names.every(function (n) { return has(byKey, stationKey(n)); });
          if (!same) { issues.push('Thứ tự đài ' + W.label + ' (' + R.short + ') không khớp lịch mở thưởng, đã bỏ qua.'); return; }
          names = names.map(function (n) { return byKey[stationKey(n)]; });   // dùng đúng tên trong lịch
          if (names.every(function (n, i) { return n === base[i]; })) return;    // trùng mặc định: không cần lưu
        }
        out.stationOrder[R.key][W.key] = names;
      });
    });
    return { config: out, issues: issues };
  }

  /* ---------- localStorage ---------- */
  function storage() { try { return win && win.localStorage ? win.localStorage : null; } catch (e) { return null; } }

  /* Đọc cấu hình đã lưu. source: 'saved' | 'legacy' (chuyển từ dữ liệu cũ) | 'default'. Dữ liệu hỏng → mặc định, không làm hỏng trang. */
  function loadConfig(opts) {
    var st = storage();
    if (st) {
      try {
        var raw = st.getItem(STORE_CONFIG);
        if (raw !== null) {
          var res = sanitizeConfig(JSON.parse(raw), opts);
          return { config: res.config, source: 'saved', issues: res.issues };
        }
      } catch (e) { /* dữ liệu hỏng: rơi xuống mặc định */ }
      try {   // chuyển thông tin đại lý cũ (tên + số điện thoại) sang cấu hình mới cho cả 3 miền
        var old = st.getItem(STORE_AGENT);
        if (old !== null) {
          var a = JSON.parse(old), c = defaultConfig();
          REGIONS.forEach(function (R) {
            c.agencyInfo[R.key].line1 = cleanLine(a && a.name);
            c.agencyInfo[R.key].line2 = cleanLine(a && a.phone);
          });
          return { config: c, source: 'legacy', issues: [] };
        }
      } catch (e2) { /* bỏ qua */ }
    }
    return { config: defaultConfig(), source: 'default', issues: [] };
  }
  function saveConfig(cfg) {
    var st = storage();
    if (!st) return false;
    try { st.setItem(STORE_CONFIG, JSON.stringify(sanitizeConfig(cfg).config)); return true; } catch (e) { return false; }
  }

  /* ---------- Chia sẻ bằng URL (#config=Base64URL) ---------- */
  function toBase64Url(str) {
    var bytes = new TextEncoder().encode(str), bin = '';
    for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
    return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function fromBase64Url(s) {
    var b = s.replace(/-/g, '+').replace(/_/g, '/');
    while (b.length % 4) b += '=';
    var bin = atob(b), bytes = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
    return new TextDecoder('utf-8', { fatal: true }).decode(bytes);
  }
  function encodeConfig(cfg) { return toBase64Url(JSON.stringify(sanitizeConfig(cfg).config)); }

  /* Giải mã + kiểm tra schema/version. Trả {ok, config, issues} hoặc {ok:false, error}. Không thực thi / chèn bất cứ thứ gì từ URL. */
  function decodeConfig(text, opts) {
    var s = String(text == null ? '' : text).trim();
    if (!s) return { ok: false, error: 'Liên kết không có dữ liệu cấu hình.' };
    if (s.length > MAX_SHARE_LEN) return { ok: false, error: 'Dữ liệu cấu hình quá dài.' };
    if (!/^[A-Za-z0-9_-]+$/.test(s)) return { ok: false, error: 'Dữ liệu cấu hình sai định dạng.' };
    var data;
    try { data = JSON.parse(fromBase64Url(s)); } catch (e) { return { ok: false, error: 'Không đọc được dữ liệu cấu hình (liên kết bị cắt hoặc hỏng).' }; }
    if (!isObj(data)) return { ok: false, error: 'Dữ liệu cấu hình không hợp lệ.' };
    if (typeof data.version !== 'number') return { ok: false, error: 'Liên kết thiếu số phiên bản cấu hình.' };
    if (data.version !== CONFIG_VERSION) {
      return { ok: false, error: data.version > CONFIG_VERSION ? 'Liên kết được tạo bởi phiên bản mới hơn, trang này chưa hỗ trợ.' : 'Phiên bản cấu hình cũ, không còn được hỗ trợ.' };
    }
    var res = sanitizeConfig(data, opts);
    return { ok: true, config: res.config, issues: res.issues };
  }
  function parseShareHash(hash) {
    var m = /^#?config=([^&]*)/.exec(String(hash || ''));
    return m ? m[1] : null;
  }

  /* ---------- Áp cấu hình lên dữ liệu vé ---------- */
  /* Sắp lại các đài (cột) theo danh sách tên; đài không có trong danh sách giữ nguyên thứ tự và xếp cuối. */
  function orderStations(d, names) {
    if (!d.multi || !Array.isArray(names) || names.length < 2 || d.stations.length < 2) return d;
    var pos = {};
    names.forEach(function (n, i) { pos[stationKey(n)] = i; });
    var idx = d.stations.map(function (s, i) { return i; });
    idx.sort(function (a, b) {
      var pa = has(pos, stationKey(d.stations[a].name)) ? pos[stationKey(d.stations[a].name)] : 1000 + a;
      var pb = has(pos, stationKey(d.stations[b].name)) ? pos[stationKey(d.stations[b].name)] : 1000 + b;
      return pa - pb;
    });
    var copy = {};
    for (var k in d) if (has(d, k)) copy[k] = d[k];
    copy.stations = idx.map(function (i) { return d.stations[i]; });
    copy.rows = d.rows.map(function (r) { return { code: r.code, cells: idx.map(function (i) { return r.cells[i] || []; }) }; });
    return copy;
  }

  function resolveSettings(config, regionCode, perPage) {
    var R = regionByCode(regionCode) || regionByCode('MN'), S = sizeByN(perPage) || SIZES[0];
    var cfg = config || defaultConfig();
    var lines = (cfg.agencyInfo && cfg.agencyInfo[R.key]) || { line1: '', line2: '', line3: '' };
    var L = (cfg.printLayouts && cfg.printLayouts[R.key]) || {};
    var preset = getPreset(L[S.key]);
    if (!presetAllowed(preset, R.code, S.n)) preset = PRESET_MAP['default'];
    return { region: R, size: S, lines: lines, preset: preset, reverse: R.code === 'MB' && L.reversePrizeOrder === true };
  }

  function prepareData(d, config, regionCode) {
    var R = regionByCode(regionCode || d.region);
    var cfg = config || defaultConfig();
    var out = d;
    if (R && R.code !== 'MB' && d.multi) {
      var wk = d.weekdayKey || weekdayKeyOf(d.weekdayLong || d.weekday);
      var names = cfg.stationOrder && cfg.stationOrder[R.key] ? cfg.stationOrder[R.key][wk] : null;
      out = orderStations(d, names);
    }
    return out;
  }

  /* ---------- Dựng vé ---------- */
  var PRIZE_CONFIG = [
    { code: 'DB', label: '2Tỷ' }, { code: 'G1', label: '30TR' }, { code: 'G2', label: '15TR' }, { code: 'G3', label: '10TR' },
    { code: 'G4', label: '3TR' }, { code: 'G5', label: '1TR' }, { code: 'G6', label: '400N' }, { code: 'G7', label: '200N' }, { code: 'G8', label: '100N' }
  ];
  function prizeLabel(code) {
    var p = PRIZE_CONFIG.filter(function (x) { return x.code === code; })[0];
    return p ? p.label : code;
  }
  var TIER = { DB: 3, G1: 2, G2: 2, G3: 1, G4: 1, G5: 0, G6: 0, G7: 0, G8: 0 };
  var ORDER_MULTI = ['G8', 'G7', 'G6', 'G5', 'G4', 'G3', 'G2', 'G1', 'DB'];
  var LABW = { 1: 15, 2: 14, 3: 12, 4: 11 };   // bề rộng cột nhãn (cqw) theo số đài
  var FOOT_W = 1.15;                           // chiều cao chân vé (đơn vị: một dòng số)

  function maxLen(list) { return list.reduce(function (m, x) { return Math.max(m, String(x).length); }, 0); }
  function clamp(v, lo, hi) { return Math.max(lo, Math.min(hi, v)); }
  function perLine(region, n) { return region === 'MB' ? (n <= 4 ? Math.max(n, 1) : 3) : 1; }
  function perLineTwo(len, n) { return Math.min(len >= 4 ? 2 : (len === 3 ? 3 : 4), Math.max(n, 1)); }

  /* Co cỡ chữ (cqw) cho vừa bề rộng dòng, vì nội dung do người dùng nhập có thể dài. */
  function fitFs(text, maxFs, availCqw) {
    var w = 0;
    for (var i = 0; i < text.length; i++) {
      var ch = text.charAt(i);
      if (ch === ' ') w += .3;
      else if (ch === ch.toUpperCase() && ch !== ch.toLowerCase()) w += .75;
      else w += .6;
    }
    return Math.min(maxFs, availCqw / Math.max(w, 1));
  }

  /* d: {region, weekday, weekdayLong, dd, mm, yyyy, multi, stations[{name,ticket}], rows[{code, cells[[..]]}]}
     ctx: {lines:{line1,line2,line3}, preset, reverse, sourceLine} */
  function buildTicket(d, ctx) {
    var P = ctx.preset || PRESET_MAP['default'], o = P.o || {};
    var lines = ctx.lines || { line1: '', line2: '', line3: '' };
    var two = !!(o.twoCol && d.region === 'MB' && !d.multi);
    var t = el('div', 'pt' + (two ? ' pt--two' : ''));
    t.setAttribute('data-region', d.region);
    t.setAttribute('data-preset', P.id);
    t.setAttribute('data-head', o.head || 'classic');
    Object.keys(P.vars || {}).forEach(function (k) { t.style.setProperty(k, P.vars[k]); });

    var cols = d.stations.length;
    t.style.setProperty('--cols', cols);
    t.style.setProperty('--labw', (LABW[cols] || 10) + (o.labw || 0));
    t.style.setProperty('--headh', (o.headh || 15) + 'cqw');
    t.style.setProperty('--fs-date', (o.date || 6.8) + 'cqw');

    /* Đầu vé: dòng 1 (tên đại lý) + dòng 2 (nội dung tuỳ chọn) bên trái, ngày bên phải. Luôn một dòng, co chữ theo bề rộng. */
    var head = el('div', 'pt__head'), left = el('div', 'pt__head-l');
    var t1 = plainText(lines.line1), t2 = plainText(lines.line2);
    var titleEl = el('div', 'pt__title');
    appendMarkup(titleEl, lines.line1);
    titleEl.style.fontSize = fitFs(t1, o.title || 3.9, 64).toFixed(2) + 'cqw';
    var subEl = el('div', 'pt__sub');
    appendMarkup(subEl, lines.line2);
    subEl.style.fontSize = fitFs(t2, o.sub || 3, 64).toFixed(2) + 'cqw';
    left.appendChild(titleEl); left.appendChild(subEl);
    var right = el('div', 'pt__head-r');
    right.appendChild(el('div', 'pt__date', d.dd + '/' + d.mm));
    right.appendChild(el('div', 'pt__year', d.yyyy));
    head.appendChild(left); head.appendChild(right);
    t.appendChild(head);

    /* Hàng dữ liệu */
    var rows = d.rows.slice();
    if (ctx.reverse && d.region === 'MB') rows.reverse();      // đảo thật thứ tự hàng: G7 → ĐB
    var span = 3, dgdb = 1, dg8 = 1;
    var rowInfo = rows.map(function (r, ri) {
      var isDb = r.code === 'DB', isG8 = r.code === 'G8';
      var cnt = r.cells.reduce(function (m, c) { return Math.max(m, c.length); }, 0);
      var len = r.cells.reduce(function (m, c) { return Math.max(m, maxLen(c)); }, 0);
      var per = (isDb || isG8) ? 1 : (two ? perLineTwo(len, cnt) : perLine(d.region, cnt));
      var w;
      if (isDb) { w = cnt <= 1 ? 1.6 : cnt * 1.3 + .3; dgdb = Math.max(dgdb, len); }
      else if (isG8) { w = cnt <= 1 ? 2 : cnt * 1.8 + .2; dg8 = Math.max(dg8, len); }
      else {
        w = Math.max(1, Math.ceil(cnt / per)) + .2;
        span = Math.max(span, per * (len * .6 + (per > 1 ? .8 : 0)));
      }
      var nextTier = ri + 1 < rows.length ? TIER[rows[ri + 1].code] : -1;
      return { r: r, ri: ri, isDb: isDb, isG8: isG8, per: per, w: w, tierEnd: o.tiers && ri + 1 < rows.length && TIER[r.code] !== nextTier };
    });

    function makeRow(info, lastCol) {   // trả về mảng ô: nhãn + ô số của từng đài
      var r = info.r, alt = info.ri % 2 === 1 ? ' is-alt' : '', tier = info.tierEnd ? ' is-tier' : '';
      var big = info.isDb ? ' pt__val--db' : (info.isG8 ? ' pt__val--g8' : '');
      var cells = [];
      var lab = el('div', 'pt__c pt__lab' + alt + tier);
      lab.appendChild(el('span', 'pt__lab-t', prizeLabel(r.code)));
      if (d.multi && r.code === 'G4') {    // chữ dọc "Đổi số trúng tận nơi" + số điện thoại (nếu có trong thông tin đại lý)
        lab.classList.add('pt__lab--tall');
        var v = el('div', 'pt__vert');
        v.appendChild(el('span', null, 'Đổi số trúng tận nơi'));
        var ph = findPhone(plainText(lines.line2)) || findPhone(plainText(lines.line1));
        if (ph) v.appendChild(el('span', null, ph));
        lab.appendChild(v);
      }
      cells.push(lab);
      r.cells.forEach(function (nums, i) {
        var c = el('div', 'pt__c pt__val' + big + alt + tier + (lastCol && i === r.cells.length - 1 ? ' is-last' : ''));
        var box = el('div', 'pt__nums');
        box.style.setProperty('--per', info.per);
        nums.forEach(function (n) { box.appendChild(el('span', 'pt__n', n)); });
        c.appendChild(box);
        cells.push(c);
      });
      return cells;
    }

    function headerCells(corner, lastCol) {
      var out = [el('div', 'pt__c pt__lab pt__hd is-alt', corner)];
      d.stations.forEach(function (s, i) {
        out.push(el('div', 'pt__c pt__hd is-alt' + (lastCol && i === d.stations.length - 1 ? ' is-last' : ''), s.name));
      });
      return out;
    }
    function dateText() { return (d.weekdayLong || d.weekday) + ', ' + d.dd + '/' + d.mm + '/' + d.yyyy; }
    function frFor(list) { return list.map(function (w) { return 'minmax(0,' + w.toFixed(2) + 'fr)'; }).join(' '); }

    var total, g;
    if (!two) {
      g = el('div', 'pt__grid');
      var weights = [];
      var dateMode = o.dateRow === 'above' || o.dateRow === 'below';
      function dateRow() { g.appendChild(el('div', 'pt__c pt__dr is-last', dateText())); weights.push(.95); }
      if (o.dateRow === 'above') dateRow();
      headerCells(dateMode ? '' : d.weekday, true).forEach(function (c) { g.appendChild(c); });
      weights.push(1.35);
      if (o.dateRow === 'below') dateRow();

      rowInfo.forEach(function (info) { makeRow(info, true).forEach(function (c) { g.appendChild(c); }); weights.push(info.w); });

      var lspan = 4;
      if (o.loto) {   // dải loto đầu – đuôi dưới bảng giải (cùng các cột đài)
        var heads = d.stations.map(function () { var a = []; for (var h = 0; h < 10; h++) a.push([]); return a; });
        rows.forEach(function (r) { r.cells.forEach(function (nums, ci) { nums.forEach(function (n) {
          if (String(n).length < 2) return;
          var tail = String(n).slice(-2);
          heads[ci][parseInt(tail.charAt(0), 10)].push(tail.charAt(1));
        }); }); });
        g.appendChild(el('div', 'pt__c pt__lab pt__hd is-alt', 'Loto'));
        d.stations.forEach(function (s, i) { g.appendChild(el('div', 'pt__c pt__hd is-alt' + (i === cols - 1 ? ' is-last' : ''), 'Đầu · Đuôi')); });
        weights.push(.9);
        for (var h = 0; h < 10; h++) {
          g.appendChild(el('div', 'pt__c pt__lab' + (h % 2 ? ' is-alt' : ''), String(h)));
          heads.forEach(function (_, ci) {
            var txt = heads[ci][h].slice().sort().join(',') || '–';
            lspan = Math.max(lspan, txt.length);
            var c = el('div', 'pt__c pt__lt' + (h % 2 ? ' is-alt' : '') + (ci === cols - 1 ? ' is-last' : ''), txt);
            g.appendChild(c);
          });
          weights.push(.85);
        }
      }
      g.style.gridTemplateRows = frFor(weights);
      total = weights.reduce(function (a, b) { return a + b; }, 0);
      t.style.setProperty('--lspan', lspan);
    } else {
      /* Bảng hai cột (chỉ Miền Bắc): đầu bảng + giải đặc biệt chiếm cả bề rộng, các giải còn lại chia hai nửa cạnh nhau. */
      g = el('div', 'pt__grid pt__grid--two');
      var dbInfo = rowInfo.filter(function (x) { return x.isDb; })[0];
      var rest = rowInfo.filter(function (x) { return !x.isDb; });
      var firstHalf = rest.slice(0, Math.ceil(rest.length * 0.43));
      var secondHalf = rest.slice(firstHalf.length);
      function sum(list) { return list.reduce(function (a, x) { return a + x.w; }, 0); }
      var bodyW = Math.max(sum(firstHalf), sum(secondHalf));

      var top = el('div', 'pt__top'), topW = [1.35];
      headerCells(d.weekday, true).forEach(function (c) { top.appendChild(c); });
      var bot = null;
      if (dbInfo) {
        var targetTop = ctx.reverse ? null : top;
        if (!targetTop) { bot = el('div', 'pt__top pt__top--bot'); targetTop = bot; }
        makeRow(dbInfo, true).forEach(function (c) { targetTop.appendChild(c); });
        if (!bot) topW.push(dbInfo.w);
      }
      top.style.gridTemplateRows = frFor(topW);
      var topSum = sum([{ w: 0 }]) + topW.reduce(function (a, b) { return a + b; }, 0);
      top.style.flex = topSum.toFixed(2) + ' 1 0';
      g.appendChild(top);

      var halves = el('div', 'pt__halves');
      [firstHalf, secondHalf].forEach(function (list, hi) {
        var half = el('div', 'pt__half');
        list.forEach(function (info) { makeRow(info, hi === 1).forEach(function (c) { half.appendChild(c); }); });
        half.style.gridTemplateRows = frFor(list.map(function (x) { return x.w * bodyW / Math.max(sum(list), .01); }));
        halves.appendChild(half);
      });
      halves.style.flex = bodyW.toFixed(2) + ' 1 0';
      g.appendChild(halves);
      total = topSum + bodyW;
      if (bot) {
        bot.style.gridTemplateRows = frFor([dbInfo.w]);
        bot.style.flex = dbInfo.w.toFixed(2) + ' 1 0';
        g.appendChild(bot);
        total += dbInfo.w;
      }
    }

    t.style.setProperty('--W', (total + FOOT_W).toFixed(2));
    t.style.setProperty('--span', span.toFixed(2));
    t.style.setProperty('--dgdb', dgdb);
    t.style.setProperty('--dg8', dg8);
    t.style.setProperty('--nm', clamp(maxLen(d.stations.map(function (s) { return s.name; })), 6, 11));
    t.style.setProperty('--nc', clamp(maxLen(d.stations.map(function (s) { return s.ticket; })), 5, d.multi ? 12 : 44));
    t.appendChild(g);

    /* Chân vé: dòng 3 của thông tin đại lý; để trống thì giữ chân vé mặc định "Nguồn: <tên miền>" như trước. */
    var footText = plainText(lines.line3) ? lines.line3 : (ctx.sourceLine || '');
    var foot = el('div', 'pt__foot');
    appendMarkup(foot, footText);
    foot.style.setProperty('--foot-fs', fitFs(plainText(footText), 4, 94).toFixed(2) + 'cqw');
    t.appendChild(foot);
    return t;
  }

  function findPhone(text) {
    var m = /(?:\+?84|0)[\d.\s-]{8,13}\d/.exec(String(text || ''));
    return m ? m[0].trim() : '';
  }

  function sourceLine() {
    var host = ((win && win.location && win.location.hostname) || '').replace(/^www\./, '');
    return 'Nguồn: ' + (host || 'Xổ Số Chín Đức');
  }

  var LAYOUT_GRID = { 4: { cols: 2, rows: 2 }, 6: { cols: 3, rows: 2 }, 1: { cols: 1, rows: 1 } };

  /* Tờ A4 gồm perPage vé giống hệt nhau. Dùng cho cả Preview (thêm class is-preview) và bản in thật. */
  function buildSheet(d, perPage, config) {
    var L = LAYOUT_GRID[perPage];
    if (!L) return null;
    var data = prepareData(d, config, d.region);
    var S = resolveSettings(config, d.region, perPage);
    var sheet = el('div', 'print-sheet');
    sheet.setAttribute('data-per', String(perPage));
    sheet.style.setProperty('--pc', L.cols);
    sheet.style.setProperty('--pr', L.rows);
    for (var i = 0; i < perPage; i++) {
      var cell = el('div', 'print-sheet__cell');
      cell.appendChild(buildTicket(data, { lines: S.lines, preset: S.preset, reverse: S.reverse, sourceLine: sourceLine() }));
      sheet.appendChild(cell);
    }
    return sheet;
  }

  /* ---------- In ---------- */
  function warmFonts() {
    try {
      if (win.document.fonts && win.document.fonts.load) return win.document.fonts.load('900 1em "Chin Duc Display"', '0123456789').catch(function () {});
    } catch (e) { /* bỏ qua */ }
    return Promise.resolve();
  }

  /* Đưa tờ in vào body, gọi print() của trình duyệt rồi dọn dẹp. @page chỉ thêm khi đang in vé dò để không ảnh hưởng việc in trang bình thường. */
  function printSheetNode(sheet, onDone) {
    var doc = win.document;
    var page = el('style', null, '@page { size: A4 portrait; margin: 0; }');   // lề do .print-sheet đảm nhận (tắt đầu/chân trang của trình duyệt)
    page.id = 'print-page-style';
    doc.head.appendChild(page);
    doc.body.appendChild(sheet);
    doc.body.classList.add('is-printing');

    var done = false;
    function cleanup() {
      if (done) return;
      done = true;
      win.removeEventListener('afterprint', cleanup);
      doc.body.classList.remove('is-printing');
      if (sheet.parentNode) sheet.parentNode.removeChild(sheet);
      if (page.parentNode) page.parentNode.removeChild(page);
      if (onDone) onDone();
    }
    win.addEventListener('afterprint', cleanup);
    Promise.race([warmFonts(), new Promise(function (res) { setTimeout(res, 1500); })]).then(function () {
      setTimeout(function () { win.print(); }, 80);
    });
    return cleanup;
  }

  /* ---------- Dữ liệu mẫu cho Preview (số ngẫu nhiên cố định, chỉ để xem bố cục) ---------- */
  function rng(seed) {
    var a = seed >>> 0;
    return function () {
      a = (a + 0x6D2B79F5) >>> 0;
      var t = a; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }
  var SPEC_MULTI = [['DB', 1, 6], ['G1', 1, 5], ['G2', 1, 5], ['G3', 2, 5], ['G4', 7, 5], ['G5', 1, 4], ['G6', 3, 4], ['G7', 1, 3], ['G8', 1, 2]];
  var SPEC_MB = [['DB', 1, 5], ['G1', 1, 5], ['G2', 2, 5], ['G3', 6, 5], ['G4', 4, 4], ['G5', 6, 4], ['G6', 3, 3], ['G7', 4, 2]];

  function sampleDate(wk, from) {   // ngày gần nhất (không muộn hơn `from`) rơi vào thứ wk
    var idx = WEEKDAYS.map(function (w) { return w.key; }).indexOf(wk);   // 0 = Thứ Hai
    var d = new Date(from || Date.now());
    d.setHours(12, 0, 0, 0);
    var cur = (d.getDay() + 6) % 7;
    d.setDate(d.getDate() - ((cur - idx + 7) % 7));
    return d;
  }

  function sampleData(regionCode, wk, sched, fromDate) {
    var R = regionByCode(regionCode), W = weekdayByKey(wk) || WEEKDAYS[0];
    var names = scheduleFor(R.key, W.key, sched);
    if (!names.length) names = R.code === 'MB' ? ['Hà Nội'] : ['Đài 1', 'Đài 2'];
    var multi = R.code !== 'MB';
    var date = sampleDate(W.key, fromDate);
    var rand = rng(R.code.charCodeAt(1) * 977 + WEEKDAYS.indexOf(W) * 131 + 7);
    var spec = multi ? SPEC_MULTI : SPEC_MB;
    var rows = spec.map(function (s) {
      var cells = (multi ? names : [names[0]]).map(function () {
        var list = [];
        for (var i = 0; i < s[1]; i++) {
          var n = '';
          for (var k = 0; k < s[2]; k++) n += String(Math.floor(rand() * 10));
          list.push(n);
        }
        return list;
      });
      return { code: s[0], cells: cells };
    });
    if (multi) rows.sort(function (a, b) { return ORDER_MULTI.indexOf(a.code) - ORDER_MULTI.indexOf(b.code); });
    return {
      region: R.code, name: R.short, weekday: W.short, weekdayLong: W.long, weekdayKey: W.key,
      dd: ('0' + date.getDate()).slice(-2), mm: ('0' + (date.getMonth() + 1)).slice(-2), yyyy: String(date.getFullYear()),
      multi: multi, stations: (multi ? names : [names[0]]).map(function (n) { return { name: n, ticket: '' }; }), rows: rows
    };
  }

  return {
    CONFIG_VERSION: CONFIG_VERSION, STORE_CONFIG: STORE_CONFIG, STORE_AGENT: STORE_AGENT,
    REGIONS: REGIONS, SIZES: SIZES, WEEKDAYS: WEEKDAYS, PRESETS: PRESETS, LAYOUT_GRID: LAYOUT_GRID,
    DEFAULT_SCHEDULE: DEFAULT_SCHEDULE, setSchedule: setSchedule, getSchedule: getSchedule,
    regionByCode: regionByCode, regionByKey: regionByKey, sizeByN: sizeByN, weekdayByKey: weekdayByKey, weekdayKeyOf: weekdayKeyOf,
    getPreset: getPreset, presetsFor: presetsFor, presetAllowed: presetAllowed,
    defaultConfig: defaultConfig, cloneConfig: cloneConfig, sanitizeConfig: sanitizeConfig, loadConfig: loadConfig, saveConfig: saveConfig,
    encodeConfig: encodeConfig, decodeConfig: decodeConfig, parseShareHash: parseShareHash,
    permutations: permutations, permLabel: permLabel, scheduleFor: scheduleFor,
    parseMarkup: parseMarkup, plainText: plainText, appendMarkup: appendMarkup, cleanLine: cleanLine, stationKey: stationKey, fold: fold, findPhone: findPhone,
    orderStations: orderStations, resolveSettings: resolveSettings, prepareData: prepareData,
    buildTicket: buildTicket, buildSheet: buildSheet, printSheetNode: printSheetNode, warmFonts: warmFonts, sampleData: sampleData, sourceLine: sourceLine,
    MAX_LINE: MAX_LINE
  };
});
