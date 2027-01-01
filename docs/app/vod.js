// The movies and shows that come with someone's own IPTV playlists, for the web version. They can be
// looked through by the provider's categories, and a title's usual page offers the provider's copy
// among the ways to watch it. The app's Vod.java does the same; the names come out alike.
window.PhoneTVVod = function (kit, tv) {
  'use strict';
  var el = kit.el, button = kit.button, page = kit.page, HOUR = 3600000, NONE = 'Everything else', HIDE = 'vod:';
  var lists = {}, busy = {}, names = {}, chosen = {}, infos = {};

  // ---------------------------------------------------------------- names

  // What providers put in front of names: languages, countries, qualities. Only these, or "CSI: Miami" would be Miami.
  var C = 'EN|ENG|US|USA|UK|CA|FR|FRA|QC|DE|GER|ES|ESP|LAT|MX|PT|BR|IT|ITA|NL|BE|PL|RO|TR|AR|ARA|IN|HI|TA|TE|ML|PK|RU|UA|GR|AL|EX|SE|NO|DK|FI|HU|CZ|SK|BG|RS|HR|BA|SI|IR|FA|KU|KR|KO|JP|CN|ZH|TH|VN|PH|ID|IL|HE|AU|NZ|IE|CH|AT|AF|NF|AMZ|D\\+|A\\+|P\\+|4K|UHD|FHD|HD|3D|MULTI|SUB|VO|VF|VOST(?:FR)?';
  var FRONT = new RegExp('^\\s*(?:[|\\[(\\u2503]\\s*[\\p{L}\\p{N}+ -]{2,10}\\s*[|\\])\\u2503]\\s*[-:]?|(?!IT\\W+[Cc]hapter)(?:' + C + ')(?:[-/ ](?:' + C + '))?\\s*(?:[:|\\u2503]|\\s-\\s))\\s*(?=\\S)', 'u');
  var BACK = /(?:\s*[[(][^\])]*[\])]|\s+(?:4K|UHD|FHD|HD|SD|HEVC|H\.?26[45]|x26[45]|2160p|1080p|720p|480p|MULTI|VOSTFR|VOST|VF|DUBBED|SUBBED|HDCAM|CAM))\s*$/i;
  var EPISODE = /^(.*?)[\s._|-]*\b(?:S\s*(\d{1,3})\s*[._ -]?\s*E(?:P)?\s*(\d{1,4})|(\d{1,2})x(\d{1,3}))\b[\s:._-]*(.*)$/i;
  function named(raw) {
    var t = String(raw || '').trim(), year = '', hit = null, m, re = /[([]\s*((?:19|20)\d\d)\s*[)\]]|\s[-|]\s*((?:19|20)\d\d)\s*$/g, i, less;
    while ((m = re.exec(t))) { hit = m; year = m[1] || m[2]; }
    if (hit && hit.index > 0) t = (t.slice(0, hit.index) + ' ' + t.slice(hit.index + hit[0].length)).trim();
    for (i = 0; i < 3; i++) { less = t.replace(FRONT, '').trim(); if (!less || less === t) break; t = less; }
    for (i = 0; i < 4; i++) { less = t.replace(BACK, '').trim(); if (!less || less === t) break; t = less; }
    return [t || String(raw).trim(), year];
  }
  function episode(raw) { var m = EPISODE.exec(raw || ''); return m && m[1].trim() ? [m[1].trim(), +(m[2] || m[4]), +(m[3] || m[5]), m[6].trim()] : null; }
  function year(s) { var m = /^((?:19|20)\d\d)/.exec(String(s || '')); return m ? m[1] : ''; }
  function near(a, b) { return !a || !b || Math.abs(a - b) <= 1; }
  function web(u) { u = String(u || '').trim(); return /^https?:\/\//i.test(u) ? (location.protocol === 'https:' ? u.replace(/^http:/i, 'https:') : u) : ''; }

  // ---------------------------------------------------------------- the lists

  /** Films and episodes out of an M3U, made up into films and shows. */
  function fromM3u(found) {
    var out = [], have = {};
    found.forEach(function (c) {
      var ep = episode(c.name), n = named(ep ? ep[0] : c.name), g = c.group;
      if (!ep) { out.push({ k: 'm', n: tv.javaHash(c.url) + tv.javaHash(c.name), t: n[0], y: n[1], g: g, p: c.logo, r: '', a: c.url, w: c.name }); return; }
      var id = tv.javaHash(tv.fold(n[0]) + n[1] + g);
      if (!have[id]) { have[id] = 1; out.push({ k: 's', n: id, t: n[0], y: n[1], g: g, p: c.logo, r: '', a: '', w: ep[0] }); }
      out.push({ k: 'e', n: id, s: ep[1], e: ep[2], t: ep[3], w: c.name, p: c.logo, a: c.url });
    });
    return out;
  }
  function keepList(p, list) {
    lists[p.id] = list; infos = {};
    p.films = list.filter(function (x) { return x.k === 'm'; }).length; p.shows = list.filter(function (x) { return x.k === 's'; }).length; p.vodAt = Date.now();
    tv.keep(true); return tv.put('vod:' + p.id, list);
  }
  function load(p) {
    if (busy[p.id] || p.kind !== 'xtream') return busy[p.id] || Promise.resolve();
    var out = [], answered = 0;
    function part(show) {
      var groups = {};
      return tv.ask(p, show ? 'get_series_categories' : 'get_vod_categories').catch(function () { return []; }).then(function (cats) {
        (Array.isArray(cats) ? cats : []).forEach(function (g) { groups[g.category_id] = g.category_name; });
        return tv.ask(p, show ? 'get_series' : 'get_vod_streams');
      }).then(function (list) {
        answered++;
        (Array.isArray(list) ? list : []).forEach(function (o) {
          var id = o && (show ? o.series_id : o.stream_id); if (id == null || !String(o.name || '').trim()) return;
          var n = named(o.name), r = parseFloat(o.rating);
          out.push({ k: show ? 's' : 'm', n: String(id), t: n[0], y: n[1] || year(o.year) || year(o.releaseDate) || year(o.release_date) || year(o.releasedate), g: groups[o.category_id] || '', p: (show ? o.cover : o.stream_icon) || '', r: r > 0 && r <= 10 ? r.toFixed(1) : '', a: show ? '' : o.container_extension || 'mp4', w: String(o.name) });
        });
      }).catch(function () { /* the other half may still answer */ });
    }
    return busy[p.id] = part(false).then(function () { return part(true); }).then(function () { delete busy[p.id]; if (answered) return keepList(p, out); p.vodAt = Date.now() - 23 * HOUR; });
  }
  function on() { return tv.store().vod !== 0; }
  function shown() { var o = tv.only(); return o ? [o] : tv.store().playlists; }
  function ready() { return tv.ready().then(function () { return Promise.all(tv.store().playlists.map(function (p) { return lists[p.id] ? null : tv.get('vod:' + p.id).then(function (l) { if (!lists[p.id]) lists[p.id] = l || []; }); })); }); }
  function refresh() {
    if (!on()) return Promise.resolve();
    return Promise.all(tv.store().playlists.filter(function (p) { return p.kind === 'xtream' && p.loaded && Date.now() - (p.vodAt || 0) > 24 * HOUR; }).map(load));
  }
  function count(show) { return on() ? shown().reduce(function (n, p) { return n + ((show ? p.shows : p.films) || 0); }, 0) : 0; }
  function groupOf(x) { return x.g || NONE; }
  function away(x) { return tv.locked(groupOf(x)) || tv.store().hiddenGroups.indexOf(HIDE + groupOf(x)) >= 0; }
  function id(p, x) { return 'iptv-' + p.id + '-' + x.k + '-' + x.n; }
  function folded(x) { if (x.f == null) Object.defineProperty(x, 'f', { value: tv.fold(x.t), enumerable: false }); return x.f; }
  function each(show, act, all) { var k = show ? 's' : 'm'; (all ? tv.store().playlists : shown()).forEach(function (p) { (lists[p.id] || []).forEach(function (x) { if (x.k === k) act(p, x); }); }); }

  // ---------------------------------------------------------------- one title

  function ours(i) { return /^iptv-/.test(i || ''); }
  function find(i) {
    var f = String(i).split(':')[0].split('-'), p = tv.playlist(f[1]), hit = null, n = f.slice(3).join('-');
    (p && lists[p.id] || []).some(function (x) { if (x.k === f[2] && x.n === n) { hit = x; return true; } return false; });
    return hit && { p: p, x: hit };
  }
  function info(p, x) {
    var key = p.id + x.k + x.n;
    if (p.kind !== 'xtream') return Promise.resolve(null);
    return infos[key] || (infos[key] = tv.ask(p, x.k === 's' ? 'get_series_info&series_id=' + x.n : 'get_vod_info&vod_id=' + x.n).catch(function () { delete infos[key]; return null; }));
  }
  function item(p, x) { return kit.item({ id: id(p, x), name: x.t, releaseInfo: x.y, imdbRating: x.r, poster: web(x.p) }, x.k === 's' ? 'series' : 'movie'); }

  /** The title's usual page when the catalog knows it; the provider's own words when it doesn't. */
  function openEntry(p, x) {
    var type = x.k === 's' ? 'series' : 'movie', here = location.hash;
    (x.y ? Promise.resolve(x.y) : info(p, x).then(function (o) { var i = o && o.info || {}; return year(i.releasedate) || year(i.releaseDate) || year(i.release_date); })).then(function (y) {
      return kit.search(type, x.t).then(function (found) {
        var same = found.filter(function (m) { return /^tt/.test(m.id) && tv.fold(m.title) === folded(x) && (!y || year(m.year) && near(y, year(m.year))); });
        same.sort(function (a, b) { return (year(b.year) === y) - (year(a.year) === y); });
        return y || same.length === 1 ? same[0] : null;
      }, function () { return null; });
    }).then(function (m) {
      if (location.hash !== here) return;
      if (!m) m = item(p, x);
      chosen[m.id] = id(p, x); names[m.id] = [m.title, year(m.year)];
      kit.go('#/title/' + type + '/' + encodeURIComponent(m.id));
    });
  }
  function eps(p, x) {
    return info(p, x).then(function (o) {
      if (!o) return (lists[p.id] || []).filter(function (e) { return e.k === 'e' && e.n === x.n; }).map(function (e) { return { s: e.s, e: e.e, t: e.t, w: e.w, a: e.a, p: e.p }; });
      var out = [], by = o.episodes || {};
      Object.keys(by).forEach(function (k) { (by[k] || []).forEach(function (e) {
        if (!e || !e.id) return; var own = episode(e.title), i = e.info || {};
        out.push({ s: +e.season || +k || 1, e: +e.episode_num || 0, t: own ? own[3] : e.title || '', w: e.title || x.w, d: i.plot || '', p: i.movie_image || '', a: address(p, 'series', e.id, e.container_extension || 'mp4') });
      }); });
      return out;
    });
  }
  function address(p, kind, n, ext) { return p.url.replace(/\/+$/, '') + '/' + kind + '/' + encodeURIComponent(p.user) + '/' + encodeURIComponent(p.pass) + '/' + n + '.' + ext; }

  /** What a title page is filled from, for one only the provider has. Same shape as the catalog's answer. */
  function meta(i) {
    return ready().then(function () {
      var f = find(i); if (!f) throw new Error('gone');
      var x = f.x;
      return Promise.all([info(f.p, x), x.k === 's' ? eps(f.p, x) : []]).then(function (two) {
        var n = two[0] && two[0].info || {}, back = Array.isArray(n.backdrop_path) ? n.backdrop_path[0] : n.backdrop_path;
        function list(s) { return String(s || '').split(/[,/]/).map(function (w) { return w.trim(); }).filter(Boolean).slice(0, 12); }
        return { meta: { id: i, name: x.t, releaseInfo: x.y, imdbRating: x.r, poster: web(x.p), background: web(back), description: n.plot || n.description || '', genres: list(n.genre), cast: list(n.cast || n.actors),
          videos: two[1].map(function (e) { return { id: i + ':' + e.s + ':' + e.e, season: e.s, episode: e.e, name: e.t, overview: e.d }; }) } };
      });
    });
  }

  /** The provider's copies of a film or an episode, as sources. {@code known} is its name and year, when the page has them. */
  function streams(type, i, known) {
    var parts = String(i).split(':'), base = parts[0], show = type === 'series';
    if (!on()) return Promise.resolve([]);
    return ready().then(function () {
      if (ours(base) || known && known[0]) return known;
      return names[base] || kit.meta(type, base).then(function (o) { var m = o.meta || {}; return [m.name || '', year(m.releaseInfo || m.year)]; }).catch(function () { return null; });
    }).then(function (n) {
      var found = [], first = find(ours(base) ? base : chosen[base] || '');
      if (first) found.push(first);
      if (!ours(base) && n && n[0]) {
        var want = tv.fold(n[0]), y = year(n[1]);
        each(show, function (p, x) { if (found.length < 8 && (folded(x) === want || y && x.f === want + ' ' + y) && near(y, x.y) && !(first && first.x === x) && !away(x)) found.push({ p: p, x: x }); }, true);
      }
      return Promise.all(found.map(function (f) {
        function one(url, raw) { return { addon: 'IPTV', name: f.p.name, title: raw + (f.x.g ? '\n' + f.x.g : ''), url: url, others: others(url, f.p) }; }
        if (!show) return [one(f.p.kind === 'xtream' ? address(f.p, 'movie', f.x.n, f.x.a) : f.x.a, f.x.w)];
        return eps(f.p, f.x).then(function (l) { return l.filter(function (e) { return e.s === +parts[1] && e.e === +parts[2]; }).map(function (e) { return one(e.a, e.w || f.x.w); }); }, function () { return []; });
      }));
    }).then(function (l) { return [].concat.apply([], l); });
  }
  /** Other addresses for the same file: secure ones, and on an iPhone the provider's HLS copy, wich Safari can play whatever the file is. */
  function others(url, p) {
    if (tv.home) { var all = [url]; if (p.kind === 'xtream' && /iPhone|iPad|iPod/.test(navigator.userAgent)) all.push(url.replace(/\.[a-z0-9]+$/i, '.m3u8')); return all.map(function (u) { return tv.addresses(u)[0]; }); }
    var out = tv.addresses(url), apple = /iPhone|iPad|iPod/.test(navigator.userAgent) || navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1;
    if (apple && p.kind === 'xtream') out = out.concat(out.map(function (u) { return u.replace(/\.[a-z0-9]+$/i, '.m3u8'); }).filter(function (u) { return out.indexOf(u) < 0; }));
    return out;
  }
  function search(q, show, most) {
    q = tv.fold(q); var out = [], have = {}; if (!q) return out;
    each(show, function (p, x) {
      var f = folded(x), at = (' ' + f).indexOf(' ' + q); if (at < 0 || have[f + x.y] || away(x)) return;
      have[f + x.y] = 1; out.push([f === q ? 0 : at === 0 ? 1 : 2, out.length, p, x]);
    });
    return out.sort(function (a, b) { return a[0] - b[0] || a[1] - b[1]; }).slice(0, most);
  }
  function poster(p, x) { var c = kit.card(item(p, x), function () { openEntry(p, x); }), line = [x.y, x.r && '\u2605 ' + x.r].filter(Boolean).join('  \u00b7  '); if (line) c.appendChild(el('span', 'dim year', line)); return c; }

  // ---------------------------------------------------------------- the page

  var at = {}, sort = 0, SORTS = ['Provider\u2019s order', 'Newest first', 'Top rated', 'Title A to Z'];
  function show(shows) {
    var box = el('div', 'live'); page.appendChild(box); box.appendChild(el('div', 'dim pad', 'Reading the list\u2026'));
    ready().then(function () { if (box.isConnected) draw(box, shows, ''); });
  }
  function draw(box, shows, typed) {
    var side = el('div', 'live-side'), main = el('div', 'live-main'), top = el('div', 'live-top vod-top'), field = el('input', 'field'), grid = el('div', 'grid vod-grid'), map = {}, order = [], wide = matchMedia('(min-width:900px)');
    each(shows, function (p, x) { var g = groupOf(x); if (tv.store().hiddenGroups.indexOf(HIDE + g) >= 0) return; if (!map[g]) { map[g] = []; order.push(g); } map[g].push([p, x]); });
    if (!map[at[shows]] || tv.shut(at[shows])) at[shows] = order.filter(function (g) { return !tv.shut(g); })[0];
    box.textContent = '';
    function pick(g, into) {
      at[shows] = g; field.value = ''; typed = '';
      [].forEach.call(side.children, function (b) { b.classList.toggle('on', b.dataset.g === g); if (!tv.shut(b.dataset.g)) b.lastChild.textContent = map[b.dataset.g].length; });
      fill(); if (into && grid.firstChild) { grid.firstChild.focus({ preventScroll: true }); grid.firstChild.scrollIntoView({ block: 'nearest' }); }
    }
    order.forEach(function (g) {
      var b = button('live-group' + (g === at[shows] ? ' on' : ''), null, function () { if (tv.shut(g)) tv.askPin(function () { pick(g); }); else pick(g); });
      b.dataset.g = g; b.appendChild(el('span', 'one', g)); b.appendChild(el('span', 'n', tv.shut(g) ? '\uD83D\uDD12' : String(map[g].length)));
      // Right goes on into the category under the remote, as it does for channels.
      b.addEventListener('keydown', function (e) {
        if (e.key !== 'ArrowRight' || !wide.matches || e.altKey || e.ctrlKey || e.metaKey) return;
        e.preventDefault(); e.stopPropagation(); if (tv.shut(g)) tv.askPin(function () { pick(g, true); }); else pick(g, true);
      });
      side.appendChild(b);
    });
    main.addEventListener('keydown', function (e) {
      var on = side.querySelector('.live-group.on'), c = e.target;
      if (e.key !== 'ArrowLeft' || !wide.matches || !on || !c.classList.contains('card') || c.previousElementSibling && c.previousElementSibling.offsetTop === c.offsetTop) return;
      e.preventDefault(); e.stopPropagation(); on.focus({ preventScroll: true }); on.scrollIntoView({ block: 'nearest' });
    });
    field.type = 'search'; field.placeholder = shows ? 'Search these shows' : 'Search these movies'; field.value = typed; field.setAttribute('aria-label', field.placeholder);
    var wait = 0; field.addEventListener('input', function () { clearTimeout(wait); wait = setTimeout(function () { typed = field.value.trim(); fill(); }, 200); });
    var by = button('pill', SORTS[sort], function () { sort = (sort + 1) % SORTS.length; by.textContent = SORTS[sort]; fill(); });
    top.appendChild(el('h2', 'one', shows ? 'Shows' : 'Movies')); top.appendChild(field); top.appendChild(by);
    top.appendChild(button('pill', 'Category\u2026', function () {
      var g = at[shows], off = tv.store().hiddenGroups;
      kit.notice(g, 'A hidden category leaves this list. A locked one asks for a PIN and stays out of search.', [
        ['Hide this category', function () { off.push(HIDE + g); tv.keep(); draw(box, shows, ''); }],
        [tv.locked(g) ? 'Unlock it for good' : 'Lock with a PIN', function () { tv.askPin(function () { tv.lock(g, !tv.locked(g)); draw(box, shows, ''); }); }]]
        .concat(off.some(function (h) { return h.indexOf(HIDE) === 0; }) ? [['Show the hidden ones again', function () { tv.store().hiddenGroups = off.filter(function (h) { return h.indexOf(HIDE) !== 0; }); tv.keep(); draw(box, shows, ''); }]] : []));
    }));
    var back = el('a', 'pill', 'Channels'); back.href = '#/live'; top.appendChild(back);
    main.appendChild(top); main.appendChild(grid); box.appendChild(side); box.appendChild(main);
    function fill() {
      var list = typed ? search(typed, shows, 240).map(function (x) { return [x[2], x[3]]; }) : (map[at[shows]] || []).slice(), n = 0;
      if (!typed && sort) list.sort(function (a, b) { return sort === 1 ? (b[1].y || 0) - (a[1].y || 0) : sort === 2 ? (b[1].r || 0) - (a[1].r || 0) : a[1].t.localeCompare(b[1].t); });
      grid.textContent = '';
      if (!list.length) { grid.appendChild(el('div', 'dim', typed ? 'Nothing by that name in your playlists.' : 'Nothing in this category.')); return; }
      var end = el('div', 'live-end'), eye = new IntersectionObserver(function (e) { if (e[0].isIntersecting) { more(); if (end.isConnected) { eye.unobserve(end); eye.observe(end); } } }, { rootMargin: '900px' });
      grid.appendChild(end);
      function more() { var to = Math.min(list.length, n + 60); for (; n < to; n++) grid.insertBefore(poster(list[n][0], list[n][1]), end); if (n >= list.length) { eye.disconnect(); end.remove(); } }
      more(); if (end.isConnected) eye.observe(end);
    }
    fill();
  }
  /** A row of the provider's own titles for the search page. */
  function results(q, into) {
    if (!count(false) && !count(true)) return Promise.resolve(0);
    return ready().then(function () {
      var hits = search(q, false, 15).concat(search(q, true, 15)); if (!hits.length || !into.isConnected) return 0;
      into.appendChild(el('h2', 'rowtitle', 'In your IPTV playlists')); var grid = el('div', 'grid'); into.appendChild(grid);
      hits.forEach(function (h) { grid.appendChild(poster(h[2], h[3])); }); return hits.length;
    });
  }

  return { show: show, count: count, refresh: refresh, loading: function () { return Object.keys(busy).length > 0; }, took: function (p, films) { return keepList(p, fromM3u(films)); }, streams: streams, meta: meta, ours: ours, results: results,
    chose: function (i) { return !!chosen[String(i).split(':')[0]]; }, any: function () { return count(false) + count(true) > 0; },
    drop: function (p) { delete lists[p.id]; tv.drop('vod:' + p.id); }, forget: function () { lists = {}; names = {}; chosen = {}; infos = {}; }, test: { named: named, episode: episode } };
};
