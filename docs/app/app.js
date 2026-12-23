// Phone TV on the web. Everything stays in this browser: the setup (your add-ons and list) is
// kept in its storage, add-ons are asked straight from here, and nothing goes to a server of ours.
(function () {
  'use strict';
  var CINEMETA = 'https://v3-cinemeta.strem.io';
  var GENRES = ['Action', 'Adventure', 'Animation', 'Comedy', 'Crime', 'Documentary', 'Drama', 'Family', 'Fantasy', 'Horror', 'Mystery', 'Romance', 'Sci-Fi', 'Thriller'];
  var TABS = [['', 'For you'], ['movies', 'Movies'], ['shows', 'Shows'], ['list', 'Library'], ['addons', 'Add-ons'], ['setup', 'Setup']];
  var page = document.getElementById('page'), layer = document.getElementById('layer'), tabs = document.getElementById('tabs');
  var seen = {}; // titles met while browsing, so a page opens with its name and picture at once

  // ---------------------------------------------------------------- the setup

  var setup = null;
  try { setup = JSON.parse(localStorage.getItem('phonetv.setup') || 'null'); } catch (e) { setup = null; }
  var manifests = {};
  try { manifests = JSON.parse(localStorage.getItem('phonetv.manifests') || '{}'); } catch (e) { manifests = {}; }

  function tidy(s) {
    s.phoneTvSetup = 1;
    if (!Array.isArray(s.addons)) s.addons = [];
    if (!Array.isArray(s.addonsOff)) s.addonsOff = [];
    if (!s.library || typeof s.library !== 'object') s.library = {};
    if (!Array.isArray(s.library.titles)) s.library.titles = [];
    if (!Array.isArray(s.library.watched)) s.library.watched = [];
    if (!Array.isArray(s.progress)) s.progress = []; // where things were stopped, in the TV app's own form
    return s;
  }
  function keep() {
    localStorage.setItem('phonetv.setup', JSON.stringify(setup));
    try { localStorage.setItem('phonetv.manifests', JSON.stringify(manifests)); } catch (e) { /* a full store only costs a refetch */ }
  }
  function baseOf(link) { return String(link).trim().replace(/^stremio:\/\//, 'https://').replace(/\/manifest\.json.*$/, '').replace(/\/+$/, ''); }
  function addonsOn() { return setup.addons.map(baseOf).filter(function (b) { return setup.addonsOff.map(baseOf).indexOf(b) < 0; }); }

  function getJson(url) {
    return fetch(url).then(function (r) { if (!r.ok) throw new Error('The server answered ' + r.status); return r.json(); });
  }
  function manifest(base) {
    if (manifests[base]) return Promise.resolve(manifests[base]);
    return getJson(base + '/manifest.json').then(function (m) { manifests[base] = m; keep(); return m; });
  }
  function serves(m, resource, type, id) {
    var ok = false, types = m.types || [], prefixes = m.idPrefixes || null;
    (m.resources || []).forEach(function (r) {
      if (r === resource) ok = true;
      else if (r && r.name === resource) { ok = true; if (r.types) types = r.types; if (r.idPrefixes) prefixes = r.idPrefixes; }
    });
    if (!ok || (types.length && types.indexOf(type) < 0)) return false;
    return !prefixes || !prefixes.length || prefixes.some(function (p) { return id.indexOf(p) === 0; });
  }

  // ---------------------------------------------------------------- small parts

  function el(tag, cls, text) { var n = document.createElement(tag); if (cls) n.className = cls; if (text != null) n.textContent = text; return n; }
  function button(cls, text, act) { var b = el('button', cls, text); b.type = 'button'; if (act) b.addEventListener('click', act); return b; }
  function dots() { return Array.prototype.filter.call(arguments, Boolean).join('  \u00b7  '); }
  function go(hash) { location.hash = hash; }
  function item(meta, type) {
    var m = { id: meta.id, type: meta.type || type, title: meta.name || meta.title || '', year: String(meta.releaseInfo || meta.year || ''),
      genres: Array.isArray(meta.genres) ? meta.genres.slice(0, 3).join(', ') : (meta.genres || ''), rating: meta.imdbRating || meta.rating || '',
      summary: meta.description || meta.summary || '', poster: meta.poster || '', backdrop: meta.background || '' };
    if (!m.poster && /^tt/.test(m.id)) m.poster = 'https://images.metahub.space/poster/small/' + m.id + '/img';
    if (!m.backdrop && /^tt/.test(m.id)) m.backdrop = 'https://images.metahub.space/background/medium/' + m.id + '/img';
    seen[m.id] = m;
    return m;
  }
  function card(m) {
    var b = button('card', null, function () { go('#/title/' + m.type + '/' + encodeURIComponent(m.id)); });
    var img = el('img', 'poster'); img.loading = 'lazy'; img.alt = ''; if (m.poster) img.src = m.poster;
    // A poster one server doesn't answer with is asked of the next: its second host, then the larger size.
    var tries = [], hub = /^https:\/\/(images|live)\.metahub\.space\/poster\/(small|medium)\/(tt\d+)\/img$/.exec(m.poster || ''), tt = /tt\d{6,10}/.exec(m.id || '');
    if (hub) tries = ['https://' + (hub[1] === 'images' ? 'live' : 'images') + '.metahub.space/poster/' + hub[2] + '/' + hub[3] + '/img', 'https://images.metahub.space/poster/medium/' + hub[3] + '/img'];
    else if (tt) tries = ['https://images.metahub.space/poster/medium/' + tt[0] + '/img', 'https://live.metahub.space/poster/medium/' + tt[0] + '/img'];
    img.onerror = function () { var next = tries.shift(); if (next) img.src = next; else img.removeAttribute('src'); };
    b.appendChild(img); b.appendChild(el('span', 'name one', m.title));
    return b;
  }
  function row(into, title, load) {
    var box = el('section'), line = el('div', 'row');
    box.appendChild(el('h2', 'rowtitle', title)); box.appendChild(line); into.appendChild(box);
    load().then(function (items) {
      if (!items.length) { box.remove(); return; }
      items.slice(0, 30).forEach(function (m) { line.appendChild(card(m)); });
    }).catch(function () { box.remove(); });
  }
  function catalog(base, type, id, extra) {
    return getJson(base + '/catalog/' + type + '/' + encodeURIComponent(id) + (extra ? '/' + extra : '') + '.json')
      .then(function (o) { return (o.metas || []).map(function (x) { return item(x, type); }); });
  }
  function notice(title, body, buttons) {
    layer.textContent = '';
    var p = el('div', 'panel'); p.appendChild(el('h2', null, title));
    if (typeof body === 'string') p.appendChild(el('div', 'dim', body)); else if (body) p.appendChild(body);
    var acts = el('div', 'actions');
    (buttons || []).forEach(function (b) { acts.appendChild(button('pill', b[0], function () { layer.textContent = ''; if (b[1]) b[1](); })); });
    var close = button('pill primary', 'Close', function () { layer.textContent = ''; });
    acts.appendChild(close); p.appendChild(acts); layer.appendChild(p); close.focus();
  }
  function saved(id) { return setup.library.titles.some(function (t) { return t.id === id; }) || (trakt && traktData.watchlist.some(function (t) { return t.id === id; })); }

  // ---------------------------------------------------------------- pages

  function start() {
    var box = el('div', 'start');
    box.appendChild(el('h1', null, 'Phone TV on the web'));
    box.appendChild(el('div', 'dim', 'Have Phone TV on a TV or phone? In its Settings choose Save setup to a file, then open that file here. Your add-ons and list come with it. New here? Try the demo to look around first, or start fresh and add your own.'));
    var drop = el('div', 'drop');
    drop.appendChild(el('div', null, 'Drop your setup file here'));
    var acts = el('div', 'actions'); acts.style.justifyContent = 'center'; acts.style.marginTop = '14px';
    acts.appendChild(button('pill primary', 'Open a setup file', pickFile));
    acts.appendChild(button('pill', 'Try the demo', demo));
    acts.appendChild(button('pill', 'Start fresh', function () { setup = tidy({}); keep(); render(); }));
    drop.appendChild(acts); box.appendChild(drop);
    drop.addEventListener('dragover', function (e) { e.preventDefault(); drop.classList.add('over'); });
    drop.addEventListener('dragleave', function () { drop.classList.remove('over'); });
    drop.addEventListener('drop', function (e) { e.preventDefault(); drop.classList.remove('over'); if (e.dataTransfer.files[0]) readFile(e.dataTransfer.files[0]); });
    box.appendChild(el('div', 'dim', 'Phone TV comes with no content. It shows what your own add-ons offer. Everything you set up here stays in this browser; save a setup file to keep it or to carry it to another device.'));
    page.appendChild(box);
  }

  // The demo: a sample list to look around with. It brings no sources, so nothing plays untill add-ons are added.
  function demo() {
    fetch('demo-setup.json').then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); }).then(function (o) {
      setup = tidy(o);
      keep();
      go('#/'); render();
      notice('This is the demo', 'A sample list is in, so have a look around. Phone TV comes with no films or shows of its own, so nothing plays until you add your own add-ons under Add-ons. Everything in the demo can be changed or removed.');
    }).catch(function () { notice('The demo didn\u2019t load', 'Check the connection and try again, or start fresh.'); });
  }

  function pickFile() { var f = document.getElementById('file'); f.value = ''; f.onchange = function () { if (f.files[0]) readFile(f.files[0]); }; f.click(); }
  function readFile(file) {
    var r = new FileReader();
    r.onload = function () {
      var o;
      try { o = JSON.parse(r.result); } catch (e) { o = null; }
      if (!o || (!o.phoneTvSetup && !Array.isArray(o.addons))) { notice('That isn\u2019t a Phone TV setup file', 'Choose the file Phone TV saved from Settings, Save setup to a file. Its name ends in .json.'); return; }
      var had = setup;
      setup = tidy(o);
      if (had) { // opened over an existing setup: nothing already here is lost
        had.addons.forEach(function (a) { if (setup.addons.map(baseOf).indexOf(baseOf(a)) < 0) setup.addons.push(a); });
        had.library.titles.forEach(function (t) { if (!setup.library.titles.some(function (x) { return x.id === t.id; })) setup.library.titles.push(t); });
        had.progress.forEach(function (p) { // whichever side stopped later wins
          var mine = setup.progress.filter(function (x) { return x.id === p.id; })[0];
          if (!mine) setup.progress.push(p); else if ((p.updated || 0) > (mine.updated || 0)) setup.progress[setup.progress.indexOf(mine)] = p;
        });
      }
      keep();
      notice('Your setup is in', setup.addons.length + ' add-ons and ' + setup.library.titles.length + ' saved titles. Sign-ins aren\u2019t kept in a setup file, so services signed in on the TV stay there.');
      go('#/'); render();
    };
    r.readAsText(file);
  }
  function saveFile() {
    var out = JSON.parse(JSON.stringify(setup));
    out.version = out.version || 'web';
    var a = el('a'); a.href = URL.createObjectURL(new Blob([JSON.stringify(out)], { type: 'application/json' }));
    a.download = 'phone-tv-setup.json'; document.body.appendChild(a); a.click(); a.remove();
  }

  // Continue watching: what was stopped part-way, newest first, and after a finished episode the next one.
  // The list is the TV app's own, so a setup file brings it along and takes it back.
  function continueRow(into) {
    var list = setup.progress.slice().sort(function (a, b) { return (b.updated || 0) - (a.updated || 0); }), box = el('section'), line = el('div', 'row');
    list.slice(0, 20).forEach(function (p) {
      if (!p.id || !/^tt/.test(p.id)) return;
      var done = p.duration > 0 && p.position / p.duration >= 0.9, ep = /^(tt\d+):(\d+):(\d+)$/.exec(p.episodeId || ''), to, under;
      if (done) {
        if (!ep) return; // a finished film is finished
        to = ep[1] + ':' + ep[2] + ':' + (Number(ep[3]) + 1);
        under = 'Next: S' + ep[2] + ' \u00b7 E' + (Number(ep[3]) + 1);
      } else {
        to = ep ? p.episodeId : p.id;
        under = (ep ? 'S' + ep[2] + ' \u00b7 E' + ep[3] + '  \u00b7  ' : '') + Math.max(1, Math.round((p.duration - p.position) / 60000)) + ' min left';
      }
      var m = item({ id: p.id, type: p.type, name: p.title, poster: p.poster, background: p.backdrop }, p.type);
      var b = card(m), fresh = b.cloneNode(true); // the copy drops the card's own "open the title page" press
      fresh.querySelector('img').onerror = function () { this.removeAttribute('src'); };
      fresh.addEventListener('click', function () { go('#/watch/' + (ep ? 'series' : p.type || 'movie') + '/' + encodeURIComponent(to)); });
      fresh.appendChild(el('span', 'dim one', under));
      if (!done && p.duration > 0) { var bar = el('span', 'bar'), fill = el('span'); fill.style.width = Math.round(100 * p.position / p.duration) + '%'; bar.appendChild(fill); fresh.appendChild(bar); }
      line.appendChild(fresh);
    });
    if (!line.children.length) return;
    box.appendChild(el('h2', 'rowtitle', 'Continue watching')); box.appendChild(line); into.appendChild(box);
  }

  function home() {
    var hero = el('div', 'hero'); page.appendChild(hero);
    catalog(CINEMETA, 'movie', 'top').then(function (items) {
      var m = items[Math.floor(Date.now() / 3600000) % Math.min(8, items.length)];
      if (!m) return;
      var img = el('img'); img.alt = ''; img.src = m.backdrop; hero.appendChild(img);
      var w = el('div', 'words');
      w.appendChild(el('h1', null, m.title));
      w.appendChild(el('div', 'dim', dots(m.year, m.genres, m.rating && 'IMDb ' + m.rating)));
      w.appendChild(el('div', 'dim clamp', m.summary));
      var acts = el('div', 'actions');
      acts.appendChild(button('pill primary', 'Play', function () { go('#/watch/movie/' + m.id); }));
      acts.appendChild(button('pill', 'Details', function () { go('#/title/movie/' + m.id); }));
      w.appendChild(acts); hero.appendChild(w);
    }).catch(function () { hero.remove(); });
    continueRow(page);
    row(page, 'Popular movies', function () { return catalog(CINEMETA, 'movie', 'top'); });
    row(page, 'Popular shows', function () { return catalog(CINEMETA, 'series', 'top'); });
    var shown = 0;
    addonsOn().forEach(function (base) {
      manifest(base).then(function (m) {
        (m.catalogs || []).forEach(function (c) {
          var needs = (c.extra || []).some(function (x) { return x.isRequired; }) || (c.extraRequired || []).length;
          if (needs || shown >= 10) return;
          shown++;
          row(page, (c.name || c.id) + '  \u00b7  ' + m.name, function () { return catalog(base, c.type, c.id); });
        });
      }).catch(function () { /* an add-on that is down leaves no row */ });
    });
    row(page, 'Top rated movies', function () { return catalog(CINEMETA, 'movie', 'imdbRating'); });
    row(page, 'Top rated shows', function () { return catalog(CINEMETA, 'series', 'imdbRating'); });
  }

  function browse(type) {
    var chips = el('div', 'chips'), grid = el('div', 'grid'), genre = null, skip = 0;
    var more = button('pill', 'Show more', load), moreBox = el('div', 'pad'); moreBox.appendChild(more);
    function load() {
      var g = genre, from = skip, extra = [g ? 'genre=' + encodeURIComponent(g) : '', from ? 'skip=' + from : ''].filter(Boolean).join('&');
      catalog(CINEMETA, type, 'top', extra).then(function (items) {
        if (g !== genre) return;
        if (!from) grid.textContent = '';
        items.forEach(function (m) { grid.appendChild(card(m)); });
        skip = from + items.length; moreBox.hidden = !items.length;
      }).catch(function () { moreBox.hidden = true; });
    }
    ['All'].concat(GENRES).forEach(function (n) {
      var c = button('chip' + (n === 'All' ? ' on' : ''), n, function () {
        Array.prototype.forEach.call(chips.children, function (x) { x.classList.remove('on'); });
        c.classList.add('on'); genre = n === 'All' ? null : n; skip = 0; load();
      });
      chips.appendChild(c);
    });
    page.appendChild(chips); page.appendChild(grid); page.appendChild(moreBox); load();
  }

  function results(q) {
    var head = el('div', 'pad'); head.appendChild(el('h2', null, 'Results for \u201c' + q + '\u201d'));
    var note = el('div', 'dim', 'Looking\u2026'); head.appendChild(note);
    var grid = el('div', 'grid'); page.appendChild(head); page.appendChild(grid);
    var extra = 'search=' + encodeURIComponent(q), n = 0, left = 2;
    ['movie', 'series'].forEach(function (t) {
      catalog(CINEMETA, t, 'top', extra).then(function (items) { items.forEach(function (m) { grid.appendChild(card(m)); n++; }); })
        .catch(function () { }).then(function () { if (!--left) note.textContent = n ? '' : 'Nothing found. Check the spelling, or try fewer words.'; });
    });
  }

  // ---------------------------------------------------------------- library

  // The library is three things: what was saved, what was watched, and what was stopped part-way.
  // It lives in this browser. Signed in to Trakt, saves and watches go there as well and come back
  // from there, so the same history is on every device signed in to the same Trakt account.
  var TRAKT = 'https://api.trakt.tv', TRAKT_APP = 'xMP2zUN8jBPGYd-GAjuUrfycdFD6W34bFEYW_3HpDUk';
  var trakt = null, traktData = { history: [], watchlist: [], at: 0 };
  try { trakt = JSON.parse(localStorage.getItem('phonetv.trakt') || 'null'); } catch (e) { trakt = null; }
  try { traktData = JSON.parse(localStorage.getItem('phonetv.trakt.data') || 'null') || traktData; } catch (e) { /* fetched again */ }

  function traktKeep() {
    if (trakt) localStorage.setItem('phonetv.trakt', JSON.stringify(trakt)); else { localStorage.removeItem('phonetv.trakt'); localStorage.removeItem('phonetv.trakt.data'); }
  }
  function traktAsk(path, body, again) {
    var head = { 'Content-Type': 'application/json', 'trakt-api-version': '2', 'trakt-api-key': TRAKT_APP };
    if (trakt && trakt.access && !/^\/oauth\//.test(path)) head.Authorization = 'Bearer ' + trakt.access;
    return fetch(TRAKT + path, { method: body ? 'POST' : 'GET', headers: head, body: body ? JSON.stringify(body) : undefined }).then(function (r) {
      if (r.status === 401 && trakt && trakt.refresh && !again && !/^\/oauth\//.test(path)) return traktRenew().then(function () { return traktAsk(path, body, true); });
      if (!r.ok) { var e = new Error('Trakt answered ' + r.status); e.status = r.status; throw e; }
      return r.status === 204 ? {} : r.json();
    });
  }
  function traktTook(o) {
    trakt = { access: o.access_token, refresh: o.refresh_token, expires: ((o.created_at || Date.now() / 1000) + (o.expires_in || 0)) * 1000, user: trakt && trakt.user || '' };
    traktKeep();
  }
  function traktRenew() {
    return traktAsk('/oauth/token', { refresh_token: trakt.refresh, client_id: TRAKT_APP, grant_type: 'refresh_token', redirect_uri: 'urn:ietf:wg:oauth:2.0:oob' }).then(traktTook, function (e) {
      if (e.status === 400 || e.status === 401) { trakt = null; traktKeep(); } // refused for good: signed out here, so the page offers to sign in again
      throw e;
    });
  }
  // Sign in the way a TV does: a short code typed at trakt.tv on any device. No password ever comes here.
  function traktSignIn() {
    traktAsk('/oauth/device/code', { client_id: TRAKT_APP }).then(function (c) {
      var stop = false, body = el('div'), code = el('div', 'code', c.user_code), link = el('a', 'pill', 'Open trakt.tv/activate');
      link.href = c.verification_url || 'https://trakt.tv/activate'; link.target = '_blank'; link.rel = 'noopener';
      body.appendChild(el('div', 'dim', 'On this or any other device, open trakt.tv/activate and type this code. This page carries on by itself once you have.'));
      body.appendChild(code); body.appendChild(link);
      notice('Sign in to Trakt', body);
      var ends = Date.now() + (c.expires_in || 600) * 1000;
      (function wait() {
        if (stop || !layer.contains(code)) return; // the panel was closed
        if (Date.now() > ends) { notice('That code ran out', 'Start the sign-in again for a new one.'); return; }
        setTimeout(function () {
          traktAsk('/oauth/device/token', { code: c.device_code, client_id: TRAKT_APP }).then(function (o) {
            stop = true; traktTook(o);
            return traktAsk('/users/settings').then(function (me) { trakt.user = (me.user && me.user.username) || ''; traktKeep(); }, function () { });
          }).then(function () {
            layer.textContent = '';
            // Titles already saved here go up to the Trakt watchlist. Older history stays here: sending it again
            // on every sign-in would count the same watch twice on Trakt.
            return traktSend('/sync/watchlist', setup.library.titles).catch(function () { });
          }).then(traktPull).then(render, function (e) {
            if (stop) { render(); return; }
            if (e.status === 400 || e.status === 429) wait(); // still waiting for the code, or asked to slow down
            else notice('The sign-in ended', 'Trakt stopped waiting for that code. Start again for a new one.');
          });
        }, Math.max(1, c.interval || 5) * 1000);
      })();
    }, function () { notice('Trakt didn\u2019t answer', 'Try the sign-in again in a moment.'); });
  }
  // Titles and watches in the form Trakt takes. A show is only ever sent with its episode:
  // sent bare, Trakt would mark every episode of it watched.
  function traktBody(list, forHistory) {
    var movies = [], shows = [], byShow = {};
    list.forEach(function (t) {
      if (!/^tt\d+$/.test(t.id || '')) return;
      var when = forHistory && t.at ? new Date(t.at).toISOString() : undefined, ep = /S(\d+)\D+E(\d+)/.exec(t.episode || '');
      if (t.type === 'movie') { movies.push(when ? { ids: { imdb: t.id }, watched_at: when } : { ids: { imdb: t.id } }); return; }
      if (!forHistory) { shows.push({ ids: { imdb: t.id } }); return; }
      if (!ep) return;
      var show = byShow[t.id] || (byShow[t.id] = { ids: { imdb: t.id }, seasons: [] });
      var season = show.seasons.filter(function (x) { return x.number === Number(ep[1]); })[0];
      if (!season) { season = { number: Number(ep[1]), episodes: [] }; show.seasons.push(season); }
      season.episodes.push({ number: Number(ep[2]), watched_at: when });
      if (shows.indexOf(show) < 0) shows.push(show);
    });
    return movies.length || shows.length ? { movies: movies, shows: shows } : null;
  }
  function traktSend(path, list) {
    var body = trakt ? traktBody(list, /history/.test(path)) : null;
    return body ? traktAsk(path, body) : Promise.resolve();
  }
  function traktPull() {
    if (!trakt) return Promise.resolve();
    function plain(x, kind) { var m = x[kind] || {}; return { id: (m.ids || {}).imdb || '', type: kind === 'movie' ? 'movie' : 'series', title: m.title || '', year: String(m.year || '') }; }
    return Promise.all([traktAsk('/sync/history?limit=200'), traktAsk('/sync/watchlist?limit=300')]).then(function (got) {
      traktData.history = got[0].map(function (h) {
        var t = plain(h, h.type === 'movie' ? 'movie' : 'show');
        t.episode = h.episode ? 'S' + h.episode.season + ' \u00b7 E' + h.episode.number : ''; t.via = 'Trakt'; t.at = Date.parse(h.watched_at) || 0; t.times = 1;
        return t;
      }).filter(function (t) { return t.id; });
      traktData.watchlist = got[1].filter(function (w) { return w.type === 'movie' || w.type === 'show'; }).map(function (w) {
        var t = plain(w, w.type); t.savedAt = Date.parse(w.listed_at) || 0; return t;
      }).filter(function (t) { return t.id; });
      traktData.at = Date.now();
      try { localStorage.setItem('phonetv.trakt.data', JSON.stringify(traktData)); } catch (e) { /* shown this visit, fetched again next */ }
    });
  }

  /** A title has been watched: written into the history here, and on Trakt for someone signed in. */
  function watchedNow(t, episodeId, toTrakt) {
    var ep = /^tt\d+:(\d+):(\d+)$/.exec(episodeId || '');
    var w = { id: t.id, type: ep ? 'series' : t.type, title: t.title, year: t.year || '', episode: ep ? 'S' + ep[1] + ' \u00b7 E' + ep[2] : '', via: 'Phone TV web', at: Date.now(), times: 1 };
    setup.library.watched.push(w);
    if (setup.library.watched.length > 500) setup.library.watched.splice(0, setup.library.watched.length - 500);
    keep();
    if (toTrakt !== false) traktSend('/sync/history', [w]).catch(function () { });
    return w;
  }
  function saveTitle(t) {
    setup.library.titles.push(t); keep();
    traktSend('/sync/watchlist', [t]).then(function () { if (trakt) traktData.watchlist.push(t); }, function () { });
  }
  function unsaveTitle(id) {
    var gone = setup.library.titles.filter(function (t) { return t.id === id; }).concat(traktData.watchlist.filter(function (t) { return t.id === id; }));
    setup.library.titles = setup.library.titles.filter(function (t) { return t.id !== id; });
    traktData.watchlist = traktData.watchlist.filter(function (t) { return t.id !== id; });
    keep();
    if (gone.length) traktSend('/sync/watchlist/remove', [gone[0]]).catch(function () { });
  }
  function savedList() { // this browser's saves and Trakt's watchlist as one list, newest first, each title once
    var out = [], have = {};
    setup.library.titles.concat(trakt ? traktData.watchlist : []).forEach(function (t) { if (!have[t.id]) { have[t.id] = 1; out.push(t); } });
    return out.sort(function (a, b) { return (b.savedAt || 0) - (a.savedAt || 0); });
  }
  function historyList() { // the same watch told by both sides (same title, same episode, same day) is one line
    var out = [], have = {};
    setup.library.watched.concat(trakt ? traktData.history : []).sort(function (a, b) { return (b.at || 0) - (a.at || 0); }).forEach(function (w) {
      var key = w.id + '|' + (w.episode || '') + '|' + new Date(w.at || 0).toDateString();
      if (!have[key]) { have[key] = 1; out.push(w); }
    });
    return out;
  }

  function myList(part) {
    part = part === 'history' || part === 'continue' ? part : 'saved';
    var head = el('div', 'pad'); head.appendChild(el('h2', null, 'Library')); page.appendChild(head);
    // Where the library is kept, said plainly, with the one button that changes it.
    var keptLine = el('div', 'split'), words = el('div', 'dim');
    if (trakt) {
      words.textContent = 'Signed in to Trakt' + (trakt.user ? ' as ' + trakt.user : '') + '. What you finish watching or mark as watched here goes to your Trakt history, what you save goes to your watchlist, and what Trakt has from your other devices shows here.';
      keptLine.appendChild(words);
      keptLine.appendChild(button('pill', 'Refresh', function () { traktPull().then(render, function () { notice('Trakt didn\u2019t answer', 'What is shown is from the last time it did.'); }); }));
      keptLine.appendChild(button('pill', 'Sign out', function () { trakt = null; traktData = { history: [], watchlist: [], at: 0 }; traktKeep(); render(); }));
    } else {
      words.textContent = 'Kept in this browser. Sign in to Trakt (free) and your history follows you: to any other browser, and to Phone TV on a TV or phone signed in to the same account. Saved titles go to your Trakt watchlist.';
      keptLine.appendChild(words);
      keptLine.appendChild(button('pill primary', 'Sign in to Trakt', traktSignIn));
    }
    head.appendChild(keptLine);
    var chips = el('div', 'chips');
    [['saved', 'Saved'], ['history', 'History'], ['continue', 'Continue watching']].forEach(function (c) {
      chips.appendChild(button('chip' + (c[0] === part ? ' on' : ''), c[1], function () { go('#/list/' + c[0]); }));
    });
    page.appendChild(chips);
    if (trakt && Date.now() - (traktData.at || 0) > 5 * 60000) traktPull().then(function () { if (/^#\/list/.test(location.hash)) render(); }, function () { });
    if (part === 'saved') {
      var grid = el('div', 'grid'), list = savedList(); page.appendChild(grid);
      list.forEach(function (t) { grid.appendChild(card(item(t, t.type))); });
      if (!list.length) page.insertBefore(el('div', 'pad dim', 'Nothing saved yet. Open a film or show and choose Add to my list.'), grid);
    } else if (part === 'history') {
      var box = el('div', 'pad'), all = historyList(); page.appendChild(box);
      if (!all.length) box.appendChild(el('div', 'dim', 'Nothing watched yet. A film or episode goes here once it has played for two minutes, or when you choose Mark as watched on its page.'));
      all.slice(0, 300).forEach(function (w) {
        var b = button('line', null, function () { go('#/title/' + (w.type === 'movie' ? 'movie' : 'series') + '/' + encodeURIComponent(w.id)); });
        var day = w.at ? new Date(w.at).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : '';
        b.appendChild(el('div', 'one', dots(w.title || w.id, w.episode)));
        b.appendChild(el('div', 'dim one', dots(day, w.via, w.year)));
        box.appendChild(b);
      });
    } else {
      var holder = el('div'); page.appendChild(holder);
      continueRow(holder);
      if (!holder.children.length) holder.appendChild(el('div', 'pad dim', 'Nothing stopped part-way. A film or episode you leave before the end waits here, with the next episode after one you finish.'));
    }
  }

  function title(type, id) {
    var known = seen[id] || { id: id, type: type, title: '', backdrop: '', summary: '' };
    var wrap = el('div', 'backdrop'), art = el('img'), inner = el('div', 'inner'), facts = el('div', 'facts');
    var cover = el('img', 'cover'), below = el('div', 'pad under'), more = el('div');
    cover.alt = ''; cover.hidden = true; cover.onload = function () { cover.hidden = false; }; cover.onerror = function () { cover.hidden = true; };
    if (known.poster) cover.src = known.poster;
    art.alt = ''; if (known.backdrop) art.src = known.backdrop;
    var name = el('h1', null, known.title), meta = el('div', 'dim', dots(known.year, known.genres)), acts = el('div', 'actions');
    var summary = el('div', null, known.summary), cast = el('div', 'dim'), eps = el('div');
    if (type !== 'series') acts.appendChild(button('pill primary', 'Play', function () { go('#/watch/movie/' + encodeURIComponent(id)); }));
    var save = button('pill', '', function () {
      if (saved(id)) unsaveTitle(id);
      else { var m = seen[id] || known; saveTitle({ id: id, type: type, title: m.title, year: m.year || '', genres: m.genres || '', rating: m.rating || '', summary: m.summary || '', savedAt: Date.now() }); }
      label();
    });
    function label() { save.textContent = saved(id) ? 'Remove from my list' : 'Add to my list'; }
    label(); acts.appendChild(save);
    // A film can be ticked off by hand, for what was watched somewhere this page can't see. Episodes are ticked from their own list.
    if (type !== 'series') {
      var tick = button('pill', '', function () {
        if (seenIt()) return;
        var m = seen[id] || known; watchedNow({ id: id, type: 'movie', title: m.title, year: m.year || '' }, ''); ticked();
      });
      var seenIt = function () { return historyList().some(function (w) { return w.id === id; }); };
      var ticked = function () { tick.textContent = seenIt() ? 'Watched' : 'Mark as watched'; };
      ticked(); acts.appendChild(tick);
    }
    [name, meta, acts, summary, cast].forEach(function (n) { facts.appendChild(n); });
    inner.appendChild(cover); inner.appendChild(facts);
    wrap.appendChild(art); wrap.appendChild(inner); page.appendChild(wrap);
    below.appendChild(eps); page.appendChild(below); page.appendChild(more);
    getJson(CINEMETA + '/meta/' + type + '/' + encodeURIComponent(id) + '.json').then(function (o) {
      var d = o.meta || {}, m = item(d, type);
      name.textContent = m.title; if (m.backdrop) art.src = m.backdrop;
      summary.textContent = m.summary;
      meta.textContent = dots(m.year, d.runtime, m.genres, m.rating && 'IMDb ' + m.rating);
      if (d.cast && d.cast.length) cast.textContent = 'With ' + d.cast.slice(0, 6).join(', ');
      if (m.poster && !cover.getAttribute('src')) cover.src = m.poster;
      if (type === 'series' && d.videos && d.videos.length) episodes(eps, id, d.videos);
      // More of the same kind underneath, so the page is not left empty below a film.
      var kind = (d.genres || d.genre || [])[0], what = type === 'series' ? 'shows' : 'movies';
      row(more, kind ? 'More ' + kind + ' ' + what : 'Popular ' + what, function () {
        return catalog(CINEMETA, type, 'top', kind ? 'genre=' + encodeURIComponent(kind) : '').then(function (items) {
          return items.filter(function (x) { return x.id !== id; });
        });
      });
    }).catch(function () { });
  }

  function episodes(into, showId, videos) {
    var seasons = [], chips = el('div', 'chips'), list = el('div'); chips.style.padding = '10px 0';
    videos.forEach(function (v) { if (seasons.indexOf(v.season) < 0) seasons.push(v.season); });
    seasons.sort(function (a, b) { return (a || 999) - (b || 999); });
    seasons.forEach(function (s) {
      var c = button('chip', s ? 'Season ' + s : 'Specials', function () {
        Array.prototype.forEach.call(chips.children, function (x) { x.classList.remove('on'); });
        c.classList.add('on'); list.textContent = '';
        videos.filter(function (v) { return v.season === s; }).sort(function (a, b) { return (a.episode || a.number || 0) - (b.episode || b.number || 0); }).forEach(function (v) {
          var n = v.episode || v.number, b = button('line', null, function () { go('#/watch/series/' + encodeURIComponent(v.id)); });
          b.appendChild(el('div', null, n + '. ' + (v.name || v.title || 'Episode ' + n)));
          if (v.overview || v.description) b.appendChild(el('div', 'dim one', v.overview || v.description));
          list.appendChild(b);
        });
      });
      chips.appendChild(c);
    });
    into.appendChild(el('h2', null, 'Episodes')); into.appendChild(chips); into.appendChild(list);
    if (chips.firstChild) chips.firstChild.click();
  }

  /** The ways to watch, asked of every add-on that offers streams, listed as each one answers. */
  function watch(type, id) {
    var box = el('div', 'pad'), parts = id.split(':'), m = seen[parts[0]];
    box.appendChild(el('h2', null, (m ? m.title : 'Sources') + (parts.length === 3 ? '  \u00b7  S' + parts[1] + ' E' + parts[2] : '')));
    var note = el('div', 'dim', 'Asking your add-ons\u2026'); note.style.margin = '6px 0 12px'; box.appendChild(note);
    var list = el('div'); box.appendChild(list); page.appendChild(box);
    var bases = addonsOn(), left = bases.length, found = 0, here = location.hash;
    if (!left) { note.textContent = 'No add-ons yet. Phone TV has no sources of its own: add a Stremio add-on that offers streams.'; box.appendChild(button('pill primary', 'Open Add-ons', function () { go('#/addons'); })); return; }
    function done() { if (!--left) note.textContent = found ? found + ' sources' : 'Your add-ons have nothing for this one.'; }
    bases.forEach(function (base) {
      manifest(base).then(function (man) {
        if (!serves(man, 'stream', type, id)) return [];
        return getJson(base + '/stream/' + type + '/' + encodeURIComponent(id) + '.json').then(function (o) { return (o.streams || []).map(function (s) { s.addon = man.name; return s; }); });
      }).catch(function () { return []; }).then(function (streams) {
        if (location.hash !== here) return;
        streams.forEach(function (s) {
          var direct = /^https?:\/\//.test(s.url || ''), b = button('line' + (direct || s.externalUrl || s.ytId ? '' : ' off'), null, function () { play(s, m ? m.title : ''); });
          b.appendChild(el('div', null, String(s.name || s.addon).replace(/\n/g, ' ')));
          b.appendChild(el('div', 'dim one', dots(String(s.title || s.description || '').replace(/\n/g, ' '), s.addon, direct ? '' : s.infoHash ? 'torrent' : '')));
          list.appendChild(b); found++;
        });
        note.textContent = 'Asking your add-ons\u2026 ' + found + ' so far';
        done();
      });
    });
  }

  function play(s, name) {
    if (s.ytId && !s.url) { window.open('https://www.youtube.com/watch?v=' + encodeURIComponent(s.ytId), '_blank', 'noopener'); return; }
    if (!/^https?:\/\//.test(s.url || '')) {
      if (s.externalUrl) { window.open(s.externalUrl, '_blank', 'noopener'); return; }
      notice('This one needs the app', 'It\u2019s a torrent source, and a browser can\u2019t play those. Phone TV on a TV, phone or computer can. Add-ons set up with a download service (Real-Debrid, TorBox, Premiumize) give direct links, which do play here.');
      return;
    }
    var url = s.url, box = el('div'), video = el('video'), top = el('div', 'top'), hls = null;
    box.id = 'player'; video.controls = true; video.autoplay = true; video.playsInline = true;
    function close() { if (hls) hls.destroy(); video.pause(); video.removeAttribute('src'); video.load(); box.remove(); document.removeEventListener('keydown', keys, true); }
    function keys(e) { if (e.key === 'Escape') { e.stopPropagation(); close(); } }
    function elsewhere() {
      var body = el('div', 'dim', 'Browsers can\u2019t play every kind of film file (MKV, HEVC and some sound formats are common ones). Open it in a player on this device instead. The playlist file opens in VLC or any player with a double click.');
      notice('Play it in another player', body, [
        ['Download a playlist file', function () { var a = el('a'); a.href = URL.createObjectURL(new Blob(['#EXTM3U\n#EXTINF:-1,' + (name || 'Phone TV') + '\n' + url + '\n'], { type: 'audio/x-mpegurl' })); a.download = 'phone-tv.m3u'; document.body.appendChild(a); a.click(); a.remove(); }],
        ['Open in VLC', function () { location.href = 'vlc://' + url; }],
        ['Copy the link', function () { if (navigator.clipboard) navigator.clipboard.writeText(url); }]]);
    }
    top.appendChild(button('pill', 'Back', close)); top.appendChild(el('div', 'one', name)); 
    var other = button('pill', 'Another player', elsewhere); other.style.marginLeft = 'auto'; top.appendChild(other);
    box.appendChild(video); box.appendChild(top); document.body.appendChild(box);
    document.addEventListener('keydown', keys, true);
    var failed = false;
    function fail() { if (failed) return; failed = true; close(); elsewhere(); }
    video.addEventListener('error', fail);
    if (/\.m3u8(\?|$)/i.test(url) && window.Hls && window.Hls.isSupported() && !video.canPlayType('application/vnd.apple.mpegurl')) {
      hls = new window.Hls(); hls.on(window.Hls.Events.ERROR, function (e, d) { if (d.fatal) fail(); }); hls.loadSource(url); hls.attachMedia(video);
    } else video.src = url;
    var mark = function () { if (video.currentTime > 120 && seen[idOf()]) { video.removeEventListener('timeupdate', mark); lastWatch = watchedNow(seen[idOf()], isEp ? whole : '', false); } };
    // In this browser's history after two minutes; on to Trakt once it is nearly through, the same rule the TV app uses.
    var lastWatch = null, sentUp = false;
    video.addEventListener('timeupdate', function () {
      if (sentUp || !lastWatch || !isFinite(video.duration) || video.duration <= 0 || video.currentTime / video.duration < 0.9) return;
      sentUp = true; traktSend('/sync/history', [lastWatch]).catch(function () { });
    });
    function idOf() { return decodeURIComponent((location.hash.split('/')[3] || '')).split(':')[0]; }
    // Where it stopped, kept the way the TV app keeps it: picked up here, and carried in a setup file.
    var whole = decodeURIComponent(location.hash.split('/')[3] || ''), isEp = /^tt\d+:\d+:\d+$/.test(whole), lastKept = 0;
    function mine() { return setup.progress.filter(function (x) { return x.id === idOf(); })[0]; }
    video.addEventListener('loadedmetadata', function () {
      var p = mine();
      if (p && (p.episodeId || '') === (isEp ? whole : '') && p.duration > 0 && p.position / p.duration < 0.9 && p.position > 60000) video.currentTime = p.position / 1000;
    });
    video.addEventListener('timeupdate', function () {
      if (!/^tt/.test(idOf()) || video.currentTime < 60 || Date.now() - lastKept < 10000 || !isFinite(video.duration)) return;
      lastKept = Date.now();
      var t = seen[idOf()] || {}, parts = whole.split(':'), p = mine();
      if (!p) { p = { id: idOf() }; setup.progress.push(p); }
      p.type = isEp ? 'series' : (t.type || 'movie'); p.episodeId = isEp ? whole : ''; p.title = t.title || name || p.title || '';
      p.episodeLabel = isEp ? 'S' + parts[1] + ' \u00b7 E' + parts[2] : ''; p.poster = t.poster || p.poster || ''; p.backdrop = t.backdrop || p.backdrop || '';
      p.logo = p.logo || ''; p.url = ''; p.addon = s.addon || ''; p.headers = {};
      p.position = Math.round(video.currentTime * 1000); p.duration = Math.round(video.duration * 1000); p.updated = Date.now();
      if (setup.progress.length > 60) setup.progress.splice(0, setup.progress.length - 60);
      keep();
    });
    video.addEventListener('timeupdate', mark);
    video.focus();
  }

  function addonsPage() {
    var box = el('div', 'pad'), form = el('form', 'split'), field = el('input', 'field'), note = el('div', 'dim'), list = el('div');
    field.placeholder = 'Paste an add-on\u2019s link (it ends in manifest.json)';
    form.appendChild(field); var add = el('button', 'pill primary', 'Add'); form.appendChild(add);
    form.addEventListener('submit', function (e) {
      e.preventDefault();
      var base = baseOf(field.value); if (!/^https?:\/\//.test(base)) return;
      note.textContent = 'Adding\u2026'; delete manifests[base];
      manifest(base).then(function (m) {
        if (setup.addons.map(baseOf).indexOf(base) < 0) setup.addons.push(base + '/manifest.json');
        keep(); field.value = ''; note.textContent = 'Added ' + m.name + '.'; fill();
      }).catch(function (err) { note.textContent = 'That didn\u2019t work: ' + err.message + '. Check the link, or the add-on may be down.'; });
    });
    function fill() {
      list.textContent = '';
      setup.addons.forEach(function (link) {
        var base = baseOf(link), off = setup.addonsOff.map(baseOf).indexOf(base) >= 0, line = el('div', 'line split'), words = el('div');
        var name = el('div', null, base.replace(/^https?:\/\//, '').split('/')[0] + (off ? '  (off)' : '')), about = el('div', 'dim one');
        words.appendChild(name); words.appendChild(about); line.appendChild(words);
        manifest(base).then(function (m) {
          name.textContent = m.name + (off ? '  (off)' : ''); about.textContent = m.description || '';
          if (m.behaviorHints && (m.behaviorHints.configurable || m.behaviorHints.configurationRequired)) line.insertBefore(button('pill', 'Configure', function () { window.open(base + '/configure', '_blank', 'noopener'); note.textContent = 'Its settings page is open in a new tab. Paste the new install link it gives you above, then remove the old one.'; }), line.children[1]);
        }).catch(function () { about.textContent = 'Not answering right now'; });
        line.appendChild(button('pill', off ? 'Turn on' : 'Turn off', function () {
          setup.addonsOff = setup.addonsOff.filter(function (x) { return baseOf(x) !== base; }); if (!off) setup.addonsOff.push(link); keep(); fill();
        }));
        line.appendChild(button('pill', 'Remove', function () { setup.addons = setup.addons.filter(function (x) { return baseOf(x) !== base; }); keep(); fill(); }));
        list.appendChild(line);
      });
      if (!setup.addons.length) list.appendChild(el('div', 'dim', 'No add-ons yet. Phone TV works with Stremio add-ons: catalogs and sources.'));
    }
    box.appendChild(el('h2', null, 'Add-ons')); form.style.margin = '12px 0 8px'; box.appendChild(form); note.style.marginBottom = '12px'; box.appendChild(note); box.appendChild(list);
    page.appendChild(box); fill();
  }

  function setupPage() {
    var box = el('div', 'pad'); box.style.display = 'grid'; box.style.gap = '12px'; box.style.maxWidth = '760px';
    box.appendChild(el('h2', null, 'Your setup'));
    box.appendChild(el('div', 'dim', setup.addons.length + ' add-ons and ' + setup.library.titles.length + ' saved titles are kept in this browser. Save a setup file to keep a copy (in Google Drive, iCloud, a USB stick, anywhere you like) or to open it in Phone TV on a TV: Settings, Restore setup from a file.'));
    var acts = el('div', 'actions');
    acts.appendChild(button('pill primary', 'Save a setup file', saveFile));
    acts.appendChild(button('pill', 'Open a setup file', pickFile));
    acts.appendChild(button('pill', 'Forget this browser\u2019s setup', function () {
      notice('Forget everything here?', 'Your add-ons and list are removed from this browser. A setup file you saved stays where you put it.', [['Forget it', function () { localStorage.removeItem('phonetv.setup'); localStorage.removeItem('phonetv.manifests'); setup = null; manifests = {}; go('#/'); render(); }]]);
    }));
    box.appendChild(acts);
    box.appendChild(el('h2', null, 'What the web version does'));
    box.appendChild(el('div', 'dim', 'It browses, searches, keeps your library (saved titles, history and where you stopped, shared through Trakt if you sign in), and plays sources that are direct links in formats a browser handles (MP4, WebM, HLS). For other files it hands the link to a player on your device. Torrents, Live TV, Plex and service sign-ins are in the apps: Android, Windows and Mac.'));
    var get = el('a', 'pill', 'Get the apps'); get.href = '../'; get.style.justifySelf = 'start'; box.appendChild(get);
    page.appendChild(box);
  }

  // ---------------------------------------------------------------- getting around

  function render() {
    var parts = location.hash.replace(/^#\/?/, '').split('/'), at = parts[0] || '';
    page.textContent = ''; layer.textContent = ''; window.scrollTo(0, 0);
    var old = document.getElementById('player'); if (old) old.remove();
    document.getElementById('bar').hidden = !setup;
    if (!setup) { start(); return; }
    tabs.textContent = '';
    TABS.forEach(function (t) { var a = el('a', 'tab' + (t[0] === at ? ' on' : ''), t[1]); a.href = '#/' + t[0]; tabs.appendChild(a); });
    if (at === 'movies') browse('movie');
    else if (at === 'shows') browse('series');
    else if (at === 'list') myList(parts[1]);
    else if (at === 'addons') addonsPage();
    else if (at === 'setup') setupPage();
    else if (at === 'search') results(decodeURIComponent(parts.slice(1).join('/')));
    else if (at === 'title') title(parts[1], decodeURIComponent(parts[2] || ''));
    else if (at === 'watch') watch(parts[1], decodeURIComponent(parts[2] || ''));
    else home();
  }
  window.addEventListener('hashchange', render);
  document.getElementById('searchForm').addEventListener('submit', function (e) {
    e.preventDefault(); var q = document.getElementById('search').value.trim(); if (q) go('#/search/' + encodeURIComponent(q));
  });

  // Arrow keys move between posters and buttons the way a TV remote does.
  document.addEventListener('keydown', function (e) {
    var dir = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[e.key], from = document.activeElement;
    if (!dir || document.getElementById('player')) return;
    if (from && /^(INPUT|TEXTAREA|VIDEO)$/.test(from.tagName) && dir[1] === 0) return;
    var scope = layer.firstChild ? layer : document, all = scope.querySelectorAll('button, a.tab, a.pill, input'), best = null, bestScore = Infinity;
    var a = from && from !== document.body ? from.getBoundingClientRect() : { left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 };
    var ax = a.left + a.width / 2, ay = a.top + a.height / 2;
    Array.prototype.forEach.call(all, function (n) {
      if (n === from || n.hidden || !n.offsetParent) return;
      var b = n.getBoundingClientRect(), dx = b.left + b.width / 2 - ax, dy = b.top + b.height / 2 - ay;
      var along = dx * dir[0] + dy * dir[1], across = Math.abs(dx * dir[1]) + Math.abs(dy * dir[0]);
      if (along <= 4) return;
      var score = along + across * 3;
      if (score < bestScore) { bestScore = score; best = n; }
    });
    if (best) { e.preventDefault(); best.focus(); best.scrollIntoView({ block: 'nearest', inline: 'nearest', behavior: 'smooth' }); }
  });

  // A setup carried in the link itself, "#/import/<base64>": for a TV with no file app, whose
  // screen can show the link as a code for a phone's camera.
  var carried = location.hash.match(/^#\/import\/([A-Za-z0-9_-]+)/);
  if (carried) {
    try {
      var got = JSON.parse(decodeURIComponent(escape(atob(carried[1].replace(/-/g, '+').replace(/_/g, '/')))));
      var mine = setup ? tidy(setup) : tidy({});
      (got.addons || []).forEach(function (a) { if (mine.addons.map(baseOf).indexOf(baseOf(a)) < 0) mine.addons.push(a); });
      setup = mine; keep();
    } catch (e) { /* a damaged link opens the usual first page */ }
    history.replaceState(null, '', '#/');
  }
  if (setup) tidy(setup);
  render();
})();
