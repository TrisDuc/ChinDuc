/* Xổ Số Chín Đức — in vé dò.
   Bấm "In vé dò" trên một thẻ kết quả -> popup chọn In 4 / 6 / 1 bảng trên mỗi tờ A4 -> in.
   Bản in được dựng từ chính bảng kết quả đang có trong trang (luôn in đủ số, không bị ảnh hưởng bởi
   nút "2 số cuối / 3 số cuối"), đặt trong .print-sheet (ẩn trên màn hình, chỉ hiện khi in).
   Dòng trên cùng (tên đại lý, dòng phụ, số điện thoại) do người dùng tự nhập trong popup và lưu localStorage,
   không cần đăng nhập. Dòng cuối cùng luôn là nguồn website, không cho sửa. */
(function () {
  'use strict';

  /* ---------- Nội dung cố định trên bản in (sửa tại đây) ---------- */
  /* Hiện sẵn ở lần in đầu tiên; mỗi người dùng tự đổi trong popup (lưu trên trình duyệt của họ) */
  var DEFAULT_AGENT = { name: 'Đại lý vé số Chín Đức', phone: '0916798177' };
  var AGENT_KEY = 'xscd.print.agent';
  var SITE_NAME = 'Xổ Số Chín Đức';   // chỉ dùng khi không đọc được tên miền (mở file trực tiếp)
  var STORE_KEY = 'xscd.print.perPage';
  var DEFAULT_PER_PAGE = 4;

  /* Số bảng trên mỗi tờ A4 -> số cột × số hàng */
  var LAYOUTS = { 4: { cols: 2, rows: 2 }, 6: { cols: 3, rows: 2 }, 1: { cols: 1, rows: 1 } };
  var ORDER = [4, 6, 1];            // thứ tự hiện trong popup, như mẫu

  var $ = function (s, r) { return (r || document).querySelector(s); };
  var $$ = function (s, r) { return Array.prototype.slice.call((r || document).querySelectorAll(s)); };
  var el = function (tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = String(text).normalize('NFC');   // dấu tiếng Việt luôn ở dạng dựng sẵn
    return n;
  };

  var WEEKDAY_SHORT = {
    'thứ hai': 'T.Hai', 'thứ ba': 'T.Ba', 'thứ tư': 'T.Tư', 'thứ năm': 'T.Năm',
    'thứ sáu': 'T.Sáu', 'thứ bảy': 'T.Bảy', 'chủ nhật': 'C.Nhật'
  };

  /* Đối chiếu từ giải thành số tiền trúng theo giải */
  var PRIZE_CONFIG = [
    { code: 'DB', label: '2Tỷ', order: 0 },
    { code: 'G1', label: '30TR', order: 1 },
    { code: 'G2', label: '15TR', order: 2 },
    { code: 'G3', label: '10TR', order: 3 },
    { code: 'G4', label: '3TR', order: 4 },
    { code: 'G5', label: '1TR', order: 5 },
    { code: 'G6', label: '400N', order: 6 },
    { code: 'G7', label: '200N', order: 7 },
    { code: 'G8', label: '100N', order: 8 }
  ];

  /* ---------- Đọc dữ liệu từ thẻ kết quả ---------- */
  function numbersOf(cell) {
    return $$('.n', cell).map(function (n) { return n.getAttribute('data-n') || n.textContent.trim(); });
  }

  function readCard(card) {
    var table = $('table.rt', card);
    var sub = $('.rcard__sub', card);
    if (!table || !sub) return null;

    var m = /(\d{1,2})\/(\d{1,2})\/(\d{4})/.exec(sub.textContent);
    if (!m) return null;
    var weekday = sub.textContent.split(',')[0].trim().toLowerCase();

    var region = card.getAttribute('data-region');
    var multi = !!$('thead th[data-col]', table);
    var stations, rows;

    if (multi) {
      stations = $$('thead th[data-col]', table).map(function (th) {
        var code = ($('.st-code', th) || {}).textContent || '';
        var parts = code.split('·');              // "XSBTR · K43-T10" -> mã vé nằm sau dấu ·
        return {
          name: (($('.st-name', th) || {}).textContent || '').trim(),
          ticket: parts.length > 1 ? parts[1].trim() : ''
        };
      });
      rows = $$('tbody tr[data-prize]', table).map(function (tr) {
        return { code: tr.getAttribute('data-prize'), cells: $$('td[data-col]', tr).map(numbersOf) };
      });
    } else {
      var issuer = /Đài\s+([^·]+)/.exec(sub.textContent);
      var series = $$('.series__list li', card).map(function (li) { return li.textContent.trim(); });
      stations = [{ name: issuer ? issuer[1].trim() : (card.getAttribute('data-name') || 'Miền Bắc'), ticket: series.join('  ') }];
      rows = $$('tbody tr[data-prize]', table).map(function (tr) {
        return { code: tr.getAttribute('data-prize'), cells: [numbersOf($('td', tr))] };
      });
    }

    /* Miền Trung/Nam in từ giải 8 xuống đặc biệt (như vé giấy); miền Bắc giữ nguyên thứ tự: đặc biệt trước.
       Sắp theo thứ tự cố định, không phụ thuộc thứ tự hàng đang hiển thị trên trang. */
    if (multi) {
      var ORDER_MULTI = ['G8', 'G7', 'G6', 'G5', 'G4', 'G3', 'G2', 'G1', 'DB'];
      rows.sort(function (a, b) { return ORDER_MULTI.indexOf(a.code) - ORDER_MULTI.indexOf(b.code); });
    }

    return {
      region: region,
      name: card.getAttribute('data-name') || '',
      weekday: WEEKDAY_SHORT[weekday] || '',
      dd: ('0' + m[1]).slice(-2), mm: ('0' + m[2]).slice(-2), yyyy: m[3],
      multi: multi, stations: stations, rows: rows
    };
  }

  /* ---------- Thông tin đại lý (localStorage) ---------- */
  function cleanText(v, max) {
    return String(v || '').replace(/\s+/g, ' ').trim().slice(0, max);
  }

  function cleanAgent(a) {
    a = a || {};

    return {
      name: cleanText(a.name, 30),
      phone: String(a.phone || '').trim()
    };
  }

  function loadAgent() {
    try {
      var raw = window.localStorage.getItem(AGENT_KEY);
      if (raw !== null) return cleanAgent(JSON.parse(raw));   // đã lưu (kể cả để trống) thì dùng đúng như vậy
    } catch (e) { /* bỏ qua: bị chặn lưu trữ hoặc dữ liệu hỏng */ }
    return cleanAgent(DEFAULT_AGENT);
  }

  function saveAgent(a) {
    try { window.localStorage.setItem(AGENT_KEY, JSON.stringify(cleanAgent(a))); } catch (e) { /* bỏ qua */ }
  }

  /* Dòng cuối: nguồn website (chữ thường, không phải liên kết) */
  function sourceLine() {
    return 'Xem trực tiếp tại: vesochinduc.com';
  }

  /* Co cỡ chữ (đơn vị cqw) cho vừa bề rộng dòng, vì tên/dòng phụ do người dùng nhập có thể dài */
  function fitFs(text, maxFs, availCqw) {
    var w = 0;
    for (var i = 0; i < text.length; i++) {
      var ch = text.charAt(i);
      if (ch === ' ') w += .3;
      else if (ch === ch.toUpperCase() && ch !== ch.toLowerCase()) w += .75;   // chữ hoa
      else w += .6;                                                           // chữ thường, số
    }
    return Math.min(maxFs, availCqw / Math.max(w, 1));
  }

  /* ---------- Dựng một bảng kết quả (vé) ---------- */
  function prizeLabel(code) {
    var prize = PRIZE_CONFIG.find(function (item) {
      return item.code === code;
    });

    return prize ? prize.label : code;
  }

  /* Bề rộng cột nhãn (đơn vị cqw) theo số đài; số số trên mỗi dòng của một hàng (chỉ miền Bắc mới xếp nhiều số/dòng) */
  var LABW = { 1: 15, 2: 14, 3: 12, 4: 11 };
  function perLine(region, n) { return region === 'MB' ? (n <= 4 ? Math.max(n, 1) : 3) : 1; }
  function maxLen(list) { return list.reduce(function (m, x) { return Math.max(m, String(x).length); }, 0); }
  function clamp(v, lo, hi) { return Math.max(lo, Math.min(hi, v)); }
  var FOOT_W = 1.15;   // chiều cao chân vé (đơn vị: một dòng số)

  function buildTicket(d) {
    var t = el('div', 'pt');
    t.setAttribute('data-region', d.region);
    var cols = d.stations.length;
    t.style.setProperty('--cols', cols);
    t.style.setProperty('--labw', LABW[cols] || 10);

    var head = el('div', 'pt__head');
    var left = el('div', 'pt__head-l');
    var ag = d.agent || { name: '', phone: '' };

    /* Hàng 1: tên đại lý; Hàng 2: số điện thoại. Luôn một dòng, co cỡ chữ theo bề rộng khả dụng (cột ngày bên phải chiếm ~30cqw). */
    var titleEl = el('div', 'pt__title', ag.name);
    titleEl.style.fontSize = fitFs(ag.name, 3.9, 64).toFixed(2) + 'cqw';
    titleEl.style.whiteSpace = 'nowrap';
    titleEl.style.overflow = 'hidden';

    var subEl = el('div', 'pt__sub', ag.phone);
    subEl.style.fontSize = fitFs(ag.phone, 3, 64).toFixed(2) + 'cqw';
    subEl.style.whiteSpace = 'nowrap';
    subEl.style.overflow = 'hidden';

    left.appendChild(titleEl);
    left.appendChild(subEl);
    var right = el('div', 'pt__head-r');
    right.appendChild(el('div', 'pt__date', d.dd + '/' + d.mm));
    right.appendChild(el('div', 'pt__year', d.yyyy));
    head.appendChild(left); head.appendChild(right);
    t.appendChild(head);

    var g = el('div', 'pt__grid');

    /* Hàng 1: chỉ thứ + tên đài (bỏ hàng ngày + mã vé) */
    g.appendChild(el('div', 'pt__c pt__lab pt__hd is-alt', d.weekday));
    d.stations.forEach(function (s, i) {
      g.appendChild(el('div', 'pt__c pt__hd is-alt' + (i === d.stations.length - 1 ? ' is-last' : ''), s.name));
    });

    /* Trọng số chiều cao từng hàng (1 = một dòng số) và độ rộng chuỗi số dài nhất, để CSS co chữ vừa cột và vừa chiều cao. */
    var weights = [1.35];   // chỉ còn 1 hàng header (thứ + đài)
    var span = 3, dgdb = 1, dg8 = 1;

    d.rows.forEach(function (r, ri) {
      var alt = ri % 2 === 1 ? ' is-alt' : '';
      var isDb = r.code === 'DB', isG8 = r.code === 'G8';
      var big = isDb ? ' pt__val--db' : (isG8 ? ' pt__val--g8' : '');
      var cnt = r.cells.reduce(function (m, c) { return Math.max(m, c.length); }, 0);
      var len = r.cells.reduce(function (m, c) { return Math.max(m, maxLen(c)); }, 0);
      var per = (isDb || isG8) ? 1 : perLine(d.region, cnt);

      if (isDb) { weights.push(cnt <= 1 ? 1.6 : cnt * 1.3 + .3); dgdb = Math.max(dgdb, len); }
      else if (isG8) { weights.push(cnt <= 1 ? 2 : cnt * 1.8 + .2); dg8 = Math.max(dg8, len); }
      else {
        weights.push(Math.max(1, Math.ceil(cnt / per)) + .2);
        span = Math.max(span, per * (len * .6 + (per > 1 ? .8 : 0)));
      }

      var lab = el('div', 'pt__c pt__lab' + alt);
      lab.appendChild(el('span', 'pt__lab-t', prizeLabel(r.code)));
      if (d.multi && r.code === 'G4') {                  // dòng chữ dọc \"Đổi số trúng tận nơi\" + số điện thoại
        lab.classList.add('pt__lab--tall');
        var v = el('div', 'pt__vert');
        v.appendChild(el('span', null, 'Đổi số trúng tận nơi'));
        if (ag.phone) v.appendChild(el('span', null, ag.phone));
        lab.appendChild(v);
      }
      g.appendChild(lab);

      r.cells.forEach(function (nums, i) {
        var c = el('div', 'pt__c pt__val' + big + alt + (i === r.cells.length - 1 ? ' is-last' : ''));
        var box = el('div', 'pt__nums');
        box.style.setProperty('--per', per);
        nums.forEach(function (n) { box.appendChild(el('span', 'pt__n', n)); });
        c.appendChild(box);
        g.appendChild(c);
      });
    });

    g.style.gridTemplateRows = weights.map(function (w) { return 'minmax(0,' + w.toFixed(2) + 'fr)'; }).join(' ');
    var total = weights.reduce(function (a, b) { return a + b; }, 0) + FOOT_W;
    t.style.setProperty('--W', total.toFixed(2));
    t.style.setProperty('--span', span.toFixed(2));
    t.style.setProperty('--dgdb', dgdb);
    t.style.setProperty('--dg8', dg8);
    t.style.setProperty('--nm', clamp(maxLen(d.stations.map(function (s) { return s.name; })), 6, 11));
    t.style.setProperty('--nc', clamp(maxLen(d.stations.map(function (s) { return s.ticket; })), 5, d.multi ? 12 : 44));
    t.appendChild(g);

    t.appendChild(el('div', 'pt__foot', sourceLine()));
    return t;
  }

  /* ---------- In ---------- */
  function warmFonts() {
    try {
      if (document.fonts && document.fonts.load) return document.fonts.load('900 1em "Chin Duc Display"', '0123456789').catch(function () {});
    } catch (e) { /* bỏ qua */ }
    return Promise.resolve();
  }

  function printCard(card, perPage) {
    var data = readCard(card);
    var L = LAYOUTS[perPage];
    if (!data || !L) return;
    data.agent = loadAgent();

    var sheet = el('div', 'print-sheet');
    sheet.setAttribute('data-per', String(perPage));
    sheet.style.setProperty('--pc', L.cols);
    sheet.style.setProperty('--pr', L.rows);
    for (var i = 0; i < perPage; i++) {
      var cell = el('div', 'print-sheet__cell');
      cell.appendChild(buildTicket(data));
      sheet.appendChild(cell);
    }

    /* @page chỉ được thêm khi đang in vé dò để không ảnh hưởng việc in trang bình thường. */
    var page = el('style', null, '@page { size: A4 portrait; margin: 0; }');   // lề 8mm do .print-sheet đảm nhận (tắt đầu/chân trang của trình duyệt)
    page.id = 'print-page-style';
    document.head.appendChild(page);
    document.body.appendChild(sheet);
    document.body.classList.add('is-printing');

    var done = false;
    function cleanup() {
      if (done) return;
      done = true;
      window.removeEventListener('afterprint', cleanup);
      document.body.classList.remove('is-printing');
      if (sheet.parentNode) sheet.parentNode.removeChild(sheet);
      if (page.parentNode) page.parentNode.removeChild(page);
    }
    window.addEventListener('afterprint', cleanup);
    /* Chờ font số Giải 8 tải xong (tối đa 1,5 giây) rồi mới in, để không in nhầm bằng font dự phòng. */
    Promise.race([warmFonts(), new Promise(function (res) { setTimeout(res, 1500); })]).then(function () {
      setTimeout(function () { window.print(); }, 80);   // chờ popup đóng và bố cục ổn định
    });
  }

  /* ---------- Popup chọn kiểu in ---------- */
  function thumb(n) {
    var L = LAYOUTS[n], W = 60, H = 84, pad = 4;
    var cw = (W - pad * 2) / L.cols, ch = (H - pad * 2) / L.rows;
    var fs = n === 1 ? 34 : (n === 4 ? 16 : 13);
    var s = '<svg viewBox="0 0 ' + W + ' ' + H + '" width="60" height="84" aria-hidden="true">' +
        '<rect x=".5" y=".5" width="' + (W - 1) + '" height="' + (H - 1) + '" fill="#fff" stroke="currentColor"/>';
    var k = 0;
    for (var r = 0; r < L.rows; r++) {
      for (var c = 0; c < L.cols; c++) {
        k++;
        var x = pad + c * cw, y = pad + r * ch;
        s += '<path d="M' + (x + 1.5) + ' ' + (y + 1.5) + 'h' + (cw - 5) + 'M' + (x + 1.5) + ' ' + (y + ch - 4.5) + 'h' + (cw - 5) +
            '" stroke="#363236" stroke-width="1.6" fill="none"/>' +
            '<text x="' + (x + (cw - 1.5) / 2) + '" y="' + (y + ch / 2 + fs / 3) + '" text-anchor="middle" font-size="' + fs +
            '" font-weight="800" fill="#1f5fd1" font-family="Arial,sans-serif">' + k + '</text>';
      }
    }
    return s + '</svg>';
  }

  var dialog = null, target = null;

  function savedPerPage() {
    try {
      var v = parseInt(window.localStorage.getItem(STORE_KEY), 10);
      if (LAYOUTS[v]) return v;
    } catch (e) { /* bỏ qua: trình duyệt chặn lưu trữ */ }
    return DEFAULT_PER_PAGE;
  }

  function readAgentInputs(d) {
    return {
      name: $('[data-pp-name]', d).value,
      phone: $('[data-pp-phone]', d).value
    };
  }

  function buildDialog() {
    var d = el('dialog', 'print-pop');
    d.setAttribute('aria-labelledby', 'print-pop-title');

    var opts = ORDER.map(function (n) {
      return '<label class="print-opt">' +
          '<input type="radio" name="print-per-page" value="' + n + '"/>' +
          '<span class="print-opt__img">' + thumb(n) + '</span>' +
          '<span class="print-opt__txt">In ' + n + ' bảng / A4</span></label>';
    }).join('');

    d.innerHTML =
        '<div class="print-pop__box">' +
        '<header class="print-pop__head">' +
        '<h2 id="print-pop-title" class="print-pop__title">Tùy chọn in vé dò</h2>' +
        '<button type="button" class="print-pop__close" data-pp-cancel aria-label="Đóng">×</button>' +
        '</header>' +
        '<div class="print-pop__body">' +
        '<p class="print-pop__for" data-pp-for></p>' +
        '<fieldset class="print-pop__agent">' +
        '<legend>Thông tin đại lý</legend>' +
        '<div class="print-pop__agent-grid">' +
        '<label>Tên đại lý:    <input type="text" data-pp-name maxlength="30" autocomplete="organization" placeholder="VD: Đại lý vé số Chín Đức"/></label>' +
        '<br><br>' +
        '<label>Nôội dung liên hệ: <input type="text" data-pp-phone autocomplete="off" placeholder="Nhập nội dung tùy ý"/></label>' +
        '</div>' +
        '</fieldset>' +
        '<div class="print-pop__opts" role="radiogroup" aria-label="Số bảng in trên mỗi tờ A4">' + opts + '</div>' +
        '<ul class="print-pop__help">' +
        '<li>Chọn loại bản in vé dò và nhấn nút <strong>In</strong>.</li>' +
        '<li>Mỗi bảng là một bản sao của kết quả đang xem, có đường cắt nét đứt để tách ra.</li>' +
        '</ul>' +
        '</div>' +
        '<footer class="print-pop__foot">' +
        '<label class="print-pop__save"><input type="checkbox" data-pp-save checked/> Lưu lại tùy chọn in</label>' +
        '<span class="print-pop__btns">' +
        '<button type="button" class="btn" data-pp-go>In</button>' +
        '<button type="button" class="btn btn--ghost" data-pp-cancel>Hủy</button>' +
        '</span>' +
        '</footer>' +
        '</div>';

    var sync = function () {
      $$('.print-opt', d).forEach(function (l) { l.classList.toggle('is-on', $('input', l).checked); });
    };
    d.addEventListener('change', sync);
    d.addEventListener('input', function (e) {
      if (e.target.closest && e.target.closest('[data-pp-name],[data-pp-phone]')) {
        saveAgent(readAgentInputs(d));
      }
    });
    d.addEventListener('click', function (e) {
      if (e.target === d) { d.close(); return; }                       // bấm ra ngoài
      if (e.target.closest('[data-pp-cancel]')) { d.close(); return; }
      if (e.target.closest('[data-pp-go]')) {
        var pick = $('input[name="print-per-page"]:checked', d);
        var n = pick ? parseInt(pick.value, 10) : DEFAULT_PER_PAGE;
        try {
          if ($('[data-pp-save]', d).checked) window.localStorage.setItem(STORE_KEY, String(n));
          else window.localStorage.removeItem(STORE_KEY);
        } catch (err) { /* bỏ qua */ }
        saveAgent(readAgentInputs(d));
        d.close();
        if (target) printCard(target, n);
      }
    });
    document.body.appendChild(d);
    return d;
  }

  function openDialog(card) {
    target = card;
    if (!dialog) dialog = buildDialog();

    var data = readCard(card);
    $('[data-pp-for]', dialog).textContent = data ? data.name + ' · ' + data.dd + '/' + data.mm + '/' + data.yyyy : '';

    var ag = loadAgent();
    $('[data-pp-name]', dialog).value = ag.name;
    $('[data-pp-phone]', dialog).value = ag.phone;

    var n = savedPerPage();
    $$('input[name="print-per-page"]', dialog).forEach(function (r) { r.checked = parseInt(r.value, 10) === n; });
    $$('.print-opt', dialog).forEach(function (l) { l.classList.toggle('is-on', $('input', l).checked); });
    $('[data-pp-save]', dialog).checked = true;

    warmFonts();                                   // tải sẵn font trong lúc người dùng chọn kiểu in
    if (dialog.showModal) dialog.showModal(); else dialog.setAttribute('open', '');
    var cur = $('input:checked', dialog);
    if (cur) cur.focus();
  }

  /* ---------- Khởi tạo ---------- */
  document.addEventListener('click', function (e) {
    var b = e.target.closest && e.target.closest('[data-print]');
    if (!b) return;
    var card = b.closest('.rcard');
    if (card) openDialog(card);
  });

  /* Thẻ chưa có bảng kết quả (chưa có dữ liệu) thì không có gì để in. */
  $$('[data-print]').forEach(function (b) {
    var card = b.closest('.rcard');
    if (!card || !$('table.rt', card)) b.hidden = true;
  });
})();
