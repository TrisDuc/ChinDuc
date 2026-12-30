/* Xổ Số Chín Đức — nâng cấp tuỳ chọn bằng JavaScript.
   Trang vẫn đọc đầy đủ khi tắt JS; các điều khiển bên dưới mặc định bị ẩn (thuộc tính hidden) và
   chỉ hiện ra ở đây. Mọi xử lý diễn ra trên trình duyệt, đối chiếu với bảng kết quả đang có trong trang. */
(function () {
  'use strict';

  var $ = function (sel, root) { return (root || document).querySelector(sel); };
  var $$ = function (sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); };
  var el = function (tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  };

  /* ---------- Chọn đài: màn hình hẹp gập danh sách đài sau nút menu (≡) ----------
     Danh sách là các liên kết tĩnh có sẵn trong trang (xem fragments/navigation.html) nên ở đây chỉ bật/tắt hiển thị.
     Điểm ngắt cùng với CSS ẩn lịch cố định (< 1024px); màn hình rộng hoặc khi tắt JS thì danh sách luôn hiện. */
  (function () {
    var box = $('.stations');
    var btn = box && $('[data-station-toggle]', box);
    var menu = box && $('[data-station-menu]', box);
    if (!btn || !menu) return;
    var mq = window.matchMedia('(max-width: 1023.98px)');
    var isOpen = false;

    function apply() {
      var small = mq.matches;
      btn.hidden = !small;
      menu.hidden = small && !isOpen;
      btn.setAttribute('aria-expanded', small && isOpen ? 'true' : 'false');
      btn.setAttribute('aria-label', isOpen ? 'Đóng danh sách đài' : 'Mở danh sách đài');
    }
    btn.addEventListener('click', function () { isOpen = !isOpen; apply(); });
    document.addEventListener('keydown', function (e) {
      if (e.key === 'Escape' && isOpen && mq.matches) { isOpen = false; apply(); btn.focus(); }
    });
    document.addEventListener('click', function (e) {                       // bấm ra ngoài thì đóng
      if (isOpen && mq.matches && !box.contains(e.target)) { isOpen = false; apply(); }
    });
    if (mq.addEventListener) mq.addEventListener('change', apply); else mq.addListener(apply);

    /* ---- Tìm kiếm trong danh sách đài ----
       Ô tìm kiếm luôn hiện; lọc ngay khi gõ, không phân biệt hoa/thường và dấu tiếng Việt ("binh duong" → Bình Dương, "da nang" → Đà Nẵng).
       Miền không có đài khớp bị ẩn, miền có đài khớp tự mở; xóa từ khóa thì trả lại toàn bộ danh sách và trạng thái mở/đóng ban đầu.
       Chỉ đụng tới danh sách điều hướng này — bảng kết quả không bị ảnh hưởng. */
    var wrap = $('[data-station-search]', box);
    var input = wrap && $('[data-station-search-input]', wrap);
    var clearBtn = wrap && $('[data-station-search-clear]', wrap);
    var emptyMsg = $('[data-station-empty]', box);
    var groups = $$('details.stations__group', box);
    var saved = null;                                       // trạng thái mở/đóng của từng miền trước khi bắt đầu tìm

    function fold(text) {
      var t = String(text || '').toLowerCase().replace(/đ/g, 'd');
      if (t.normalize) t = t.normalize('NFD').replace(/[\u0300-\u036f]/g, '');
      return t.replace(/\s+/g, ' ').trim();
    }
    groups.forEach(function (g) {
      $$('[data-station-item]', g).forEach(function (li) {
        var a = $('a', li);
        li._key = fold(a && a.getAttribute('title') ? a.getAttribute('title')           // "Xổ Số Bình Dương" (không lẫn chữ ẩn cho trình đọc màn hình)
          : 'Tất cả đài ' + (li.getAttribute('data-region-title') || ''));
      });
    });

    function restore() {
      if (saved) {
        groups.forEach(function (g, i) { g.hidden = false; g.open = saved[i]; });
        saved = null;
      }
      $$('[data-station-item]', box).forEach(function (li) { li.hidden = false; });
      if (emptyMsg) emptyMsg.hidden = true;
    }

    function filter() {
      var raw = input.value;
      clearBtn.hidden = !raw;
      var q = fold(raw);
      if (!q) { restore(); return; }
      if (!saved) saved = groups.map(function (g) { return g.open; });
      var tokens = q.split(' ');
      var any = false;
      groups.forEach(function (g) {
        var hits = 0;
        $$('[data-station-item]', g).forEach(function (li) {
          var ok = tokens.every(function (t) { return li._key.indexOf(t) >= 0; });
          li.hidden = !ok;
          if (ok) hits++;
        });
        g.hidden = hits === 0;                              // ẩn miền không có kết quả
        if (hits) { g.open = true; any = true; }            // mở rộng miền có kết quả
      });
      if (emptyMsg) emptyMsg.hidden = any;
      if (mq.matches && !isOpen) { isOpen = true; apply(); }   // màn hình hẹp: mở menu để thấy kết quả lọc
    }

    if (input && clearBtn) {
      wrap.hidden = false;
      input.addEventListener('input', filter);
      clearBtn.addEventListener('click', function () { input.value = ''; filter(); input.focus(); });
      input.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && input.value) { e.preventDefault(); e.stopPropagation(); input.value = ''; filter(); }
      });
    }

    apply();
  })();

  var PRIORITY = { DB: 0, G1: 1, G2: 2, G3: 3, G4: 4, G5: 5, G6: 6, G7: 7, G8: 8 };
  var reduceMotion = window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches;

  /* ---------- Sắp xếp article kết quả theo ?region= ----------
     Làm TRƯỚC khi lấy danh sách `cards`, để mọi thứ phía dưới (danh sách đài trong ô dò vé, chỉ số thẻ...)
     đã theo đúng thứ tự hiển thị. Chỉ di chuyển các node có sẵn, không tạo lại HTML. */
  var DEFAULT_REGION = 'MN';
  var REGION_ORDER = {
    MB: ['MB', 'MN', 'MT'],
    MT: ['MT', 'MN', 'MB'],
    MN: ['MN', 'MB', 'MT']
  };

  /* region: mã miền cần đưa lên đầu; bỏ trống = đọc ?region= trên URL.
     anchor: phần tử cần giữ nguyên chỗ trên màn hình sau khi đổi vị trí (để trang không bị nhảy cuộn). */
  function sortResultsByRegion(region, anchor) {
    var box = $('.results');
    if (!box || !window.URLSearchParams) return;

    var asked = (region != null ? region : (new URLSearchParams(window.location.search).get('region') || '')).trim().toUpperCase();
    var order = REGION_ORDER[Object.prototype.hasOwnProperty.call(REGION_ORDER, asked) ? asked : DEFAULT_REGION];
    var codeOf = function (n) { return (n.getAttribute('data-region') || '').toUpperCase(); };

    /* Chỉ lấy article của ba miền; điện toán và các phần tử khác không bị đụng tới. */
    var present = Array.prototype.filter.call(box.children, function (n) {
      return n.matches('.rcard[data-region]') && order.indexOf(codeOf(n)) >= 0;
    });
    if (present.length < 2) return;

    var sorted = present.slice().sort(function (a, b) { return order.indexOf(codeOf(a)) - order.indexOf(codeOf(b)); });
    if (sorted.every(function (n, i) { return n === present[i]; })) return;

    /* Giữ nguyên các "ô" mà article đang chiếm: thay mỗi article bằng một mốc, rồi đặt article đã sắp xếp vào các mốc đó. */
    var before = anchor ? anchor.getBoundingClientRect().top : 0;
    var holes = present.map(function (n) {
      var h = document.createComment('');
      box.replaceChild(h, n);
      return h;
    });
    sorted.forEach(function (n, i) { box.replaceChild(n, holes[i]); });

    /* Giữ phần tử vừa bấm đứng yên trên màn hình: bù đúng phần lệch do các article đổi chỗ.
       CSS đang đặt scroll-behavior: smooth nên tạm tắt để việc bù diễn ra tức thì, không thấy trang trượt. */
    if (anchor) {
      var shift = anchor.getBoundingClientRect().top - before;
      if (shift) {
        var root = document.documentElement, prev = root.style.scrollBehavior;
        root.style.scrollBehavior = 'auto';
        window.scrollBy(0, shift);
        root.style.scrollBehavior = prev;
      }
    }
  }
  sortResultsByRegion();

  /* ---------- Chuyển miền ngay trên trang (khối "Đến nhanh") ----------
     Hai thanh điều hướng có hai việc KHÁC NHAU:
       - .main-nav (Trang chủ / Miền Bắc / Miền Trung / Miền Nam / Cài đặt vé dò): điều hướng sang TRANG khác bằng liên kết thật,
         trạng thái "đang ở đâu" do máy chủ đánh dấu; JavaScript không can thiệp (không pushState, không đổi chỗ kết quả).
       - .jump (chip "Đến nhanh" có data-goto): đổi miền đứng đầu ngay trên trang hiện tại bằng pushState + ?region=.
     Trang HTML tĩnh dùng chung cho mọi ?region=, nên chip nào đang chọn phải suy ra từ URL ở trình duyệt:
       ?region=MB|MT|MN -> chip của miền đó; không có region (hoặc sai) -> không chip nào.
     Chỉ áp dụng ở trang chủ (kể cả trang theo ngày); các trang riêng xsmb/xsmt/xsmn không có chuyển miền tại chỗ. */
  var onHome = !!$('.main-nav a[data-nav="HOME"].is-active');   // máy chủ đánh dấu HOME = đang ở trang chủ

  function currentRegion() {   // '' = mặc định (không chọn miền)
    var r = (new URLSearchParams(window.location.search).get('region') || '').trim().toUpperCase();
    return Object.prototype.hasOwnProperty.call(REGION_ORDER, r) ? r : '';
  }

  function markActive(link, on, value) {
    link.classList.toggle('is-active', on);
    if (on) link.setAttribute('aria-current', value); else link.removeAttribute('aria-current');
  }

  function syncNavState() {
    if (!onHome) return;
    var cur = currentRegion();
    $$('.jump a[data-goto]').forEach(function (a) { markActive(a, !!cur && a.getAttribute('data-goto') === cur, 'true'); });
  }

  /* region: 'MB' | 'MT' | 'MN' | '' (mặc định). Cập nhật URL bằng pushState, đổi chỗ article, đồng bộ trạng thái nav. */
  function switchRegion(region, anchor) {
    var url = new URL(window.location.href);   // giữ nguyên trang hiện tại (kể cả trang theo ngày), chỉ đổi ?region=
    if (region) url.searchParams.set('region', region); else url.searchParams.delete('region');
    var homeLink = document.querySelector('a[data-nav="HOME"]');
    if (url.protocol !== 'file:' && homeLink && /\/$/.test(homeLink.getAttribute('href'))) {
      url.pathname = url.pathname.replace(/\/index\.html$/, '/');
    }
    if (url.href !== window.location.href) history.pushState(null, '', url.pathname + url.search + url.hash);
    sortResultsByRegion(region, anchor);
    if (form) clearCheck();
    syncNavState();
  }

  /* Liên kết nào là "chuyển miền"? Trả về mã miền ('' = mặc định) hoặc null nếu để trình duyệt điều hướng bình thường. */
  function regionOfLink(link) {
    var code;
    if (link.closest('.results')) {                                  // tiêu đề article: index.html?region=XX
      code = new URL(link.href, window.location.href).searchParams.get('region');
      return code == null ? null : code.toUpperCase();
    }
    if (link.closest('.jump')) {                                     // chip "Đến nhanh"
      return link.hasAttribute('data-goto') ? link.getAttribute('data-goto') : null;
    }
    return null;                                                      // .main-nav và mọi liên kết khác: trình duyệt điều hướng bình thường
  }

  if (onHome && window.history && history.pushState && window.URLSearchParams) {
    /* href thật vẫn trỏ tới trang riêng / trang chủ nên công cụ tìm kiếm, tắt JS và "mở tab mới" vẫn hoạt động. */
    document.addEventListener('click', function (e) {
      var link = e.target.closest && e.target.closest('a');
      if (!link || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      var region = regionOfLink(link);
      if (region === null) return;

      e.preventDefault();
      switchRegion(region, link);
      link.focus({ preventScroll: true });       // article bị tháo ra rồi gắn lại nên trả focus cho liên kết vừa bấm
    });
    window.addEventListener('popstate', function () { sortResultsByRegion(); syncNavState(); });   // nút Back/Forward
  }
  syncNavState();

  var cards = $$('.rcard[data-region]');

  /* ---------- Dải thông báo đang quay trực tiếp trên trang chủ (0 request mạng) ----------
     Kiểm tra giờ Asia/Ho_Chi_Minh thuần trên trình duyệt: 16:10-16:45 (MN), 17:10-17:45 (MT), 18:10-18:45 (MB). */
  (function () {
    var liveStrip = $('[data-live-strip]');
    if (!liveStrip) return;
    var textEl = $('[data-live-strip-text]', liveStrip);
    var linkEl = $('[data-live-strip-link]', liveStrip);
    var baseHref = liveStrip.getAttribute('data-live-href') || 'truc-tiep/';

    function vnMinutesOfDay() {
      var now = new Date();
      try {
        var parts = {};
        new Intl.DateTimeFormat('en-GB', {
          timeZone: 'Asia/Ho_Chi_Minh', hour: '2-digit', minute: '2-digit', hour12: false
        }).formatToParts(now).forEach(function (p) { parts[p.type] = p.value; });
        var h = parseInt(parts.hour, 10);
        if (h === 24) h = 0;
        return h * 60 + parseInt(parts.minute, 10);
      } catch (e) {
        var vn = new Date(now.getTime() + now.getTimezoneOffset() * 60000 + 7 * 3600000);
        return vn.getHours() * 60 + vn.getMinutes();
      }
    }

    function checkLiveWindow() {
      var m = vnMinutesOfDay();
      var active = null;
      if (m >= 16 * 60 + 10 && m <= 16 * 60 + 45) active = { code: 'MN', label: 'Xổ số Miền Nam (16:15)' };
      else if (m >= 17 * 60 + 10 && m <= 17 * 60 + 45) active = { code: 'MT', label: 'Xổ số Miền Trung (17:15)' };
      else if (m >= 18 * 60 + 10 && m <= 18 * 60 + 45) active = { code: 'MB', label: 'Xổ số Miền Bắc (18:15)' };

      if (!active) {
        liveStrip.hidden = true;
        return;
      }
      if (textEl) textEl.textContent = 'Đang tường thuật trực tiếp ' + active.label + ' — cập nhật từng giải theo thời gian thực!';
      if (linkEl) linkEl.setAttribute('href', baseHref + '?region=' + active.code);
      liveStrip.hidden = false;
    }

    checkLiveWindow();
    setInterval(checkLiveWindow, 30000);
  })();

  /* ---------- Mở các điều khiển cần JS ---------- */
  $$('[data-tools], [data-loto], [data-check]').forEach(function (n) { n.hidden = false; });
  if ($('[data-check]')) $$('[data-check-link]').forEach(function (n) { n.hidden = false; });

  /* ---------- Dải ngày: cuộn ngày đang xem vào giữa ---------- */
  var strip = $('[data-day-strip]');
  if (strip) {
    var cur = $('.is-current', strip);
    if (cur) strip.scrollLeft = cur.offsetLeft - (strip.clientWidth - cur.offsetWidth) / 2;
  }

  /* ---------- Trích dữ liệu từ bảng ---------- */
  function columns(card) {
    var heads = $$('thead th[data-col]', card);
    if (heads.length) {
      return heads.map(function (th, i) { return { index: i, id: th.dataset.stationId, complete: th.dataset.complete, name: th.getAttribute('data-name') || ('Đài ' + (i + 1)) }; });
    }
    return [{ index: 0, name: card.getAttribute('data-name') || 'Miền Bắc' }];
  }

  function entries(card) {
    return $$('tbody .n', card).map(function (n) {
      var td = n.closest('td');
      var tr = n.closest('tr');
      var colAttr = td.getAttribute('data-col');
      var long = tr.querySelector('.lbl-long');
      return {
        el: n,
        n: n.getAttribute('data-n') || n.textContent,
        col: colAttr == null ? 0 : parseInt(colAttr, 10),
        prize: tr.getAttribute('data-prize'),
        prizeName: long ? long.textContent.trim() : tr.getAttribute('data-prize')
      };
    });
  }

  cards.forEach(function (card) {
    var buttons = $$('[data-view]', card);
    buttons.forEach(function (btn) {
      btn.addEventListener('click', function () {
        var k = parseInt(btn.getAttribute('data-view'), 10);
        buttons.forEach(function (b) {
          var on = b === btn;
          b.classList.toggle('is-on', on);
          b.setAttribute('aria-pressed', on ? 'true' : 'false');
        });
        $$('.n', card).forEach(function (n) {
          var full = n.getAttribute('data-n') || n.textContent;
          n.textContent = (k && full.length > k) ? full.slice(-k) : full;
        });
      });
    });
  });

  /* ---------- Bảng loto: đầu – đuôi của 2 số cuối mọi giải ---------- */
  /* Bảng loto kiểu "Chục | Số | Đ.Vị" cho thẻ MỘT đài (xem data-loto-style="split"):
     dòng s — cột trái: chữ số hàng chục của các số 2 chữ số cuối kết thúc bằng s;
              cột phải: chữ số hàng đơn vị của các số bắt đầu bằng s. Số lần lặp ghi ở dạng chỉ số trên (7³). */
  function lotoDigits(list) {
    var td = el('td');
    var counts = {};
    list.forEach(function (d) { counts[d] = (counts[d] || 0) + 1; });
    var keys = Object.keys(counts).sort();
    if (!keys.length) { td.className = 'is-empty'; td.textContent = '—'; return td; }
    keys.forEach(function (k, i) {
      if (i) td.appendChild(document.createTextNode(', '));
      td.appendChild(document.createTextNode(k));
      if (counts[k] > 1) td.appendChild(el('sup', null, String(counts[k])));
    });
    return td;
  }

  function buildLotoSplit(card, host) {
    var tens = [], units = [], i;
    for (i = 0; i < 10; i++) { tens.push([]); units.push([]); }
    entries(card).forEach(function (e) {
      if (e.n.length < 2) return;
      var t = e.n.slice(-2);
      units[parseInt(t.charAt(0), 10)].push(t.charAt(1));   // số bắt đầu bằng s -> đơn vị
      tens[parseInt(t.charAt(1), 10)].push(t.charAt(0));    // số kết thúc bằng s -> chục
    });
    var table = el('table', 'lt lt--split');
    var cap = el('caption', 'sr-only', 'Bảng loto: chục, số, đơn vị'); table.appendChild(cap);
    var thead = el('thead'), hr = el('tr');
    ['Chục', 'Số', 'Đ.Vị'].forEach(function (h) { var th = el('th', null, h); th.scope = 'col'; hr.appendChild(th); });
    thead.appendChild(hr); table.appendChild(thead);
    var tbody = el('tbody');
    for (i = 0; i < 10; i++) {
      var tr = el('tr');
      tr.appendChild(lotoDigits(tens[i]));
      var th = el('th', null, String(i)); th.scope = 'row'; tr.appendChild(th);
      tr.appendChild(lotoDigits(units[i]));
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);
    host.appendChild(table);
  }

  function buildLoto(card) {
    var host = $('[data-loto-body]', card);
    if (!host || host.firstChild) return;
    var details = host.closest('[data-loto]');
    if (details && details.getAttribute('data-loto-style') === 'split' && columns(card).length === 1) {
      buildLotoSplit(card, host);
      return;
    }
    var cols = columns(card);
    var heads = cols.map(function () { var a = []; for (var i = 0; i < 10; i++) a.push([]); return a; });

    entries(card).forEach(function (e) {
      if (e.n.length < 2) return;
      var t = e.n.slice(-2);
      heads[e.col][parseInt(t.charAt(0), 10)].push(t.charAt(1));
    });

    var table = el('table', 'lt');
    var thead = el('thead');
    var hr = el('tr');
    hr.appendChild(el('th', null, 'Đầu'));
    cols.forEach(function (c) { var th = el('th', null, cols.length > 1 ? c.name : 'Đuôi'); th.scope = 'col'; hr.appendChild(th); });
    thead.appendChild(hr);
    table.appendChild(thead);

    var tbody = el('tbody');
    for (var d = 0; d < 10; d++) {
      var tr = el('tr');
      var th = el('th', null, String(d)); th.scope = 'row';
      tr.appendChild(th);
      cols.forEach(function (c) {
        var tails = heads[c.index][d].slice().sort();
        var td = el('td', tails.length ? null : 'is-empty', tails.length ? tails.join(', ') : '—');
        tr.appendChild(td);
      });
      tbody.appendChild(tr);
    }
    table.appendChild(tbody);
    host.appendChild(table);
  }

  $$('[data-loto]').forEach(function (d) {
    var card = d.closest('.rcard');
    if (!card) return;
    d.addEventListener('toggle', function () { if (d.open) buildLoto(card); });
    if (d.open) buildLoto(card);   // bảng loto mở sẵn (thẻ một đài): dựng ngay vì sự kiện toggle ban đầu có thể đã qua
  });

  /* ---------- Dò vé ---------- */
  // One physical prize slot may yield both a number match and a supplementary prize.
  function matchTicket(region, ticket, code, number, series, symbol) {
    var north = region === 'MB';
    if (!/^\d+$/.test(ticket) || ticket.length !== (north ? 5 : 6) || !/^\d+$/.test(number)) return [];
    if (code !== 'DB') return ticket.endsWith(number) ? [code] : [];
    if (number.length !== ticket.length) return [];
    if (north) {
      var matches = [];
      if (number === ticket) {
        if (!series || !series.length || !symbol || !series.some(function (s) { return s.replace(/[0-9]/g,'0').replace(/[A-Z]/g,'A') === symbol.replace(/[0-9]/g,'0').replace(/[A-Z]/g,'A'); })) matches.push('CHECK');
        else matches.push(series.includes(symbol) ? 'DB' : 'AUX');
      }
      if (ticket.slice(-2) === number.slice(-2)) matches.push('KK');
      return matches;
    }
    var different = 0;
    for (var i = 0; i < ticket.length; i++) if (ticket[i] !== number[i]) different++;
    if (!different) return ['DB'];
    return different === 1 ? [ticket[0] === number[0] ? 'KK' : 'AUX'] : [];
  }
  window.xscdMatchTicket = matchTicket;

  var form = $('[data-check-form]');
  if (!form) return;
  var input = $('#check-ticket');
  var select = $('[data-check-station]');
  var out = $('[data-check-result]');
  var host = $('[data-check-samples]');
  var symbol = $('#check-symbol');
  // Cached pages from the previous release have no symbol field or draw attributes.
  if (!symbol) {
    symbol = el('input');
    symbol.id = 'check-symbol';
    var field = el('label', 'field', 'Ký hiệu vé miền Bắc (nếu có)');
    field.appendChild(symbol);
    form.insertBefore(field, form.querySelector('[type=submit]'));
  }
  input.removeAttribute('maxlength');
  var draws = [], pageDate;
  function display(date) { return date.split('-').reverse().join('/'); }
  function normalize(value) { return value.toUpperCase().replace(/\s+/g, ''); }
  function clearCheck() {
    out.className = 'check__result';
    out.textContent = '';
    $$('.n.is-hit').forEach(function (n) { n.classList.remove('is-hit'); });
  }
  function scope() {
    return draws.filter(function (d) {
      return select.value === 'all' || select.value === d.key || (select.value === 'day' && d.date === pageDate);
    });
  }
  function rebuild() {
    var cal = $('[data-cal]');
    pageDate = form.dataset.pageDate || (cal && cal.dataset.selected) || '';
    var seen = new Set();
    draws = [];
    $$('#main .results > article.rcard[data-region]').forEach(function (card) {
      var region = card.dataset.region;
      var archived = /^kq-(\d{4}-\d{2}-\d{2})$/.exec(card.id);
      var date = card.dataset.drawDate || (archived ? archived[1] : card.id === region.toLowerCase() ? pageDate : '');
      if (!date || !pageDate || !['MB','MN','MT'].includes(region)) return;
      var numbers = entries(card).filter(function (e) { return e.prize && /^\d+$/.test(e.n); });
      var series = $$('.series__list li', card).map(function (li) { return normalize(li.textContent); }).filter(Boolean);
      columns(card).forEach(function (col) {
        var key = [region, col.id || col.name.normalize('NFC'), date].join('|');
        if (seen.has(key)) return;
        seen.add(key);
        var list = numbers.filter(function (e) { return e.col === col.index; });
        list.sort(function (x,y) { return PRIORITY[x.prize] - PRIORITY[y.prize]; });
        draws.push({key:key, date:date, region:region, station:col.name, label:col.name + ' — ' + display(date),
          len:region === 'MB' ? 5 : 6, series:series, list:list,
          complete: list.length === (region === 'MB' ? 27 : 18) &&
            (col.complete != null ? col.complete === 'true' :
              card.dataset.status === 'COMPLETED' || (!card.dataset.status && !!$('.status-pill--done', card)))});
      });
    });
    select.textContent = '';
    var main = draws.filter(function (d) { return d.date === pageDate; });
    if (main.length !== 1) select.add(new Option('Tất cả đài ngày ' + display(pageDate), 'day'));
    draws.forEach(function (d) { select.add(new Option(d.label, d.key)); });
    if (main.length !== draws.length) select.add(new Option('Tất cả kỳ đang hiển thị', 'all'));
    select.value = main.length === 1 ? main[0].key : 'day';
    updateScope();
  }
  function match(d, e, ticket, serial) {
    return matchTicket(d.region, ticket, e.prize, e.n, d.series, serial);
  }
  function updateScope() {
    clearCheck();
    var chosen = scope();
    symbol.value = '';
    symbol.parentElement.hidden = !chosen.some(function (d) { return d.region === 'MB' && d.series.length; });
    $$('[data-sample]', host).forEach(function (b) { b.remove(); });
    function sample(label, value, key) {
      var b = el('button', 'sample-chip', label);
      b.type = 'button';
      b.dataset.sample = value;
      b.dataset.scope = key;
      host.appendChild(b);
    }
    var regions = new Set();
    chosen.forEach(function (d) {
      var db = d.list.find(function (e) { return e.prize === 'DB' && e.n.length === d.len; });
      if (!db || regions.has(d.region)) return;
      regions.add(d.region);
      sample('ĐB ' + d.label, db.n, d.key);
    });
    if (chosen.length && chosen.every(function (d) { return d.complete; })) {
      for (var i = 0; i < 500; i++) {
        var n = String(i).padStart(chosen[0].len, '0');
        if (!chosen.some(function (d) { return d.list.some(function (e) { return match(d,e,n).length; }); })) {
          sample('Không trùng số', n, select.value);
          break;
        }
      }
    }
    host.hidden = !host.querySelector('[data-sample]');
  }
  host.addEventListener('click', function (event) {
    var b = event.target.closest('[data-sample]');
    if (!b) return;
    select.value = b.dataset.scope;
    input.value = b.dataset.sample;
    updateScope();
    form.requestSubmit();
  });
  select.addEventListener('change', updateScope);
  form.addEventListener('input', clearCheck);
  form.addEventListener('submit', function (event) {
    event.preventDefault();
    clearCheck();
    var ticket = input.value.trim(), serial = normalize(symbol.value);
    var selected = scope().filter(function (d) { return d.len === ticket.length; });
    if (!scope().length) {
      out.textContent = 'Chưa có dữ liệu cho kỳ đang xem ' + display(pageDate) + '.';
      return;
    }
    if (!/^\d{5,6}$/.test(ticket) || !selected.length || (ticket.length === 5 && serial && !/^[A-Z0-9]+$/.test(serial))) {
      out.classList.add('is-error');
      out.textContent = 'Nhập đúng 5 chữ số cho miền Bắc hoặc 6 chữ số cho miền Trung/Nam theo đài đã chọn. Ký hiệu chỉ gồm chữ và số.';
      return;
    }
    var count = 0, incomplete = false;
    var title = el('strong');
    out.appendChild(title);
    selected.forEach(function (d) {
      var group = el('ul');
      d.list.forEach(function (e) {
        match(d,e,ticket,serial).forEach(function (code) {
          var name = {CHECK:'Trùng dãy số giải đặc biệt Miền Bắc', KK:'Giải khuyến khích',
            AUX:d.region === 'MB' ? 'Giải phụ (khác ký hiệu)' : 'Giải phụ đặc biệt'}[code] || e.prizeName;
          var item = el('li', null, d.region === 'MB' && code === 'KK'
            ? name + ' — Trùng 2 số cuối giải đặc biệt (' + e.n.slice(-2) + ')'
            : name + ' — Số mở thưởng: ' + e.n);
          if (code === 'CHECK') item.appendChild(el('small', null, 'Bạn cần đối chiếu thêm ký hiệu vé với ký hiệu trúng thưởng chính thức để phân biệt giải đặc biệt và giải phụ.'));
          group.appendChild(item);
          e.el.classList.add('is-hit');
          count++;
        });
      });
      out.appendChild(el('div', null, 'Đài: ' + d.station + ' · Ngày mở thưởng: ' + display(d.date)));
      if (group.children.length) {
        out.appendChild(group);
        if (d.date !== pageDate) out.appendChild(el('strong', null, 'Lưu ý: Kỳ ngày ' + display(d.date) + ' khác với ngày bạn đang xem.'));
      } else if (d.complete) out.appendChild(el('small', null, 'Không trùng số trong kỳ này.'));
      if (!d.complete) {
        incomplete = true;
        out.appendChild(el('small', null, d.list.length ? 'Đang cập nhật, chưa đủ kết quả.' : 'Chưa có kết quả.'));
      }
    });
    title.textContent = 'Vé ' + ticket + (count ? ' · ' + count + ' kết quả đối chiếu' : incomplete ? ' · Chưa đủ dữ liệu để kết luận' : ' · Không trùng số');
    if (count) out.appendChild(el('small', null, 'Kết quả chỉ mang tính tham khảo. Vui lòng đối chiếu với thông tin chính thức của Công ty Xổ số Kiến thiết trước khi đổi thưởng.'));
  });
  rebuild();
  window.addEventListener('popstate', rebuild);
  window.addEventListener('pageshow', function (e) { if (e.persisted) rebuild(); });
  new MutationObserver(rebuild).observe(form, {attributes:true, attributeFilter:['data-page-date']});
  var results = $('.results-content');
  if (results) new MutationObserver(function (changes) {
    if (changes.some(function (c) {
      return c.target === results || c.target.matches('.results, article.rcard, .table-wrap, .table-wrap tbody') || c.target.closest('tr[data-prize], thead, .series') || c.type === 'attributes';
    })) rebuild();
  }).observe(results, {subtree:true, childList:true, attributes:true, attributeFilter:['data-station-id','data-complete','data-n','data-status','data-draw-date','data-region','data-name']});
})();
