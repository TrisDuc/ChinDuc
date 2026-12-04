/* Xổ Số Chín Đức — in vé dò.
   Bấm "In vé dò" trên một thẻ kết quả -> popup chọn In 4 / 6 / 1 bảng trên mỗi tờ A4 -> in.
   Bản in được dựng từ chính bảng kết quả đang có trong trang (luôn in đủ số, không bị ảnh hưởng bởi
   nút "2 số cuối / 3 số cuối"), đặt trong .print-sheet (ẩn trên màn hình, chỉ hiện khi in).
   Thông tin đại lý, preset bố cục, preset font & cỡ chữ, thứ tự đài và đảo giải Miền Bắc nằm ở trang "Cài đặt vé dò" (cai-dat-in.html),
   lưu trong localStorage (không cần đăng nhập) và dùng chung với Preview qua print-core.js.
   Tệp này chỉ còn lo: đọc dữ liệu từ thẻ kết quả, popup chọn 4/6/1, xem trước bản in và gọi in. */
(function () {
  'use strict';

  var P = window.XSCDPrint;
  if (!P) return;   // print-core.js chưa tải: không bật chức năng in (trang vẫn đọc bình thường)

  var STORE_KEY = 'xscd.print.perPage';
  var DEFAULT_PER_PAGE = 4;

  /* Số bảng trên mỗi tờ A4 -> số cột × số hàng (do print-core.js định nghĩa, dùng chung với Preview) */
  var LAYOUTS = P.LAYOUT_GRID;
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

  /* Trang cài đặt nằm ở gốc site; print.js nằm ở <gốc>js/print.js (src có thể kèm ?v=… nên dùng *= thay vì $=) */
  function settingsUrl() {
    try {
      var s = document.querySelector('script[src*="js/print.js"]');
      return s ? new URL('../cai-dat-in.html', s.src).href : 'cai-dat-in.html';
    } catch (e) { return 'cai-dat-in.html'; }
  }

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

    var wk = P.weekdayKeyOf(weekday), wd = P.weekdayByKey(wk);
    return {
      region: region,
      name: card.getAttribute('data-name') || '',
      weekday: WEEKDAY_SHORT[weekday] || '',
      weekdayLong: wd ? wd.long : '',
      weekdayKey: wk,
      dd: ('0' + m[1]).slice(-2), mm: ('0' + m[2]).slice(-2), yyyy: m[3],
      multi: multi, stations: stations, rows: rows
    };
  }

  /* ---------- In ---------- */
  /* Cấu hình (preset, thông tin đại lý, thứ tự đài, đảo giải) đọc từ localStorage đúng lúc bấm In. */
  function printCard(card, perPage) {
    var data = readCard(card);
    if (!data || !LAYOUTS[perPage]) return;
    var sheet = P.buildSheet(data, perPage, P.loadConfig().config);
    if (sheet) P.printSheetNode(sheet);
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

  function pickedPerPage(d) {
    var pick = $('input[name="print-per-page"]:checked', d);
    var n = pick ? parseInt(pick.value, 10) : DEFAULT_PER_PAGE;
    return LAYOUTS[n] ? n : DEFAULT_PER_PAGE;
  }

  /* Dòng "kiểu trình bày đang dùng" theo miền của thẻ đang in và loại bản in đang chọn */
  function updatePresetLine(d) {
    var line = $('[data-pp-preset]', d);
    var data = target ? readCard(target) : null;
    if (!line || !data) { if (line) line.textContent = ''; return; }
    var S = P.resolveSettings(P.loadConfig().config, data.region, pickedPerPage(d));
    line.textContent = '';
    line.appendChild(el('span', null, S.region.title + ' · ' + S.size.label + ': '));
    line.appendChild(el('strong', null, S.layout.name));
    line.appendChild(el('span', null, ' · font: ' + S.typography.name));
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
        '<div class="print-pop__opts" role="radiogroup" aria-label="Số bảng in trên mỗi tờ A4">' + opts + '</div>' +
        '<div class="print-pop__cfg">' +
        '<p class="print-pop__preset" data-pp-preset></p>' +
        '<span class="print-pop__cfg-actions">' +
        '<button type="button" class="print-pop__cfg-link print-pop__cfg-btn" data-pp-preview>Xem trước bản in</button>' +
        '<a class="print-pop__cfg-link" data-pp-settings href="cai-dat-in.html">Cài đặt vé dò</a>' +
        '</span>' +
        '</div>' +
        '<ul class="print-pop__help">' +
        '<li>Chọn loại bản in vé dò và nhấn nút <strong>In</strong>; bấm <strong>Xem trước bản in</strong> để xem tờ A4 trước khi in.</li>' +
        '<li>Tên đại lý, chân vé, kiểu trình bày và thứ tự đài chỉnh trong <strong>Cài đặt vé dò</strong> (lưu ngay trên trình duyệt này, không cần đăng nhập).</li>' +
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
      updatePresetLine(d);
    };
    d.addEventListener('change', sync);
    d.addEventListener('click', function (e) {
      if (e.target === d) { d.close(); return; }                       // bấm ra ngoài
      if (e.target.closest('[data-pp-cancel]')) { d.close(); return; }
      if (e.target.closest('[data-pp-preview]')) { openPreview(pickedPerPage(d)); return; }
      if (e.target.closest('[data-pp-go]')) {
        var n = pickedPerPage(d);
        try {
          if ($('[data-pp-save]', d).checked) window.localStorage.setItem(STORE_KEY, String(n));
          else window.localStorage.removeItem(STORE_KEY);
        } catch (err) { /* bỏ qua */ }
        d.close();
        if (target) printCard(target, n);
      }
    });
    document.body.appendChild(d);
    return d;
  }

  /* ---------- Xem trước bản in ----------
     Dựng đúng tờ A4 sẽ in (cùng P.buildSheet, cùng cấu hình đang lưu, cùng dữ liệu của thẻ đang in) rồi thu nhỏ vừa khung —
     bố cục bên trong không đổi. Mở chồng lên popup chọn kiểu in; "Quay lại" về popup đó, "In" in luôn với kiểu đang chọn. */
  var preview = null;

  function fitPreview() {
    if (!preview || !preview.open) return;
    var page = $('[data-pv-page]', preview), stage = $('[data-pv-stage]', preview), sheet = page.firstChild;
    if (!sheet) return;
    var body = stage.parentNode, bs = window.getComputedStyle(body);
    var avail = body.clientWidth - parseFloat(bs.paddingLeft) - parseFloat(bs.paddingRight);
    var w = sheet.offsetWidth, h = sheet.offsetHeight;
    if (!w || !h || !avail) return;
    var maxH = Math.max(240, window.innerHeight - 250);               // chừa chỗ cho tiêu đề, chú thích và nút
    var s = Math.min(avail / w, maxH / h, 1);                        // vừa cả bề rộng lẫn chiều cao: thấy trọn tờ A4
    page.style.transform = 'scale(' + s.toFixed(4) + ')';
    stage.style.width = Math.floor(w * s) + 'px';
    stage.style.height = Math.floor(h * s) + 'px';
  }

  function buildPreview() {
    var d = el('dialog', 'print-pop print-prev');
    d.setAttribute('aria-labelledby', 'print-prev-title');
    d.innerHTML =
        '<div class="print-pop__box">' +
        '<header class="print-pop__head">' +
        '<h2 id="print-prev-title" class="print-pop__title">Xem trước bản in</h2>' +
        '<button type="button" class="print-pop__close" data-pv-close aria-label="Đóng">×</button>' +
        '</header>' +
        '<div class="print-pop__body">' +
        '<p class="print-pop__for" data-pv-for></p>' +
        '<div class="ps-stage" data-pv-stage><div class="ps-stage__page" data-pv-page></div></div>' +
        '<p class="print-prev__note" data-pv-note></p>' +
        '</div>' +
        '<footer class="print-pop__foot">' +
        '<span class="print-prev__hint">Đúng kết quả của thẻ đang in; đường nét đứt là chỗ cắt.</span>' +
        '<span class="print-pop__btns">' +
        '<button type="button" class="btn" data-pv-go>In</button>' +
        '<button type="button" class="btn btn--ghost" data-pv-close>Quay lại</button>' +
        '</span>' +
        '</footer>' +
        '</div>';
    d.addEventListener('click', function (e) {
      if (e.target === d || e.target.closest('[data-pv-close]')) { d.close(); return; }
      if (e.target.closest('[data-pv-go]')) {
        d.close();
        var go = dialog && $('[data-pp-go]', dialog);
        if (go) go.click();                                          // dùng đúng đường in (và lưu tùy chọn) của popup chính
      }
    });
    window.addEventListener('resize', fitPreview);
    document.body.appendChild(d);
    return d;
  }

  function openPreview(n) {
    var data = target ? readCard(target) : null;
    if (!data || !LAYOUTS[n]) return;
    var cfg = P.loadConfig().config;
    var sheet = P.buildSheet(data, n, cfg);
    if (!sheet) return;
    sheet.classList.add('is-preview');
    if (!preview) preview = buildPreview();

    var page = $('[data-pv-page]', preview);
    page.textContent = '';
    page.style.transform = '';
    page.appendChild(sheet);
    $('[data-pv-for]', preview).textContent = data.name + ' · ' + data.dd + '/' + data.mm + '/' + data.yyyy;
    var S = P.resolveSettings(cfg, data.region, n);
    var note = $('[data-pv-note]', preview);
    note.textContent = '';
    note.appendChild(el('span', null, S.region.title + ' · ' + S.size.label + ' — kiểu: '));
    note.appendChild(el('strong', null, S.layout.name));
    note.appendChild(el('span', null, ' · font: ' + S.typography.name));

    if (preview.showModal) preview.showModal(); else preview.setAttribute('open', '');
    fitPreview();
    requestAnimationFrame(fitPreview);
    P.warmFonts().then(fitPreview);                                  // font số Giải 8 tải xong có thể đổi kích thước chữ
    var close = $('[data-pv-go]', preview);
    if (close) close.focus();
  }

  function openDialog(card) {
    target = card;
    if (!dialog) dialog = buildDialog();

    var data = readCard(card);
    $('[data-pp-for]', dialog).textContent = data ? data.name + ' · ' + data.dd + '/' + data.mm + '/' + data.yyyy : '';
    $('[data-pp-settings]', dialog).setAttribute('href', settingsUrl());

    var n = savedPerPage();
    $$('input[name="print-per-page"]', dialog).forEach(function (r) { r.checked = parseInt(r.value, 10) === n; });
    $$('.print-opt', dialog).forEach(function (l) { l.classList.toggle('is-on', $('input', l).checked); });
    $('[data-pp-save]', dialog).checked = true;
    updatePresetLine(dialog);

    P.warmFonts();                                 // tải sẵn font trong lúc người dùng chọn kiểu in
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