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
    if (url.href !== window.location.href) history.pushState(null, '', url.pathname + url.search + url.hash);
    sortResultsByRegion(region, anchor);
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
    var baseHref = liveStrip.getAttribute('data-live-href') || 'truc-tiep/index.html';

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
      return heads.map(function (th, i) { return { index: i, name: th.getAttribute('data-name') || ('Đài ' + (i + 1)) }; });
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

  function ticketLength(card) {
    return entries(card).reduce(function (m, e) { return Math.max(m, e.n.length); }, 0);
  }

  /* ---------- Hiển thị Đầy đủ / 2 số cuối / 3 số cuối ---------- */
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
  var form = $('[data-check-form]');
  if (form && cards.length) {
    var input = $('#check-ticket');
    var select = $('[data-check-station]');
    var out = $('[data-check-result]');

    cards.forEach(function (card, ci) {
      var cols = columns(card);
      var group = el('optgroup');
      group.label = card.getAttribute('data-check-label') || card.getAttribute('data-name') || card.getAttribute('data-region');
      if (cols.length === 1 && !$$('thead th[data-col]', card).length) {
        var only = el('option', null, group.label);
        only.value = ci + ':0';
        select.appendChild(only);
        return;
      }
      cols.forEach(function (c) {
        var o = el('option', null, c.name);
        o.value = ci + ':' + c.index;
        group.appendChild(o);
      });
      select.appendChild(group);
    });

    var say = function (cls, build) {
      out.className = 'check__result' + (cls ? ' ' + cls : '');
      out.textContent = '';
      build(out);
    };
    var clearHits = function () { $$('.n.is-hit').forEach(function (n) { n.classList.remove('is-hit'); }); };

    input.addEventListener('input', function () { input.value = input.value.replace(/\D/g, ''); });

    /* ---- Nút "Thử nhanh" ----
       Dựng từ CHÍNH kết quả đang hiển thị (không có số cứng): với mỗi độ dài vé có trên trang (miền Bắc 5 số, miền Trung/Nam 6 số)
       lấy số giải đặc biệt của thẻ đầu tiên, cộng thêm một số không trùng giải nào. Bấm nút = điền số vé, chọn "Tất cả đài" rồi
       gửi form — tức chạy đúng thuật toán dò ở bên dưới, không có logic dò riêng. */
    (function buildSamples() {
      var host = $('[data-check-samples]');
      if (!host) return;
      var found = [];
      var seenLen = {};
      cards.forEach(function (card) {
        var db = entries(card).filter(function (e) { return e.prize === 'DB' && /^\d+$/.test(e.n); })[0];
        if (!db || seenLen[db.n.length]) return;
        seenLen[db.n.length] = true;
        found.push({ ticket: db.n, label: db.n + ' (ĐB ' + (card.getAttribute('data-name') || '') + ')' });
      });
      if (!found.length) return;

      var all = [];
      cards.forEach(function (card) { entries(card).forEach(function (e) { all.push(e.n); }); });
      var missLen = found[0].ticket.length, miss = '', k = 0;
      for (k = 0; k < 1000; k++) {                                       // số đầu tiên không trùng đuôi giải nào
        var cand = String(123456 + k * 7919).slice(0, missLen);
        while (cand.length < missLen) cand += '0';
        if (!all.some(function (n) { return n.length <= cand.length && cand.slice(-n.length) === n; })) { miss = cand; break; }
      }
      if (miss) found.push({ ticket: miss, label: miss + ' (không trúng)' });

      found.forEach(function (f) {
        var b = el('button', 'sample-chip', f.label);
        b.type = 'button';
        b.setAttribute('data-sample', f.ticket);
        host.appendChild(b);
      });
      host.hidden = false;
      host.addEventListener('click', function (ev) {
        var chip = ev.target.closest && ev.target.closest('[data-sample]');
        if (!chip) return;
        input.value = chip.getAttribute('data-sample');
        select.value = 'all';
        if (form.requestSubmit) form.requestSubmit();
        else form.dispatchEvent(new Event('submit', { cancelable: true }));
      });
    })();

    form.addEventListener('submit', function (ev) {
      ev.preventDefault();
      clearHits();
      var ticket = input.value.replace(/\D/g, '');
      var pick = select.value;

      if (!ticket) {
        say('is-error', function (o) { o.textContent = 'Hãy nhập số vé cần dò.'; });
        input.focus();
        return;
      }

      var lens = [];
      var hits = [];
      var compared = 0;

      cards.forEach(function (card, ci) {
        var len = ticketLength(card);
        if (len && lens.indexOf(len) < 0) lens.push(len);
        if (ticket.length !== len) return;
        var cols = columns(card);
        entries(card).forEach(function (e) {
          if (pick !== 'all' && pick !== ci + ':' + e.col) return;
          if (ticket.length >= e.n.length && ticket.slice(-e.n.length) === e.n) {
            var col = cols.filter(function (c) { return c.index === e.col; })[0];
            hits.push({ e: e, where: col ? col.name : '', region: card.getAttribute('data-name') });
          }
        });
        compared++;
      });

      if (!compared) {
        lens.sort();
        say('is-error', function (o) {
          o.textContent = 'Số vé bạn nhập có ' + ticket.length + ' chữ số, chưa khớp đài nào trên trang này. ' +
            'Số vé cần có ' + lens.join(' hoặc ') + ' chữ số.';
        });
        return;
      }

      if (!hits.length) {
        say('', function (o) {
          o.appendChild(el('strong', null, 'Vé ' + ticket + ' chưa trúng giải nào trên bảng này.'));
          o.appendChild(el('small', null, 'Chưa tính giải phụ đặc biệt và giải khuyến khích. Hãy đối chiếu thêm với kết quả chính thức.'));
        });
        return;
      }

      hits.sort(function (a, b) { return (PRIORITY[a.e.prize] || 99) - (PRIORITY[b.e.prize] || 99); });
      hits.forEach(function (h) { h.e.el.classList.add('is-hit'); });

      say('is-win', function (o) {
        o.appendChild(el('strong', null, 'Vé ' + ticket + ' trùng ' + hits.length + ' giải:'));
        var ul = el('ul');
        hits.forEach(function (h) {
          ul.appendChild(el('li', null, h.e.prizeName + ' — ' + h.where + ' (' + h.e.n + ')'));
        });
        o.appendChild(ul);
        o.appendChild(el('small', null, 'Kết quả chỉ mang tính tham khảo. Hãy đối chiếu với thông tin chính thức trước khi đổi thưởng.'));
      });

      hits[0].e.el.scrollIntoView({ block: 'center', behavior: reduceMotion ? 'auto' : 'smooth' });
    });
  }
})();
