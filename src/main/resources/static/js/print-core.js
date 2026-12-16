/* Xổ Số Chín Đức — lõi in vé dò, DÙNG CHUNG cho bản in thật (print.js) và trang Cài đặt vé dò (print-settings.js).
   Một nơi duy nhất dựng HTML của vé (buildTicket) và tờ A4 (buildSheet) nên Preview và bản in thật luôn là cùng một cấu trúc + cùng CSS (.pt trong styles.css).

   Gồm:
   - Cấu hình (version 2) gồm 4 nhóm độc lập: agencyInfo (thông tin đại lý), printLayouts (preset BỐ CỤC + đảo giải Miền Bắc),
     typography (preset FONT & CỠ CHỮ) và stationOrder (thứ tự đài). printLayouts và typography đều lưu riêng theo miền × loại bản in (4/6/1).
   - localStorage (đọc / ghi / chuyển dữ liệu cũ version 1) và mã hóa Base64URL để chia sẻ qua URL (#config=...), có kiểm tra kỹ dữ liệu đầu vào.
   - 16 preset bố cục (LAYOUT_PRESETS) + 5 preset font & cỡ chữ (TYPO_PRESETS). resolveSettings() ghép hai nhóm này một cách độc lập.
   - Mỗi dòng thông tin đại lý nhập tự do (chỉ là chữ thuần, dựng bằng textContent, không bao giờ gán innerHTML) kèm 1 kiểu chữ: Thường / Đậm / Nghiêng / Đậm + nghiêng.
   Tệp này chạy được cả trong Node (kiểm thử), phần dựng DOM cần trình duyệt. */
(function (root, factory) {
  var api = factory(root);
  if (typeof module === 'object' && module.exports) module.exports = api;
  else root.XSCDPrint = api;
})(typeof self !== 'undefined' ? self : this, function (win) {
  'use strict';

  var CONFIG_VERSION = 2;
  var STORE_CONFIG = 'xscd.print.config';   // cấu hình mới (JSON, có version)
  var STORE_AGENT = 'xscd.print.agent';     // dữ liệu cũ {name, phone}: chỉ đọc để chuyển sang cấu hình mới
  var MAX_LINE = 80;                        // tối đa ký tự mỗi dòng thông tin
  var MAX_SHARE_LEN = 36000;                // giới hạn độ dài dữ liệu trong URL chia sẻ (đủ cho cả tinh chỉnh + CSS)
  var MAX_CSS_LEN = 4000;                   // tối đa ký tự CSS tùy chỉnh cho mỗi khổ giấy (4/6/1)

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

  /* ---------- Kiểu chữ của từng dòng thông tin ---------- */
  /* '' = theo kiểu mặc định của preset; 'b' đậm; 'i' nghiêng; 'bi' đậm + nghiêng. Chỉ nhận đúng 4 giá trị này. */
  var FMTS = ['', 'b', 'i', 'bi'];
  function cleanFmt(v) { return typeof v === 'string' && FMTS.indexOf(v) >= 0 ? v : ''; }
  function applyFmt(node, fmt) { if (fmt) node.setAttribute('data-fmt', fmt); return node; }

  function el(tag, cls, text) {
    var n = win.document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = String(text).normalize('NFC');   // dấu tiếng Việt luôn ở dạng dựng sẵn
    return n;
  }

  /* ---------- Preset ----------
     Hai nhóm preset ĐỘC LẬP, mỗi nhóm có ID nội bộ ổn định (không phụ thuộc tên hiển thị):
       LAYOUT_PRESETS — BỐ CỤC: đường kẻ, màu nền, khung, cách sắp xếp đầu vé / hàng thứ-ngày, canh lề giải, số hàng...
       TYPO_PRESETS   — FONT & CỠ CHỮ: họ chữ, độ đậm, cỡ chữ các giải, giãn chữ.
     Mỗi preset = bộ biến CSS (vars, đọc bởi .pt trong styles.css) + tuỳ chọn cấu trúc (o, đọc bởi buildTicket).
       o.head 'center' · o.dateRow 'above'|'below' · o.rightSC · o.headDate · o.labelNames · o.vert · o.corner
       o.labw (±cqw) · o.headh/title/sub/date (cỡ phần đầu) · o.hdw/dbw/g8w/pad (trọng số chiều cao hàng) · o.tiers · o.loto · o.twoCol
     QUY ƯỚC: các biến thuộc font (--ff-*, --w-*, --s-*, --st-l, --n-ls, --fs-n) CHỈ nằm trong TYPO_PRESETS; các biến còn lại CHỈ nằm trong
     LAYOUT_PRESETS (được kiểm tra bằng test). Nhờ vậy đổi font không đổi bố cục và ngược lại. Khi cả hai cùng có o.* thì bố cục thắng. */
  var TIMES = '"Times New Roman", Times, "Liberation Serif", "Noto Serif", serif';
  var ARIAL = 'Arial, "Liberation Sans", Helvetica, "Noto Sans", sans-serif';
  var TAHOMA = 'Tahoma, "Segoe UI", Geneva, sans-serif';
  var VERDANA = 'Verdana, Geneva, sans-serif';
  var GEORGIA = 'Georgia, "Times New Roman", serif';
  var COURIER = '"Courier New", Courier, monospace';
  var FONT_FAMILIES = [
    { id: '', name: 'Theo mẫu đã chọn', css: '' },
    { id: 'arial', name: 'Arial (Rõ nét, hiện đại)', css: ARIAL },
    { id: 'times', name: 'Times New Roman (Truyền thống)', css: TIMES },
    { id: 'tahoma', name: 'Tahoma (Gọn đẹp khổ 6/A4)', css: TAHOMA },
    { id: 'verdana', name: 'Verdana (Chữ rộng dễ đọc)', css: VERDANA },
    { id: 'georgia', name: 'Georgia (Thanh lịch)', css: GEORGIA },
    { id: 'courier', name: 'Courier New (Đều số thẳng cột)', css: COURIER }
  ];
  var FONT_MAP = {};
  FONT_FAMILIES.forEach(function (f) { FONT_MAP[f.id] = f; });

  /* Bộ mẫu CSS có sẵn cho dropdown "CSS Bảng In Vé Dò" (4/A4, 6/A4, 1/A4).
     Hỗ trợ cả .bangkqxs (quen thuộc với đại lý) lẫn các class chi tiết .pt__n, .pt__val--db, .pt__val--g8, .pt__hd, .pt__title. */
  var CSS_TEMPLATES = [
    { id: '', name: '-- Chọn mẫu có sẵn ở đây --', css: '' },
    { id: 'agency-arial', name: 'Đại lý chuẩn (Arial đậm, rõ số 3 đài)',
      css: '.bangkqxs { font-family: Arial, Helvetica, sans-serif; }\n/* Dinh dang chu so cac giai cho ban in 3 dai tro lai */\n.pt__n { font-weight: 700; letter-spacing: 0.01em; }\n.pt__val--db .pt__n { font-weight: 900; }\n.pt__val--g8 .pt__n { font-weight: 900; }' },
    { id: 'big-bold', name: 'Số siêu to đậm (dễ dò cho khách lớn tuổi)',
      css: '.bangkqxs { font-family: Arial, Helvetica, sans-serif; }\n.pt__n { font-weight: 800; letter-spacing: 0.02em; }\n.pt__val--db .pt__n { font-weight: 900; }\n.pt__hd { font-weight: 800; text-transform: uppercase; }' },
    { id: 'times-classic', name: 'Times New Roman truyền thống',
      css: '.bangkqxs { font-family: "Times New Roman", Times, serif; }\n.pt__n { font-weight: 700; }\n.pt__title { letter-spacing: 0.02em; }' },
    { id: 'ink-saver', name: 'Tiết kiệm mực in (nền trắng, kẻ mảnh)',
      css: '.bangkqxs { --hd-bg: #fff; --hd-ink: #000; --alt-bg: #fff; --lab-bg: #fff; --lab-ink: #000; --bw: 0.12mm; --ow: 0.3mm; }\n.pt__n { font-weight: 600; }' },
    { id: 'db-highlight', name: 'Nhấn mạnh Giải Đặc Biệt & Giải 8 (nền đen chữ trắng)',
      css: '.bangkqxs { --db-bg: #111; --db-ink: #fff; --hd-bg: #111; --hd-ink: #fff; }\n.pt__val--g8 { background: #f0f0f0; }\n.pt__val--g8 .pt__n { font-weight: 900; }' },
    { id: 'clear', name: '✕ Xóa sạch CSS mục này', css: '' }
  ];

  function sanitizeCss(raw) {
    if (typeof raw !== 'string') return '';
    return raw
      .replace(/<\/style/gi, '')
      .replace(/@import\b[^;]*;?/gi, '')
      .replace(/expression\s*\(/gi, '')
      .replace(/javascript\s*:/gi, '')
      .slice(0, MAX_CSS_LEN);
  }

  /* Gắn tiền tố scope vào từng selector CSS để CSS đại lý chỉ ảnh hưởng đúng tờ vé đang in/preview, không phá giao diện web. */
  function scopeCss(css, scopeSel) {
    var clean = sanitizeCss(css).trim();
    if (!clean) return '';
    var noComments = clean.replace(/\/\*[\s\S]*?\*\//g, '');
    return noComments.replace(/(^|[}\n])\s*([^{}@]+?)\s*\{/g, function (m, sep, sels) {
      var scoped = sels.split(',').map(function (s) {
        s = s.trim();
        if (!s) return '';
        if (s.indexOf(scopeSel) === 0) return s;
        return scopeSel + ' ' + s;
      }).filter(Boolean).join(', ');
      return sep + scoped + ' {';
    });
  }

  function cleanNum(v, lo, hi) {
    if (v === '' || v == null) return null;
    var n = Number(v);
    if (!isFinite(n)) return null;
    return Math.round(Math.max(lo, Math.min(hi, n)) * 100) / 100;
  }

  var WEIGHTS_N = ['', '400', '500', '600', '700', '800', '900'];
  var WEIGHTS_DB = ['', '600', '700', '800', '900'];
  var ALIGNS = ['', 'left', 'center', 'right'];
  var ALT_BGS = ['', 'none', 'light', 'medium'];
  var HEAD_BGS = ['', 'light', 'dark', 'none'];
  var LABEL_STYLES = ['', 'name', 'money'];

  function sanitizeCustomEntry(raw) {
    var o = {};
    if (!isObj(raw)) return o;
    if (typeof raw.font === 'string' && has(FONT_MAP, raw.font) && raw.font) o.font = raw.font;
    var ns = cleanNum(raw.numScale, 0.70, 1.35); if (ns != null) o.numScale = ns;
    var ds = cleanNum(raw.dbScale, 0.90, 2.10); if (ds != null) o.dbScale = ds;
    var gs = cleanNum(raw.g8Scale, 1.10, 2.60); if (gs != null) o.g8Scale = gs;
    var ls = cleanNum(raw.labelScale, 0.40, 1.05); if (ls != null) o.labelScale = ls;
    var hs = cleanNum(raw.headScale, 0.55, 1.35); if (hs != null) o.headScale = hs;
    var hds = cleanNum(raw.hdScale, 0.55, 1.25); if (hds != null) o.hdScale = hds;
    var fs = cleanNum(raw.footScale, 0.50, 1.20); if (fs != null) o.footScale = fs;
    if (typeof raw.numWeight === 'string' && WEIGHTS_N.indexOf(raw.numWeight) > 0) o.numWeight = raw.numWeight;
    if (typeof raw.dbWeight === 'string' && WEIGHTS_DB.indexOf(raw.dbWeight) > 0) o.dbWeight = raw.dbWeight;
    var sp = cleanNum(raw.letterSpacing, -0.03, 0.10); if (sp != null) o.letterSpacing = sp;
    if (typeof raw.align === 'string' && ALIGNS.indexOf(raw.align) > 0) o.align = raw.align;
    var ob = cleanNum(raw.outerBorder, 0, 1.5); if (ob != null) o.outerBorder = ob;
    var ib = cleanNum(raw.innerBorder, 0, 0.6); if (ib != null) o.innerBorder = ib;
    if (typeof raw.altBg === 'string' && ALT_BGS.indexOf(raw.altBg) > 0) o.altBg = raw.altBg;
    if (typeof raw.headBg === 'string' && HEAD_BGS.indexOf(raw.headBg) > 0) o.headBg = raw.headBg;
    if (typeof raw.labelStyle === 'string' && LABEL_STYLES.indexOf(raw.labelStyle) > 0) o.labelStyle = raw.labelStyle;
    return o;
  }
  var RIGHT = { '--just': 'flex-end', '--ta': 'right', '--padr': '2.4cqw' };   // canh phải số giải (chỉ áp cho Miền Nam / Miền Trung)
  function merge(a, b) { var o = {}, k; for (k in a) if (has(a, k)) o[k] = a[k]; for (k in b) if (has(b, k)) o[k] = b[k]; return o; }

  var ARIAL_ALL = { '--ff-n': ARIAL, '--ff-h': ARIAL, '--ff-l': ARIAL, '--ff-db': ARIAL, '--ff-g8': ARIAL, '--w-db': '700', '--w-g8': '700' };

  var DEFAULT_LAYOUT = 'elegant';          // Mẫu Thanh lịch: bố cục mặc định khi cấu hình cũ không còn lựa chọn hợp lệ
  var DEFAULT_TYPO = 'arial-standard';     // Arial – Tiêu chuẩn: font mặc định tương ứng nhất với bản in trước đây

  /* Danh sách đúng thứ tự hiển thị. Chỉ các preset này được xuất hiện trên giao diện. */
  var LAYOUT_PRESETS = [
    { id: 'elegant', name: 'Mẫu Thanh lịch',
      vars: { '--bw': '.15mm', '--ow': '.45mm', '--ic': '#333', '--hd-bg': '#f4f4f4', '--alt-bg': '#fafafa', '--hd-rule': '.6mm' },
      o: { head: 'center' } },
    { id: 'minimal', name: 'Mẫu Tối giản',
      vars: { '--vw': '0mm', '--hw': '.12mm', '--ow': '0mm', '--ic': '#555', '--hd-rule': '.12mm' }, o: {} },
    { id: 'frame', name: 'Mẫu Khung viền',
      vars: { '--ow': '.9mm', '--rad': '2.5mm', '--bw': '.2mm', '--hd-bg': '#efefef' }, o: {} },
    { id: 'balanced', name: 'Mẫu Cân đối',
      vars: { '--alt-bg': '#efefef', '--lab-bg': '#f6f6f6', '--bw': '.2mm' }, o: {} },
    /* Hai mẫu Thứ – ngày: bỏ hẳn ngày tháng bên phải đầu vé, hai dòng đầu vé + dòng thứ/ngày căn giữa, giải Miền Nam / Miền Trung canh phải (Miền Bắc giữ nguyên). */
    { id: 'dateBelow', name: 'Mẫu Thứ – ngày dưới tên tỉnh', vars: {}, o: { head: 'center', dateRow: 'below', rightSC: true } },
    { id: 'dateAbove', name: 'Mẫu Thứ – ngày trên tên tỉnh', vars: {}, o: { head: 'center', dateRow: 'above', rightSC: true } },
    { id: 'press', name: 'Mẫu Báo chí',
      vars: { '--vw': '0mm', '--hw': '.15mm', '--hd-rule': '.9mm', '--ft-rule': '.9mm' }, o: { head: 'center' } },
    { id: 'tiered', name: 'Mẫu Đường kẻ phân tầng', vars: { '--bw': '.15mm', '--tw': '.8mm' }, o: { tiers: true } },
    { id: 'numberFrame', name: 'Mẫu Khung số nổi bật',
      vars: { '--dbbox': '.5mm', '--g8box': '.4mm', '--dbw': 'auto', '--dbnw': 'auto', '--dbpad': '2.5cqw', '--g8w': 'auto', '--g8nw': 'auto', '--g8pad': '2cqw', '--dbrad': '1mm' }, o: {} },
    { id: 'grid', name: 'Mẫu Lưới hiện đại', vars: { '--ic': '#9a9a9a', '--bw': '.2mm', '--lab-bg': '#f0f0f0' }, o: {} },
    { id: 'contrast', name: 'Mẫu Chữ đậm tương phản',
      vars: { '--hd-bg': '#000', '--hd-ink': '#fff', '--db-bg': '#000', '--db-ink': '#fff', '--lab-bg': '#e8e8e8' }, o: {} },
    { id: 'compact', name: 'Mẫu Compact – tiết kiệm giấy',
      vars: { '--hw': '.15mm' }, o: { labw: -2, headh: 11, title: 3.3, sub: 2.5, date: 5.4 } },
    { id: 'ledger', name: 'Mẫu Số kẻ ngang',
      vars: { '--vw': '0mm', '--hw': '.3mm', '--ow': '.6mm', '--alt-bg': '#f2f2f2' }, o: {} },
    { id: 'darkLabel', name: 'Mẫu Nhãn giải nền đen', vars: { '--lab-bg': '#161616', '--lab-ink': '#fff', '--ic': '#333' }, o: {} },
    { id: 'double', name: 'Mẫu Viền đôi cao cấp',
      vars: { '--ostyle': 'double', '--ow': '1.1mm', '--bw': '.2mm', '--hd-rule': '.5mm', '--ft-rule': '.5mm' }, o: { head: 'center' } },
    /* Mẫu dựng theo ảnh vé dò của khách (vé 3 đài): đầu vé 3 dòng căn giữa chữ in hoa (tên đại lý · dòng phụ · "THỨ …, NGÀY: dd/mm/yyyy") nằm NGOÀI khung,
       khung bảng cách lề hai bên, ô góc "GIẢI", nhãn giải ghi bằng tên (Tám … Nhất, ĐB), ô giải Tư có chữ dọc "Dò lại kết quả / Công Ty sau 17h", chân vé không kẻ ngang.
       Phần CSS riêng nằm trong styles.css (.pt[data-preset="customer-reference"]). */
    { id: 'customer-reference', name: 'Mẫu In hoa căn giữa',
      vars: { '--bw': '.25mm', '--ow': '0mm', '--hd-rule': '0mm', '--ft-rule': '0mm' },
      o: { head: 'center', headDate: true, corner: 'GIẢI', labelNames: true, vert: ['Dò lại kết quả', 'Công Ty sau 17h'],
        headh: 16, title: 4.8, sub: 3.6, date: 4.4, labw: -3, hdw: 1.1, dbw: 1.3, pad: .1 } }
  ];

  var TYPO_PRESETS = [
    { id: 'bigtext', name: 'Mẫu Chữ lớn',
      vars: { '--s-n': '.96', '--s-db': '1.35', '--s-g8': '2.1', '--w-n': '600', '--w-l': '700', '--s-l': '.58' },
      o: { headh: 17, title: 4.6, sub: 3.5, date: 7.6 } },
    { id: 'times-hierarchy', name: 'Times New Roman – Giải phân cấp',
      vars: { '--ff-n': TIMES, '--ff-db': TIMES, '--ff-g8': TIMES, '--ff-l': TIMES, '--w-n': '700', '--w-db': '700', '--w-g8': '700', '--w-l': '700', '--s-n': '.95', '--n-ls': '.02em' }, o: {} },
    { id: 'arial-standard', name: 'Arial – Tiêu chuẩn', vars: ARIAL_ALL, o: {} },
    /* Số các giải thường (G7…G1) có cỡ chữ THẬT là 22px (--fs-n). Chỉ tự thu nhỏ khi cột quá hẹp để dãy số khỏi tràn (xem .pt__n trong styles.css). */
    { id: 'arial-22px', name: 'Arial – Số lớn 22 px',
      vars: merge(ARIAL_ALL, { '--fs-n': '22px', '--s-db': '1.3', '--s-g8': '2.2', '--n-ls': '.015em' }), o: {} },
    { id: 'arial-emphasis', name: 'Arial – Nhấn mạnh giải',
      vars: merge(ARIAL_ALL, { '--w-n': '600', '--w-db': '800', '--w-g8': '800', '--w-l': '700' }), o: {} }
  ];
  var LAYOUT_MAP = {}, TYPO_MAP = {};
  LAYOUT_PRESETS.forEach(function (p) { LAYOUT_MAP[p.id] = p; });
  TYPO_PRESETS.forEach(function (p) { TYPO_MAP[p.id] = p; });

  function getLayoutPreset(id) { return has(LAYOUT_MAP, id) ? LAYOUT_MAP[id] : LAYOUT_MAP[DEFAULT_LAYOUT]; }
  function getTypographyPreset(id) { return has(TYPO_MAP, id) ? TYPO_MAP[id] : TYPO_MAP[DEFAULT_TYPO]; }

  /* ---------- Chuyển cấu hình cũ (version 1) ----------
     Version 1 gộp bố cục + font trong MỘT preset cho mỗi miền × loại bản in. Mỗi ID cũ được tách thành (bố cục mới, font mới):
     - ID cũ còn là bố cục → giữ làm bố cục; ID cũ là font → giữ làm font; 'bigtext' vừa là font "Mẫu Chữ lớn" (bố cục về mặc định).
     - ID đã bị loại bỏ (noBold, rightSC, arialLarge, arialRight, loto7, central, bigNum, twoCol…) → về bố cục / font mặc định. */
  var LEGACY_LAYOUT = { 'default': 'elegant', elegant: 'elegant', minimal: 'minimal', frame: 'frame', balanced: 'balanced', dateBelow: 'dateBelow', dateAbove: 'dateAbove',
    press: 'press', tiered: 'tiered', numberFrame: 'numberFrame', grid: 'grid', contrast: 'contrast', compact: 'compact', ledger: 'ledger', darkLabel: 'darkLabel', double: 'double',
    bigtext: 'elegant' };
  var LEGACY_TYPO = { bigtext: 'bigtext', timesCss: 'times-hierarchy', arial: 'arial-standard', arial22: 'arial-22px', arialCss: 'arial-emphasis' };

  /* ---------- Cấu hình ---------- */
  function defaultConfig() {
    var agency = function () { return { line1: DEFAULT_AGENT.line1, line2: DEFAULT_AGENT.line2, line3: '', fmt1: '', fmt2: '', fmt3: '' }; };
    var layout = function () { return { fourA4: DEFAULT_LAYOUT, sixA4: DEFAULT_LAYOUT, oneA4: DEFAULT_LAYOUT }; };
    var typo = function () { return { fourA4: DEFAULT_TYPO, sixA4: DEFAULT_TYPO, oneA4: DEFAULT_TYPO }; };
    var custom = function () { return { fourA4: {}, sixA4: {}, oneA4: {} }; };
    var north = layout(); north.reversePrizeOrder = false;   // chỉ Miền Bắc có tuỳ chọn đảo thứ tự giải
    return {
      version: CONFIG_VERSION,
      agencyInfo: { south: agency(), central: agency(), north: agency() },
      printLayouts: { south: layout(), central: layout(), north: north },
      typography: { south: typo(), central: typo(), north: typo() },
      stationOrder: { south: {}, central: {}, north: {} },
      customStyle: { south: custom(), central: custom(), north: custom() },
      customCss: { fourA4: '', sixA4: '', oneA4: '' }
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
    var legacy = raw.version !== CONFIG_VERSION;   // dữ liệu version 1 (hoặc thiếu version) được chuyển sang cấu trúc mới

    REGIONS.forEach(function (R) {
      var a = isObj(raw.agencyInfo) && isObj(raw.agencyInfo[R.key]) ? raw.agencyInfo[R.key] : null;
      if (a) ['line1', 'line2', 'line3'].forEach(function (k, n) {
        if (typeof a[k] === 'string') out.agencyInfo[R.key][k] = cleanLine(a[k]);
        else if (has(a, k)) issues.push('Bỏ qua ' + k + ' của ' + R.short + ' vì sai kiểu dữ liệu.');
        var f = 'fmt' + (n + 1);
        if (has(a, f)) {
          if (typeof a[f] === 'string' && FMTS.indexOf(a[f]) >= 0) out.agencyInfo[R.key][f] = a[f];
          else issues.push('Bỏ qua kiểu chữ ' + f + ' của ' + R.short + ' vì không hợp lệ.');
        }
      });

      var L = isObj(raw.printLayouts) && isObj(raw.printLayouts[R.key]) ? raw.printLayouts[R.key] : null;
      if (L) {
        SIZES.forEach(function (S) {
          if (!has(L, S.key)) return;
          var id = L[S.key];
          if (legacy) {   // version 1: tách preset cũ thành bố cục + font
            var okId = typeof id === 'string';
            var lid = okId && has(LEGACY_LAYOUT, id) ? LEGACY_LAYOUT[id] : null, tid = okId && has(LEGACY_TYPO, id) ? LEGACY_TYPO[id] : null;
            if (lid) out.printLayouts[R.key][S.key] = lid;
            if (tid) out.typography[R.key][S.key] = tid;
            if (!lid && !tid && id !== 'default') issues.push('Mẫu cũ của ' + R.short + ' · ' + S.label + ' không còn được dùng, đã chuyển về mẫu mặc định.');
          } else if (typeof id === 'string' && has(LAYOUT_MAP, id)) out.printLayouts[R.key][S.key] = id;
          else issues.push('Bố cục của ' + R.short + ' · ' + S.label + ' không hợp lệ, dùng ' + LAYOUT_MAP[DEFAULT_LAYOUT].name + '.');
        });
        if (R.code === 'MB' && L.reversePrizeOrder === true) out.printLayouts[R.key].reversePrizeOrder = true;
      }

      var T = !legacy && isObj(raw.typography) && isObj(raw.typography[R.key]) ? raw.typography[R.key] : null;
      if (T) SIZES.forEach(function (S) {
        if (!has(T, S.key)) return;
        var tid2 = T[S.key];
        if (typeof tid2 === 'string' && has(TYPO_MAP, tid2)) out.typography[R.key][S.key] = tid2;
        else issues.push('Font & cỡ chữ của ' + R.short + ' · ' + S.label + ' không hợp lệ, dùng ' + TYPO_MAP[DEFAULT_TYPO].name + '.');
      });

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

      var CS = isObj(raw.customStyle) && isObj(raw.customStyle[R.key]) ? raw.customStyle[R.key] : null;
      if (CS) SIZES.forEach(function (S) {
        if (has(CS, S.key)) out.customStyle[R.key][S.key] = sanitizeCustomEntry(CS[S.key]);
      });
    });

    if (isObj(raw.customCss)) {
      SIZES.forEach(function (S) {
        if (typeof raw.customCss[S.key] === 'string') out.customCss[S.key] = sanitizeCss(raw.customCss[S.key]);
      });
    }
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
    if (data.version > CONFIG_VERSION) return { ok: false, error: 'Liên kết được tạo bởi phiên bản mới hơn, trang này chưa hỗ trợ.' };
    if (data.version < 1) return { ok: false, error: 'Phiên bản cấu hình không hợp lệ.' };   // version 1 vẫn đọc được: sanitizeConfig tự chuyển sang cấu trúc mới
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

  /* Điểm resolve DUY NHẤT cho Preview và bản in thật: ghép độc lập bố cục + font + thông tin đại lý của một miền × loại bản in.
     `preset` giữ lại như bí danh của `layout` cho mã cũ. */
  function resolveSettings(config, regionCode, perPage) {
    var R = regionByCode(regionCode) || regionByCode('MN'), S = sizeByN(perPage) || SIZES[0];
    var cfg = config || defaultConfig();
    var lines = (cfg.agencyInfo && cfg.agencyInfo[R.key]) || { line1: '', line2: '', line3: '' };
    var L = (cfg.printLayouts && cfg.printLayouts[R.key]) || {};
    var T = (cfg.typography && cfg.typography[R.key]) || {};
    var C = (cfg.customStyle && cfg.customStyle[R.key] && cfg.customStyle[R.key][S.key]) || {};
    var css = (cfg.customCss && typeof cfg.customCss[S.key] === 'string') ? cfg.customCss[S.key] : '';
    var layout = getLayoutPreset(L[S.key]), typography = getTypographyPreset(T[S.key]);
    return { region: R, size: S, lines: lines, layout: layout, typography: typography, preset: layout, custom: C, customCss: css, reverse: R.code === 'MB' && L.reversePrizeOrder === true };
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
  var LABEL_NAME = { DB: 'ĐB', G1: 'Nhất', G2: 'Nhì', G3: 'Ba', G4: 'Tư', G5: 'Năm', G6: 'Sáu', G7: 'Bảy', G8: 'Tám' };   // nhãn giải của mẫu theo ảnh khách
  var TIER = { DB: 3, G1: 2, G2: 2, G3: 1, G4: 1, G5: 0, G6: 0, G7: 0, G8: 0 };
  var ORDER_MULTI = ['G8', 'G7', 'G6', 'G5', 'G4', 'G3', 'G2', 'G1', 'DB'];
  var LABW = { 1: 15, 2: 14, 3: 12, 4: 11 };   // bề rộng cột nhãn (cqw) theo số đài
  var FOOT_W = 1.15;                           // chiều cao chân vé (đơn vị: một dòng số)
  var HEAD_MIN = .85;                          // dòng 1 / dòng 2 đầu vé chỉ co tới 85% cỡ gốc; còn dài hơn thì xuống dòng (đầu vé cao thêm)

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
     ctx: {lines:{line1,line2,line3}, layout, typography, reverse, sourceLine}  (lấy từ resolveSettings; `preset` = bí danh của `layout`) */
  function buildTicket(d, ctx) {
    var LP = ctx.layout || ctx.preset || LAYOUT_MAP[DEFAULT_LAYOUT], TP = ctx.typography || TYPO_MAP[DEFAULT_TYPO];
    var o = merge(TP.o || {}, LP.o || {});   // bố cục thắng khi cả hai cùng đặt một tuỳ chọn cấu trúc
    var lines = ctx.lines || { line1: '', line2: '', line3: '' };
    var two = !!(o.twoCol && d.region === 'MB' && !d.multi);
    var t = el('div', 'pt bangkqxs' + (two ? ' pt--two' : ''));
    t.setAttribute('data-region', d.region);
    var dateMode = o.dateRow === 'above' || o.dateRow === 'below';
    t.setAttribute('data-preset', LP.id);
    t.setAttribute('data-typo', TP.id);
    t.setAttribute('data-head', o.head || 'classic');
    Object.keys(TP.vars || {}).forEach(function (k) { t.style.setProperty(k, TP.vars[k]); });   // font & cỡ chữ
    Object.keys(LP.vars || {}).forEach(function (k) { t.style.setProperty(k, LP.vars[k]); });   // bố cục (hai tập biến không trùng nhau)
    if (o.rightSC && d.region !== 'MB') Object.keys(RIGHT).forEach(function (k) { t.style.setProperty(k, RIGHT[k]); });   // canh phải giải: chỉ Miền Nam / Miền Trung

    /* Tinh chỉnh VIP từ đại lý (đè lên biến CSS của preset nhưng giữ nguyên cơ chế tự co chống tràn) */
    var C = ctx.custom || {};
    if (C.font && FONT_MAP[C.font] && FONT_MAP[C.font].css) {
      var ff = FONT_MAP[C.font].css;
      ['--ff-n', '--ff-h', '--ff-l', '--ff-db', '--ff-g8'].forEach(function (v) { t.style.setProperty(v, ff); });
    }
    if (C.numScale != null) { t.style.removeProperty('--fs-n'); t.style.setProperty('--s-n', String(C.numScale)); }
    if (C.dbScale != null) t.style.setProperty('--s-db', String(C.dbScale));
    if (C.g8Scale != null) t.style.setProperty('--s-g8', String(C.g8Scale));
    if (C.labelScale != null) t.style.setProperty('--s-l', String(C.labelScale));
    if (C.hdScale != null) t.style.setProperty('--s-hd', String(C.hdScale));
    if (C.footScale != null) t.style.setProperty('--s-foot', String(C.footScale));
    if (C.numWeight) t.style.setProperty('--w-n', C.numWeight);
    if (C.dbWeight) { t.style.setProperty('--w-db', C.dbWeight); t.style.setProperty('--w-g8', C.dbWeight); }
    if (C.letterSpacing != null) { t.style.setProperty('--n-ls', C.letterSpacing + 'em'); t.style.setProperty('--n-ls-n', String(Math.max(0, C.letterSpacing))); }
    if (C.align === 'left') { t.style.setProperty('--just', 'flex-start'); t.style.setProperty('--ta', 'left'); t.style.setProperty('--padr', '0cqw'); }
    else if (C.align === 'center') { t.style.setProperty('--just', 'center'); t.style.setProperty('--ta', 'center'); t.style.setProperty('--padr', '0cqw'); }
    else if (C.align === 'right') { t.style.setProperty('--just', 'flex-end'); t.style.setProperty('--ta', 'right'); t.style.setProperty('--padr', '2.4cqw'); }
    if (C.outerBorder != null) t.style.setProperty('--ow', C.outerBorder + 'mm');
    if (C.innerBorder != null) { t.style.setProperty('--bw', C.innerBorder + 'mm'); t.style.setProperty('--hw', C.innerBorder + 'mm'); t.style.setProperty('--vw', C.innerBorder + 'mm'); }
    if (C.altBg === 'none') t.style.setProperty('--alt-bg', '#ffffff');
    else if (C.altBg === 'light') t.style.setProperty('--alt-bg', '#f7f7f7');
    else if (C.altBg === 'medium') t.style.setProperty('--alt-bg', '#eaeaea');
    if (C.headBg === 'none') { t.style.setProperty('--hd-bg', '#ffffff'); t.style.setProperty('--hd-ink', '#000000'); }
    else if (C.headBg === 'light') { t.style.setProperty('--hd-bg', '#efefef'); t.style.setProperty('--hd-ink', '#000000'); }
    else if (C.headBg === 'dark') { t.style.setProperty('--hd-bg', '#141414'); t.style.setProperty('--hd-ink', '#ffffff'); }

    var cols = d.stations.length;
    t.setAttribute('data-cols', String(cols));
    t.style.setProperty('--cols', cols);
    t.style.setProperty('--labw', (LABW[cols] || 10) + (o.labw || 0));
    var headScale = C.headScale != null ? C.headScale : 1;
    var HEADH = (o.headh || 19) * headScale;   // chiều cao đầu vé gốc (cqw); co giãn theo C.headScale để không quá to
    t.style.setProperty('--fs-date', ((o.date || 7.2) * headScale).toFixed(2) + 'cqw');

    /* Đầu vé: dòng 1 (tên đại lý) + dòng 2 (nội dung tuỳ chọn) bên trái, ngày bên phải.
       Mẫu Thứ – ngày (dateRow) và mẫu theo ảnh khách (headDate) KHÔNG có khối ngày bên phải: ngày nằm ở hàng thứ/ngày hoặc dòng thứ 3 căn giữa.
       Cỡ chữ theo chiều cao đầu vé (và o.title / o.sub nếu preset đặt). KHÔNG thu nhỏ theo độ dài chữ —
       chữ dài bị cắt bởi overflow:hidden để dòng vẫn to, kéo sát hai biên. */
    var hideRight = dateMode || !!o.headDate;
    var nHeadLines = o.headDate ? 3 : 2;                         // headDate = thêm dòng "THỨ …, NGÀY: …"
    var hMax = Math.max(2.8, (HEADH - .5) / nHeadLines); // cỡ gốc: lấy hết chiều cao đầu vé chia đều cho số dòng (line-height 1)
    var head = el('div', 'pt__head'), left = el('div', 'pt__head-l');
    var t1 = String(lines.line1 || ''), t2 = String(lines.line2 || '');
    /* Nội dung giữ nguyên đúng như người dùng nhập, KHÔNG ép hoa/thường: muốn in hoa thì tự gõ hoa. Đo độ rộng theo đúng chữ đã nhập. */
    var m1 = t1, m2 = t2;
    /* Dòng 1 / dòng 2 / dòng thứ-ngày: co theo bề rộng tới tối đa 85% cỡ gốc; còn dài hơn thì XUỐNG DÒNG.
       Đầu vé cao thêm đúng bằng phần chữ cần, rồi toàn bộ vé (--u) được tính lại, nên các hàng giải không bị ép hay tràn. */
    var headAvail = hideRight ? 97 : 80;
    function headFit(measure, base) {
      var w = 0;
      for (var i = 0; i < measure.length; i++) {
        var ch = measure.charAt(i);
        if (ch === ' ') w += .3;
        else if (ch === ch.toUpperCase() && ch !== ch.toLowerCase()) w += .75;
        else w += .6;
      }
      var fs = Math.max(base * HEAD_MIN, Math.min(base, headAvail / Math.max(w, 1)));
      var n = Math.max(1, Math.ceil(w * fs / headAvail - 1e-9));
      return { fs: fs, n: n, h: n * fs };
    }
    var hd = o.headDate ? (d.weekdayLong || d.weekday) + ', NGÀY: ' + d.dd + '/' + d.mm + '/' + d.yyyy : null;
    /* Đầu vé cao thêm đúng bằng phần chữ xuống dòng. Chữ KHÔNG bị co dưới HEAD_MIN (85%); chiều cao đầu vé
       được đặt TRƯỚC khi tính --u, nên toàn bộ khu vực giải tự co lại tương ứng và không hàng nào bị tràn. */
    var titleR = headFit(m1, hMax), subR = headFit(m2, hMax * .95), dateR = hd ? headFit(hd, hMax * .95) : null;
    var needH = titleR.h + subR.h + (dateR ? dateR.h : 0) + .5;   // .5 = đệm + viền dưới đầu vé
    HEADH = Math.max(HEADH, needH);
    t.style.setProperty('--headh', HEADH.toFixed(2) + 'cqw');
    var titleEl = applyFmt(el('div', 'pt__title', t1), cleanFmt(lines.fmt1));
    titleEl.style.fontSize = titleR.fs.toFixed(2) + 'cqw';
    var subEl = applyFmt(el('div', 'pt__sub', t2), cleanFmt(lines.fmt2));
    subEl.style.fontSize = subR.fs.toFixed(2) + 'cqw';
    left.appendChild(titleEl); left.appendChild(subEl);
    if (o.headDate) {
      var hdEl = el('div', 'pt__sub pt__hdate', hd);
      hdEl.style.fontSize = dateR.fs.toFixed(2) + 'cqw';
      left.appendChild(hdEl);
    }
    head.appendChild(left);
    if (!hideRight) {
      var right = el('div', 'pt__head-r');
      right.appendChild(el('div', 'pt__date', d.dd + '/' + d.mm));
      right.appendChild(el('div', 'pt__year', d.yyyy));
      head.appendChild(right);
    }
    t.appendChild(head);

    /* Hàng dữ liệu */
    var rows = d.rows.slice();
    if (ctx.reverse && d.region === 'MB') rows.reverse();      // đảo thật thứ tự hàng: G7 → ĐB
    var span = 3, dgdb = 1, dg8 = 1;
    /* Hàng giải 8 và giải Đặc Biệt cao tỷ lệ theo cỡ chữ đang chọn (--s-g8 / --s-db) để khi kéo to lên các hàng khác tự co đều, không bị tràn ô. */
    var sDb = (C.dbScale != null ? C.dbScale : parseFloat(TP.vars && TP.vars['--s-db'])) || 1.35;
    var dbLine = Math.max(1.35, sDb * 1.08);
    var sG8 = (C.g8Scale != null ? C.g8Scale : parseFloat(TP.vars && TP.vars['--s-g8'])) || 1.5;
    var g8Line = Math.max(1.35, sG8 * 1.08);
    var rowInfo = rows.map(function (r, ri) {
      var isDb = r.code === 'DB', isG8 = r.code === 'G8';
      var cnt = r.cells.reduce(function (m, c) { return Math.max(m, c.length); }, 0);
      var len = r.cells.reduce(function (m, c) { return Math.max(m, maxLen(c)); }, 0);
      var per = (isDb || isG8) ? 1 : (two ? perLineTwo(len, cnt) : perLine(d.region, cnt));
      var w;
      if (isDb) { w = cnt <= 1 ? (o.dbw ? Math.max(o.dbw, dbLine) : dbLine) : cnt * dbLine + .2; dgdb = Math.max(dgdb, len); }
      else if (isG8) { w = cnt <= 1 ? (o.g8w || g8Line) : cnt * g8Line + .15; dg8 = Math.max(dg8, len); }
      else {
        w = Math.max(1, Math.ceil(cnt / per)) + (o.pad == null ? .04 : o.pad);
        span = Math.max(span, per * (len * .6 + (per > 1 ? .8 : 0)));
      }
      var nextTier = ri + 1 < rows.length ? TIER[rows[ri + 1].code] : -1;
      return { r: r, ri: ri, isDb: isDb, isG8: isG8, per: per, w: w, tierEnd: o.tiers && ri + 1 < rows.length && TIER[r.code] !== nextTier };
    });

    function makeRow(info, lastCol) {   // trả về mảng ô: nhãn + ô số của từng đài
      var r = info.r, alt = info.ri % 2 === 1 ? ' is-alt' : '', tier = info.tierEnd ? ' is-tier' : '';
      var big = info.isDb ? ' pt__val--db' : (info.isG8 ? ' pt__val--g8' : '');
      var useNames = C.labelStyle === 'name';
      var cells = [];
      var lab = el('div', 'pt__c pt__lab' + alt + tier);
      lab.appendChild(el('span', 'pt__lab-t', useNames ? (LABEL_NAME[r.code] || r.code) : prizeLabel(r.code)));
      if (d.multi && r.code === 'G4') {    // chữ dọc "Đổi số trúng tận nơi" + số điện thoại (nếu có trong thông tin đại lý)
        lab.classList.add('pt__lab--tall');
        var v = el('div', 'pt__vert');
        if (o.vert) o.vert.forEach(function (tx) { v.appendChild(el('span', null, tx)); });   // chữ dọc cố định của mẫu theo ảnh khách
        else {
          v.appendChild(el('span', null, 'Đổi số trúng tận nơi'));
          var ph = findPhone(lines.line2) || findPhone(lines.line1);
          if (ph) v.appendChild(el('span', null, ph));
        }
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
      function dateRow() { g.appendChild(el('div', 'pt__c pt__dr is-last', dateText())); weights.push(.95); }
      if (o.dateRow === 'above') dateRow();
      headerCells(o.corner || (dateMode ? '' : d.weekday), true).forEach(function (c) { g.appendChild(c); });
      weights.push(o.hdw || 1.35);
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
    var footText = String(lines.line3 || '') ? lines.line3 : (ctx.sourceLine || '');
    var foot = applyFmt(el('div', 'pt__foot', footText), cleanFmt(lines.fmt3));
    foot.style.setProperty('--foot-fs', fitFs(footText, 4.6, 94).toFixed(2) + 'cqw');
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
      cell.appendChild(buildTicket(data, { lines: S.lines, layout: S.layout, typography: S.typography, custom: S.custom, reverse: S.reverse, sourceLine: sourceLine() }));
      sheet.appendChild(cell);
    }
    if (S.customCss && S.customCss.trim()) {
      var scoped = scopeCss(S.customCss, '.print-sheet[data-per="' + perPage + '"]');
      if (scoped) sheet.appendChild(el('style', 'pt-custom-css', scoped));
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
    REGIONS: REGIONS, SIZES: SIZES, WEEKDAYS: WEEKDAYS, LAYOUT_PRESETS: LAYOUT_PRESETS, TYPO_PRESETS: TYPO_PRESETS, DEFAULT_LAYOUT: DEFAULT_LAYOUT, DEFAULT_TYPO: DEFAULT_TYPO, LAYOUT_GRID: LAYOUT_GRID,
    FONT_FAMILIES: FONT_FAMILIES, CSS_TEMPLATES: CSS_TEMPLATES, sanitizeCss: sanitizeCss, scopeCss: scopeCss,
    DEFAULT_SCHEDULE: DEFAULT_SCHEDULE, setSchedule: setSchedule, getSchedule: getSchedule,
    regionByCode: regionByCode, regionByKey: regionByKey, sizeByN: sizeByN, weekdayByKey: weekdayByKey, weekdayKeyOf: weekdayKeyOf,
    getLayoutPreset: getLayoutPreset, getTypographyPreset: getTypographyPreset,
    defaultConfig: defaultConfig, cloneConfig: cloneConfig, sanitizeConfig: sanitizeConfig, loadConfig: loadConfig, saveConfig: saveConfig,
    encodeConfig: encodeConfig, decodeConfig: decodeConfig, parseShareHash: parseShareHash,
    permutations: permutations, permLabel: permLabel, scheduleFor: scheduleFor,
    FMTS: FMTS, cleanFmt: cleanFmt, cleanLine: cleanLine, stationKey: stationKey, fold: fold, findPhone: findPhone,
    orderStations: orderStations, resolveSettings: resolveSettings, prepareData: prepareData,
    buildTicket: buildTicket, buildSheet: buildSheet, printSheetNode: printSheetNode, warmFonts: warmFonts, sampleData: sampleData, sourceLine: sourceLine,
    MAX_LINE: MAX_LINE
  };
});