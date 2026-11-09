// VELA MUSE public site: header, menu, reveal-on-scroll and the live salon / service menu.
(function () {
  var top = document.querySelector('.top');
  function onScroll() { if (top) top.classList.toggle('scrolled', window.scrollY > 8); }
  window.addEventListener('scroll', onScroll, { passive: true });
  onScroll();

  var btn = document.querySelector('.menu-btn');
  var nav = document.getElementById('site-nav');
  if (btn && nav) {
    btn.addEventListener('click', function () {
      var open = nav.classList.toggle('open');
      btn.setAttribute('aria-expanded', open ? 'true' : 'false');
    });
    nav.addEventListener('click', function (e) {
      if (e.target.tagName === 'A') { nav.classList.remove('open'); btn.setAttribute('aria-expanded', 'false'); }
    });
  }

  var items = document.querySelectorAll('.reveal');
  if ('IntersectionObserver' in window) {
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (en) { if (en.isIntersecting) { en.target.classList.add('in'); io.unobserve(en.target); } });
    }, { rootMargin: '0px 0px -8% 0px' });
    items.forEach(function (el) { io.observe(el); });
  } else {
    items.forEach(function (el) { el.classList.add('in'); });
  }

  // ---------- live menu (public, no sign-in)
  var menu = document.getElementById('menu-grid');
  var chips = document.getElementById('menu-chips');
  var salonsBox = document.getElementById('salon-list');
  if (!menu && !salonsBox) return;

  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
  function usd(n) { return n == null ? '' : '$' + (Math.round(n) === n ? n : n.toFixed(2)); }
  function time12(hhmm) {
    if (!hhmm) return '';
    var p = hhmm.split(':'), h = +p[0], m = p[1];
    return (h % 12 || 12) + ':' + m + ' ' + (h >= 12 ? 'PM' : 'AM');
  }
  function mins(n) { return n >= 60 ? (Math.floor(n / 60) + ' hr' + (n % 60 ? ' ' + (n % 60) + ' min' : '')) : n + ' min'; }
  function img(url) {
    if (!url) return '';
    if (url.indexOf('/catalog/images/') === 0) return '/api/v1' + url;
    return /^https:\/\//.test(url) ? url : '';
  }
  function get(path) {
    return fetch('/api/v1/public/catalog/' + path, { headers: { Accept: 'application/json' } })
      .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); })
      .then(function (j) { return j.data || []; });
  }

  var all = [];
  var active = 'All';
  function renderMenu() {
    var list = active === 'All' ? all : all.filter(function (s) { return s.category === active; });
    if (!list.length) { menu.innerHTML = '<p class="muted">No services in this category yet.</p>'; return; }
    menu.innerHTML = list.slice(0, 12).map(function (s) {
      var ph = img(s.imageUrl);
      var rating = s.rating ? ' · ★ ' + s.rating + ' (' + s.reviewCount + ')' : '';
      var price = s.discountPrice != null
        ? '<span class="was">' + usd(s.price) + '</span>' + usd(s.discountPrice) : usd(s.price);
      return '<article class="svc">' +
        '<div class="ph" role="img" aria-label="' + esc(s.name) + '"' + (ph ? ' style="background-image:url(\'' + esc(ph) + '\')"' : '') + '></div>' +
        '<div class="bd"><div class="row"><h3>' + esc(s.name) + '</h3><span class="price">' + price + '</span></div>' +
        '<p class="meta">' + esc(s.category) + ' · ' + mins(s.durationMinutes) + rating + '</p>' +
        (s.description ? '<p class="muted">' + esc(s.description).slice(0, 140) + '</p>' : '') +
        '</div></article>';
    }).join('');
  }

  if (menu) {
    get('services').then(function (list) {
      all = list;
      var cats = ['All'];
      list.forEach(function (s) { if (cats.indexOf(s.category) < 0) cats.push(s.category); });
      if (chips) {
        chips.innerHTML = cats.map(function (c) {
          return '<button type="button" class="chip" aria-pressed="' + (c === active) + '" data-cat="' + esc(c) + '">' + esc(c) + '</button>';
        }).join('');
        chips.addEventListener('click', function (e) {
          var b = e.target.closest('.chip'); if (!b) return;
          active = b.getAttribute('data-cat');
          chips.querySelectorAll('.chip').forEach(function (x) { x.setAttribute('aria-pressed', x === b ? 'true' : 'false'); });
          renderMenu();
        });
      }
      renderMenu();
    }).catch(function () {
      menu.innerHTML = '<p class="muted">The menu is unavailable right now. Please try again shortly.</p>';
    });
  }

  if (salonsBox) {
    get('salons').then(function (list) {
      if (!list.length) { salonsBox.innerHTML = '<p class="muted">Salons will appear here soon.</p>'; return; }
      salonsBox.innerHTML = list.map(function (s) {
        var hours = s.todayOpen ? 'Today ' + time12(s.todayOpen) + ' – ' + time12(s.todayClose) : 'Closed today';
        var maps = 'https://www.google.com/maps/search/?api=1&query=' + encodeURIComponent((s.name || '') + ' ' + (s.address || ''));
        return '<article class="salon"><h3>' + esc(s.name) + '</h3>' +
          '<p class="muted">' + esc(s.address || '') + '</p>' +
          '<p class="' + (s.openNow ? 'open' : 'closed') + '">' + (s.openNow ? 'Open now · ' : '') + esc(hours) + '</p>' +
          '<p>' + (s.phone ? '<a href="tel:' + esc(s.phone) + '">' + esc(s.phone) + '</a> · ' : '') +
          '<a href="' + maps + '" target="_blank" rel="noopener">Directions</a></p></article>';
      }).join('');
    }).catch(function () {
      salonsBox.innerHTML = '<p class="muted">Salon details are unavailable right now.</p>';
    });
  }
})();
