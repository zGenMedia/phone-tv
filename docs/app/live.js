// Live TV for the web version: the viewer's own playlists (an M3U link or file, or an Xtream login),
// with groups, favorites, a guide and a player. No channels come with it. Playlists stay in this
// browser, and go to the account only when someone signs in to one.
//
// A web page may do less than the app may. It can't open plain http addresses, and it can only read
// from providers that allow web pages. Every place that can happen says so and offers another way.
window.PhoneTVLive = function (kit) {
  'use strict';
  var el = kit.el, button = kit.button, notice = kit.notice, page = kit.page;
  var MIN = 60000, HOUR = 60 * MIN, BEHIND = 3 * HOUR, AHEAD = 14 * HOUR, SPAN = 2.5 * HOUR, FRESH = 12 * HOUR;
  var ADULT = /\b(xxx|adult|adults|18\+|for adults|porn|erotic)(\b|$|\s)/i;
  var FAVS = '\u0001favs', RECENT = '\u0001recent', ALL = '\u0001all';

  // ---------------------------------------------------------------- what is kept

  var store = null;
  try { store = JSON.parse(localStorage.getItem('phonetv.live') || 'null'); } catch (e) { store = null; }
  function shape(s) {
    s = s && typeof s === 'object' ? s : {};
    ['playlists', 'favs', 'hidden', 'hiddenGroups', 'recent', 'locked', 'unlocked', 'reminders'].forEach(function (k) { if (!Array.isArray(s[k])) s[k] = []; });
    if (!s.passed || typeof s.passed !== 'object') s.passed = {}; // the app's guide settings this version has no use for: handed back as they came
    return s;
  }
  store = shape(store);
  function keep(quiet) {
    try { localStorage.setItem('phonetv.live', JSON.stringify(store)); } catch (e) { /* storage is full: what's on screen still works */ }
    if (!quiet) kit.changed();
  }

  // Channels and guides are far too big for that, so they have a database of their own.
  var opening = null;
  function db() {
    return opening || (opening = new Promise(function (ok, no) {
      var r = indexedDB.open('phonetv-live', 1);
      r.onupgradeneeded = function () { r.result.createObjectStore('big'); };
      r.onsuccess = function () { ok(r.result); }; r.onerror = function () { no(r.error); };
    }));
  }
  function big(mode, act) {
    return db().then(function (d) { return new Promise(function (ok, no) {
      var t = d.transaction('big', mode), r = act(t.objectStore('big'));
      t.oncomplete = function () { ok(r && r.result); }; t.onerror = t.onabort = function () { no(t.error); };
    }); });
  }
  function put(key, value) { return big('readwrite', function (s) { return s.put(value, key); }).catch(function () { /* private windows may refuse: it is in memory */ }); }
  function get(key) { return big('readonly', function (s) { return s.get(key); }).catch(function () { return null; }); }
  function drop(key) { return big('readwrite', function (s) { return s.delete(key); }).catch(function () { }); }

  var channels = {}, shows = {}, guideAt = {}, busy = {}, byKey = {}; // by playlist, by channel, by playlist, by playlist, by channel
  function which(p) { return (p.url || '') + '\n' + (p.user || ''); }
  function playlist(id) { return store.playlists.filter(function (p) { return p.id === id; })[0]; }
  function hostOf(p) { try { return new URL(p.url).host; } catch (e) { return p.name || 'the file'; } } // never the whole address: it can hold a password
  function index(id) { (channels[id] || []).forEach(function (c) { byKey[c.key] = c; }); }

  var readied = null;
  function ready() { // the kept channels and guides, read once
    // First time on this screen: the playlists of the Phone TV that serves it, so there is nothing to type.
    if (home && !store.playlists.length && !store.fromHome) { store.fromHome = 1; return fetch('/home.json').then(function (r) { return r.json(); }).then(function (o) {
      (o.playlists || []).forEach(function (p) { p.loaded = 0; p.error = ''; store.playlists.push(p); }); keep(true); return ready();
    }, function () { return ready(); }); }
    return readied || (readied = Promise.all(store.playlists.map(function (p) {
      return Promise.all([get('ch:' + p.id), get('tv:' + p.id)]).then(function (two) {
        if (channels[p.id]) return;
        channels[p.id] = two[0] || []; index(p.id);
        if (two[1]) { guideAt[p.id] = two[1].at; Object.keys(two[1].shows).forEach(function (k) { shows[k] = two[1].shows[k]; }); }
      });
    })));
  }

  // ---------------------------------------------------------------- fetching

  /** Opened from a Phone TV at home, which fetches for this page what a web page isn't allowed to. */
  var home = location.protocol === 'http:' && /(^|; )phonetv_home=1/.test(document.cookie);
  function secure() { return location.protocol === 'https:'; }
  function own(url) { return /^https?:\/\/(localhost|127\.0\.0\.1|\[::1\])(:|\/|$)/i.test(url); }
  /** The addresses worth trying for one: a secure page can't open http, but many providers answer on https too. */
  function addresses(url) {
    if (home && /^https?:\/\//i.test(url) && url.indexOf(location.origin + '/') !== 0) return ['/relay?u=' + encodeURIComponent(url)];
    if (!secure() || !/^http:\/\//i.test(url) || own(url)) return [url];
    var safe = url.replace(/^http:/i, 'https:'), bare = safe.replace(/^(https:\/\/[^\/:]+):\d+/i, '$1');
    return safe === bare ? [safe] : [safe, bare];
  }
  function problem(kind, words) { var e = new Error(words); e.kind = kind; return e; }
  function open(url, p) {
    var tries = addresses(url);
    function next() {
      var at = tries.shift(), stop = new AbortController(), timer = setTimeout(function () { stop.abort(); }, 25000);
      return fetch(at, { signal: stop.signal, credentials: home ? 'same-origin' : 'omit', referrerPolicy: 'no-referrer' }).then(function (r) {
        clearTimeout(timer);
        if (r.ok) return r;
        if (tries.length) return next();
        throw problem('answer', r.status === 401 || r.status === 403 ? hostOf(p) + ' refused the login (' + r.status + ').' : r.status === 404 ? hostOf(p) + ' has nothing at that address.' : hostOf(p) + ' answered with an error (' + r.status + '). Try again in a little while.');
      }, function () {
        clearTimeout(timer);
        if (tries.length) return next();
        throw problem('blocked', hostOf(p) + ' didn\u2019t let this page read the playlist. ' + (/^http:/i.test(url) && secure() ? 'Its address is not a secure one (http), and browsers don\u2019t open those from a web page.' : 'It may be down, or it doesn\u2019t allow web pages.'));
      });
    }
    return next();
  }

  /** Hands a response's text over piece by piece, unpacked if it is gzipped, giving the page a breath in between. */
  function pieces(body, take) {
    var reader = body.getReader();
    return reader.read().then(function (first) {
      var zipped = first.value && first.value[0] === 0x1f && first.value[1] === 0x8b, sent = false;
      var rest = new ReadableStream({
        pull: function (c) {
          if (!sent) { sent = true; if (first.value) { c.enqueue(first.value); return; } }
          return reader.read().then(function (r) { if (r.done) c.close(); else c.enqueue(r.value); });
        },
        cancel: function () { return reader.cancel(); }
      });
      if (zipped) rest = rest.pipeThrough(new DecompressionStream('gzip'));
      var out = rest.getReader(), text = new TextDecoder();
      return (function go() {
        return out.read().then(function (r) {
          if (take(r.done ? text.decode() : text.decode(r.value, { stream: true }), r.done) === false) { out.cancel(); return; }
          if (!r.done) return new Promise(function (ok) { setTimeout(ok, 0); }).then(go);
        });
      })();
    });
  }

  // ---------------------------------------------------------------- playlists

  function javaHash(s) { var h = 0; for (var i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0; return (h >>> 0).toString(16); }
  function num(s) { s = String(s == null ? '' : s).trim(); return /^[+-]?\d+$/.test(s) ? parseInt(s, 10) : 0; }
  function onDemand(url) { var u = url.toLowerCase().split('?')[0]; return /\/(movie|series)\//.test(u) || /\.(mp4|mkv|avi)$/.test(u); }

  /** Reads M3U text a piece at a time. Channel keys come out the same as the app's, so favorites travel. */
  function m3uReader(p) {
    var left = '', first = true, c = null, seen = {}, out = [], films = [], how = '', from = '', days = 0;
    function line(l) {
      l = l.trim(); if (!l) return;
      if (first) {
        first = false;
        if (l.replace(/^\uFEFF/, '').indexOf('#EXTM3U') !== 0) throw problem('answer', hostOf(p) + ' didn\u2019t send a playlist. Check the address.');
        var g = l.match(/(?:url-tvg|x-tvg-url)="([^"]*)"/i); if (g && !p.guide) p.guide = g[1].split(',')[0].trim();
        // What the first line says about shows already over goes for every channel that doesn't say otherwise.
        l.replace(/([a-zA-Z0-9_-]+)="([^"]*)"/g, function (all, k, v) { k = k.toLowerCase(); if (k === 'catchup') how = v; else if (k === 'catchup-source') from = v; else if (k === 'catchup-days') days = num(v); return all; });
        return;
      }
      if (l.indexOf('#EXTINF') === 0) {
        c = { key: '', source: p.id, name: '', group: '', logo: '', tvg: '', url: '', number: 0 };
        l.replace(/([a-zA-Z0-9_-]+)="([^"]*)"/g, function (all, k, v) {
          k = k.toLowerCase(); v = v.trim();
          if (k === 'tvg-id') c.tvg = v; else if (k === 'tvg-logo') c.logo = v; else if (k === 'group-title') c.group = v; else if (k === 'tvg-chno') c.number = num(v);
          else if (k === 'catchup' || k === 'catchup-type') c.how = v; else if (k === 'catchup-source') c.from = v; else if (k === 'catchup-days' || k === 'tvg-rec') c.days = num(v);
          return all;
        });
        if (/^(disabled|0)$/i.test(c.how || '')) { delete c.how; delete c.from; delete c.days; }
        else {
          if (!c.how && how) c.how = how;
          if (!c.from && from) c.from = from;
          if (!c.days && (c.how || c.from)) c.days = days || 1;
        }
        var quoted = false; // the name starts at the first comma outside of quotes
        for (var i = 0; i < l.length; i++) { if (l[i] === '"') quoted = !quoted; else if (l[i] === ',' && !quoted) { c.name = l.slice(i + 1).trim(); break; } }
      } else if (l.indexOf('#EXTGRP:') === 0 && c && !c.group) c.group = l.slice(8).trim();
      else if (l[0] !== '#' && c) {
        c.url = l; if (!c.name) c.name = c.tvg || c.url;
        if (onDemand(l)) films.push(c);
        else {
          var n = p.kind === 'xtream' && c.url.match(/\/(\d+)(\.\w+)?$/); // a login's saved list: the same numbers the login itself gives
          c.key = p.id + '|' + (n ? n[1] : javaHash(c.url) + javaHash(c.name)); if (!seen[c.key]) { seen[c.key] = 1; out.push(c); } }
        c = null;
      }
    }
    return {
      take: function (text, done) { var rows = (left + text).split('\n'); left = done ? '' : rows.pop(); rows.forEach(line); },
      end: function () { if (!out.length && !films.length) throw problem('answer', 'That playlist has no channels in it.'); vod.took(p, films); return out; },
      count: function () { return out.length; }
    };
  }

  function loadM3u(p, say) {
    return open(p.url, p).then(function (r) {
      var reader = m3uReader(p);
      return pieces(r.body, function (text, done) { reader.take(text, done); say(reader.count()); }).then(reader.end);
    });
  }
  function server(p) { return p.url.replace(/\/+$/, ''); }
  function loadXtream(p, say) {
    var api = server(p) + '/player_api.php?username=' + encodeURIComponent(p.user) + '&password=' + encodeURIComponent(p.pass), groups = {};
    function ask(more) { return open(api + more, p).then(function (r) { return r.json().catch(function () { throw problem('answer', hostOf(p) + ' doesn\u2019t look like an Xtream server.'); }); }); }
    return ask('').then(function (who) {
      var u = who && who.user_info;
      if (!u || !num(u.auth)) throw problem('answer', hostOf(p) + ' didn\u2019t accept that name and password.');
      p.ends = num(u.exp_date) * 1000 || 0; p.screens = num(u.max_connections) || 0;
      p.zone = who.server_info && who.server_info.timezone || '';
      if (u.status && !/^active$/i.test(u.status)) throw problem('answer', 'The account at ' + hostOf(p) + ' is ' + String(u.status).toLowerCase() + '.');
      return ask('&action=get_live_categories').catch(function () { return []; }); // channels with no group are still channels
    }).then(function (cats) {
      (Array.isArray(cats) ? cats : []).forEach(function (g) { groups[g.category_id] = g.category_name; });
      return ask('&action=get_live_streams');
    }).then(function (list) {
      var out = (Array.isArray(list) ? list : []).filter(function (c) { return c && c.stream_id != null; }).map(function (c) {
        return { key: p.id + '|' + c.stream_id, source: p.id, name: String(c.name || c.stream_id), group: groups[c.category_id] || '', logo: c.stream_icon || '', tvg: c.epg_channel_id || '', number: num(c.num), days: num(c.tv_archive_duration) || undefined,
          url: server(p) + '/live/' + encodeURIComponent(p.user) + '/' + encodeURIComponent(p.pass) + '/' + c.stream_id + '.' + (p.format || 'ts') };
      });
      say(out.length);
      if (!out.length) throw problem('answer', 'That login has no live channels.');
      return out;
    });
  }

  /** Brings a playlist's channels in. What was there stays until the new list is complete. */
  function ask(p, action) {
    return open(server(p) + '/player_api.php?username=' + encodeURIComponent(p.user) + '&password=' + encodeURIComponent(p.pass) + '&action=' + action, p).then(function (r) { return r.json(); });
  }
  function load(p, say) {
    if (busy[p.id]) return busy[p.id];
    if (p.kind === 'file') return Promise.resolve();
    return busy[p.id] = (p.kind === 'xtream' ? loadXtream : loadM3u)(p, say || function () { }).then(function (list) { return took(p, list); })
      .then(function () { delete busy[p.id]; }, function (e) { delete busy[p.id]; p.error = e.kind ? e.message : hostOf(p) + ' couldn\u2019t be read.'; p.blocked = e.kind === 'blocked'; keep(true); throw problem(e.kind || 'answer', p.error); });
  }
  function took(p, list) {
    (channels[p.id] || []).forEach(function (c) { delete byKey[c.key]; });
    channels[p.id] = list; index(p.id);
    p.loaded = Date.now(); p.channels = list.length; p.error = ''; p.blocked = false; keep(true);
    return put('ch:' + p.id, list);
  }
  function add(p) {
    var had = store.playlists.filter(function (x) { return p.kind !== 'file' && which(x) === which(p); })[0];
    if (had) { had.name = p.name || had.name; had.pass = p.pass; if (p.guide) had.guide = p.guide; return had; }
    p.id = p.id || Date.now().toString(36); p.name = p.name || hostOf(p);
    store.playlists.push(p); return p;
  }
  function remove(p) {
    store.playlists = store.playlists.filter(function (x) { return x !== p; });
    (channels[p.id] || []).forEach(function (c) { delete byKey[c.key]; delete shows[c.key]; });
    delete channels[p.id]; delete guideAt[p.id]; drop('ch:' + p.id); drop('tv:' + p.id); vod.drop(p);
    ['favs', 'hidden', 'recent'].forEach(function (k) { store[k] = store[k].filter(function (x) { return x.indexOf(p.id + '|') !== 0; }); });
  }
  /** An M3U link that is really an Xtream login is read as the login it is: groups come with it. */
  function fromLink(link) {
    link = link.trim();
    var m = link.match(/^(https?:\/\/[^\/]+)\/get\.php\?(.*)$/i);
    if (m) { var q = new URLSearchParams(m[2]); if (q.get('username') && q.get('password')) return { kind: 'xtream', url: m[1], user: q.get('username'), pass: q.get('password') }; }
    return { kind: 'm3u', url: link };
  }

  // ---------------------------------------------------------------- the guide

  function fold(s) { return String(s || '').normalize('NFD').replace(/\p{M}/gu, '').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim(); }
  function plain(name) { return fold(String(name || '').replace(/^\s*[A-Za-z]{2,3}\s*[:|\-]\s*/, '')).replace(/\b(hd|fhd|uhd|sd|4k|hevc|h265|backup|east|feed)\b/g, ' ').replace(/\s+/g, ' ').trim(); }
  function stamp(s) {
    var m = String(s || '').match(/^(\d{4})(\d\d)(\d\d)(\d\d)(\d\d)(\d\d)?\s*(?:([+-])(\d\d)(\d\d))?/); if (!m) return 0;
    return Date.UTC(+m[1], m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)) - (m[7] ? (m[7] === '+' ? 1 : -1) * (m[8] * HOUR + m[9] * MIN) : 0);
  }
  var NAMED = { amp: '&', lt: '<', gt: '>', quot: '"', apos: '\'' };
  function words(s) {
    return String(s || '').replace(/<!\[CDATA\[([\s\S]*?)\]\]>/g, '$1').replace(/&(#x[0-9a-f]+|#\d+|\w+);/gi, function (all, e) {
      try { return e[0] === '#' ? String.fromCodePoint(/^#x/i.test(e) ? parseInt(e.slice(2), 16) : parseInt(e.slice(1), 10)) : NAMED[e.toLowerCase()] || all; } catch (bad) { return ''; }
    }).replace(/\s+/g, ' ').trim();
  }
  function attr(s, k) { var m = s.match(new RegExp('\\b' + k + '\\s*=\\s*(?:"([^"]*)"|\'([^\']*)\')')); return m ? words(m[1] != null ? m[1] : m[2]) : ''; }
  function part(s, tag) { var m = s.match(new RegExp('<' + tag + '\\b[^>]*>([\\s\\S]*?)</' + tag + '>')); return m ? words(m[1]) : ''; }

  /** One channel's shows in order, none on top of another: the later start wins, as it does on air. */
  function inOrder(list) {
    var out = [];
    list.sort(function (a, b) { return a.s - b.s; }).forEach(function (x) {
      var last = out[out.length - 1];
      if (x.e <= x.s) return;
      if (last && x.s < last.e) {
        if (x.e <= last.e && x.t.toLowerCase() === last.t.toLowerCase()) { if (!last.d) last.d = x.d; return; }
        if (x.s - last.s < MIN) { var end = Math.max(x.e, last.e); if (x.d.length > last.d.length) out[out.length - 1] = x; out[out.length - 1].e = end; return; }
        last.e = x.s;
      }
      out.push(x);
    });
    return out;
  }

  /** Reads an XMLTV guide as it comes in, keeping only the shows around now on this playlist's channels. */
  function guideReader(p) {
    var ids = {}, names = {}, mine = {}, found = {}, left = '', now = Date.now(), shift = (p.shift || 0) * MIN, keeps = {};
    (channels[p.id] || []).forEach(function (c) { if (c.days) keeps[c.key] = Math.min(c.days, 2) * 24 * HOUR; });
    function to(map, k, v) { if (k) (map[k] = map[k] || []).push(v); }
    (channels[p.id] || []).forEach(function (c) { to(ids, String(c.tvg).trim().toLowerCase(), c.key); to(names, plain(c.name), c.key); });
    return {
      take: function (text) {
        left += text;
        var re = /<(channel|programme)\b([^>]*)>([\s\S]*?)<\/\1>/g, m, end = 0;
        while ((m = re.exec(left))) {
          end = re.lastIndex;
          if (m[1] === 'channel') {
            var id = attr(m[2], 'id'), keys = ids[id.trim().toLowerCase()];
            if (!keys) (m[3].match(/<display-name\b[^>]*>[\s\S]*?<\/display-name>/g) || []).some(function (d) { return (keys = names[plain(part(d, 'display-name'))]); });
            if (keys) mine[id] = keys;
            continue;
          }
          var on = attr(m[2], 'channel'), for_ = mine[on] || ids[on.trim().toLowerCase()]; if (!for_) continue;
          var s = stamp(attr(m[2], 'start')) + shift, e = stamp(attr(m[2], 'stop')) + shift;
          if (s <= 0 || e <= s || s > now + AHEAD) continue;
          if (e < now - BEHIND) { for_ = for_.filter(function (k) { return keeps[k] && s > now - keeps[k]; }); if (!for_.length) continue; }
          var d = part(m[3], 'desc'); if (d.length > 420) d = d.slice(0, 419).trim() + '\u2026';
          var show = { s: s, e: e, t: part(m[3], 'title'), d: d, p: part(m[3], 'sub-title'), x: /<category\b[^>]*>[^<]*(sport|football|soccer|basketball|hockey|baseball)/i.test(m[3]) ? 1 : undefined };
          for_.forEach(function (k) { to(found, k, { s: show.s, e: show.e, t: show.t, d: show.d, p: show.p, x: show.x }); });
        }
        left = left.slice(end); if (left.length > 4e6) left = left.slice(-2e5); // not a guide at all, or one that lost its way
      },
      end: function () { Object.keys(found).forEach(function (k) { found[k] = inOrder(found[k]); }); return found; }
    };
  }
  function guideUrl(p) {
    if (p.guide) return p.guide;
    return p.kind === 'xtream' ? server(p) + '/xmltv.php?username=' + encodeURIComponent(p.user) + '&password=' + encodeURIComponent(p.pass) : '';
  }
  function readGuide(p, body) {
    var reader = guideReader(p);
    return pieces(body, reader.take).then(function () {
      var got = reader.end(), n = Object.keys(got).length; if (!n) throw problem('answer', 'That guide has nothing for these channels.');
      (channels[p.id] || []).forEach(function (c) { delete shows[c.key]; });
      Object.keys(got).forEach(function (k) { shows[k] = got[k]; });
      follow(); guideAt[p.id] = Date.now(); p.guideError = ''; keep(true);
      return put('tv:' + p.id, { at: guideAt[p.id], shows: got });
    });
  }
  var guiding = {};
  function loadGuide(p) {
    var url = guideUrl(p); if (!url || guiding[p.id]) return Promise.resolve();
    guiding[p.id] = true;
    return open(url, p).then(function (r) { return readGuide(p, r.body); })
      .then(function () { delete guiding[p.id]; }, function (e) { delete guiding[p.id]; p.guideError = e.kind === 'blocked' ? 'The provider\u2019s guide can\u2019t be read from a web page.' : e.kind ? e.message : 'The guide couldn\u2019t be read.'; keep(true); });
  }
  function onNow(c, at) { at = at || Date.now(); var l = shows[c.key] || []; for (var i = 0; i < l.length; i++) if (l[i].s <= at && l[i].e > at) return l[i]; return null; }
  function onNext(c) { var now = Date.now(), l = shows[c.key] || []; for (var i = 0; i < l.length; i++) if (l[i].s > now) return l[i]; return null; }

  // ---------------------------------------------------------------- shows that are already over

  /** The address of a show from a channel whose provider keeps them, or '' when there's no knowing how to ask. */
  function pastUrl(c, a, z) {
    var now = Date.now(), how = String(c.how || '').toLowerCase(), S = Math.floor(a / 1000), E = Math.floor(z / 1000), N = Math.floor(now / 1000);
    if (!c.days || a > now || a < now - c.days * 24 * HOUR) return '';
    function dated(as, t) {
      var d = new Date(t * 1000), two = function (n) { return (n < 10 ? '0' : '') + n; };
      return as.replace(/[YmdHMS]/g, function (k) { return k === 'Y' ? d.getUTCFullYear() : two(k === 'm' ? d.getUTCMonth() + 1 : k === 'd' ? d.getUTCDate() : k === 'H' ? d.getUTCHours() : k === 'M' ? d.getUTCMinutes() : d.getUTCSeconds()); });
    }
    if (c.from) {
      var out = c.from.replace(/\$?\{(utc|start|utcend|end|lutc|now|timestamp|duration|offset|Y|m|d|H|M|S)(?::([^}]*))?\}/g, function (all, what, as) {
        if (what === 'duration' || what === 'offset') return Math.floor((what === 'duration' ? E - S : N - S) / (num(as) || 1));
        var t = /^(utc|start)$/.test(what) ? S : /end$/.test(what) ? E : /^(lutc|now|timestamp)$/.test(what) ? N : 0;
        return t ? (as ? dated(as, t) : t) : dated(what, S);
      });
      return /^https?:/i.test(c.from) && how !== 'append' ? out : c.url + out;
    }
    if (/^(shift|archive|timeshift)$/.test(how)) return c.url + (c.url.indexOf('?') < 0 ? '?' : '&') + 'utc=' + S + '&lutc=' + N;
    if (/^(flussonic|fs)/.test(how)) {
      var q = c.url.split('?'), base = q[0].slice(0, q[0].lastIndexOf('/') + 1), last = q[0].slice(base.length), rest = q[1] ? '?' + q[1] : '';
      return /\.m3u8$/.test(last) ? base + last.slice(0, -5) + '-' + S + '-' + (E - S) + '.m3u8' + rest : base + 'timeshift_abs-' + S + '.ts' + rest;
    }
    var x = c.url.match(/^(https?:\/\/[^\/]+)\/(?:live\/)?([^\/]+)\/([^\/]+)\/(\d+)(?:\.\w+)?$/); if (!x) return '';
    // By the clock the provider's own server keeps.
    var p = playlist(c.source), bits = {};
    try { new Intl.DateTimeFormat('en-GB', { timeZone: p && p.zone || 'UTC', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23' }).formatToParts(new Date(a)).forEach(function (b) { bits[b.type] = b.value; }); }
    catch (e) { return ''; }
    return x[1] + '/timeshift/' + x[2] + '/' + x[3] + '/' + Math.max(1, Math.ceil((E - S) / 60)) + '/' + bits.year + '-' + bits.month + '-' + bits.day + ':' + bits.hour + '-' + bits.minute + '/' + x[4] + '.ts';
  }

  // ---------------------------------------------------------------- groups, favorites, the PIN

  function locked(g) { return store.locked.indexOf(g) >= 0 || (ADULT.test(g) && store.unlocked.indexOf(g) < 0); }
  var opened = false; // the PIN was given since this page was opened
  function shut(g) { return locked(g) && !opened; }
  function groupOf(c) { return c.group || 'Other channels'; }
  function every() { var out = []; store.playlists.forEach(function (p) { out = out.concat(channels[p.id] || []); }); return out; }
  // With several playlists, one can be shown by itself. Favorites and recents always come from all of them.
  function only() { return store.playlists.length > 1 && playlist(store.only) || null; }
  function shown() { var p = only(); return p ? channels[p.id] || [] : every(); }
  function groups() {
    var map = {}, order = [], hid = {}; store.hidden.forEach(function (k) { hid[k] = 1; });
    shown().forEach(function (c) { if (hid[c.key]) return; var g = groupOf(c); if (!map[g]) { map[g] = []; order.push(g); } map[g].push(c); });
    var mine = store.order || {}; Object.keys(mine).forEach(function (g) { if (map[g]) map[g] = front(map[g], mine[g], function (c) { return c.key; }); });
    order = front(order, store.groupOrder || [], function (g) { return g; });
    return order.filter(function (g) { return store.hiddenGroups.indexOf(g) < 0; }).map(function (g) { return { name: g, list: map[g] }; });
  }
  /** The ones moved by hand first, in that order; the rest as the provider lists them. */
  function front(line, order, key) {
    if (!order.length) return line;
    var by = {}, out = []; line.forEach(function (x) { by[key(x)] = x; });
    order.forEach(function (k) { if (by[k]) { out.push(by[k]); delete by[k]; } });
    return out.concat(line.filter(function (x) { return by[key(x)]; }));
  }
  function shifted(line, k, by) {
    var from = line.indexOf(k), to = by ? Math.max(0, Math.min(line.length - 1, from + by)) : 0; if (from < 0) return line;
    line = line.slice(); line.splice(to, 0, line.splice(from, 1)[0]); return line.slice(0, Math.max(from, to) + 1);
  }
  /** Up, down or to the top, as often as it takes. move(by) keeps the new order; own() goes back to the provider's. */
  function mover(name, move, own, box) {
    var ways = el('div', 'actions');
    [['Up one', -1], ['Down one', 1], ['To the top', 0]].forEach(function (w) { ways.appendChild(button('pill', w[0], function () { move(w[1]); keep(true); draw(box); })); });
    notice('Move ' + name, ways, own ? [['Provider\u2019s own order', function () { own(); keep(true); draw(box); }]] : []);
    ways.firstChild.focus();
  }
  function moveChannel(c, by) {
    var g = groupOf(c), all = groups().filter(function (x) { return x.name === g; })[0]; if (!all) return;
    var got = shifted(all.list.map(function (x) { return x.key; }), c.key, by); store.order = store.order || {};
    store.order[g] = got.concat((store.order[g] || []).filter(function (k) { return got.indexOf(k) < 0; }));
  }
  function byKeys(keys) { return keys.map(function (k) { return byKey[k]; }).filter(function (c) { return c && !shut(groupOf(c)); }); }
  function listOf(g, all) {
    if (g === FAVS) return byKeys(store.favs);
    if (g === RECENT) return byKeys(store.recent);
    if (g === ALL) return [].concat.apply([], all.filter(function (x) { return !shut(x.name); }).map(function (x) { return x.list; }));
    var hit = all.filter(function (x) { return x.name === g; })[0]; return hit ? hit.list : [];
  }
  function label(g) { return g === FAVS ? 'Favorites' : g === RECENT ? 'Recent' : g === ALL ? 'All channels' : g; }
  function favorite(c) {
    var at = store.favs.indexOf(c.key); if (at < 0) store.favs.push(c.key); else store.favs.splice(at, 1);
    keep(); return at < 0;
  }
  function search(q) {
    q = fold(q); var hid = {}, out = []; store.hidden.forEach(function (k) { hid[k] = 1; });
    shown().forEach(function (c, i) {
      if (hid[c.key] || locked(groupOf(c))) return;
      if (c.fold == null) Object.defineProperty(c, 'fold', { value: fold(c.name), enumerable: false });
      var f = c.fold, n = onNow(c), s = f === q ? 100 : f.indexOf(q) === 0 ? 90 : (' ' + f).indexOf(' ' + q) >= 0 ? 80 : f.indexOf(q) >= 0 ? 60 : n && fold(n.t).indexOf(q) >= 0 ? 50 : 0;
      if (s) out.push([s, i, c]);
    });
    return out.sort(function (a, b) { return b[0] - a[0] || a[1] - b[1]; }).slice(0, 200).map(function (x) { return x[2]; });
  }
  /** What is on now and later on the channels that are neither hidden nor locked, each programme once, soonest first. */
  function airings(wanted) {
    var hid = {}, had = {}, now = Date.now(), on = [], shutIn = {}; store.hidden.forEach(function (k) { hid[k] = 1; });
    shown().forEach(function (c) {
      var g = groupOf(c); if (shutIn[g] == null) shutIn[g] = locked(g) || store.hiddenGroups.indexOf(g) >= 0; if (shutIn[g] || hid[c.key]) return;
      (shows[c.key] || []).forEach(function (s) { if (s.e <= now || !wanted(c, s)) return; var k = s.s + '|' + fold(s.t); if (!had[k]) { had[k] = 1; on.push([s, c]); } });
    });
    return on.sort(function (a, b) { return a[0].s - b[0].s; });
  }
  /** Sport from the viewer's own guide, their teams first. */
  function sportsPage() {
    var box = el('div', 'pad'), form = el('form', 'actions'), f = el('input', 'field'), lists = el('div'); page.appendChild(box);
    box.appendChild(el('h1', null, 'Sports')); f.value = (store.teams || []).join(', '); f.placeholder = 'Teams you follow: Raptors, Arsenal'; f.setAttribute('aria-label', 'Teams you follow'); f.style.maxWidth = '380px';
    form.appendChild(f); form.appendChild(el('button', 'pill', 'Save')); box.appendChild(form); page.appendChild(lists);
    form.addEventListener('submit', function (e) { e.preventDefault(); store.teams = f.value.split(',').map(function (t) { return t.trim(); }).filter(Boolean); keep(true); fill(); });
    function plays(s) { var said = ' ' + fold(s.t + ' ' + (s.p || '') + ' ' + (s.d || '')) + ' '; return (store.teams || []).some(function (t) { return fold(t).split(' ').every(function (w) { return said.indexOf(' ' + w + ' ') >= 0; }); }); }
    function fill() {
      var now = Date.now(), today = new Date().toDateString(), parts = { 'Your teams': [], 'On now': [], 'Later today': [], 'Coming days': [] }, groups_ = {}; lists.textContent = '';
      var all = airings(function (c, s) { var g = groupOf(c); if (groups_[g] == null) groups_[g] = (' ' + fold(g)).indexOf(' sport') >= 0; return s.x || groups_[g]; });
      all.slice(0, 240).forEach(function (x) { parts[plays(x[0]) ? 'Your teams' : x[0].s <= now ? 'On now' : new Date(x[0].s).toDateString() === today ? 'Later today' : 'Coming days'].push(x); });
      Object.keys(parts).forEach(function (k) {
        if (!parts[k].length) return; lists.appendChild(el('h2', 'rowtitle', k)); var line = el('div', 'live-found'), chans = parts[k].map(function (x) { return x[1]; }); lists.appendChild(line);
        parts[k].slice(0, 60).forEach(function (x) {
          var b = button('line', null, function () { play(x[1], chans); }), t = el('div', 'one'), d = new Date(x[0].s); t.appendChild(el('div', 'one', x[0].t));
          t.appendChild(el('div', 'dim one', (x[0].s <= now ? 'On now' : (d.toDateString() === today ? '' : d.toLocaleDateString(undefined, { weekday: 'short' }) + ' ') + clock(x[0].s)) + '  \u00b7  ' + x[1].name)); b.appendChild(logo(x[1])); b.appendChild(t); line.appendChild(b);
        });
      });
      if (!all.length) lists.appendChild(el('div', 'dim pad', 'Nothing in your guide is marked as sport right now.'));
    }
    lists.appendChild(el('div', 'dim pad', 'Looking through your guide\u2026')); ready().then(function () { if (box.isConnected) fill(); });
  }
  /** Channels, and what is on them now or later, for the search over everything. */
  function results(q, into) {
    var want = fold(q); if (!store.playlists.length || want.length < 2) return Promise.resolve(0);
    return ready().then(function () {
      if (!into.isConnected) return 0;
      var hid = {}, had = {}, now = Date.now(), names = [], on = [], shutIn = {};
      store.hidden.forEach(function (k) { hid[k] = 1; });
      function off(c) { var g = groupOf(c); if (shutIn[g] == null) shutIn[g] = locked(g) || store.hiddenGroups.indexOf(g) >= 0; return shutIn[g] || hid[c.key]; }
      shown().forEach(function (c) {
        if (off(c)) return;
        var at = (' ' + fold(c.name)).indexOf(' ' + want); if (at >= 0) names.push([at ? 1 : 0, names.length, c]);
        (shows[c.key] || []).forEach(function (s) { if (s.e <= now || (' ' + fold(s.t)).indexOf(' ' + want) < 0) return; var k = s.s + '|' + fold(s.t); if (!had[k]) { had[k] = 1; on.push([s, c]); } });
      });
      names.sort(function (a, b) { return a[0] - b[0] || a[1] - b[1]; }); on.sort(function (a, b) { return a[0].s - b[0].s; });
      function when(s) { var d = new Date(s.s); return s.s <= now ? 'On now' : (d.toDateString() === new Date().toDateString() ? '' : d.toLocaleDateString(undefined, { weekday: 'short' }) + ' ') + clock(s.s); }
      function part(title, list, words) {
        if (!list.length) return;
        into.appendChild(el('h2', 'rowtitle', title)); var line = el('div', 'live-found'), all = list.map(function (x) { return x[x.length - 1]; }); into.appendChild(line);
        list.slice(0, 12).forEach(function (x) {
          var c = x[x.length - 1], b = button('line', null, function () { play(c, all); }), w = words(x), t = el('div', 'one');
          t.appendChild(el('div', 'one', w[0])); t.appendChild(el('div', 'dim one', w[1])); b.appendChild(logo(c)); b.appendChild(t); line.appendChild(b);
        });
      }
      part('Live TV channels', names, function (x) { var s = onNow(x[2]); return [x[2].name, s ? s.t : groupOf(x[2])]; });
      part('On Live TV now and later', on, function (x) { return [x[0].t, when(x[0]) + '  \u00b7  ' + x[1].name]; });
      return names.length + on.length;
    });
  }

  // ---- "Add this to your history?": yes by itself, asked, or never
  var KEEPS = ['yes', 'ask', 'no'], asked = {}, ASK_FOR = 15;
  function keepHow() { return KEEPS.indexOf(store.history) >= 0 ? store.history : 'ask'; }
  /** What a programme is in the catalog, by its name; nothing for news, sport and the like. */
  function known(s) {
    var n = /\bS(?:eason|eries)?\s*(\d{1,2})\s*[,:.]?\s*E(?:p(?:isode)?)?\.?\s*(\d{1,3})\b/i.exec(s.t + ' ' + (s.p || '') + ' ' + (s.d || ''));
    var name = s.t.replace(/[\s\-:]*\bS\d{1,2}\s*E\d{1,3}.*$/i, '').trim(), types = n ? ['series'] : s.e - s.s >= 80 * MIN ? ['movie', 'series'] : ['series'];
    function look(i) {
      if (i >= types.length) return Promise.resolve(null);
      return kit.search(types[i], name).then(function (l) {
        var hit = l.filter(function (m) { return /^tt/.test(m.id) && fold(m.title) === fold(name); })[0];
        return hit ? { id: hit.id, type: types[i], title: hit.title, ep: n && types[i] === 'series' ? [+n[1], +n[2]] : null } : look(i + 1);
      }, function () { return null; });
    }
    return name ? look(0) : Promise.resolve(null);
  }
  function askPin(then) {
    if (opened) { then(); return; }
    var fresh = !store.pin, form = el('form', 'actions'), f = el('input', 'field'), say = el('div', 'dim', fresh ? 'Choose 4 digits. They are asked for once each time Phone TV is opened in this browser, and stay in this browser.' : 'This group is locked. Type the PIN to open it.');
    f.type = 'password'; f.inputMode = 'numeric'; f.maxLength = 4; f.autocomplete = 'off'; f.setAttribute('aria-label', 'PIN'); f.style.maxWidth = '140px';
    form.appendChild(f); form.appendChild(el('button', 'pill primary', fresh ? 'Set the PIN' : 'Open'));
    form.addEventListener('submit', function (e) {
      e.preventDefault(); var v = f.value.trim();
      if (!/^\d{4}$/.test(v)) { say.textContent = 'The PIN is 4 digits.'; return; }
      if (fresh) { store.pin = v; keep(true); } else if (v !== store.pin) { say.textContent = 'That isn\u2019t the PIN.'; f.value = ''; f.focus(); return; }
      opened = true; kit.closeNotice(); then();
    });
    var box = el('div', 'stack'); box.appendChild(say); box.appendChild(form);
    notice(fresh ? 'Set a PIN for locked groups' : 'Locked group', box); f.focus();
  }

  // ---------------------------------------------------------------- small pieces of screen

  function clock(t) { return new Date(t).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }); }
  function logo(c) {
    var b = el('span', 'ch-logo', (c.name.replace(/^\s*[A-Za-z]{2,3}\s*[:|]\s*/, '').trim()[0] || '?').toUpperCase());
    if (/^https?:/.test(c.logo)) { var im = el('img'); im.alt = ''; im.loading = 'lazy'; im.referrerPolicy = 'no-referrer'; im.onload = function () { b.classList.add('has'); }; im.onerror = function () { im.remove(); }; im.src = secure() ? c.logo.replace(/^http:/, 'https:') : c.logo; b.appendChild(im); }
    return b;
  }
  function through(s) { return Math.max(0, Math.min(100, (Date.now() - s.s) / (s.e - s.s) * 100)) + '%'; }
  function bar(s) { var b = el('span', 'live-bar'), i = el('i'); i.style.width = through(s); b.appendChild(i); return b; }
  function pickFile(accept, then) { var f = el('input'); f.type = 'file'; f.accept = accept; f.onchange = function () { if (f.files[0]) then(f.files[0]); }; f.click(); }

  // ---------------------------------------------------------------- the Live TV page

  function here() { return /^#\/live(\/|$)/.test(location.hash); }
  var group = null, view = 0, typed = '', watching = null;

  function show(part) {
    if (home && !store.playlists.length && !store.fromHome) { ready().then(function () { if (here()) { page.textContent = ''; show(part); } }); return; }
    if (part === 'playlists' || !store.playlists.length) { playlistsPage(); return; }
    if (part === 'sports') { sportsPage(); return; }
    if (part === 'movies' || part === 'shows') { vod.show(part === 'shows'); return; }
    var box = el('div', 'live'); page.appendChild(box);
    box.appendChild(el('div', 'dim pad', 'Opening Live TV\u2026'));
    ready().then(function () {
      if (!box.isConnected) return;
      draw(box);
      var late = store.playlists.filter(function (p) { return p.kind !== 'file' && (!(channels[p.id] || []).length && !p.films || p.kind === 'm3u' && p.films == null || Date.now() - (p.loaded || 0) > FRESH); });
      Promise.all(late.map(function (p) { return load(p).catch(function () { }); })).then(function () { // then the guides, once their channels are known
        if (late.length && box.isConnected) draw(box);
        var had = vod.any(); vod.refresh().then(function () { if (!had && vod.any() && box.isConnected && !typed) draw(box); });
        store.playlists.forEach(function (p) {
          if (p.kind !== 'file' && (channels[p.id] || []).length && Date.now() - (guideAt[p.id] || 0) > FRESH / 2) loadGuide(p).then(function () { if (box.isConnected) redraw(); });
        });
      });
    });
  }

  var rows = [], timesHead = null;
  function redraw() { rows.forEach(function (r) { r.fill(); }); if (timesHead) timesHead(); if (watching) watching.tell(); }
  setInterval(function () { if (here() && !document.hidden) redraw(); }, MIN);
  var wide = window.matchMedia('(min-width:900px)');
  (wide.addEventListener ? wide.addEventListener.bind(wide, 'change') : wide.addListener.bind(wide))(function () { var b = document.querySelector('.live'); if (b && rows.length) draw(b); });

  function draw(box) {
    var all = groups(), side = el('div', 'live-side'), main = el('div', 'live-main'); rows = []; timesHead = null;
    box.textContent = '';
    var besides = [[false, 'Movies', 'movies'], [true, 'Shows', 'shows']].filter(function (k) { return vod.count(k[0]); }).map(function (k) { return link('pill', k[1] + '  \u00b7  ' + vod.count(k[0]).toLocaleString(), '#/live/' + k[2]); });
    if (Object.keys(shows).length) besides.push(link('pill', 'Sports', '#/live/sports'));
    var total = all.reduce(function (n, g) { return n + g.list.length; }, 0);
    if (!total) {
      var none = el('div', 'pad stack'), why = store.playlists.filter(function (p) { return p.error; })[0];
      none.appendChild(el('h2', null, busyNow() ? 'Getting your channels\u2026' : besides.length ? 'No live channels in this playlist' : 'No channels yet'));
      besides.forEach(function (b) { none.appendChild(b); });
      if (why) none.appendChild(el('div', 'dim', why.error));
      none.appendChild(link('pill primary', 'Your playlists', '#/live/playlists')); none.firstChild.style.margin = 0;
      box.appendChild(none); return;
    }
    var list = [[FAVS, byKeys(store.favs).length], [RECENT, byKeys(store.recent).length], [ALL, total]].filter(function (g) { return g[1]; }).concat(all.map(function (g) { return [g.name, g.list.length]; }));
    if (!list.some(function (g) { return g[0] === group; }) || (group && shut(group))) group = (list.filter(function (g) { return !shut(g[0]); })[0] || list[0])[0];
    list.forEach(function (g) {
      var b = button('live-group' + (g[0] === group ? ' on' : ''), null, function () {
        function go() { group = g[0]; typed = ''; draw(box); var on = box.querySelector('.live-group.on'); if (on) { on.focus({ preventScroll: true }); on.scrollIntoView({ block: 'nearest', inline: 'center' }); } }
        if (shut(g[0])) askPin(go); else go();
      });
      // With the groups down the side, Right goes on into the one under the remote; no press needed.
      b.addEventListener('keydown', function (e) {
        if (e.key !== 'ArrowRight' || !wide.matches || e.altKey || e.ctrlKey || e.metaKey) return;
        e.preventDefault(); e.stopPropagation();
        function into() { if (group !== g[0]) { group = g[0]; typed = ''; draw(box); } var c = box.querySelector('.live-ch'); if (c) { c.focus({ preventScroll: true }); c.scrollIntoView({ block: 'nearest' }); } }
        if (shut(g[0])) askPin(into); else into();
      });
      b.appendChild(el('span', 'one', label(g[0]))); b.appendChild(el('span', 'n', shut(g[0]) ? '\uD83D\uDD12' : String(g[1])));
      side.appendChild(b);
    });

    var top = el('div', 'live-top'), title = el('h2', 'one'), field = el('input', 'field'), body = el('div', 'live-rows'), head = el('div', 'live-head');
    field.type = 'search'; field.placeholder = 'Find a channel or what\u2019s on'; field.value = typed; field.setAttribute('aria-label', field.placeholder);
    var wait = 0; field.addEventListener('input', function () { clearTimeout(wait); wait = setTimeout(function () { typed = field.value; fill(); }, 200); });
    // And Left from a channel is back to its own group, not to whichever is level with it.
    main.addEventListener('keydown', function (e) {
      var on = side.querySelector('.live-group.on');
      if (e.key !== 'ArrowLeft' || !wide.matches || !on || !e.target.classList.contains('live-ch')) return;
      e.preventDefault(); e.stopPropagation(); on.focus({ preventScroll: true }); on.scrollIntoView({ block: 'nearest' });
    });
    top.appendChild(title); top.appendChild(field);
    if (besides.length) { var more = el('div', 'live-besides'); besides.forEach(function (b) { more.appendChild(b); }); main.appendChild(more); }
    top.appendChild(button('pill', 'Group\u2026', function () { groupMenu(box); }));
    if (store.playlists.length > 1) top.appendChild(button('pill live-which', only() ? 'Only ' + only().name : 'All playlists', function () {
      function to(id) { return function () { store.only = id; keep(); draw(box); }; }
      notice('Which playlist to show', 'All of them together, or one by itself.', [['All playlists', to('')]].concat(store.playlists.map(function (p) { return [p.name, to(p.id)]; })));
    }));
    top.appendChild(link('pill', 'Playlists', '#/live/playlists'));
    main.appendChild(top);
    store.playlists.forEach(function (p) { if (p.error) main.appendChild(el('div', 'live-note dim', p.name + ': ' + p.error + ((channels[p.id] || []).length ? ' Showing the channels kept from last time.' : ''))); });
    if (wide.matches) main.appendChild(head);
    main.appendChild(body); box.appendChild(side); box.appendChild(main);

    if (wide.matches) {
      timesHead = function () {
        head.textContent = '';
        var move = el('div', 'live-move'), from = start();
        var back = button('step', '\u2039', function () { view--; redraw(); }), on = button('step', '\u203A', function () { view++; redraw(); });
        back.setAttribute('aria-label', 'Earlier'); on.setAttribute('aria-label', 'Later'); back.disabled = view <= -12; on.disabled = view >= 5;
        move.appendChild(back); move.appendChild(button('pill', 'Now', function () { view = 0; redraw(); })); move.appendChild(on); head.appendChild(move);
        var times = el('div', 'live-times');
        for (var t = from; t < from + SPAN; t += 30 * MIN) { var x = el('span', null, clock(t)); x.style.left = (t - from) / SPAN * 100 + '%'; times.appendChild(x); }
        head.appendChild(times);
      };
      timesHead();
    }
    function fill() {
      var found = typed.trim() ? search(typed) : listOf(group, all), at = 0; rows = []; body.textContent = '';
      title.textContent = typed.trim() ? (found.length ? found.length + (found.length === 1 ? ' match' : ' matches') : 'Nothing by that name') : label(group);
      // A group can hold thousands, so rows are made as they come near.
      var end = el('div', 'live-end'); body.appendChild(end);
      function more() { var upto = Math.min(found.length, at + 50); for (; at < upto; at++) { var r = row(found[at], found, box); rows.push(r); body.insertBefore(r.node, end); } if (at >= found.length) { eye.disconnect(); end.remove(); } }
      var eye = new IntersectionObserver(function (e) { if (e[0].isIntersecting) { more(); if (end.isConnected) { eye.unobserve(end); eye.observe(end); } } }, { rootMargin: '900px' });
      more(); if (end.isConnected) eye.observe(end);
    }
    fill();
  }
  function busyNow() { return Object.keys(busy).length > 0; }
  function link(cls, text, to) { var a = el('a', cls, text); a.href = to; a.style.justifySelf = 'start'; return a; }
  function start() { var half = 30 * MIN, now = Date.now(); return now - now % half + view * 2 * HOUR; }

  function row(c, list, box) {
    var node = el('div', 'live-row'), cell = button('live-ch', null, function () { play(c, list); }), name = el('span', 'live-name'), track = el('div', 'live-track');
    cell.appendChild(logo(c)); cell.appendChild(name); node.appendChild(cell);
    if (wide.matches) node.appendChild(track);
    var dots = button('live-dots', '\u22EF', function () { channelMenu(c, list, box); }); dots.setAttribute('aria-label', 'More for ' + c.name); node.appendChild(dots);
    function fill() {
      var on = onNow(c), next = onNext(c), had = [].indexOf.call(track.children, document.activeElement);
      name.textContent = '';
      var first = el('span', 'live-first'); if (store.favs.indexOf(c.key) >= 0) first.appendChild(el('b', null, '\u2605 ')); first.appendChild(document.createTextNode(c.name + (c.days ? '  \u21BA' : ''))); name.appendChild(first);
      if (!wide.matches) {
        if (on) { name.appendChild(el('span', 'live-on', on.t)); name.appendChild(bar(on)); }
        if (next) name.appendChild(el('span', 'dim live-next', clock(next.s) + '  ' + next.t));
        return;
      }
      track.textContent = '';
      var from = start(), now = Date.now(), any = false;
      (shows[c.key] || []).forEach(function (s) {
        if (s.e <= from || s.s >= from + SPAN) return; any = true;
        var a = Math.max(s.s, from), z = Math.min(s.e, from + SPAN), live = s.s <= now && s.e > now;
        var b = button('live-show' + (live ? ' now' : s.e <= now ? ' past' : ''), (s.s > now && reminded(c.key, s.s) ? '\u23F0 ' : '') + (s.t || 'No title'), function () { if (live) play(c, list); else about(c, s, list); });
        b.style.left = (a - from) / SPAN * 100 + '%'; b.style.width = 'calc(' + (z - a) / SPAN * 100 + '% - 4px)'; b.title = s.t + '  ' + clock(s.s) + ' to ' + clock(s.e);
        if (live) b.appendChild(bar(s)); track.appendChild(b);
      });
      if (!any) { var b = button('live-show none', guiding[c.source] ? 'Getting the guide\u2026' : 'No guide for this channel', function () { play(c, list); }); b.style.left = 0; b.style.width = '100%'; track.appendChild(b); }
      if (now > from && now < from + SPAN) { var l = el('i', 'live-line'); l.style.left = (now - from) / SPAN * 100 + '%'; track.appendChild(l); }
      if (had >= 0) (track.children[Math.min(had, track.children.length - 1)] || cell).focus({ preventScroll: true });
    }
    fill(); return { node: node, fill: fill };
  }

  function about(c, s, list) {
    var ahead = s.s > Date.now(), box = el('div', 'stack'); box.appendChild(el('div', 'dim', c.name + '  \u00b7  ' + clock(s.s) + ' to ' + clock(s.e)));
    if (s.p) box.appendChild(el('div', null, s.p)); if (s.d) box.appendChild(el('div', null, s.d));
    notice(s.t || c.name, box, (ahead ? [[reminded(c.key, s.s) ? 'Remove the reminder' : 'Remind me', function () { remind(c, s); }]] : []).concat(pastUrl(c, s.s, s.e) ? [['Watch from the start', function () { play(c, list, s); }]] : []).concat([['Watch this channel', function () { play(c, list); }]]));
  }
  function reminded(key, at) { return store.reminders.some(function (r) { return r.c === key && r.s === at; }); }
  function remind(c, s) {
    var had = reminded(c.key, s.s);
    store.reminders = store.reminders.filter(function (r) { return r.c !== c.key || r.s !== s.s; });
    if (!had) store.reminders.push({ c: c.key, n: c.name, t: s.t, s: s.s, e: s.e });
    keep(true); redraw();
    // Asked for here, on a press, since that is the only time a browser listens.
    if (!had && window.Notification && Notification.permission === 'default') { try { Notification.requestPermission(); } catch (e) { /* an old browser: the box on the page does it */ } }
  }
  /** Looks for a show that is about to start. A page can only do this while it is open. */
  function due() {
    if (!store.reminders.length || kit.noticeOpen()) return;
    var now = Date.now(), lead = (store.remind == null ? 2 : store.remind) * MIN;
    var kept = store.reminders.filter(function (r) { return r.e > now; }), hit = kept.filter(function (r) { return r.s - lead <= now; }).sort(function (a, b) { return a.s - b.s; })[0];
    if (hit) kept.splice(kept.indexOf(hit), 1);
    if (kept.length !== store.reminders.length) { store.reminders = kept; keep(true); }
    if (!hit) return;
    var line = (hit.s <= now ? 'On now since ' : 'Starts at ') + clock(hit.s) + ' on ' + hit.n;
    function watch() {
      ready().then(function () {
        var c = byKey[hit.c]; if (!c) { notice(hit.t, 'That channel is no longer in your playlists.'); return; }
        function go() { var all = listOf(groupOf(c), groups()); if (watching) { watching.to(c); return; } kit.closePlayer(); play(c, all.length ? all : [c]); }
        if (shut(groupOf(c))) askPin(go); else go();
      });
    }
    notice(hit.t, line, [['Watch', watch]]);
    if (document.hidden && window.Notification && Notification.permission === 'granted') {
      try { var n = new Notification(hit.t, { body: line, icon: 'icon-192.png', tag: hit.c + hit.s }); n.onclick = function () { window.focus(); n.close(); }; } catch (e) { /* phones want a service worker for this */ }
    }
    redraw();
  }
  setInterval(due, 10000);
  /** Guides change: a show that has moved by a few hours takes its reminder along. */
  function follow() {
    store.reminders.forEach(function (r) {
      var best = (shows[r.c] || []).filter(function (s) { return s.t === r.t && Math.abs(s.s - r.s) <= 6 * HOUR; }).sort(function (a, b) { return Math.abs(a.s - r.s) - Math.abs(b.s - r.s); })[0];
      if (best) { r.s = best.s; r.e = best.e; }
    });
  }
  function reminderList(again) {
    var body = el('div', 'stack');
    if (!store.reminders.length) body.appendChild(el('div', 'dim', 'None yet. In the guide, click a show that hasn\u2019t started.'));
    store.reminders.slice().sort(function (a, b) { return a.s - b.s; }).forEach(function (r) {
      var line = el('div', 'line split'), w = el('div'); w.appendChild(el('div', null, r.t)); w.appendChild(el('div', 'dim', new Date(r.s).toLocaleDateString([], { weekday: 'short' }) + ' ' + clock(r.s) + '  ' + r.n)); line.appendChild(w);
      line.appendChild(button('pill', 'Remove', function () { store.reminders = store.reminders.filter(function (x) { return x.c !== r.c || x.s !== r.s; }); keep(true); again(); reminderList(again); }));
      body.appendChild(line);
    });
    notice('Reminders', body);
  }
  function channelMenu(c, list, box) {
    var body = el('div', 'stack live-day'), now = Date.now(), any = false;
    (shows[c.key] || []).forEach(function (s) {
      if (s.e <= now) return; any = true;
      var d = el('div'), t = el('div'); t.appendChild(el('span', 'dim', clock(s.s) + '  ')); t.appendChild(el('b', null, s.t)); if (s.p) t.appendChild(el('span', 'dim', '  ' + s.p)); d.appendChild(t);
      if (s.d) d.appendChild(el('div', 'dim', s.d)); body.appendChild(d);
    });
    if (!any) body.appendChild(el('div', 'dim', 'The guide has nothing for this channel.'));
    notice(c.name, body, [
      [store.favs.indexOf(c.key) >= 0 ? 'Remove from favorites' : 'Add to favorites', function () { favorite(c); draw(box); }],
      ['Another player', function () { notice(c.name, 'Open this channel in a player on this device.', kit.handOver(c.url, c.name)); }],
      ['Move in its group', function () { mover(c.name, function (by) { moveChannel(c, by); }, (store.order || {})[groupOf(c)] && function () { delete store.order[groupOf(c)]; }, box); }]].concat(store.favs.indexOf(c.key) < 0 ? [] : [
      ['Move in favorites', function () { mover(c.name, function (by) { var got = shifted(store.favs, c.key, by); store.favs = got.concat(store.favs.filter(function (k) { return got.indexOf(k) < 0; })); }, null, box); }]], [
      ['Hide channel', function () { if (store.hidden.indexOf(c.key) < 0) store.hidden.push(c.key); keep(); draw(box); }]], store.recent.indexOf(c.key) < 0 ? [] : [
      ['Remove from Recent', function () { store.recent = store.recent.filter(function (k) { return k !== c.key; }); keep(true); draw(box); }],
      ['Clear Recent', function () { store.recent = []; keep(true); draw(box); }]]));
  }
  function groupMenu(box) {
    var real = group !== FAVS && group !== RECENT && group !== ALL, acts = [];
    if (real) {
      acts.push(['Hide this group', function () { store.hiddenGroups.push(group); keep(); draw(box); }]);
      acts.push(['Move this group', function () {
        var g = group; mover(label(g), function (by) { var got = shifted(groups().map(function (x) { return x.name; }), g, by); store.groupOrder = got.concat((store.groupOrder || []).filter(function (k) { return got.indexOf(k) < 0; })); },
          (store.groupOrder || []).indexOf(g) >= 0 && function () { store.groupOrder = store.groupOrder.filter(function (k) { return k !== g; }); }, box);
      }]);
      acts.push([locked(group) ? 'Unlock it for good' : 'Lock with a PIN', function () { askPin(function () {
        var on = !locked(group); store.locked = store.locked.filter(function (x) { return x !== group; }); store.unlocked = store.unlocked.filter(function (x) { return x !== group; });
        (on ? store.locked : store.unlocked).push(group); if (on) opened = false; keep(true); draw(box);
      }); }]);
    }
    if (group === RECENT) acts.push(['Clear this list', function () { store.recent = []; keep(true); draw(box); }]);
    var n = store.hidden.length + store.hiddenGroups.length;
    if (n) acts.push(['Show all that\u2019s hidden (' + n + ')', function () { store.hidden = []; store.hiddenGroups = []; keep(); draw(box); }]);
    notice(label(group), real ? 'A hidden group leaves this list. A locked one asks for a PIN and stays out of search.' : acts.length ? '' : 'Pick one of your provider\u2019s groups to hide or lock it.', acts);
  }

  // ---------------------------------------------------------------- playlists: adding, fixing, removing

  function playlistsPage() {
    var box = el('div', 'pad stack live-lists'), none = !store.playlists.length; page.appendChild(box);
    box.appendChild(el('h2', null, none ? 'Live TV' : 'Your playlists'));
    if (none) box.appendChild(el('div', null, 'Watch the channels you already have. Add the playlist link or login your TV provider gave you.'));
    else box.appendChild(link('pill', 'Back to the channels', '#/live'));
    var lines = el('div'); box.appendChild(lines);
    function fill() {
      lines.textContent = '';
      store.playlists.forEach(function (p) {
        var line = el('div', 'line split'), words = el('div'), acts = el('div', 'actions'), note = el('div', 'dim');
        words.appendChild(el('div', null, p.name));
        note.textContent = p.error || (p.channels ? p.channels + ' channels' : 'Not loaded yet') + (guideAt[p.id] ? ', with a guide' : p.guideError ? '. ' + p.guideError : '');
        words.appendChild(note); line.appendChild(words);
        if (p.kind !== 'file') acts.appendChild(button('pill', 'Refresh', function () {
          note.textContent = 'Asking\u2026';
          load(p, function (n) { if (n) note.textContent = n + ' channels\u2026'; }).then(function () { fill(); return loadGuide(p); }).then(fill, function () { fill(); if (p.blocked) blocked(p, fill); });
        }));
        if (p.blocked) acts.appendChild(button('pill', 'Other ways', function () { blocked(p, fill); }));
        acts.appendChild(button('pill', 'Guide', function () { guideForm(p, fill); }));
        acts.appendChild(button('pill', 'Remove', function () { notice('Remove ' + p.name + '?', 'Its channels and favorites go from here' + (kit.signedIn() ? ' and from your account.' : '.'), [['Remove it', function () { remove(p); keep(); fill(); if (!store.playlists.length) kit.render(); }]]); }));
        line.appendChild(acts); lines.appendChild(line);
      });
    }
    ready().then(fill);

    if (!none) {
      var how = el('div', 'actions'), says = el('div', 'dim small'); box.appendChild(how); box.appendChild(says);
      (function keysLine() {
        var tv = store.keys !== 'earlier'; how.textContent = '';
        how.appendChild(button('pill', 'Keys while watching: ' + (tv ? 'TV box' : 'Earlier'), function () { store.keys = tv ? 'earlier' : 'box'; keep(true); keysLine(); how.firstChild.focus(); }));
        how.appendChild(button('pill', 'Movies and shows: ' + (store.vod === 0 ? 'Off' : 'On'), function () { store.vod = store.vod === 0 ? 1 : 0; keep(true); keysLine(); how.children[1].focus(); }));
        how.appendChild(button('pill', 'Add what I watch to History: ' + { yes: 'Yes', ask: 'Ask me', no: 'Never' }[keepHow()], function () { store.history = KEEPS[(KEEPS.indexOf(keepHow()) + 1) % 3]; keep(true); keysLine(); how.children[2].focus(); }));
        var lead = store.remind == null ? 2 : store.remind, all = [0, 2, 5, 10], bells = button('pill', 'Reminders: ' + store.reminders.length, function () { reminderList(keysLine); });
        how.appendChild(bells);
        how.appendChild(button('pill', 'Remind me: ' + (lead ? lead + ' minutes before' : 'when it starts'), function () { store.remind = all[(all.indexOf(lead) + 1) % all.length]; keep(true); keysLine(); how.lastChild.focus(); }));
        says.textContent = tv ? 'Up and Down change channel, Left opens the channel list, Right goes to the last channel, Enter shows the last channels, comma and period look at the next one without changing. Tab reaches the buttons.'
          : 'Up and Down change channel, Left and Right move along the buttons.';
        says.textContent += ' Reminders show while Phone TV is open in a tab.';
      })();
    }
    box.appendChild(el('h2', null, none ? 'Add a playlist' : 'Add another'));
    var kinds = el('div', 'chips flat'), form = el('form', 'stack'), kind = 'm3u', fields = {}, note = el('div', 'dim'); note.setAttribute('role', 'status');
    function ask(k, hint, type, name) { var f = el('input', 'field'); f.placeholder = hint; f.type = type || 'text'; f.autocomplete = 'off'; f.setAttribute('autocapitalize', 'off'); f.spellcheck = false; f.setAttribute('aria-label', hint); if (name) f.name = name; fields[k] = f; form.appendChild(f); }
    function build() {
      kinds.textContent = ''; form.textContent = ''; fields = {};
      [['m3u', 'Playlist link'], ['xtream', 'Xtream login'], ['file', 'Playlist file']].forEach(function (k) { kinds.appendChild(button('chip' + (kind === k[0] ? ' on' : ''), k[1], function () { kind = k[0]; note.textContent = ''; build(); })); });
      if (kind === 'm3u') ask('url', 'Playlist address (M3U)', 'url');
      if (kind === 'xtream') { ask('url', 'Server address'); ask('user', 'Username'); ask('pass', 'Password', 'password'); }
      if (kind !== 'file') { ask('name', 'Name for it (optional)'); form.appendChild(el('button', 'pill primary', 'Add playlist')); }
      else {
        form.appendChild(el('div', 'dim', 'For a playlist saved on this device (.m3u or .m3u8). Use this when a provider doesn\u2019t let web pages read its link.'));
        form.appendChild(button('pill primary', 'Choose the file', function () { pickFile('.m3u,.m3u8,audio/x-mpegurl,application/vnd.apple.mpegurl,text/plain', function (f) { fromFile(f, null, note); }); }));
      }
    }
    form.addEventListener('submit', function (e) {
      e.preventDefault(); if (kind === 'file') return;
      var url = fields.url.value.trim(), p;
      if (!url) { fields.url.focus(); return; }
      if (kind === 'xtream') {
        if (!/^https?:\/\//i.test(url)) url = 'http://' + url;
        p = { kind: 'xtream', url: url.replace(/\/(player_api\.php|get\.php).*$/i, '').replace(/\/+$/, ''), user: fields.user.value.trim(), pass: fields.pass.value.trim() };
        if (!p.user || !p.pass) { note.textContent = 'It needs the username and the password too.'; return; }
      } else { if (!/^https?:\/\//i.test(url)) { note.textContent = 'The address starts with http:// or https://'; return; } p = fromLink(url); }
      p.name = fields.name.value.trim(); p.format = 'ts'; p.guide = ''; p.shift = 0;
      p = add(p); keep(); note.textContent = 'Asking ' + hostOf(p) + '\u2026';
      load(p, function (n) { if (n) note.textContent = n + ' channels\u2026'; }).then(function () { toChannels(); }, function (err) { note.textContent = err.message; fill(); if (err.kind === 'blocked') blocked(p, fill); });
    });
    build(); box.appendChild(kinds); box.appendChild(form); box.appendChild(note);
    box.appendChild(el('div', 'dim small', 'Phone TV has no channels of its own. Your playlists stay in this browser' + (kit.signedIn() ? ' and in your Phone TV account.' : ', and in your account if you sign in to one.')
      + ' A browser plays channels sent over a secure address (https) by providers that allow web pages. For the rest, each channel can be opened in VLC or another player, and the Android app has none of these limits.'));
  }

  function toChannels() { if (location.hash === '#/live') kit.render(); else kit.go('#/live'); }
  function fromFile(f, into, note) {
    var p = into || { id: Date.now().toString(36), kind: 'file', url: '', user: '', name: f.name.replace(/\.[^.]+$/, ''), guide: '' }, reader = m3uReader(p);
    if (note) note.textContent = 'Reading\u2026';
    return pieces(f.stream(), reader.take).then(reader.end).then(function (list) { if (!into) add(p); return took(p, list); })
      .then(function () { keep(); toChannels(); }, function (e) { var why = e.kind ? e.message.replace(/^.* didn\u2019t send a playlist.*$/, 'That file isn\u2019t an M3U playlist.') : 'That file couldn\u2019t be read.'; if (note) note.textContent = why; else notice('That didn\u2019t work', why); });
  }
  /** The provider won't let a page read its playlist. A person still can: save it, then open the file here. */
  function blocked(p, done) {
    var link = p.kind === 'xtream' ? server(p) + '/get.php?username=' + encodeURIComponent(p.user) + '&password=' + encodeURIComponent(p.pass) + '&type=m3u_plus&output=ts' : p.url;
    var box = el('div', 'stack'); box.appendChild(el('div', null, p.error));
    box.appendChild(el('div', 'dim', 'You can still bring your channels in: save the playlist from its address, then open the saved file here. Channels that a browser can\u2019t play open in VLC or another player. The Android app has none of these limits.'));
    var save = el('a', 'pill primary', '1. Save the playlist'); save.href = link; save.target = '_blank'; save.rel = 'noopener noreferrer'; save.download = 'playlist.m3u'; save.style.justifySelf = 'start'; box.appendChild(save);
    var pick = button('pill', '2. Open the saved file', function () { pickFile('.m3u,.m3u8,audio/x-mpegurl,application/vnd.apple.mpegurl,text/plain', function (f) { kit.closeNotice(); fromFile(f, p).then(done); }); }); pick.style.justifySelf = 'start'; box.appendChild(pick);
    notice('This provider is closed to web pages', box);
  }
  function guideForm(p, done) {
    var form = el('form', 'stack'), f = el('input', 'field'), say = el('div', 'dim', 'The guide usually comes with the playlist. If yours has its own address (XMLTV), or you have the file, give it here.'), acts = el('div', 'actions');
    f.type = 'url'; f.placeholder = 'Guide address (XMLTV)'; f.setAttribute('aria-label', f.placeholder); f.value = p.guide || '';
    acts.appendChild(el('button', 'pill primary', 'Use this address'));
    acts.appendChild(button('pill', 'Open a guide file', function () { pickFile('.xml,.gz,.xmltv,text/xml,application/xml,application/gzip', function (file) { say.textContent = 'Reading\u2026'; readGuide(p, file.stream()).then(function () { kit.closeNotice(); done(); }, function (e) { say.textContent = e.kind ? e.message : 'That file couldn\u2019t be read.'; }); }); }));
    form.appendChild(say); form.appendChild(f); form.appendChild(acts);
    form.addEventListener('submit', function (e) {
      e.preventDefault(); p.guide = f.value.trim(); keep(); say.textContent = 'Asking\u2026';
      loadGuide(p).then(function () { if (p.guideError) say.textContent = p.guideError; else { kit.closeNotice(); done(); } });
    });
    notice('Guide for ' + p.name, form);
  }

  // ---------------------------------------------------------------- the player

  /** The ways to play one address, best first. Providers offer most streams as HLS too, which browsers take more readily. */
  function ways(url) {
    var bare = url.split('?')[0].toLowerCase(), hls = window.Hls && window.Hls.isSupported(), native = document.createElement('video').canPlayType('application/vnd.apple.mpegurl'), out = [];
    function asHls(u) { addresses(u).forEach(function (a) { if (hls) out.push(['hls', a]); if (native) out.push(['video', a]); }); }
    function asTs(u) { if (window.MediaSource || window.ManagedMediaSource) addresses(u).forEach(function (a) { out.push(['ts', a]); }); }
    if (/\.m3u8?$/.test(bare)) asHls(url);
    else if (/\.ts$/.test(bare)) { if (/^https?:\/\/[^\/]+\/(live\/)?[^\/]+\/[^\/]+\/\d+\.ts$/.test(bare)) asHls(url.replace(/\.ts(\?|$)/i, '.m3u8$1')); asTs(url); }
    else if (/^https?:\/\/[^\/]+\/(live\/)?[^\/]+\/[^\/]+\/\d+$/.test(bare)) { asHls(url.replace(/(\/\d+)(\?|$)/, '$1.m3u8$2')); asTs(url); }
    else { asHls(url); asTs(url); addresses(url).forEach(function (a) { out.push(['video', a]); }); }
    return out;
  }
  var tsLoading = null;
  function tsPlayer() {
    if (window.mpegts) return Promise.resolve();
    return tsLoading || (tsLoading = new Promise(function (ok, no) { var s = el('script'); s.src = 'mpegts.js'; s.onload = ok; s.onerror = function () { tsLoading = null; no(); }; document.head.appendChild(s); }));
  }
  var worked = {}, cannot = {}; // by server, for as long as the page is open: which way plays there, and which servers play none

  function play(c, list, past) {
    if (watching) { watching.to(c, past); return; }
    var box = el('div', 'live-player'), video = el('video'), banner = el('div', 'live-banner'), info = el('div', 'live-info'), acts = el('div', 'actions'), mid = el('div', 'live-mid'), top = el('div', 'top');
    var engine = null, turn = 0, timer = 0, hide = 0, back = document.activeElement, slips = 0, peek = null, listing = null, box_ = store.keys !== 'earlier';
    box.id = 'player'; video.playsInline = true; video.autoplay = true;
    var shutIt = button('pill', 'Back to the guide', leave); top.appendChild(shutIt);
    box.appendChild(video); box.appendChild(mid); box.appendChild(top); banner.appendChild(info); banner.appendChild(acts); box.appendChild(banner); document.body.appendChild(box);
    var star = button('pill', '', function () { favorite(c); tell(); }), quiet = button('pill', 'Mute', function () { video.muted = !video.muted; });
    acts.appendChild(button('pill', '\u25B2 Channel', function () { step(1); })); acts.appendChild(button('pill', '\u25BC Channel', function () { step(-1); }));
    acts.appendChild(button('pill', 'Channels', function () { if (listing) shutList(); else openList(false); }));
    acts.appendChild(star); acts.appendChild(quiet);
    var live = button('pill', 'Go to live', function () { to(c); }); acts.appendChild(live);
    if (box.requestFullscreen || video.webkitEnterFullscreen) acts.appendChild(button('pill', 'Full screen', full));
    acts.appendChild(button('pill', 'Another player', function () { notice(c.name, 'Open this channel in a player on this device.', kit.handOver(c.url, c.name)); }));
    video.addEventListener('pause', function () { if (watching && video.readyState > 2) awake(true); }); // the picture is left clear, paused or not
    video.addEventListener('volumechange', function () { quiet.textContent = video.muted ? 'Sound on' : 'Mute'; });

    function full() { if (document.fullscreenElement) document.exitFullscreen(); else if (box.requestFullscreen) box.requestFullscreen().catch(function () { }); else video.webkitEnterFullscreen(); }
    function from(x, by) { var at = list.indexOf(x); return list[(at + by + list.length) % list.length]; }
    function step(by) { to(from(c, by)); }
    function look(by) { var x = from(peek || c, by); peek = x === c ? null : x; tell(); } // the banner moves along, the channel stays
    function last() { var k = store.recent.filter(function (k) { return k !== c.key && byKey[k]; })[0]; if (k) to(byKey[k]); }
    /** The channels down the side: this group's, or the ones watched last. */
    function openList(recent) {
      shutList(); listing = el('div', 'live-list'); box.appendChild(listing);
      var some = recent ? byKeys(store.recent).slice(0, 11) : list, on = 0;
      if (recent) on = some.length > 1 && some[0] === c ? 1 : 0; else on = Math.max(0, some.indexOf(c));
      var a = Math.max(0, on - 150); some.slice(a, a + 300).forEach(function (x, i) { // around this one: a group can hold thousands
        var b = button('live-pick' + (x === c ? ' on' : ''), null, function () { shutList(); if (x !== c || past) to(x); }), s = onNow(x);
        b.appendChild(el('span', 'one', (x.number ? x.number + '  ' : '') + x.name)); if (s) { b.appendChild(el('span', 'dim one', s.t)); b.appendChild(bar(s)); }
        listing.appendChild(b); if (a + i === on) setTimeout(function () { b.focus({ preventScroll: true }); b.scrollIntoView({ block: 'center' }); }, 0);
      });
      awake();
    }
    function shutList() { if (listing) { listing.remove(); listing = null; } }
    function tell() { // what the banner says
      var x = peek || c, on = past && !peek ? past : onNow(x), next = past && !peek ? null : onNext(x); info.textContent = '';
      info.appendChild(logo(x)); var w = el('div', 'live-words'); w.appendChild(el('div', 'dim one', (x.number ? x.number + '  ' : '') + x.name + (peek ? '  \u00b7  Enter to watch' : past ? '  \u00b7  Catch-up' : ''))); w.appendChild(el('div', 'live-title', on ? on.t : x.name));
      live.style.display = past ? '' : 'none';
      if (on && past && !peek) w.appendChild(el('div', 'dim one', clock(on.s) + ' to ' + clock(on.e)));
      else if (on) { w.appendChild(el('div', 'dim one', clock(on.s) + ' to ' + clock(on.e) + (on.p ? '  \u00b7  ' + on.p : ''))); w.appendChild(bar(on)); }
      if (next) w.appendChild(el('div', 'dim one', 'Next, ' + clock(next.s) + ': ' + next.t));
      info.appendChild(w); star.textContent = store.favs.indexOf(c.key) >= 0 ? '\u2605 Favorite' : '\u2606 Favorite';
    }
    function awake(soon) { box.classList.remove('idle'); clearTimeout(hide); hide = setTimeout(function () { if (!mid.firstChild && !kit.noticeOpen()) { box.classList.add('idle'); if (banner.contains(document.activeElement) || document.activeElement === shutIt) document.activeElement.blur(); if (peek) { peek = null; tell(); } } }, soon ? 3000 : 5000); }
    function stop() {
      turn++; clearTimeout(timer);
      if (engine) { try { engine.destroy(); } catch (e) { /* already gone */ } engine = null; }
      video.pause(); video.removeAttribute('src'); video.load();
    }
    function host(u) { try { return new URL(u).host; } catch (e) { return u; } }

    function to(other, show) {
      if (other !== c) unask();
      c = other; past = show || null; peek = null; stop(); mid.textContent = ''; slips = 0; tell(); awake();
      var at = past ? pastUrl(c, past.s, past.e) : c.url, h = host(c.url), all = ways(at), best = worked[h];
      if (past && /\/timeshift\/.*\.ts$/.test(at)) all = all.concat(ways(at.replace(/\.ts$/, '.m3u8')));
      if (best != null) all.sort(function (a, b) { return (b[0] === best) - (a[0] === best); });
      store.recent = [c.key].concat(store.recent.filter(function (k) { return k !== c.key; })).slice(0, 30); keep(true);
      if (cannot[h] >= 3 || !all.length) { sorry(); return; } // three channels of this server failed in a row: straight to the other ways
      mid.appendChild(el('div', 'live-spin')); attempt(all, turn);
    }
    function attempt(all, mine) {
      if (mine !== turn) return;
      clearTimeout(timer);
      if (engine) { try { engine.destroy(); } catch (e) { } engine = null; }
      var w = all.shift(); if (!w) { var h = host(c.url); cannot[h] = (cannot[h] || 0) + 1; stop(); sorry(); return; }
      var moved = false, going = false;
      function next() { if (moved || mine !== turn) return; moved = true; clearTimeout(timer); video.removeEventListener('playing', good); video.removeEventListener('error', bad); attempt(all, mine); }
      function bad() { if (!going) next(); else slipped(); }
      function good() { if (going || mine !== turn) return; going = true; clearTimeout(timer); mid.textContent = ''; var h = host(c.url); worked[h] = w[0]; cannot[h] = 0; awake(); }
      function slipped() { // it was playing and broke off: picked up again a few times, a little later each time
        if (moved || mine !== turn) return; moved = true; video.removeEventListener('playing', good); video.removeEventListener('error', bad);
        if (++slips > 4) { stop(); sorry(true); return; }
        mid.textContent = ''; mid.appendChild(el('div', 'live-spin')); timer = setTimeout(function () { attempt([w], mine); }, slips * 1500);
      }
      if (past) video.addEventListener('ended', function () { if (mine === turn && past) to(c); }, { once: true });
      video.addEventListener('playing', good); video.addEventListener('error', bad);
      timer = setTimeout(next, w[0] === 'video' && window.Hls && window.Hls.isSupported() ? 8000 : 15000);
      function begin() { var r = video.play(); if (r) r.catch(function (e) { if (e.name === 'NotAllowedError' && !video.muted) { video.muted = true; video.play().catch(function () { }); } }); }
      if (w[0] === 'hls') {
        engine = new window.Hls({ manifestLoadPolicy: { default: { maxTimeToFirstByteMs: 9000, maxLoadTimeMs: 10000, timeoutRetry: null, errorRetry: null } } });
        engine.on(window.Hls.Events.ERROR, function (e, d) {
          if (!d.fatal) return;
          // The server answered, and it was no: the browser's own HLS would hear the same from that address.
          if (!going && d.response && d.response.code >= 400 && all[0] && all[0][0] === 'video' && all[0][1] === w[1]) all.shift();
          bad();
        });
        engine.on(window.Hls.Events.MANIFEST_PARSED, begin); engine.loadSource(w[1]); engine.attachMedia(video);
      } else if (w[0] === 'ts') {
        tsPlayer().then(function () {
          if (moved || mine !== turn) return;
          if (!window.mpegts.isSupported()) { next(); return; }
          window.mpegts.LoggingControl.enableAll = false;
          engine = window.mpegts.createPlayer({ type: 'mpegts', isLive: true, url: w[1], cors: true }, { enableWorker: false, liveBufferLatencyChasing: false, lazyLoad: false, autoCleanupSourceBuffer: true });
          engine.on(window.mpegts.Events.ERROR, bad); engine.on(window.mpegts.Events.LOADING_COMPLETE, function () { if (going && !past) bad(); });
          engine.attachMediaElement(video); engine.load(); begin();
        }, next);
      } else { video.src = w[1]; begin(); }
    }
    function sorry(broke) {
      mid.textContent = ''; box.classList.remove('idle');
      var card = el('div', 'panel'), http = /^http:/i.test(c.url) && secure() && !own(c.url);
      card.appendChild(el('h2', null, broke ? 'The channel stopped' : 'This channel can\u2019t play in a browser'));
      card.appendChild(el('div', 'dim', broke ? 'The provider stopped sending it. It may be busy, or your account may be in use on another screen.'
        : http ? 'It is sent over an address that isn\u2019t secure (http), and browsers don\u2019t open those from a web page. VLC and the Phone TV app play it.'
          : 'The channel may be off the air, its provider may not allow web pages, or it is in a format browsers don\u2019t have. VLC and the Phone TV app can usually play it.'));
      var a = el('div', 'actions'); if (broke) a.appendChild(button('pill primary', 'Try again', function () { to(c); }));
      kit.handOver(c.url, c.name).forEach(function (x, i) { a.appendChild(button('pill' + (!broke && !i ? ' primary' : ''), x[0], x[1])); });
      if (!broke) a.appendChild(button('pill', 'Try again', function () { cannot[host(c.url)] = 0; to(c); }));
      card.appendChild(a); mid.appendChild(card); a.firstChild.focus();
    }

    var dialled = '', dialling = 0;
    function dial(d) { // a channel's number, played a moment after the last digit
      dialled += d; clearTimeout(dialling); var show = box.querySelector('.live-dial') || box.appendChild(el('div', 'live-dial')); show.textContent = dialled;
      dialling = setTimeout(function () {
        var want = num(dialled), hit = list.filter(function (x) { return x.number === want; })[0] || shown().filter(function (x) { return x.number === want && !shut(groupOf(x)); })[0]; dialled = '';
        if (hit) { show.remove(); if (watching) to(hit); } else { show.textContent = 'No channel ' + want; setTimeout(function () { if (!dialled) show.remove(); }, 1500); }
      }, 1400);
    }
    function keys(e) {
      if (kit.noticeOpen()) return;
      if (card && (e.key === 'Enter' && !card.contains(document.activeElement) || e.key === 'Escape')) { e.preventDefault(); e.stopPropagation(); if (e.key === 'Enter') card.yes(); else unask(); return; }
      var k = e.key, line = [shutIt].concat([].slice.call((mid.querySelector('.actions') || acts).children)), at = line.indexOf(document.activeElement), taken = true;
      if (listing) {
        var picks = [].slice.call(listing.children), n = picks.indexOf(document.activeElement);
        function pick(i) { if (picks[i]) { picks[i].focus({ preventScroll: true }); picks[i].scrollIntoView({ block: 'nearest' }); } }
        if (k === 'ArrowUp') pick((n - 1 + picks.length) % picks.length); else if (k === 'ArrowDown') pick((n + 1) % picks.length);
        else if (k === 'PageUp') pick(Math.max(0, n - 8)); else if (k === 'PageDown') pick(Math.min(picks.length - 1, n + 8));
        else if (k === 'ArrowRight' || k === 'Escape' || k === 'Backspace' || k === 'GoBack') shutList(); else if (k !== 'ArrowLeft') { awake(); return; }
        e.preventDefault(); e.stopPropagation(); awake(); return;
      }
      if (k === 'Tab' && at < 0) { line[1].focus(); e.preventDefault(); awake(); return; } // on to the buttons, not to the page behind
      if (box_ && at < 0 && !mid.querySelector('.actions')) { // nothing of the banner's in hand: a TV box's buttons
        var mine = true;
        if (k === 'Enter') { if (peek) to(peek); else openList(true); }
        else if (k === 'ArrowLeft') openList(false); else if (k === 'ArrowRight') last();
        else if (k === ',' || k === 'MediaRewind') look(1); else if (k === '.' || k === 'MediaFastForward') look(-1);
        else if (peek && (k === 'Escape' || k === 'Backspace' || k === 'GoBack')) { peek = null; tell(); }
        else if (/^[0-9]$/.test(k)) dial(k);
        else mine = false;
        if (mine) { e.preventDefault(); e.stopPropagation(); awake(); return; }
      }
      if (k === 'ArrowUp' || k === 'PageUp' || k === 'ChannelUp') step(1);
      else if (k === 'ArrowDown' || k === 'PageDown' || k === 'ChannelDown') step(-1);
      else if (k === 'ArrowLeft' || k === 'ArrowRight') line[at < 0 ? 1 : Math.max(0, Math.min(line.length - 1, at + (k === 'ArrowLeft' ? -1 : 1)))].focus();
      else if (k === 'Escape' || k === 'Backspace' || k === 'GoBack') { if (!document.fullscreenElement || k !== 'Escape') leave(); }
      else if (k === 'm') video.muted = !video.muted; else if (k === 'f') full(); else taken = false;
      if (taken) { e.preventDefault(); e.stopPropagation(); }
      awake();
    }
    document.addEventListener('keydown', keys, true);
    box.addEventListener('pointermove', function (e) { if (e.pointerType === 'mouse') awake(); });
    var y0 = null; box.addEventListener('touchstart', function (e) { y0 = e.touches.length === 1 && e.target === video ? e.touches[0].clientY : null; }, { passive: true });
    box.addEventListener('touchend', function (e) { if (y0 == null) return; var d = e.changedTouches[0].clientY - y0; y0 = null; if (Math.abs(d) > 60) { e.preventDefault(); step(d < 0 ? 1 : -1); } });
    video.addEventListener('click', function () { if (listing) shutList(); else if (box.classList.contains('idle')) awake(); else { clearTimeout(hide); box.classList.add('idle'); } });

    // The browser's own Back closes the player and lands on the guide.
    var pushed = true; history.pushState({ live: 1 }, '');
    function popped() { pushed = false; end(); }
    window.addEventListener('popstate', popped);
    // Ten minutes of a programme (or half of a short one), and it can go in the history.
    var spent = 0, during = '', card = null, counting = setInterval(function () {
      var s = past ? null : onNow(c); if (keepHow() === 'no' || !s || video.paused || video.readyState < 3) return;
      var k = s.s + '|' + fold(s.t); if (k !== during) { during = k; spent = 0; }
      spent += 5000; if (asked[k] || spent < Math.min(10 * MIN, (s.e - s.s) / 2)) return;
      asked[k] = 1; var here = c.key;
      known(s).then(function (m) {
        if (!m || !box.isConnected || c.key !== here) return;
        var add = function () { kit.watched(m.id, m.type, m.title, m.ep); };
        if (keepHow() === 'yes') add(); else question(m.title + (m.ep ? '  \u00b7  S' + m.ep[0] + ' \u00b7 E' + m.ep[1] : ''), add);
      });
    }, 5000);
    function question(what, yes) {
      unask(); var left = ASK_FOR, no = button('pill', '', unask), line = el('div', 'actions');
      card = el('div', 'live-ask'); card.setAttribute('role', 'dialog'); card.setAttribute('aria-label', 'Add this to your history?');
      card.yes = function () { unask(); yes(); };
      card.appendChild(el('div', 'dim', 'Add this to your history?')); card.appendChild(el('b', null, what));
      line.appendChild(button('pill primary', 'Yes, add it', card.yes)); line.appendChild(no); card.appendChild(line); box.appendChild(card);
      function tick() { no.textContent = 'Ignore  ' + left; if (left-- <= 0) unask(); }
      tick(); card.timer = setInterval(tick, 1000);
    }
    function unask() { if (card) { clearInterval(card.timer); kit.leave(card); card = null; } }
    function leave() { if (pushed) history.back(); else end(); }
    function end() {
      if (!watching) return; watching = null; clearInterval(counting); unask(); stop(); clearTimeout(hide); window.removeEventListener('popstate', popped); document.removeEventListener('keydown', keys, true);
      if (document.fullscreenElement) document.exitFullscreen(); box.remove(); redraw(); if (back && back.isConnected) back.focus({ preventScroll: true });
    }
    watching = { to: to, end: end, tell: tell };
    to(c, past); shutIt.blur();
  }

  // ---------------------------------------------------------------- the account

  var LISTS = { iptvFavs: 'favs', iptvHidden: 'hidden', iptvHiddenGroups: 'hiddenGroups' };
  function mineToSend() { return store.playlists.filter(function (p) { return p.kind !== 'file' && !own(p.url); }); } // a file on this computer is no use to another
  /** Takes in the account's Live TV and says what the account should hold now. `news` is true when another device wrote it. */
  function exchange(theirs, news, seen) {
    var other = theirs && Array.isArray(theirs.playlists) ? theirs.playlists.filter(function (p) { return p && p.url; }) : null, fresh = false;
    if (other) {
      var had = other.map(which);
      mineToSend().forEach(function (p) {
        if (had.indexOf(which(p)) < 0 && seen.indexOf(which(p)) >= 0) { remove(p); fresh = true; return; } // taken out elsewhere
        var same = other[had.indexOf(which(p))];
        if (same && same.id && same.id !== p.id) { // the same playlist under two numbers: the account's is used, since favorites are kept by it
          var old = p.id, list = channels[old] || []; delete channels[old]; drop('ch:' + old); drop('tv:' + old); list.forEach(function (c) { delete byKey[c.key]; });
          ['favs', 'hidden', 'recent'].forEach(function (k) { store[k] = store[k].map(function (x) { return x.indexOf(old + '|') === 0 ? same.id + x.slice(old.length) : x; }); });
          p.id = same.id; p.loaded = 0; fresh = true;
        }
      });
      var have = store.playlists.map(which);
      other.forEach(function (p) { if (have.indexOf(which(p)) < 0 && seen.indexOf(which(p)) < 0) { store.playlists.push(JSON.parse(JSON.stringify(p))); fresh = true; } });
    }
    var set = theirs && theirs.settings || {};
    if (theirs) Object.keys(set).forEach(function (k) {
      if (!LISTS[k]) { store.passed[k] = set[k]; return; }
      if (!news) return;
      try { var v = JSON.parse(set[k].v); if (Array.isArray(v)) store[LISTS[k]] = v; } catch (e) { /* left as it is */ }
    });
    if (fresh) readied = null;
    keep(true);
    var out = {}; Object.keys(store.passed).forEach(function (k) { out[k] = store.passed[k]; });
    Object.keys(LISTS).forEach(function (k) { if (store[LISTS[k]].length || set[k]) out[k] = { t: 's', v: JSON.stringify(store[LISTS[k]]) }; });
    return { playlists: mineToSend().map(function (p) { var o = JSON.parse(JSON.stringify(p)); ['loaded', 'channels', 'onDemand', 'films', 'shows', 'vodAt', 'error', 'blocked', 'guideError'].forEach(function (k) { delete o[k]; }); return o; }), settings: out };
  }

  var vod = window.PhoneTVVod(kit, { store: function () { return store; }, keep: keep, put: put, get: get, drop: drop, ready: ready, ask: ask, only: only, playlist: playlist, javaHash: javaHash, addresses: addresses, home: home, fold: fold, locked: locked, shut: shut, askPin: askPin,
    lock: function (g, on) { store.locked = store.locked.filter(function (x) { return x !== g; }); store.unlocked = store.unlocked.filter(function (x) { return x !== g; }); (on ? store.locked : store.unlocked).push(g); if (on) opened = false; keep(true); } });

  return {
    vod: vod,
    results: results,
    show: show,
    stop: function () { if (watching) watching.end(); rows = []; timesHead = null; },
    any: function () { return store.playlists.length > 0; },
    exchange: exchange,
    sent: function () { return mineToSend().map(which); },
    forget: function () { store.playlists.slice().forEach(remove); store = shape({}); channels = {}; shows = {}; byKey = {}; readied = null; opened = false; vod.forget(); localStorage.removeItem('phonetv.live'); },
    test: { m3uReader: m3uReader, guideReader: guideReader, inOrder: inOrder, stamp: stamp, ways: ways, addresses: addresses, plain: plain, javaHash: javaHash, channels: channels, store: function () { return store; } }
  };
};
