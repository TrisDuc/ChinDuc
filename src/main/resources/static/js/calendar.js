/* Xổ Số Chín Đức — bộ chọn ngày xem kết quả.
   Hai nơi chọn ngày dùng CHUNG một lưới ngày và CHUNG một quy tắc điều hướng:
     - lịch tháng cố định bên cạnh (.cal, chỉ hiện ở máy tính);
     - popup nhỏ mở từ nút ngày giữa thanh điều hướng tuần ([data-cal-open], có ở mọi cỡ màn hình).

   Site là HTML tĩnh, mỗi trang được sinh ở một thời điểm nên data-min / data-max ghi trong trang chỉ là cửa sổ điều hướng
   LÚC SINH TRANG (cũ dần theo thời gian). Vì vậy KHÔNG dùng chúng để khoá ngày:
     - chọn tự do mọi ngày từ FLOOR đến HÔM NAY (giờ Việt Nam, lấy từ đồng hồ trình duyệt; nếu data-max mới hơn thì lấy data-max).
       Chỉ ngày tương lai bị khoá (chưa có kết quả). Ngày chưa có file thì CloudFront trả trang 404 riêng;
     - trang một đài (có data-open = các ngày đài đã mở thưởng trong cửa sổ lúc sinh trang): chỉ dùng để biết đài mở vào THỨ MẤY
       (lịch đài lặp theo tuần). Ngày được bấm luôn được quy về kỳ mở thưởng của đài TRONG CÙNG TUẦN (Thứ Hai → Chủ Nhật);
       tuần đó không có kỳ nào (chưa tới) thì lấy kỳ gần nhất;
     - các trang khác: bấm ngày nào mở ngày đó. */
(function () {
  'use strict';

  var root = document.querySelector('[data-cal]');
  if (!root) return;
  var pop = document.querySelector('[data-cal-pop]');

  var $ = function (s, r) { return (r || root).querySelector(s); };
  var el = function (tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text != null) n.textContent = text;
    return n;
  };
  var pad = function (n) { return n < 10 ? '0' + n : String(n); };
  var ISO_RE = /^\d{4}-\d{2}-\d{2}$/;
  var iso = function (y, m, d) { return y + '-' + pad(m) + '-' + pad(d); };
  var DOW = ['T2', 'T3', 'T4', 'T5', 'T6', 'T7', 'CN'];                       // tuần bắt đầu từ Thứ Hai
  var WEEKDAY = ['Thứ Hai', 'Thứ Ba', 'Thứ Tư', 'Thứ Năm', 'Thứ Sáu', 'Thứ Bảy', 'Chủ nhật'];

  /* ---------- Ngày tháng (tính theo UTC để không lệch vì giờ mùa hè) ---------- */
  function utc(s) { return Date.UTC(+s.slice(0, 4), +s.slice(5, 7) - 1, +s.slice(8, 10)); }
  function fromUtc(ms) { var d = new Date(ms); return iso(d.getUTCFullYear(), d.getUTCMonth() + 1, d.getUTCDate()); }
  function addDays(s, n) { return fromUtc(utc(s) + n * 86400000); }
  function dowIdx(s) { return (new Date(utc(s)).getUTCDay() + 6) % 7; }       // 0 = Thứ Hai … 6 = Chủ Nhật
  function display(s) { return s.slice(8, 10) + '/' + s.slice(5, 7) + '/' + s.slice(0, 4); }

  /* ---------- Cấu hình do máy chủ ghi vào trang ---------- */
  var base = root.getAttribute('data-base') || '';
  var slug = root.getAttribute('data-slug');
  var latestPath = root.getAttribute('data-latest');
  /* Ngày sớm nhất cho phép chọn. Đặt data-floor trên .cal để đổi; không dùng data-min (chỉ là cửa sổ lúc sinh trang). */
  var MIN = root.getAttribute('data-floor');
  if (!ISO_RE.test(MIN || '')) MIN = '2000-01-01';
  /* Hôm nay theo giờ Việt Nam (UTC+7), không phụ thuộc múi giờ máy người dùng. */
  var TODAY = fromUtc(Date.now() + 7 * 3600000);
  var SERVER_MAX = root.getAttribute('data-max');
  if (!ISO_RE.test(SERVER_MAX || '')) SERVER_MAX = TODAY;
  var MAX = SERVER_MAX > TODAY ? SERVER_MAX : TODAY;                 // ngày muộn nhất được chọn
  if (MIN > MAX) MIN = MAX;
  var open = (root.getAttribute('data-open') || '').split(',').filter(function (s) { return ISO_RE.test(s); }).sort();
  var openDow = {};                                                    // thứ nào trong tuần đài mở thưởng (0 = Thứ Hai)
  open.forEach(function (s) { openDow[dowIdx(s)] = true; });
  function isOpen(s) { return !!openDow[dowIdx(s)]; }

  function pageDate() {
    var a = root.getAttribute('data-selected');
    if (ISO_RE.test(a || '')) return a;
    var p = /(\d{4})\/(\d{2})\/(\d{2})\/(?:index\.html)?$/.exec(window.location.pathname);
    return p ? p[1] + '-' + p[2] + '-' + p[3] : clamp(SERVER_MAX);
  }
  var selected = pageDate();

  /* ---------- Quy tắc điều hướng ---------- */
  function clamp(s) { return s < MIN ? MIN : (s > MAX ? MAX : s); }

  function nearest(list, s) {            // ngày gần nhất; cách đều thì lấy ngày sớm hơn (list tăng dần)
    var best = list[0], gap = Infinity;
    list.forEach(function (d) {
      var g = Math.abs(utc(d) - utc(s));
      if (g < gap) { best = d; gap = g; }
    });
    return best;
  }

  /* Các kỳ mở thưởng của đài trong khoảng [from, to] (cắt theo [MIN, MAX]), tăng dần. */
  function openBetween(from, to) {
    var out = [], d = from < MIN ? MIN : from, end = to > MAX ? MAX : to;
    while (d <= end) {
      if (isOpen(d)) out.push(d);
      d = addDays(d, 1);
    }
    return out;
  }

  /* Ngày thực sự được mở khi người dùng chọn ngày s. */
  function resolve(s) {
    if (!open.length) return clamp(s);
    if (isOpen(s)) return s;
    var start = addDays(s, -dowIdx(s));
    var sameWeek = openBetween(start, addDays(start, 6));
    if (sameWeek.length) return nearest(sameWeek, s);
    var around = openBetween(addDays(s, -7), addDays(s, 7));      // tuần đó chưa có kỳ nào: lấy kỳ gần nhất
    return around.length ? nearest(around, s) : clamp(s);
  }

  function latestDate() {
    if (!open.length) return MAX;
    var back = openBetween(addDays(MAX, -7), MAX);                 // kỳ mở thưởng gần nhất tính đến hôm nay
    return back.length ? back[back.length - 1] : MAX;
  }

  function pathFor(s) { return slug + '/' + s.replace(/-/g, '/') + (latestPath && latestPath.endsWith('index.html') ? '/index.html' : '/'); }

  function goTo(s) {
    var target = resolve(s);
    if (target === selected) { closePop(); return; }       // đang ở đúng trang đó
    window.location.href = base + pathFor(target);
  }
  function goLatest() {
    if (latestDate() === selected) { closePop(); return; }
    window.location.href = base + (latestPath || pathFor(latestDate()));
  }

  /* ---------- Vẽ lưới ngày (dùng chung cho lịch bên cạnh và popup) ---------- */
  function renderDays(host, y, m) {
    host.textContent = '';
    var first = dowIdx(iso(y, m, 1));
    var dim = new Date(Date.UTC(y, m, 0)).getUTCDate();
    var prevDim = new Date(Date.UTC(y, m - 1, 0)).getUTCDate();
    var grid = el('div', 'cal__grid');
    grid.setAttribute('role', 'group');
    grid.setAttribute('aria-label', 'Tháng ' + m + ' năm ' + y);
    DOW.forEach(function (w, i) { var h = el('span', 'cal__dow', w); h.title = WEEKDAY[i]; grid.appendChild(h); });

    var i, d, tail = (7 - (first + dim) % 7) % 7;
    for (i = 0; i < first; i++) grid.appendChild(outside(prevDim - first + 1 + i));
    for (d = 1; d <= dim; d++) grid.appendChild(dayButton(iso(y, m, d), d, m, y));
    for (i = 1; i <= tail; i++) grid.appendChild(outside(i));

    grid.addEventListener('click', function (e) {
      var b = e.target.closest && e.target.closest('button[data-date]');
      if (b && !b.disabled) goTo(b.getAttribute('data-date'));
    });
    grid.addEventListener('keydown', function (e) {   // phím mũi tên giữa các ngày trong lưới
      var step = { ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7 }[e.key];
      if (!step || !e.target.matches('button[data-date]')) return;
      var all = Array.prototype.slice.call(grid.querySelectorAll('button.cal__day'));
      var k = all.indexOf(e.target) + step;
      if (k >= 0 && k < all.length && !all[k].disabled) { e.preventDefault(); all[k].focus(); }
    });
    host.appendChild(grid);

    function outside(n) { var o = el('span', 'cal__day is-outside', String(n)); o.setAttribute('aria-hidden', 'true'); return o; }
  }

  function dayButton(s, d, m, y) {
    var out = s < MIN || s > MAX;
    var cls = 'cal__day' + (s === selected ? ' is-selected' : '') + (s === TODAY ? ' is-today' : '') +
      (open.length && isOpen(s) ? ' is-open' : '') + (out ? ' is-disabled' : '');
    var b = el('button', cls, String(d));
    b.type = 'button';
    b.setAttribute('data-date', s);
    var label = WEEKDAY[dowIdx(s)] + ', ' + pad(d) + '/' + pad(m) + '/' + y;
    if (out) {
      b.disabled = true;
      label += s > MAX ? ' (chưa tới ngày)' : ' (ngoài phạm vi)';
    } else {
      var t = resolve(s);
      if (t !== s) {                                  // ngày không phải kỳ của đài: cho biết sẽ mở ngày nào
        b.title = 'Mở kỳ ' + display(t);
        label += ' — mở kỳ ' + WEEKDAY[dowIdx(t)] + ', ' + display(t);
      } else if (open.length && isOpen(s)) {
        b.title = 'Đài mở thưởng';
      }
    }
    b.setAttribute('aria-label', label);
    if (s === selected) b.setAttribute('aria-current', 'date');
    return b;
  }

  /* ---------- Tháng được phép xem ---------- */
  var minM = { y: +MIN.slice(0, 4), m: +MIN.slice(5, 7) };
  var maxM = { y: +MAX.slice(0, 4), m: +MAX.slice(5, 7) };
  var key = function (v) { return v.y * 12 + v.m; };
  function shift(v, delta) {
    var t = (v.y * 12 + (v.m - 1)) + delta;
    return { y: Math.floor(t / 12), m: (t % 12) + 1 };
  }
  function limit(v) { return key(v) < key(minM) ? { y: minM.y, m: minM.m } : (key(v) > key(maxM) ? { y: maxM.y, m: maxM.m } : v); }
  var canPrev = function (v) { return key(v) > key(minM); };
  var canNext = function (v) { return key(v) < key(maxM); };

  /* ---------- Lịch bên cạnh ---------- */
  var body = $('[data-cal-body]'), title = $('[data-cal-title]');
  var prevBtn = $('[data-cal-prev]'), nextBtn = $('[data-cal-next]');
  var view = limit({ y: +selected.slice(0, 4), m: +selected.slice(5, 7) });

  function renderInline() {
    title.textContent = 'Tháng ' + view.m + ', ' + view.y;
    prevBtn.disabled = !canPrev(view);
    nextBtn.disabled = !canNext(view);
    renderDays(body, view.y, view.m);
  }
  prevBtn.addEventListener('click', function () { if (canPrev(view)) { view = shift(view, -1); renderInline(); } });
  nextBtn.addEventListener('click', function () { if (canNext(view)) { view = shift(view, 1); renderInline(); } });

  /* ---------- Popup ---------- */
  var trigger = null, pv = { y: 0, m: 0 };
  var popDays, popPrev, popNext, popMonth, popYear, popNote, popToday;

  function closePop() { if (pop && pop.open) pop.close(); }

  if (pop) {
    popDays = $('[data-pop-days]', pop);
    popPrev = $('[data-pop-prev]', pop);
    popNext = $('[data-pop-next]', pop);
    popMonth = $('[data-pop-month]', pop);
    popYear = $('[data-pop-year]', pop);
    popNote = $('[data-pop-note]', pop);
    popToday = $('[data-cal-today]', pop);

    for (var y = minM.y; y <= maxM.y; y++) popYear.appendChild(new Option(String(y), String(y)));
    if (open.length) {
      popNote.textContent = 'Chấm đỏ là ngày đài mở thưởng. Bấm ngày khác sẽ mở kỳ của đài trong cùng tuần.';
      popNote.hidden = false;
    }
    popToday.textContent = latestDate() === MAX ? 'Hôm nay' : 'Mới nhất';

    popPrev.addEventListener('click', function () { if (canPrev(pv)) { pv = shift(pv, -1); renderPop(); } });
    popNext.addEventListener('click', function () { if (canNext(pv)) { pv = shift(pv, 1); renderPop(); } });
    popYear.addEventListener('change', function () { pv = limit({ y: +popYear.value, m: pv.m }); renderPop(); });
    popMonth.addEventListener('change', function () { pv = limit({ y: pv.y, m: +popMonth.value }); renderPop(); });
    popToday.addEventListener('click', goLatest);
    $('[data-cal-close]', pop).addEventListener('click', closePop);
    pop.addEventListener('click', function (e) { if (e.target === pop) closePop(); });      // bấm ra ngoài
    pop.addEventListener('close', function () { pop.style.cssText = ''; trigger = null; });
  }

  function renderPop() {
    popYear.value = String(pv.y);
    popMonth.textContent = '';
    var from = pv.y === minM.y ? minM.m : 1, to = pv.y === maxM.y ? maxM.m : 12;
    for (var m = from; m <= to; m++) popMonth.appendChild(new Option('Tháng ' + m, String(m)));
    popMonth.value = String(pv.m);
    popPrev.disabled = !canPrev(pv);
    popNext.disabled = !canNext(pv);
    renderDays(popDays, pv.y, pv.m);
  }

  /* Máy tính: popup nằm ngay dưới nút vừa bấm. Điện thoại: CSS đặt popup trượt từ đáy màn hình. */
  function placePop() {
    pop.style.cssText = '';
    if (!trigger || window.innerWidth < 640) return;
    var r = trigger.getBoundingClientRect(), w = pop.offsetWidth, h = pop.offsetHeight, gap = 8;
    var left = Math.max(gap, Math.min(r.left + r.width / 2 - w / 2, window.innerWidth - w - gap));
    var top = r.bottom + 6;
    if (top + h > window.innerHeight - gap) top = r.top - h - 6 >= gap ? r.top - h - 6 : Math.max(gap, window.innerHeight - h - gap);
    pop.style.inset = 'auto';
    pop.style.margin = '0';
    pop.style.left = left + 'px';
    pop.style.top = top + 'px';
  }

  function openPop(btn) {
    if (!pop) return;
    trigger = btn || null;
    pv = limit({ y: +selected.slice(0, 4), m: +selected.slice(5, 7) });
    renderPop();
    if (pop.showModal) pop.showModal(); else pop.setAttribute('open', '');
    placePop();
    var focus = $('.cal__day.is-selected', pop) || $('button.cal__day:not(:disabled)', pop);
    if (focus) focus.focus({ preventScroll: true });
  }
  window.addEventListener('resize', function () { if (pop && pop.open) placePop(); });

  Array.prototype.forEach.call(document.querySelectorAll('[data-cal-open]'), function (btn) {
    btn.hidden = false;
    btn.addEventListener('click', function () { openPop(btn); });
  });
  Array.prototype.forEach.call(document.querySelectorAll('[data-cal-fallback]'), function (n) { n.hidden = true; });

  /* ---------- Khởi tạo ---------- */
  renderInline();
  root.hidden = false;

  /* Màn hình hẹp: thanh tuần cuộn ngang — đưa ngày đang xem vào giữa. */
  Array.prototype.forEach.call(document.querySelectorAll('.weeknav'), function (nav) {
    var cur = nav.querySelector('.weeknav__item--current');
    if (cur && nav.scrollWidth > nav.clientWidth) {
      nav.scrollLeft += cur.getBoundingClientRect().left - nav.getBoundingClientRect().left - (nav.clientWidth - cur.offsetWidth) / 2;
    }
  });
})();
