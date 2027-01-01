// Phone TV on the web. The setup (your add-ons and list) is kept in this browser's storage and
// add-ons are asked straight from here. Nothing goes to a server of ours unless you sign in to
// a Phone TV account, and then your Library, history and add-ons do.
(function () {
  'use strict';
  var CINEMETA = 'https://v3-cinemeta.strem.io';
  var GENRES = ['Action', 'Adventure', 'Animation', 'Comedy', 'Crime', 'Documentary', 'Drama', 'Family', 'Fantasy', 'Horror', 'Mystery', 'Romance', 'Sci-Fi', 'Thriller'];
  var TABS = [['', 'For you'], ['movies', 'Movies'], ['shows', 'Shows'], ['live', 'Live TV'], ['list', 'Library'], ['addons', 'Add-ons'], ['setup', 'Setup']];
  var page = document.getElementById('page'), layer = document.getElementById('layer'), tabs = document.getElementById('tabs');
  var seen = {}; // titles met while browsing, so a page opens with its name and picture at once

  // ---------------------------------------------------------------- the setup

  var setup = null;
  try { setup = JSON.parse(localStorage.getItem('phonetv.setup') || 'null'); } catch (e) { setup = null; }
  var manifests = {}, live = null;
  try { manifests = JSON.parse(localStorage.getItem('phonetv.manifests') || '{}'); } catch (e) { manifests = {}; }

  /** Copies times from one list of removals to another, the later one winning, and drops the oldest past 400. */
  function newer(into, from) {
    Object.keys(from || {}).forEach(function (k) { if (!(into[k] >= from[k])) into[k] = from[k]; });
    Object.keys(into).sort(function (a, b) { return into[b] - into[a]; }).slice(1500).forEach(function (k) { delete into[k]; });
    return into;
  }
  function tidy(s) {
    s.phoneTvSetup = 1;
    if (!Array.isArray(s.addons)) s.addons = [];
    if (!Array.isArray(s.addonsOff)) s.addonsOff = [];
    if (!s.library || typeof s.library !== 'object') s.library = {};
    if (!Array.isArray(s.library.titles)) s.library.titles = [];
    if (!Array.isArray(s.library.watched)) s.library.watched = [];
    if (!s.library.ticks) s.library.ticks = {};
    if (!Array.isArray(s.library.people)) s.library.people = [];
    if (!Array.isArray(s.library.companies)) s.library.companies = [];
    if (!Array.isArray(s.progress)) s.progress = []; // where things were stopped, in the TV app's own form
    if (!s.library.gone || typeof s.library.gone !== 'object') s.library.gone = {}; // what was taken off the lists, and when: see accountTake
    if (!s.progressGone) s.progressGone = {};
    s.progress = s.progress.filter(function (p) { if (p && p.gone) newer(s.progressGone, p.gone); return p && p.id; }); // the app keeps its own in an entry with no id
    return s;
  }
  function keep() {
    localStorage.setItem('phonetv.setup', JSON.stringify(setup));
    accountSoon();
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


  // ---------------------------------------------------------------- the account

  // Optional. Signed in, history, where things were stopped, add-ons and Live TV follow you to the apps
  // and other browsers. Sign-ins to other services are never sent, and neither is how a device is set up.
  var SERVER = 'https://mzyjylpadxopiafkeily.supabase.co';
  var KEY = 'sb_publishable_polYfu9yMcwvOWLw1WEThQ_kgs5dBfZ'; // public by design: the rules on the server decide what anyone may read
  var GOOGLE = '488559443312-dc10b87l6p53bmqajlcmf1545cagslum.apps.googleusercontent.com';
  var NAMES_AT = '@phonetv.zgenmedia.com'; // usernames become addresses under this name; no mail is ever sent to them
  var account = null, accountBusy = false, accountTimer = 0;
  try { account = JSON.parse(localStorage.getItem('phonetv.account') || 'null'); } catch (e) { account = null; }
  localStorage.removeItem('phonetv.account.rest'); // an earlier version kept a part here that is no longer sent

  function accountKeep() {
    if (account) localStorage.setItem('phonetv.account', JSON.stringify(account));
    else { localStorage.removeItem('phonetv.account'); }
  }
  function api(method, path, token, body, prefer) {
    var h = { apikey: KEY };
    if (token) h.Authorization = 'Bearer ' + token;
    if (body != null) h['Content-Type'] = 'application/json';
    if (prefer) h.Prefer = prefer;
    return fetch(SERVER + path, { method: method, headers: h, body: body == null ? undefined : JSON.stringify(body) }).then(function (r) {
      return r.text().then(function (text) {
        var o = null; try { o = text ? JSON.parse(text) : null; } catch (e) { o = null; }
        if (r.ok) return o;
        var err = new Error((o && (o.msg || o.message)) || 'The server answered ' + r.status);
        err.status = r.status; err.code = (o && (o.error_code || o.code)) || '';
        throw err;
      });
    });
  }
  function sessionOf(o, typed) {
    var u = o.user || {}, name = typed || (u.user_metadata && u.user_metadata.username) || u.email || '';
    if (name.slice(-NAMES_AT.length) === NAMES_AT) name = name.slice(0, -NAMES_AT.length);
    return { access: o.access_token, refresh: o.refresh_token, expires: Date.now() + (o.expires_in || 3600) * 1000, id: u.id || '', name: name, rev: '' };
  }
  function accountToken() { // good for the next request, renewed first when it is about to run out
    if (!account) return Promise.reject(new Error('Signed out'));
    if (Date.now() < account.expires - 60000) return Promise.resolve(account.access);
    return api('POST', '/auth/v1/token?grant_type=refresh_token', null, { refresh_token: account.refresh }).then(function (o) {
      var next = sessionOf(o, account.name); next.rev = account.rev; next.logins = account.logins; next.seen = account.seen; next.lists = account.lists; next.shelf = account.shelf; next.synced = account.synced; next.id = next.id || account.id; account = next; accountKeep();
      return account.access;
    }, function (err) {
      if (err.status === 400 || err.status === 401 || err.status === 403) { account = null; accountKeep(); } // ended somewhere else
      throw err;
    });
  }
  function goodName(n) { return /^[a-z0-9][a-z0-9._-]{2,23}$/.test(n.trim().toLowerCase()); }
  function nameSignIn(name, pass, fresh) {
    var mail = name.trim().toLowerCase() + NAMES_AT;
    return fresh
      ? api('POST', '/auth/v1/signup', null, { email: mail, password: pass, data: { username: name.trim() } })
      : api('POST', '/auth/v1/token?grant_type=password', null, { email: mail, password: pass });
  }
  function sayWhy(err) {
    return err.code === 'user_already_exists' ? 'That username is taken. Try another, or sign in if it is yours.'
      : err.code === 'invalid_credentials' ? 'That username and password don\u2019t match an account.'
      : err.status === 429 ? 'Too many tries. Wait a minute and try again.'
      : 'That didn\u2019t work: ' + err.message;
  }

  // What may leave this browser: the same shape the apps use, without anything that could sign in anywhere.
  function picture(u) {
    u = String(u || ''); var low = u.toLowerCase();
    return /^https:\/\//.test(low) && !/username=|password=|token=|key=/.test(low) && !/^[a-z]+:\/\/[^\/]*@/.test(low) ? u : '';
  }
  function cleanList(list, positions) {
    return (list || []).filter(function (o) { return o && !/^(live|plex|file):/.test(o.id || '') && o.source !== 'plex'; }).map(function (o) {
      var c = JSON.parse(JSON.stringify(o));
      ['poster', 'backdrop', 'logo', 'photo'].forEach(function (k) { if (k in c) c[k] = picture(c[k]); });
      if (positions) { c.url = ''; c.headers = {}; }
      return c;
    });
  }
  function travels(gone) { var out = {}; Object.keys(gone || {}).forEach(function (k) { if (!/plex:|live:|file:|local:/.test(k)) out[k] = gone[k]; }); return out; }
  /** Two lists that were the same when last seen as `before`: what either added is in, what either took out is out. */
  function together(mine, theirs, before) {
    return mine.filter(function (x) { return theirs.indexOf(x) >= 0 || before.indexOf(x) < 0; })
      .concat(theirs.filter(function (x) { return mine.indexOf(x) < 0 && before.indexOf(x) < 0; }));
  }
  // What an account holds: the Library, where things were stopped, the add-ons, and Live TV (see live.js).
  // On or off, and looks, stay put.
  var SHELVES = { titles: 't:', people: 'p:', companies: 'c:' };
  function shareable() { return setup.addons.map(baseOf).filter(function (b) { return !/^https?:\/\/(localhost|127\.)/.test(b); }); } // one on this computer is no use to another
  function accountCopy(theirs, tv) {
    var lib = { watched: cleanList(setup.library.watched, false), ticks: travels(setup.library.ticks), gone: travels(setup.library.gone) };
    Object.keys(SHELVES).forEach(function (k) { lib[k] = cleanList(setup.library[k], false); });
    var places = cleanList(setup.progress, true); if (Object.keys(setup.progressGone).length) places.push({ id: '', gone: travels(setup.progressGone) });
    var out = { phoneTvSetup: 1, version: 'web', library: lib, progress: places };
    if (account.logins) out.addons = shareable().map(function (b) { return b + '/manifest.json'; });
    else if (theirs && theirs.addons) out.addons = theirs.addons;
    if (tv) out.iptv = tv;
    return out;
  }
  function accountTake(theirs) { // what was added on either side is on both after this, and so is what was removed
    var lib = theirs.library || {}, gone = newer(setup.library.gone, travels(lib.gone));
    Object.keys(SHELVES).forEach(function (k) { // a version that didn't send these leaves the ones here alone
      var here = setup.library[k], have = {}; here.forEach(function (x) { have[x.id] = 1; });
      (lib[k] || []).forEach(function (x) { if (x && x.id && !have[x.id]) { have[x.id] = 1; here.push(x); } });
      for (var i = here.length - 1; i >= 0; i--) if (gone[SHELVES[k] + here[i].id] >= (here[i].savedAt || 0)) here.splice(i, 1); // in place: a Save button on screen holds on to this list
    });
    (lib.watched || []).forEach(function (w) {
      var mine = setup.library.watched.filter(function (x) { return x.id === w.id && (x.episode || '') === (w.episode || ''); })[0];
      if (!mine) setup.library.watched.push(w);
      else { mine.times = Math.max(mine.times || 1, w.times || 1); if ((w.at || 0) > (mine.at || 0)) { mine.at = w.at; mine.via = w.via; } }
    });
    setup.library.watched = setup.library.watched.filter(function (w) { return !(gone['h:*'] >= (w.at || 0)) && !(gone['h:' + w.id] >= (w.at || 0)) && !(w.episode && gone['k:' + w.id + '|' + w.episode] >= (w.at || 0)); });
    var ticks = newer(setup.library.ticks, travels(lib.ticks));
    Object.keys(ticks).forEach(function (k) { if (gone['k:' + k] >= ticks[k]) delete ticks[k]; });
    (theirs.progress || []).forEach(function (p) { // whichever side stopped later wins
      if (p && p.gone) { newer(setup.progressGone, p.gone); return; }
      var mine = setup.progress.filter(function (x) { return x.id === p.id; })[0];
      if (!mine) setup.progress.push(p); else if ((p.updated || 0) > (mine.updated || 0)) setup.progress[setup.progress.indexOf(mine)] = p;
    });
    setup.progress = setup.progress.filter(function (p) { return !(setup.progressGone[p.id] >= (p.updated || 0)); });
    if (account.logins && Array.isArray(theirs.addons))
      setup.addons = together(setup.addons.map(baseOf), theirs.addons.map(baseOf), account.seen || []).map(function (b) { return b + '/manifest.json'; });
  }
  // Whose list this browser holds. It outlives signing out, so the next person to sign in isn't handed it.
  function listOf() { return localStorage.getItem('phonetv.account.listOf') || ''; }
  function holdsList() { return !!setup && (setup.addons.length + setup.library.watched.length + setup.library.titles.length + setup.library.people.length + setup.library.companies.length + setup.progress.length) > 0 || live.any(); }
  function someoneElses() { return !!account && !!listOf() && listOf() !== account.id && holdsList(); }
  function accountSync() {
    if (!account || accountBusy || someoneElses()) return Promise.resolve(false);
    accountBusy = true; clearTimeout(accountTimer); accountTimer = 0;
    return accountToken().then(function (token) {
      return api('GET', '/rest/v1/setups?select=data,updated_at', token).then(function (rows) {
        var row = rows && rows[0], changed = false, tv = row && row.data && row.data.iptv;
        if (!setup) setup = tidy({});
        if (!account.rev) { setup.library.gone = {}; setup.progressGone = {}; } // removals from before this sign-in aren't this account's
        // For a while saved titles stayed in each browser. What was taken off the list back then was meant for this one only.
        if (!account.shelf) { Object.keys(setup.library.gone).forEach(function (k) { if (!/^h:/.test(k)) delete setup.library.gone[k]; }); account.shelf = true; }
        if (row && row.data && row.data.phoneTvSetup === 1) {
          changed = row.updated_at !== account.rev;
          accountTake(row.data);
          localStorage.setItem('phonetv.setup', JSON.stringify(setup));
        }
        if (account.logins) tv = live.exchange(tv, changed, account.lists || []);
        return api('POST', '/rest/v1/setups?on_conflict=user_id&select=updated_at', token,
          { user_id: account.id, data: accountCopy(row && row.data, tv), updated_at: 'now()' }, 'resolution=merge-duplicates,return=representation').then(function (back) {
          account.rev = back && back[0] ? back[0].updated_at : ''; account.synced = Date.now(); if (account.logins) { account.seen = shareable(); account.lists = live.sent(); } accountKeep(); localStorage.setItem('phonetv.account.listOf', account.id);
          return changed;
        });
      });
    }).then(function (changed) { accountBusy = false; return changed; }, function (err) { accountBusy = false; throw err; });
  }
  // Everything the account can change that a page shows. How far along something is stays out: another device saves that every few seconds.
  function shown() {
    function ids(l) { return l.map(function (x) { return x.id; }); }
    var lib = setup.library;
    return JSON.stringify([setup.addons, ids(lib.titles), ids(lib.people), ids(lib.companies), Object.keys(lib.ticks),
      lib.watched.map(function (w) { return [w.id, w.episode, w.at, w.times]; }),
      setup.progress.slice().sort(function (a, b) { return (b.updated || 0) - (a.updated || 0); }).map(function (p) { return [p.id, p.episodeId]; }), localStorage.getItem('phonetv.live')]);
  }
  // In the background: the page is only drawn again for something new to see, and the viewer stays where they were on it.
  function accountFresh() {
    var was = setup ? shown() : '';
    function stops() { return Array.prototype.slice.call(document.querySelectorAll('a[href],button,input,select,[tabindex]')); }
    accountSync().then(function (changed) {
      if (!changed || was === shown() || document.getElementById('player')) return;
      var at = window.scrollY, on = stops().indexOf(document.activeElement);
      render();
      var now = on < 0 ? null : stops()[on];
      if (now) now.focus({ preventScroll: true });
      window.scrollTo(0, at);
    }, function () { });
  }
  // A change here goes up a little later, so a run of changes is one trip.
  function accountSoon() {
    if (!account || accountBusy || accountTimer) return;
    accountTimer = setTimeout(function () { accountTimer = 0; accountSync().catch(function () { }); }, 20000);
  }
  document.addEventListener('visibilitychange', function () {
    if (document.hidden && account && accountTimer) accountSync().catch(function () { });
    if (!document.hidden && account && Date.now() - (account.synced || 0) > 5 * 60000) accountFresh();
  });
  function signedIn(o, typed) {
    account = sessionOf(o, typed); account.logins = true; accountKeep(); // the form said add-on links go with it
    if (!someoneElses()) return accountSync();
    return new Promise(function (ok, fail) {
      function on(keepIt) {
        if (!keepIt) { setup.library.titles = []; setup.library.people = []; setup.library.companies = []; setup.library.watched = []; setup.library.ticks = {}; setup.library.gone = {}; setup.progress = []; setup.progressGone = {}; setup.addons = []; live.forget(); }
        localStorage.setItem('phonetv.account.listOf', account.id); accountSync().then(ok, fail);
      }
      notice('Whose setup is this?', 'This browser has a Library, add-ons or playlists from another account. They haven\u2019t been added to ' + account.name + '. Using only yours takes them out of this browser.',
        [['Use only mine', function () { on(false); }], ['Put them together', function () { on(true); }]], function () { ok(false); });
    });
  }
  function accountOut() {
    var token = account && account.access;
    account = null; accountKeep();
    if (token) api('POST', '/auth/v1/logout?scope=local', token, {}).catch(function () { });
  }

  // Google's own button. Google confirms who it is and hands back a signed proof; no Google password comes near this page.
  var googleReady = null;
  function googleLoad() {
    if (!googleReady) googleReady = new Promise(function (ok, fail) {
      var sc = document.createElement('script'); sc.src = 'https://accounts.google.com/gsi/client'; sc.async = true;
      sc.onload = ok; sc.onerror = function () { googleReady = null; fail(new Error('Google could not be reached')); };
      document.head.appendChild(sc);
    });
    return googleReady;
  }
  function hex(buf) { return [].map.call(new Uint8Array(buf), function (b) { return ('0' + b.toString(16)).slice(-2); }).join(''); }
  function sha256(text) { return crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)).then(hex); }
  function googleButton(into, done, note) {
    var raw = hex(crypto.getRandomValues(new Uint8Array(16)).buffer);
    Promise.all([googleLoad(), sha256(raw)]).then(function (got) {
      if (!window.google || !document.body.contains(into)) return;
      google.accounts.id.initialize({ client_id: GOOGLE, nonce: got[1], use_fedcm_for_prompt: true, callback: function (res) {
        note.textContent = 'One moment\u2026';
        api('POST', '/auth/v1/token?grant_type=id_token', null, { provider: 'google', id_token: res.credential, nonce: raw })
          .then(done).catch(function (err) { note.textContent = sayWhy(err); });
      } });
      google.accounts.id.renderButton(into, { theme: 'filled_black', size: 'large', shape: 'pill', text: 'continue_with' });
    }).catch(function (err) { note.textContent = err.message + '. A username works without it.'; });
  }

  /** The sign-in form: Google, or a username and a password. `done` gets the new session. */
  function signInForm(done) {
    var box = el('div', 'signin'), g = el('div', 'gbtn'), form = el('form'), name = el('input', 'field'), pass = el('input', 'field'), note = el('div', 'dim');
    name.placeholder = 'Username'; name.autocomplete = 'username'; name.autocapitalize = 'none'; name.spellcheck = false;
    pass.placeholder = 'Password (8 or more)'; pass.type = 'password'; pass.autocomplete = 'current-password';
    // Making an account asks for the password twice: there is no email to reset it by, so a typo would lock them out.
    var again = el('input', 'field'), fresh = false; again.placeholder = 'The same password again'; again.type = 'password'; again.autocomplete = 'new-password'; again.hidden = true;
    function mode(on) {
      fresh = on; again.hidden = !on; again.value = ''; note.textContent = '';
      pass.autocomplete = on ? 'new-password' : 'current-password';
      go1.textContent = on ? 'Create my account' : 'Sign in'; other.textContent = on ? 'I have an account' : 'Create an account';
      (name.value ? pass : name).focus();
    }
    function send() {
      var n = name.value.trim(), p = pass.value;
      if (!goodName(n)) { note.textContent = 'A username is 3 to 24 letters, numbers, dots or dashes.'; return; }
      if (p.length < 8 || p.length > 72) { note.textContent = 'A password needs 8 or more characters.'; return; }
      if (fresh && p !== again.value) { note.textContent = again.value ? 'The two passwords are not the same. Type them again.' : 'Type the password a second time.'; again.value = ''; again.focus(); return; }
      note.textContent = 'One moment\u2026';
      nameSignIn(n, p, fresh).then(function (o) {
        if (!o || !o.refresh_token) throw new Error('no session came back');
        return done(o, n);
      }).catch(function (err) { note.textContent = sayWhy(err); });
    }
    form.addEventListener('submit', function (e) { e.preventDefault(); send(); });
    var acts = el('div', 'actions'), go1 = el('button', 'pill primary', 'Sign in'); go1.type = 'submit';
    acts.appendChild(go1); var other = button('pill', 'Create an account', function () { mode(!fresh); }); acts.appendChild(other);
    form.appendChild(name); form.appendChild(pass); form.appendChild(again); form.appendChild(acts);
    box.appendChild(g); box.appendChild(el('div', 'dim or', 'or with a username'));
    box.appendChild(form);
    box.appendChild(el('div', 'dim', 'A username asks for no email address, so a forgotten password can\u2019t be reset. Keep it somewhere safe.'));
    box.appendChild(note);
    googleButton(g, function (o) { return Promise.resolve(done(o, '')).catch(function (err) { note.textContent = sayWhy(err); }); }, note);
    return box;
  }

  function accountSection(box) {
    box.appendChild(el('h2', null, 'Account'));
    if (!account) {
      box.appendChild(el('div', 'dim', 'Optional. Sign in and your Library (saved titles, actors and studios), watch history, where you stopped, your add-ons and your Live TV playlists (with their logins) follow you to your other devices. Which add-ons are on or off, and how each device looks, stay where they are.'));
      box.appendChild(signInForm(function (o, typed) { return signedIn(o, typed).then(render); }));
    } else {
      var note = el('div', 'dim', 'Signed in as ' + account.name + '. Your Library, history, where you stopped, add-ons and Live TV are kept in step with your other devices.');
      box.appendChild(note);
      var acts = el('div', 'actions');
      acts.appendChild(button('pill primary', 'Sync now', function () {
        account.logins = true;
        note.textContent = 'One moment\u2026';
        accountSync().then(function () { note.textContent = 'Your account is up to date.'; }, function (err) { note.textContent = 'The account couldn\u2019t be reached: ' + err.message; if (!account) render(); });
      }));
      acts.appendChild(button('pill', 'Sign out', function () { accountOut(); render(); }));
      acts.appendChild(button('pill', 'Delete my account', function () {
        notice('Delete your account?', 'This removes your account and the Library, history, add-on links and playlists kept with it, for good. What is in this browser stays as it is.', [['Delete it', function () {
          accountToken().then(function (t) { return api('POST', '/rest/v1/rpc/delete_account', t, {}); }).then(function () { account = null; accountKeep(); render(); },
            function (err) { notice('That didn\u2019t work', err.message); });
        }]]);
      }));
      box.appendChild(acts);
    }
    box.appendChild(el('h2', null, 'Sign a TV in'));
    box.appendChild(el('div', 'dim', 'On the TV open Settings, System, Account and choose Sign in with a phone. Scan its picture, or type its code here.'));
    var form = el('form', 'split'), code = el('input', 'field'); code.placeholder = 'The 8 letters on the TV'; code.maxLength = 9; code.autocapitalize = 'characters';
    var send = el('button', 'pill', 'Next'); send.type = 'submit'; form.appendChild(code); form.appendChild(send);
    form.addEventListener('submit', function (e) { e.preventDefault(); var c = code.value.toUpperCase().replace(/[^A-Z2-9]/g, ''); if (c.length === 8) go('#/link/' + c); });
    box.appendChild(form);
  }

  // "#/link/CODE": a TV is waiting. Signing in here makes a sign-in of its own for the TV and hands it over.
  function linkPage(code) {
    var box = el('div', 'pad'); box.style.display = 'grid'; box.style.gap = '12px'; box.style.maxWidth = '560px';
    code = String(code || '').toUpperCase();
    box.appendChild(el('h2', null, 'Sign your TV in'));
    if (!/^[A-Z2-9]{8}$/.test(code)) { box.appendChild(el('div', 'dim', 'That code doesn\u2019t look right. It is the 8 letters shown on the TV.')); page.appendChild(box); return; }
    box.appendChild(el('div', 'dim', 'The TV showing ' + code.slice(0, 4) + ' ' + code.slice(4) + ' is waiting. Sign in here and it follows on its own. Only do this for a screen that is yours.'));
    var form = signInForm(function (o, typed) {
      return api('POST', '/rest/v1/rpc/link_approve', o.access_token, { p_code: code, p_token: o.refresh_token }).then(function (ok) {
        if (ok !== true) throw new Error('That code has run out. Start again on the TV.');
        box.textContent = '';
        box.appendChild(el('h2', null, 'Your TV is signed in'));
        box.appendChild(el('div', 'dim', 'It will show your library in a moment. You can close this page.'));
        if (!account) box.appendChild(el('div', 'dim', 'To use the account in this browser too, sign in under Setup.'));
        var home = el('a', 'pill', 'Open Phone TV here'); home.href = '#/'; home.style.justifySelf = 'start'; box.appendChild(home);
      });
    });
    box.appendChild(form);
    page.appendChild(box);
  }

  // ---------------------------------------------------------------- small parts

  function el(tag, cls, text) { var n = document.createElement(tag); if (cls) n.className = cls; if (text != null) n.textContent = text; return n; }
  // A text with a line limit gets a More button while words are really left out; it opens them and shuts them again.
  function readAll(words) {
    var more = button('more', 'More', function () { var open = words.classList.toggle('open'); more.textContent = open ? 'Less' : 'More'; });
    more.hidden = true;
    words.after(more);
    function look() { if (!words.isConnected) return; if (!words.classList.contains('open')) more.hidden = words.scrollHeight <= words.clientHeight + 2; }
    if (window.ResizeObserver) new ResizeObserver(look).observe(words);
    new MutationObserver(function () { setTimeout(look, 30); }).observe(words, { childList: true, characterData: true, subtree: true });
    setTimeout(look, 30);
  }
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
  // A poster nobody has (a film announced and never made has none anywhere) is drawn from its title instead.
  // The same colors as Blank.java, picked the same way.
  var BLANKS = [['#43357a', '#171327'], ['#1f566c', '#0d1c25'], ['#6b3347', '#221218'], ['#2f6a4f', '#11231b'], ['#6e5325', '#231a0c'], ['#314a8c', '#101729'], ['#683a6f', '#221324'], ['#535b6e', '#181b22']];
  function blank(cls, title, year) {
    var n = 0, box = el('span', cls + ' blank'), t = String(title || ''), one = t.trim().replace(/^(the|a|an)\s+(?=\S)/i, '');
    for (var i = 0; i < t.length; i++) n = (Math.imul(31, n) + t.charCodeAt(i)) | 0;
    var c = BLANKS[(n >>> 0) % BLANKS.length]; box.style.background = 'linear-gradient(' + c[0] + ',' + c[1] + ')'; box.setAttribute('aria-hidden', 'true');
    var first; try { first = (one.match(/[\p{L}\p{N}]/u) || [''])[0]; } catch (e) { first = one.charAt(0); }
    box.appendChild(el('b', null, first.toUpperCase())); box.appendChild(el('strong', null, t)); if (year) box.appendChild(el('i', null, String(year)));
    return box;
  }
  function card(m, open) {
    var b = button('card', null, open || function () { go('#/title/' + m.type + '/' + encodeURIComponent(m.id)); });
    var img = el('img', 'poster'); img.loading = 'lazy'; img.alt = '';
    // A poster one server doesn't answer with is asked of the next: its second host, then the larger size.
    var tries = [], hub = /^https:\/\/(images|live)\.metahub\.space\/poster\/(small|medium)\/(tt\d+)\/img$/.exec(m.poster || ''), tt = /tt\d{6,10}/.exec(m.id || '');
    if (hub) tries = ['https://' + (hub[1] === 'images' ? 'live' : 'images') + '.metahub.space/poster/' + hub[2] + '/' + hub[3] + '/img', 'https://images.metahub.space/poster/medium/' + hub[3] + '/img'];
    else if (tt) tries = ['https://images.metahub.space/poster/medium/' + tt[0] + '/img', 'https://live.metahub.space/poster/medium/' + tt[0] + '/img'];
    img.onerror = function () { var next = tries.shift(); if (next) img.src = next; else if (img.parentNode) img.replaceWith(blank('poster', m.title, m.year)); };
    if (!m.poster && tries.length) m.poster = tries.shift();
    if (m.poster) img.src = m.poster;
    b.appendChild(m.poster ? img : blank('poster', m.title, m.year)); b.appendChild(el('span', 'name one', m.title));
    return b;
  }
  // Arrows for a mouse on every line that runs past the edge. A finger swipes, so touch screens don't show them (app.css).
  function mouse() { document.documentElement.classList.add('mouse'); }
  if (window.matchMedia && matchMedia('(hover:hover) and (pointer:fine)').matches) mouse();
  else window.addEventListener('pointermove', function seen(e) { if (e.pointerType === 'mouse') { mouse(); window.removeEventListener('pointermove', seen); } });
  var LINES = '.row, .live-side, .pick .chips, .pick .shops';
  function arrows(line) {
    if (line.hasArrows || !line.parentElement) return;
    line.hasArrows = true;
    var at = line.parentElement, ends = [-1, 1].map(function (way) {
      var b = el('button', 'strip-go ' + (way < 0 ? 'back' : 'next')); b.type = 'button'; b.tabIndex = -1;
      b.setAttribute('aria-label', way < 0 ? 'Back' : 'More');
      b.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"><path d="' + (way < 0 ? 'M15 5l-7 7 7 7' : 'M9 5l7 7-7 7') + '"/></svg>';
      b.onclick = function (e) { e.stopPropagation(); line.scrollBy({ left: way * Math.max(160, line.clientWidth * .85), behavior: 'smooth' }); };
      at.appendChild(b); return b;
    });
    at.classList.add('strip-at');
    function place() {
      var far = line.scrollWidth - line.clientWidth, art = line.querySelector('.art, .poster, img'), tall = line.clientHeight;
      var mid = line.offsetTop + (art && art.offsetHeight > 60 && tall > 120 ? art.getBoundingClientRect().top - line.getBoundingClientRect().top + art.offsetHeight / 2 : tall / 2);
      var runs = far > 6 && getComputedStyle(line).overflowX !== 'visible' && getComputedStyle(line).flexDirection !== 'column';
      ends.forEach(function (b, i) {
        b.classList.toggle('on', runs && (i ? line.scrollLeft < far - 4 : line.scrollLeft > 4)); b.classList.toggle('small', tall < 90);
        b.style.top = mid + 'px';
      });
    }
    line.addEventListener('scroll', place, { passive: true });
    if (window.ResizeObserver) new ResizeObserver(place).observe(line); else window.addEventListener('resize', place);
    new MutationObserver(function () { setTimeout(place, 0); }).observe(line, { childList: true });
    line.addEventListener('load', place, true); place();
  }
  if (window.MutationObserver) new MutationObserver(function () { document.querySelectorAll(LINES).forEach(arrows); }).observe(document.body, { childList: true, subtree: true });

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
  /** A card goes back out the way it came in, on the right. It can't be pressed on its way. */
  function leave(card, cls) {
    if (!card || !card.isConnected || matchMedia('(prefers-reduced-motion:reduce)').matches) { if (card) card.remove(); return; }
    var at = card.getBoundingClientRect(), s = card.style, over = document.getElementById('player');
    s.position = 'fixed'; s.left = at.left + 'px'; s.top = at.top + 'px'; s.width = at.width + 'px'; s.margin = 0; s.right = 'auto'; s.zIndex = 60;
    (over || document.body).appendChild(card); card.inert = true; card.classList.add(cls || 'leaving');
    setTimeout(function () { card.remove(); }, 200);
  }
  function shut() { leave(layer.firstChild); layer.textContent = ''; }
  function notice(title, body, buttons, closed) {
    layer.textContent = '';
    var p = el('div', 'panel'); p.appendChild(el('h2', null, title));
    if (typeof body === 'string') p.appendChild(el('div', 'dim', body)); else if (body) p.appendChild(body);
    var acts = el('div', 'actions');
    (buttons || []).forEach(function (b) { acts.appendChild(button('pill', b[0], function () { shut(); if (b[1]) b[1](); })); });
    var close = button('pill primary', 'Close', function () { shut(); if (closed) closed(); });
    acts.appendChild(close); p.appendChild(acts); layer.appendChild(p); close.focus();
  }
  function saved(id) { return setup.library.titles.some(function (t) { return t.id === id; }) || (trakt && traktData.watchlist.some(function (t) { return t.id === id; })); }

  // ---------------------------------------------------------------- pages

  // The first page, for someone who was sent the link and has never heard of Phone TV: what it is and one
  // button to begin. People who already use it (an account, a setup file) have their way in underneath.
  function start() {
    var box = el('div', 'start'), wall = el('div', 'wall'), words = el('div', 'words');
    wall.setAttribute('aria-hidden', 'true');
    Promise.all(['movie', 'series'].map(function (t) { return catalog(CINEMETA, t, 'top').catch(function () { return []; }); })).then(function (two) {
      for (var i = 0; i < 24; i++) two.forEach(function (list) {
        if (!list[i] || !list[i].poster) return;
        var im = el('img'); im.alt = ''; im.onerror = function () { im.remove(); }; im.src = list[i].poster; wall.appendChild(im);
      });
    });
    words.appendChild(el('h1', null, 'Find something to watch'));
    words.appendChild(el('p', 'lead', 'Search any movie or show, see which service has it, and open it there. Netflix, Prime Video, Disney+ and more, all from one screen.'));
    words.appendChild(el('p', 'dim', 'Phone TV is free. Nothing to install and no sign-up needed.'));
    // The same three ways in as the apps: an account, the demo, or on your own.
    var acts = el('div', 'actions'), have = el('div', 'have');
    acts.appendChild(button('pill primary', 'Sign in or register', function () {
      acts.remove(); have.textContent = '';
      have.appendChild(el('div', 'dim', 'Your history, add-ons and Live TV come with you.'));
      have.appendChild(signInForm(function (o, typed) { return signedIn(o, typed).then(function () { keep(); render(); }); }));
      have.appendChild(button('pill', 'Back', render));
    }));
    acts.appendChild(button('pill', 'Try the demo', demo));
    acts.appendChild(button('pill', 'Start without an account', function () { setup = tidy({}); keep(); render(); }));
    words.appendChild(acts);
    var ways = el('div', 'actions');
    ways.appendChild(button('pill', 'Open a setup file', pickFile));
    have.appendChild(ways); words.appendChild(have);
    box.appendChild(wall); box.appendChild(words); page.appendChild(box);
    // A setup file can still be dropped anywhere on the page.
    box.addEventListener('dragover', function (e) { e.preventDefault(); box.classList.add('over'); });
    box.addEventListener('dragleave', function () { box.classList.remove('over'); });
    box.addEventListener('drop', function (e) { e.preventDefault(); box.classList.remove('over'); if (e.dataTransfer.files[0]) readFile(e.dataTransfer.files[0]); });
  }

  // The demo: a sample list to look around with. Watch opens the streaming services, the same as anywhere here.
  function demo() {
    fetch('demo-setup.json').then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); }).then(function (o) {
      setup = tidy(o);
      keep();
      go('#/'); render();
      notice('This is the demo', 'A sample list is in, so have a look around. Phone TV comes with no films or shows of its own, so Watch opens Netflix, Prime Video and the other services you already have. Pick yours under Add-ons. Everything in the demo can be changed or removed.');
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
      if (!p.id || !/^(tt|iptv-)/.test(p.id)) return;
      var done = p.duration > 0 && p.position / p.duration >= 0.9, ep = /^(tt\d+|iptv-[^:]+):(\d+):(\d+)$/.exec(p.episodeId || ''), to, under;
      if (done) {
        if (!ep) return; // a finished film is finished
        var has = seenEpisodes(p.id), n = Number(ep[3]) + 1;
        while (has['S' + ep[2] + ' \u00b7 E' + n]) n++;
        to = ep[1] + ':' + ep[2] + ':' + n;
        under = 'Next: S' + ep[2] + ' \u00b7 E' + n;
      } else {
        to = ep ? p.episodeId : p.id;
        under = (ep ? 'S' + ep[2] + ' \u00b7 E' + ep[3] + '  \u00b7  ' : '') + Math.max(1, Math.round((p.duration - p.position) / 60000)) + ' min left';
      }
      var m = item({ id: p.id, type: p.type, name: p.title, poster: p.poster, background: p.backdrop }, p.type);
      var held = false, fresh = card(m, function () { if (!held) go('#/watch/' + (ep ? 'series' : p.type || 'movie') + '/' + encodeURIComponent(to)); held = false; });
      function off() {
        notice(p.title || 'Continue watching', under, [
          ['Take it off this row', function () { setup.progress = setup.progress.filter(function (x) { return x.id !== p.id; }); var o = {}; o[p.id] = Date.now(); newer(setup.progressGone, o); keep(); fresh.remove(); if (!line.children.length) box.remove(); }],
          ['Open its page', function () { go('#/title/' + (ep ? 'series' : p.type || 'movie') + '/' + encodeURIComponent(p.id)); }]]);
      }
      fresh.addEventListener('contextmenu', function (e) { e.preventDefault(); off(); });
      var press = 0; fresh.addEventListener('touchstart', function () { held = false; press = setTimeout(function () { held = true; off(); }, 600); }, { passive: true });
      ['touchend', 'touchmove', 'touchcancel'].forEach(function (k) { fresh.addEventListener(k, function () { clearTimeout(press); }, { passive: true }); });
      fresh.addEventListener('keydown', function (e) { if (e.key === 'Delete' || e.key === 'm') { e.preventDefault(); off(); } });
      fresh.appendChild(el('span', 'dim one', under));
      if (!done && p.duration > 0) { var bar = el('span', 'bar'), fill = el('span'); fill.style.width = Math.round(100 * p.position / p.duration) + '%'; bar.appendChild(fill); fresh.appendChild(bar); }
      line.appendChild(fresh);
    });
    if (!line.children.length) return;
    box.appendChild(el('h2', 'rowtitle', 'Continue watching')); box.appendChild(line); into.appendChild(box);
  }

  // The banner: a handful of titles that take turns, with dots to say which and arrows to step.
  var heroTurn = 0;
  function banner(into, items) {
    var hero = el('div', 'hero'), back = el('img'), next = el('img', 'next'), w = el('div', 'words'), at = 0, here = location.hash;
    back.alt = ''; next.alt = ''; hero.appendChild(back); hero.appendChild(next); hero.appendChild(w); into.appendChild(hero);
    clearInterval(heroTurn);
    function show(i, moved) {
      at = (i + items.length) % items.length;
      var m = items[at];
      next.onload = function () { next.classList.add('in'); setTimeout(function () { back.src = next.src; next.classList.remove('in'); }, 520); };
      if (back.getAttribute('src')) next.src = m.backdrop; else back.src = m.backdrop;
      var held = moved && w.contains(document.activeElement) ? document.activeElement.dataset.k : '';
      w.textContent = '';
      w.appendChild(el('h1', null, m.title));
      w.appendChild(el('div', 'dim', dots(m.type === 'series' ? 'Show' : 'Movie', m.year, m.genres, m.rating && '\u2605 ' + m.rating)));
      w.appendChild(el('div', 'dim clamp', m.summary));
      var acts = el('div', 'actions');
      if (m.type !== 'series') acts.appendChild(button('pill primary', '\u25B6  Watch', function () { go('#/watch/movie/' + m.id); }));
      acts.appendChild(button('pill' + (m.type === 'series' ? ' primary' : ''), 'Details', function () { go('#/title/' + m.type + '/' + m.id); }));
      w.appendChild(acts);
      if (items.length > 1) {
        var pager = el('div', 'pager'), prev = button('step', '\u2039', function () { show(at - 1, true); }), fwd = button('step', '\u203A', function () { show(at + 1, true); });
        prev.dataset.k = 'prev'; fwd.dataset.k = 'next'; prev.setAttribute('aria-label', 'Previous'); fwd.setAttribute('aria-label', 'Next');
        pager.appendChild(prev);
        items.forEach(function (x, n) { pager.appendChild(el('i', n === at ? 'on' : '')); });
        pager.appendChild(fwd); w.appendChild(pager);
        if (held) { var again = w.querySelector('[data-k="' + held + '"]'); if (again) again.focus(); }
      }
    }
    show(0);
    if (items.length > 1) heroTurn = setInterval(function () {
      if (location.hash !== here || !document.body.contains(hero)) { clearInterval(heroTurn); return; }
      if (!hero.contains(document.activeElement) && !document.hidden) show(at + 1);
    }, 9000);
  }

  function home() {
    var top = el('div'); page.appendChild(top);
    Promise.all([catalog(CINEMETA, 'movie', 'top'), catalog(CINEMETA, 'series', 'top').catch(function () { return []; })]).then(function (got) {
      var mix = [], i;
      for (i = 0; i < 4; i++) { if (got[0][i]) mix.push(got[0][i]); if (got[1][i]) mix.push(got[1][i]); }
      if (mix.length) banner(top, mix.slice(0, 7)); else document.body.classList.remove('lean');
    }).catch(function () { document.body.classList.remove('lean'); });
    peopleRow(page);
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
    var top = el('div'); page.appendChild(top);
    catalog(CINEMETA, type, 'top').then(function (items) { if (items.length) banner(top, items.slice(0, 6)); else document.body.classList.remove('lean'); })
      .catch(function () { document.body.classList.remove('lean'); });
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
    var grid = el('div', 'grid'), own = el('div'); page.appendChild(head); page.appendChild(own); page.appendChild(grid);
    var extra = 'search=' + encodeURIComponent(q), n = 0, left = 4, tv = el('div'); page.insertBefore(tv, own);
    function said() { if (!--left) note.textContent = n ? '' : 'Nothing found. Check the spelling, or try fewer words.'; }
    live.vod.results(q, own).then(function (k) { n += k; }).then(said, said);
    live.results(q, tv).then(function (k) { n += k; }).then(said, said);
    ['movie', 'series'].forEach(function (t) {
      catalog(CINEMETA, t, 'top', extra).then(function (items) { items.forEach(function (m) { grid.appendChild(card(m)); n++; }); })
        .catch(function () { }).then(said);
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
            shut();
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
    var ep = /^(?:tt\d+|iptv-[^:]+):(\d+):(\d+)$/.exec(episodeId || '');
    var w = { id: t.id, type: ep ? 'series' : t.type, title: t.title, year: t.year || '', episode: ep ? 'S' + ep[1] + ' \u00b7 E' + ep[2] : '', via: 'Phone TV web', at: Date.now(), times: 1 };
    setup.library.watched.push(w);
    if (setup.library.watched.length > 500) setup.library.watched.splice(0, setup.library.watched.length - 500);
    keep();
    if (toTrakt !== false) traktSend('/sync/history', [w]).catch(function () { });
    return w;
  }
  /** Notes that something was taken off a list, and when, so it goes from the person's other devices too. */
  function removed(kind, id) { var o = {}; o[kind + ':' + id] = Date.now(); newer(setup.library.gone, o); }
  // ---- episodes ticked by hand. Kept apart from the history: a whole show would push everything else out of it.
  function epLabel(v) { return 'S' + v.season + ' \u00b7 E' + (v.episode || v.number); }
  function seenEpisodes(id) {
    var out = {}, start = id + '|', gone = setup.library.gone;
    Object.keys(setup.library.ticks).forEach(function (k) { if (k.indexOf(start) === 0) out[k.slice(start.length)] = 1; });
    setup.library.watched.concat(trakt ? traktData.history : []).forEach(function (w) { if (w.id === id && w.episode && !(gone['k:' + start + w.episode] >= (w.at || 0))) out[w.episode] = 1; });
    return out;
  }
  function tickEpisodes(id, list, on) {
    var now = Date.now(), sent = [];
    list.forEach(function (v) {
      var l = epLabel(v), k = id + '|' + l; sent.push({ id: id, type: 'series', episode: l, at: on ? now : 0 });
      if (on) {
        setup.library.ticks[k] = now; delete setup.library.gone['k:' + k];
        var p = setup.progress.filter(function (x) { return x.id === id && x.episodeId === v.id; })[0];
        if (p) { p.position = p.duration = 1; p.updated = now; } // left part-way: Continue watching goes on to the next one
      } else {
        delete setup.library.ticks[k]; removed('k', k);
        setup.library.watched = setup.library.watched.filter(function (w) { return w.id !== id || w.episode !== l; });
      }
    });
    keep(); traktSend(on ? '/sync/history' : '/sync/history/remove', sent).catch(function () { });
  }
  function saveTitle(t) {
    setup.library.titles.push(t); keep();
    traktSend('/sync/watchlist', [t]).then(function () { if (trakt) traktData.watchlist.push(t); }, function () { });
  }
  function unsaveTitle(id) {
    var gone = setup.library.titles.filter(function (t) { return t.id === id; }).concat(traktData.watchlist.filter(function (t) { return t.id === id; }));
    setup.library.titles = setup.library.titles.filter(function (t) { return t.id !== id; }); removed('t', id);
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
    part = ['history', 'continue', 'people', 'studios'].indexOf(part) >= 0 ? part : 'saved';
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
    [['saved', 'Saved'], ['people', 'People  \u00b7  ' + setup.library.people.length], ['studios', 'Studios and networks  \u00b7  ' + setup.library.companies.length], ['history', 'History'], ['continue', 'Continue watching']].forEach(function (c) {
      chips.appendChild(button('chip' + (c[0] === part ? ' on' : ''), c[1], function () { go('#/list/' + c[0]); }));
    });
    page.appendChild(chips);
    if (trakt && Date.now() - (traktData.at || 0) > 5 * 60000) traktPull().then(function () { if (/^#\/list/.test(location.hash)) render(); }, function () { });
    if (part === 'saved') {
      var grid = el('div', 'grid'), list = savedList(); page.appendChild(grid);
      list.forEach(function (t) { grid.appendChild(card(item(t, t.type))); });
      if (!list.length) page.insertBefore(el('div', 'pad dim', 'Nothing saved yet. Open a film or show and choose Add to my list.'), grid);
    } else if (part === 'people') {
      var faces = el('div', 'grid people'); page.appendChild(faces);
      byNewest(setup.library.people).forEach(function (p) { faces.appendChild(personCard(p)); });
      findFaces(setup.library.people);
      if (!setup.library.people.length) page.insertBefore(el('div', 'pad dim', 'No one saved yet. Open a film or show, pick a name from its cast, and choose Save.'), faces);
    } else if (part === 'studios') {
      var makers = el('div', 'grid makers'); page.appendChild(makers);
      byNewest(setup.library.companies).forEach(function (c) { makers.appendChild(companyCard(c)); });
      if (!setup.library.companies.length) page.insertBefore(el('div', 'pad dim', 'No studios or networks saved yet. They come over in a setup file from Phone TV on a TV or phone.'), makers);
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
    var cover = el('img', 'cover'), below = el('div', 'pad under'), more = el('div', 'more-kind');
    cover.alt = ''; cover.hidden = true; cover.onload = function () { cover.hidden = false; }; cover.onerror = noCover;
    function noCover() { var t = seen[id] || known; if (!t.title) return; var old = wrap.querySelector('.cover.blank'); if (old) old.remove(); cover.hidden = true; cover.after(blank('cover', t.title, t.year)); }
    if (known.poster) cover.src = known.poster;
    art.alt = ''; if (known.backdrop) art.src = known.backdrop;
    var name = el('h1', null, known.title), meta = el('div', 'dim', dots(known.year, known.genres)), acts = el('div', 'actions');
    var summary = el('div', null, known.summary), cast = el('div', 'dim'), eps = el('div');
    // The streaming service that has it comes first. The other ways to watch are one press further.
    var ways = button('pill primary', '\u25B6  Watch', function () { go('#/watch/' + type + '/' + encodeURIComponent(id)); }), here = location.hash;
    acts.appendChild(ways);
    whereIs(type, id).then(function (has) {
      var first = watchApps().filter(function (s) { return has[s.name]; })[0];
      if (!first || location.hash !== here) return;
      acts.insertBefore(serviceLink('pill primary', first, has[first.name], (seen[id] || known).title, '\u25B6  Watch on ' + first.name), ways);
      ways.textContent = 'More ways to watch'; ways.classList.remove('primary');
    });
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
    (live.vod.ours(id) ? live.vod.meta(id) : getJson(CINEMETA + '/meta/' + type + '/' + encodeURIComponent(id) + '.json')).then(function (o) {
      var d = o.meta || {}, m = item(d, type);
      name.textContent = m.title; if (m.backdrop) art.src = m.backdrop;
      summary.textContent = m.summary;
      meta.textContent = dots(m.year, d.runtime, m.genres, m.rating && 'IMDb ' + m.rating);
      if (d.cast && d.cast.length) {
        cast.textContent = ''; cast.className = 'cast';
        d.cast.slice(0, 8).forEach(function (who) { cast.appendChild(button('chip', who, function () { findPerson(who); })); });
      }
      if (m.poster && !cover.getAttribute('src')) cover.src = m.poster; else if (!m.poster) noCover();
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
    var open = null, whole = button('pill', '', null), head = el('div', 'eps-head');
    function aired(s) { return videos.filter(function (v) { return v.season === s && !(v.released && Date.parse(v.released) > Date.now()); }); }
    function wholeSays() {
      var has = seenEpisodes(showId), all = aired(open), done = all.length > 0 && all.every(function (v) { return has[epLabel(v)]; });
      whole.textContent = 'Mark ' + (open ? 'season ' + open : 'specials') + (done ? ' not watched' : ' watched');
      whole.onclick = function () { tickEpisodes(showId, all, !done); fill(); };
    }
    var list = el('div');
    function fill() {
      var has = seenEpisodes(showId); list.textContent = ''; wholeSays();
      videos.filter(function (v) { return v.season === open; }).sort(function (a, b) { return (a.episode || a.number || 0) - (b.episode || b.number || 0); }).forEach(function (v) {
        var n = v.episode || v.number, row = el('div', 'ep-row'), b = button('line', null, function () { go('#/watch/series/' + encodeURIComponent(v.id)); }), tick = button('tick', '', function () {
          tickEpisodes(showId, [v], !has[epLabel(v)]); has = seenEpisodes(showId); mark(); wholeSays();
        });
        function mark() { var on = !!has[epLabel(v)]; tick.textContent = on ? '\u2713' : ''; tick.classList.toggle('on', on); tick.setAttribute('aria-pressed', on); tick.title = on ? 'Watched. Press to take the mark off' : 'Mark watched'; tick.setAttribute('aria-label', (on ? 'Watched: ' : 'Mark watched: ') + 'episode ' + n); }
        b.appendChild(el('div', null, n + '. ' + (v.name || v.title || 'Episode ' + n)));
        if (v.overview || v.description) b.appendChild(el('div', 'dim one', v.overview || v.description));
        mark(); row.appendChild(b); row.appendChild(tick); list.appendChild(row);
      });
    }
    var seasons = [], chips = el('div', 'chips'); chips.style.padding = '10px 0';
    videos.forEach(function (v) { if (seasons.indexOf(v.season) < 0) seasons.push(v.season); });
    seasons.sort(function (a, b) { return (a || 999) - (b || 999); });
    seasons.forEach(function (s) {
      var c = button('chip', s ? 'Season ' + s : 'Specials', function () {
        Array.prototype.forEach.call(chips.children, function (x) { x.classList.remove('on'); });
        c.classList.add('on'); open = s; fill();
      });
      chips.appendChild(c);
    });
    head.appendChild(el('h2', null, 'Episodes')); head.appendChild(whole); into.appendChild(head); into.appendChild(chips); into.appendChild(list);
    if (chips.firstChild) chips.firstChild.click();
  }

  /** The ways to watch, asked of every add-on that offers streams, listed as each one answers. */
  // ---- saved people and studios: who they are comes from Wikidata and Wikipedia, as in the TV app
  function findPerson(name) { // a cast name from the catalog, matched to the person with the most film credits under that name
    var safe = name.replace(/["\\]/g, '');
    sparql('SELECT ?p (COUNT(?f) AS ?n) WHERE { VALUES ?name { "' + safe + '"@en "' + safe + '"@mul } ?p rdfs:label ?name; wdt:P31 wd:Q5. ?f wdt:P161 ?p. } GROUP BY ?p ORDER BY DESC(?n) LIMIT 1').then(function (rows) {
      var q = rows.length ? val(rows[0], 'p').replace(/^.*\//, '') : '';
      if (q) go('#/person/' + q + '/' + encodeURIComponent(name)); else notice(name, 'The catalog has no page for this name yet.');
    }).catch(function () { notice(name, 'The catalog didn\u2019t answer. Try again in a moment.'); });
  }
  function byNewest(list) { return list.slice().sort(function (a, b) { return (b.savedAt || 0) - (a.savedAt || 0); }); }
  function sparql(q) {
    return fetch('https://query.wikidata.org/sparql?format=json&query=' + encodeURIComponent(q), { headers: { Accept: 'application/sparql-results+json' } })
      .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); }).then(function (o) { return o.results.bindings; });
  }
  function val(row, k) { return row[k] ? row[k].value : ''; }
  // Puts a picture over the letter or name in `holder` once it is in. It sits on the page from the start, unseen:
  // a browser only fetches a lazy picture that is on the page. A busy picture server gets two more tries.
  function pictureIn(holder, src, alt) {
    var im = el('img', 'wait'), tries = 0;
    im.alt = ''; im.loading = 'lazy';
    im.onload = function () { im.alt = alt || ''; while (holder.firstChild !== im) holder.removeChild(holder.firstChild); im.className = ''; };
    im.onerror = function () {
      if (++tries > 2) { im.remove(); return; }
      setTimeout(function () { if (document.body.contains(im)) { im.removeAttribute('src'); im.src = src; } }, tries * 2500 + Math.random() * 1500);
    };
    holder.appendChild(im); im.src = src;
  }
  // Saved people with no picture yet are looked up together, once a visit, and what is found is kept.
  var facesAsked = {};
  function findFaces(people) {
    var bare = people.filter(function (p) { return !p.photo && /^Q\d+$/.test(p.id) && !facesAsked[p.id]; }).slice(0, 60);
    if (!bare.length) return;
    bare.forEach(function (p) { facesAsked[p.id] = 1; });
    sparql('SELECT ?p (SAMPLE(?i) AS ?img) WHERE { VALUES ?p { ' + bare.map(function (p) { return 'wd:' + p.id; }).join(' ') + ' } ?p wdt:P18 ?i } GROUP BY ?p').then(function (rows) {
      rows.forEach(function (r) {
        var id = val(r, 'p').split('/').pop(), who = setup && setup.library.people.filter(function (p) { return p.id === id; })[0];
        if (!who || who.photo) return;
        who.photo = val(r, 'img').replace(/^http:/, 'https:') + '?width=330';
        [].forEach.call(document.querySelectorAll('.who-card[data-id="' + id + '"] .photo'), function (ph) { pictureIn(ph, who.photo); });
      });
      if (rows.length && setup) keep();
    }).catch(function () { });
  }
  function personCard(p) {
    var b = button('who-card', null, function () { go('#/person/' + encodeURIComponent(p.id) + '/' + encodeURIComponent(p.name)); });
    var ph = el('span', 'photo', p.name.trim().charAt(0));
    b.dataset.id = p.id; if (p.photo) pictureIn(ph, p.photo);
    b.appendChild(ph); b.appendChild(el('span', 'name', p.name));
    return b;
  }
  function companyCard(c) {
    var b = button('maker-card', null, function () { go('#/company/' + encodeURIComponent(c.id) + '/' + encodeURIComponent(c.name)); });
    var box = el('span', 'logo', c.name);
    if (c.logo) pictureIn(box, c.logo, c.name);
    b.appendChild(box); b.appendChild(el('span', 'name one', c.name)); b.appendChild(el('span', 'dim one', c.kind === 'network' ? 'Network' : 'Studio'));
    return b;
  }
  function peopleRow(into) {
    var people = byNewest(setup.library.people), makers = byNewest(setup.library.companies);
    if (!people.length && !makers.length) return;
    var box = el('section'), line = el('div', 'row faces');
    box.appendChild(el('h2', 'rowtitle', 'Saved actors and studios')); box.appendChild(line); into.appendChild(box);
    people.slice(0, 20).forEach(function (p) { line.appendChild(personCard(p)); });
    findFaces(people);
    makers.slice(0, 12).forEach(function (c) { line.appendChild(companyCard(c)); });
  }
  function works(rows) { // one card per catalog id, with the year when it is known
    var out = [], have = {};
    rows.forEach(function (r) {
      var id = val(r, 'imdb'); if (!/^tt\d+$/.test(id) || have[id]) return; have[id] = 1;
      out.push(item({ id: id, name: val(r, 'title') || 'Title not known', releaseInfo: (val(r, 'date') || '').slice(0, 4) }, val(r, 'show') === 'true' ? 'series' : 'movie'));
    });
    return out;
  }
  function saveToggle(list, entry, into) {
    function has() { return list.some(function (x) { return x.id === entry.id; }); }
    var b = button('pill', '', function () {
      if (has()) { var i; for (i = list.length - 1; i >= 0; i--) if (list[i].id === entry.id) list.splice(i, 1); removed(list === setup.library.people ? 'p' : 'c', entry.id); } else { entry.savedAt = Date.now(); list.push(entry); }
      keep(); label();
    });
    function label() { b.textContent = has() ? '\u2713  Saved' : 'Save'; b.classList.toggle('primary', has()); }
    label(); into.appendChild(b);
  }
  function shareLink(kind, id, name, into) {
    into.appendChild(button('pill', 'Share', function () {
      var link = 'https://zgenmedia.com/tv/?t=' + kind + '&id=' + encodeURIComponent(id) + '&n=' + encodeURIComponent(name);
      if (navigator.share) navigator.share({ title: name, url: link }).catch(function () { });
      else if (navigator.clipboard) navigator.clipboard.writeText(link).then(function () { notice('Link copied', link); }, function () { notice('Share this link', link); });
      else notice('Share this link', link);
    }));
  }
  function person(id, name) {
    if (!/^Q\d+$/.test(id)) { page.appendChild(el('div', 'pad dim', 'That person isn\u2019t known here.')); return; }
    var kept = setup.library.people.filter(function (p) { return p.id === id; })[0] || { id: id, name: name || '', photo: '' };
    var head = el('div', 'profile pad'), ph = el('span', 'photo big', (kept.name || '?').trim().charAt(0)), words = el('div', 'facts');
    function picture(src) { var im = el('img'); im.alt = ''; im.onload = function () { ph.textContent = ''; ph.appendChild(im); }; im.src = src; }
    if (kept.photo) picture(kept.photo);
    var h = el('h1', null, kept.name), born = el('div', 'dim'), bio = el('div', 'bio'), acts = el('div', 'actions');
    saveToggle(setup.library.people, kept, acts); shareLink('person', id, kept.name, acts);
    [h, born, bio, acts].forEach(function (n) { words.appendChild(n); }); readAll(bio);
    head.appendChild(ph); head.appendChild(words); page.appendChild(head);
    var here = location.hash;
    sparql('SELECT ?born ?died ?place ?country ?img ?name ?wiki WHERE { BIND(wd:' + id + ' AS ?p) OPTIONAL { ?p wdt:P569 ?born } OPTIONAL { ?p wdt:P570 ?died } '
      + 'OPTIONAL { ?p wdt:P18 ?img } OPTIONAL { ?p rdfs:label ?name. FILTER(LANG(?name) = "en") } '
      + 'OPTIONAL { ?p wdt:P19 ?pl. ?pl rdfs:label ?place. FILTER(LANG(?place) = "en") OPTIONAL { ?pl wdt:P17 ?c. ?c rdfs:label ?country. FILTER(LANG(?country) = "en") } } '
      + 'OPTIONAL { ?article schema:about ?p; schema:isPartOf <https://en.wikipedia.org/>; schema:name ?wiki } } LIMIT 1').then(function (rows) {
      if (location.hash !== here || !rows.length) return;
      var r = rows[0], b = val(r, 'born'), d = val(r, 'died');
      if (!kept.name && val(r, 'name')) { kept.name = val(r, 'name'); h.textContent = kept.name; }
      if (!kept.photo && val(r, 'img')) { kept.photo = val(r, 'img').replace(/^http:/, 'https:') + '?width=330'; picture(kept.photo); if (setup.library.people.indexOf(kept) >= 0) keep(); }
      if (b) {
        var bd = new Date(b), end = d ? new Date(d) : new Date(), age = end.getUTCFullYear() - bd.getUTCFullYear() - (end.getUTCMonth() < bd.getUTCMonth() || (end.getUTCMonth() === bd.getUTCMonth() && end.getUTCDate() < bd.getUTCDate()) ? 1 : 0);
        var day = bd.toLocaleDateString(undefined, { year: 'numeric', month: 'long', day: 'numeric', timeZone: 'UTC' });
        born.textContent = dots('Born ' + day + (d ? '' : ' (age ' + age + ')'), d ? 'Died ' + new Date(d).getUTCFullYear() + ', aged ' + age : '', [val(r, 'place'), val(r, 'country')].filter(Boolean).join(', '));
      }
      if (val(r, 'wiki')) fetch('https://en.wikipedia.org/api/rest_v1/page/summary/' + encodeURIComponent(val(r, 'wiki').replace(/ /g, '_'))).then(function (x) { return x.ok ? x.json() : {}; })
        .then(function (o) { if (location.hash === here && o.extract) bio.textContent = o.extract; }).catch(function () { });
    }).catch(function () { });
    var title = el('h2', 'rowtitle', 'Filmography'), grid = el('div', 'grid'), wait = el('div', 'pad dim', 'Looking up what they have been in\u2026');
    page.appendChild(title); page.appendChild(wait); page.appendChild(grid);
    sparql('SELECT ?imdb (SAMPLE(?en) AS ?title) (MIN(?d) AS ?date) (SAMPLE(?isShow) AS ?show) WHERE { '
      + '{ ?f wdt:P161 wd:' + id + ' } UNION { wd:' + id + ' (p:P166|p:P1411) ?award. ?award pq:P1686 ?f } '
      + '?f wdt:P345 ?imdb. OPTIONAL { ?f rdfs:label ?l1. FILTER(LANG(?l1) = "en") } OPTIONAL { ?f rdfs:label ?l2. FILTER(LANG(?l2) = "mul") } OPTIONAL { ?f wdt:P1476 ?l3 } BIND(COALESCE(?l1, ?l2, ?l3) AS ?en) FILTER NOT EXISTS { ?f wdt:P31 wd:Q21191270 } '
      + 'OPTIONAL { ?f wdt:P577 ?d } OPTIONAL { ?f wdt:P580 ?d } BIND(EXISTS { ?f wdt:P31/wdt:P279* wd:Q5398426 } AS ?isShow) } GROUP BY ?imdb ORDER BY DESC(?date) LIMIT 300').then(function (rows) {
      if (location.hash !== here) return;
      var list = works(rows); wait.remove();
      title.textContent = 'Filmography  \u00b7  ' + list.length;
      list.forEach(function (m) { var c = card(m); if (m.year) c.appendChild(el('span', 'dim year', m.year)); grid.appendChild(c); });
      if (!list.length) page.appendChild(el('div', 'pad dim', 'Nothing listed for them yet.'));
    }).catch(function () { wait.textContent = 'The catalog didn\u2019t answer. Try again in a moment.'; });
  }
  function company(id, name) {
    if (!/^Q\d+$/.test(id)) { page.appendChild(el('div', 'pad dim', 'That studio isn\u2019t known here.')); return; }
    var kept = setup.library.companies.filter(function (c) { return c.id === id; })[0] || { id: id, name: name || '', kind: 'studio', logo: '' };
    var head = el('div', 'profile pad'), box = el('span', 'logo big', kept.name), words = el('div', 'facts'), acts = el('div', 'actions');
    if (kept.logo) { var im = el('img'); im.alt = kept.name; im.onload = function () { box.textContent = ''; box.appendChild(im); }; im.src = kept.logo; }
    words.appendChild(el('h1', null, kept.name)); words.appendChild(el('div', 'dim', kept.kind === 'network' ? 'Network' : 'Studio'));
    saveToggle(setup.library.companies, kept, acts); shareLink('company', id, kept.name, acts); words.appendChild(acts);
    head.appendChild(box); head.appendChild(words); page.appendChild(head);
    var title = el('h2', 'rowtitle', 'What they made'), grid = el('div', 'grid'), wait = el('div', 'pad dim', 'Looking up what they made\u2026'), here = location.hash;
    page.appendChild(title); page.appendChild(wait); page.appendChild(grid);
    sparql('SELECT ?imdb (SAMPLE(?t) AS ?title) (MIN(?d) AS ?date) (MAX(?links) AS ?fame) (SAMPLE(?aired) AS ?show) WHERE { '
      + '?f wdt:P272|wdt:P449 wd:' + id + '; wdt:P345 ?imdb; wikibase:sitelinks ?links. FILTER(STRSTARTS(?imdb, "tt")) '
      + 'OPTIONAL { ?f rdfs:label ?l1. FILTER(LANG(?l1) = "en") } OPTIONAL { ?f rdfs:label ?l2. FILTER(LANG(?l2) = "mul") } OPTIONAL { ?f wdt:P1476 ?l3 } BIND(COALESCE(?l1, ?l2, ?l3) AS ?t) OPTIONAL { ?f wdt:P577|wdt:P580 ?d } '
      + 'BIND(EXISTS { ?f wdt:P449 [] } AS ?aired) } GROUP BY ?imdb ORDER BY DESC(?fame) LIMIT 200').then(function (rows) {
      if (location.hash !== here) return;
      var list = works(rows); wait.remove();
      title.textContent = 'What they made  \u00b7  ' + list.length;
      list.forEach(function (m) { grid.appendChild(card(m)); });
      if (!list.length) page.appendChild(el('div', 'pad dim', 'Nothing listed for them yet.'));
    }).catch(function () { wait.textContent = 'The catalog didn\u2019t answer. Try again in a moment.'; });
  }

  // ---- the streaming services, there from the start. Each one opens the service itself, in its own app
  // where the device has it (phones and tablets hand the link over) and on its website everywhere else.
  // prop: Wikidata's properties for a film's and a show's number there. page: that number's page. find: a search for a name.
  var WATCH_AT = [
    { name: 'Netflix', home: 'https://www.netflix.com/browse', app: 'com.netflix.mediaclient', prop: ['P1874', 'P1874'], page: ['https://www.netflix.com/title/', 'https://www.netflix.com/title/'], find: 'https://www.netflix.com/search?q=' },
    { name: 'Prime Video', home: 'https://www.primevideo.com/', app: 'com.amazon.avod.thirdpartyclient', find: 'https://www.primevideo.com/search?phrase=' }, // its page numbers only work in one country
    { name: 'Disney+', home: 'https://www.disneyplus.com/', app: 'com.disney.disneyplus', prop: ['P7595', 'P7596'], page: ['https://www.disneyplus.com/movies/-/', 'https://www.disneyplus.com/series/-/'] },
    { name: 'HBO Max', home: 'https://play.hbomax.com/', app: 'com.wbd.stream' },
    { name: 'Hulu', home: 'https://www.hulu.com/', app: 'com.hulu.plus', prop: ['P6466', 'P6467'], page: ['https://www.hulu.com/movie/', 'https://www.hulu.com/series/'] },
    { name: 'Paramount+', home: 'https://www.paramountplus.com/search/', app: 'com.cbs.app' },
    { name: 'Peacock', home: 'https://www.peacocktv.com/', app: 'com.peacocktv.peacockandroid' },
    { name: 'Tubi', home: 'https://tubitv.com/', app: 'com.tubitv', find: 'https://tubitv.com/search/' },
    { name: 'Apple TV', home: 'https://tv.apple.com/', app: 'com.apple.atve.androidtv.appletv', prop: ['P9586', 'P9751'], page: ['https://tv.apple.com/movie/', 'https://tv.apple.com/show/'], find: 'https://tv.apple.com/search?term=' }
  ];
  function watchApps() { var off = setup.watchOff || []; return WATCH_AT.filter(function (s) { return off.indexOf(s.name) < 0; }); }
  /** The title's own page on each service that is known to have one, by the service's name. Empty when the lookup can't be had. */
  var whereKnown = {};
  function whereIs(type, id) {
    var tt = id.split(':')[0], n = type === 'series' ? 1 : 0;
    if (!/^tt\d+$/.test(tt)) return Promise.resolve({});
    if (whereKnown[tt]) return whereKnown[tt];
    var props = WATCH_AT.filter(function (s) { return s.prop; }).map(function (s) { return 'wdt:' + s.prop[n]; }).join(' ');
    var asked = sparql('SELECT ?p ?v WHERE { ?t wdt:P345 "' + tt + '". VALUES ?p { ' + props + ' } ?t ?p ?v } LIMIT 40').then(function (rows) {
      var out = {};
      rows.forEach(function (r) {
        var p = val(r, 'p').split('/').pop(), v = val(r, 'v');
        WATCH_AT.forEach(function (s) { if (s.prop && s.prop[n] === p && !out[s.name] && /^[\w.-]+$/.test(v)) out[s.name] = s.page[n] + v; });
      });
      return out;
    }).catch(function () { delete whereKnown[tt]; return {}; });
    // A slow answer doesn't hold the buttons back: they search for the name instead.
    whereKnown[tt] = Promise.race([asked, new Promise(function (ok) { setTimeout(function () { if (whereKnown[tt]) whereKnown[tt] = asked; ok({}); }, 5000); })]);
    return whereKnown[tt];
  }
  function serviceLink(cls, s, link, name, text) {
    var a = el('a', cls, text), to = link || (s.find && name ? s.find + encodeURIComponent(name) : s.home);
    if (/Android/i.test(navigator.userAgent)) a.href = 'intent://' + to.replace(/^https:\/\//, '') + '#Intent;scheme=https;package=' + s.app + ';S.browser_fallback_url=' + encodeURIComponent(to) + ';end';
    else { a.href = to; a.target = '_blank'; }
    a.rel = 'noopener noreferrer';
    // No page and no search to link to: the name is copied, ready to paste into the service's own search.
    if (!link && !s.find && name) a.addEventListener('click', function () { if (navigator.clipboard) navigator.clipboard.writeText(name).catch(function () { }); });
    return a;
  }
  function services(into, type, id, name) {
    var on = watchApps(), here = location.hash;
    if (!on.length) { into.appendChild(el('div', 'dim', 'Every streaming service is turned off. Turn on the ones you have under Add-ons.')); return; }
    into.appendChild(el('div', 'dim', 'Looking up where it is\u2026'));
    whereIs(type, id).then(function (has) {
      if (location.hash !== here) return;
      into.textContent = '';
      on.slice().sort(function (a, b) { return (has[b.name] ? 1 : 0) - (has[a.name] ? 1 : 0); }).forEach(function (s) {
        var a = serviceLink('shop' + (has[s.name] ? ' has' : ''), s, has[s.name], name, null), w = el('span', 'w');
        a.appendChild(face(s.name, ''));
        w.appendChild(el('b', null, s.name));
        w.appendChild(el('span', 'dim', has[s.name] ? 'Opens this title' : s.find ? 'Searches for it' : 'Copies the name'));
        a.appendChild(w); a.appendChild(el('span', 'go', '\u2197')); into.appendChild(a);
      });
    });
  }

  // What an add-on wrote about a source, read for the few things a viewer chooses by.
  function facts(s) {
    var all = (String(s.name || '') + ' ' + String(s.title || s.description || '') + ' ' + ((s.behaviorHints || {}).filename || '')).toLowerCase();
    var q = /\b(2160p|4k|uhd)\b/.test(all) ? '4K' : /\b1080[pi]?\b/.test(all) ? '1080' : /\b720p?\b/.test(all) ? '720' : /\b(480p?|dvd|sd)\b/.test(all) ? 'SD' : '';
    var tags = [];
    if (/\b(dv|dovi)\b|dolby\s?vision/.test(all)) tags.push(['Dolby Vision', 'dv']);
    if (/hdr/.test(all)) tags.push(['HDR', 'hdr']);
    if (/atmos/.test(all)) tags.push(['Atmos', 'atmos']); else if (/\b[57][. ]1\b/.test(all)) tags.push([/\b7[. ]1\b/.test(all) ? '7.1 sound' : '5.1 sound', '']);
    var size = /(\d+(?:[.,]\d+)?)\s*(gb|gib|mb|mib)\b/.exec(all);
    if (size) tags.push([size[1].replace(',', '.') + ' ' + (size[2][0] === 'g' ? 'GB' : 'MB'), '']);
    return { quality: q, tags: tags };
  }
  // Some add-ons list a button of their own among the sources ("Sync debrid account library now"). It plays nothing, so it isn't shown.
  function chore(s) {
    return /\bsync\b.{0,40}\bdebrid\b.{0,40}\blibrary\b/i.test([s.name, s.title, s.description].join(' ').replace(/\s+/g, ' '));
  }
  function face(name, logo) { // an add-on's picture in a circle; its first letter untill the picture is in
    var f = el('span', 'face', name ? name.trim().charAt(0).toUpperCase() : '\u2261'), n = 0, i;
    for (i = 0; i < (name || '').length; i++) n = (n * 31 + name.charCodeAt(i)) % 8;
    f.className += ' hue' + n;
    if (/^https?:\/\//.test(logo || '')) pictureIn(f, logo);
    return f;
  }

  // Where to play it. The title's art fills the screen with its logo in the open, and everything there is to
  // choose from sits in one frosted panel: beside the logo on a wide screen, under it on a tall one.
  function watch(type, id) {
    var parts = id.split(':'), ep = parts.length === 3, here = location.hash, m = seen[parts[0]] || {}, name = m.title || '';
    var wrap = el('div', 'pick'), bg = el('div', 'bg'), who = el('div', 'billing'), sheet = el('div', 'sheet');
    var mark = el('h1'), sub = el('div', 'sub'), plot = el('p', 'plot'), chips = el('div', 'chips who'), list = el('div', 'groups');
    who.appendChild(mark); who.appendChild(sub); who.appendChild(plot); readAll(plot);
    sheet.appendChild(chips); sheet.appendChild(list);
    wrap.appendChild(bg); wrap.appendChild(who); wrap.appendChild(sheet); page.appendChild(wrap);

    // The art, largest first. A title with none gets its poster, out of focus.
    var arts = [];
    if (/^tt/.test(parts[0])) arts.push(['https://images.metahub.space/background/big/' + parts[0] + '/img', '']);
    if (m.backdrop) arts.push([m.backdrop, '']);
    if (m.poster) arts.push([m.poster, 'soft']);
    (function next() {
      var a = arts.shift(); if (!a) return;
      var im = el('img', a[1]); im.alt = ''; im.onload = function () { im.classList.add('in'); }; im.onerror = function () { im.remove(); next(); };
      im.src = a[0]; bg.appendChild(im);
    })();

    function heading() {
      if (mark.querySelector('img.in')) return;
      mark.textContent = name || 'Ways to watch';
      if (!/^tt/.test(parts[0])) return;
      var lg = el('img'); lg.alt = name; lg.onload = function () { mark.textContent = ''; lg.className = 'in'; mark.appendChild(lg); };
      lg.src = 'https://images.metahub.space/logo/medium/' + parts[0] + '/img';
    }
    function describe(video) {
      sub.textContent = '';
      if (ep) sub.appendChild(el('b', null, 'Season ' + parts[1] + ', episode ' + parts[2]));
      if (video && (video.name || video.title)) sub.appendChild(el('span', 'eptitle', video.name || video.title));
      if (!ep) sub.appendChild(el('span', null, dots(m.year, m.genres, m.rating && 'IMDb ' + m.rating)));
      plot.textContent = (video && (video.overview || video.description)) || (ep ? '' : m.summary) || '';
      var p = setup.progress.filter(function (x) { return x.id === parts[0] && (x.episodeId || '') === (ep ? id : ''); })[0];
      if (p && p.position > 60000 && p.duration > 0 && p.position / p.duration < 0.9) {
        var t = Math.round(p.position / 1000), h = Math.floor(t / 3600), two = function (n) { return ('0' + n).slice(-2); };
        sub.appendChild(el('span', 'resume', 'You stopped at ' + (h ? h + ':' + two(Math.floor(t % 3600 / 60)) : Math.floor(t / 60)) + ':' + two(t % 60)));
      }
    }
    heading(); describe(null);

    // ---- the panel: a chip and a group for the services, and one of each for every add-on that is asked
    var only = null, total = 0, pending = 0;
    function narrow(key) {
      only = key;
      [].forEach.call(chips.children, function (c) { var on = (c.dataset.key || null) === only; c.classList.toggle('on', on); c.setAttribute('aria-pressed', on); });
      [].forEach.call(list.children, function (g) { g.hidden = !!only && g.dataset.key !== only; });
      strip(); list.scrollTop = 0;
    }
    // Next to add-ons the services are one row to swipe, so the sources under it are in view. Alone, or picked, they get the room.
    function strip() { list.classList.toggle('mixed', !only && list.children.length > 1); }
    function chipFor(key, label, logo) {
      var c = button('chip who', null, function () { narrow(key); }), n = el('b', 'n wait', '\u2026');
      if (key) { c.dataset.key = key; c.appendChild(face(label, logo)); }
      c.appendChild(el('span', 'one', label)); c.appendChild(n); chips.appendChild(c);
      return { el: c, n: n };
    }
    function groupFor(key, label, logo) {
      var g = el('section', 'group'), head = el('h2'), body = el('div', 'srcs');
      g.dataset.key = key; g.hidden = !!only && only !== key;
      head.appendChild(face(label, logo)); head.appendChild(el('span', 'one', label)); g.appendChild(head); g.appendChild(body); list.appendChild(g); strip();
      for (var k = 0; k < 3; k++) { var bone = el('div', 'bone'); bone.appendChild(el('i')); bone.appendChild(el('span')); body.appendChild(bone); }
      return { el: g, body: body };
    }
    var all = chipFor(null, 'All', ''); all.el.classList.add('on');
    function tally() { all.n.className = 'n' + (pending ? ' wait' : ''); all.n.textContent = pending && !total ? '\u2026' : total; }

    var shopChip = chipFor('shops', 'Streaming services', ''), shopGroup = groupFor('shops', 'Streaming services', '');
    shopGroup.body.className = 'shops';
    function shops() {
      shopGroup.body.textContent = '';
      services(shopGroup.body, type, parts[0], name);
      var n = watchApps().length; total += n; shopChip.n.className = 'n' + (n ? '' : ' none'); shopChip.n.textContent = n || 'Off'; tally();
    }

    // The name, the year and this episode's own title, from the catalog.
    if (/^tt/.test(parts[0]) && (ep || !name)) getJson(CINEMETA + '/meta/' + type + '/' + parts[0] + '.json').then(function (o) {
      if (location.hash !== here) return;
      var meta = o.meta || {}, had = name; if (meta.name) { m = item(meta, type); name = m.title; }
      heading(); describe((meta.videos || []).filter(function (v) { return v.id === id || (v.season === +parts[1] && (v.episode || v.number) === +parts[2]); })[0]);
      if (!had) shops();
    }).catch(function () { if (location.hash === here && !name) shops(); });
    if (name || !/^tt/.test(parts[0])) shops();

    addonsOn().forEach(function (base) {
      var chip = null, group = null, key = base;
      pending++;
      manifest(base).then(function (man) {
        if (location.hash !== here || !serves(man, 'stream', type, id)) return [];
        chip = chipFor(key, man.name, man.logo); group = groupFor(key, man.name, man.logo); tally();
        return getJson(base + '/stream/' + type + '/' + encodeURIComponent(id) + '.json').then(function (o) {
          return (o.streams || []).filter(function (s) { return !chore(s); }).map(function (s) { s.addon = man.name; s.logo = man.logo; return s; });
        });
      }).catch(function () { return []; }).then(function (streams) {
        if (location.hash !== here) return;
        pending--; total += streams.length;
        if (chip) {
          chip.n.className = 'n' + (streams.length ? '' : ' none'); chip.n.textContent = streams.length || 'Nothing'; chip.el.disabled = !streams.length;
          if (!streams.length) { group.el.remove(); strip(); if (only === key) narrow(null); }
          else { group.body.textContent = ''; streams.forEach(function (s, i) { group.body.appendChild(source(s, i, name)); }); }
        }
        tally();
      });
    });
    // The viewer's own playlists are asked too. A title opened from the provider's list shows the provider's copy straight away.
    if (live.vod.any()) {
      pending++;
      var ownChip = chipFor('iptv', 'IPTV', ''), ownGroup = groupFor('iptv', 'IPTV', '');
      live.vod.streams(type, id, name ? [name, m.year] : null).catch(function () { return []; }).then(function (streams) {
        if (location.hash !== here) return;
        pending--; total += streams.length;
        ownChip.n.className = 'n' + (streams.length ? '' : ' none'); ownChip.n.textContent = streams.length || 'Nothing'; ownChip.el.disabled = !streams.length;
        if (!streams.length) { ownGroup.el.remove(); strip(); if (only === 'iptv') narrow(null); }
        else { ownGroup.body.textContent = ''; streams.forEach(function (s, i) { ownGroup.body.appendChild(source(s, i, name)); }); if (live.vod.chose(id) && !only) narrow('iptv'); }
        tally();
      });
    }
    tally();
  }
  // One source: its picture quality, what the add-on calls it, and what it comes with.
  function source(s, i, title) {
    var direct = /^https?:\/\//.test(s.url || ''), out = !direct && (s.externalUrl || s.ytId), f = facts(s);
    var b = button('src' + (direct || out ? '' : ' off'), null, function () { play(s, title); });
    b.style.animationDelay = Math.min(i, 10) * 35 + 'ms';
    b.appendChild(el('span', 'q q' + (f.quality || 'x'), f.quality || '\u25B6'));
    var words = el('span', 'w'), rows = String(s.title || s.description || '').split('\n').filter(function (r) { return r.trim(); }), label = String(s.name || s.addon).replace(/\s*\n\s*/g, ' ');
    words.appendChild(el('span', 'name', label));
    if (rows.length) words.appendChild(el('span', 'say dim', rows.join('\n')));
    var why = direct ? '' : s.infoHash ? 'Torrent, can\u2019t play in a browser' : s.ytId ? 'Opens in YouTube' : s.externalUrl ? 'Opens a web page' : '';
    if (f.tags.length || why) { var tags = el('span', 'tags'); f.tags.forEach(function (t) { tags.appendChild(el('i', t[1], t[0])); }); if (why) tags.appendChild(el('i', '', why)); words.appendChild(tags); }
    b.appendChild(words);
    b.appendChild(el('span', 'go', direct ? '\u25B6' : out ? '\u2197' : ''));
    return b;
  }

  // VLC on a computer answers to no web link, so a page can't start it. It does own .xspf playlists: one of those opens it.
  function vlcFile(url, name) {
    function safe(t) { return String(t).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;'); }
    var a = el('a');
    a.href = URL.createObjectURL(new Blob(['<?xml version="1.0" encoding="UTF-8"?>\n<playlist version="1" xmlns="http://xspf.org/ns/0/"><trackList><track><location>' + safe(url)
      + '</location><title>' + safe(name || 'Phone TV') + '</title></track></trackList></playlist>\n'], { type: 'application/xspf+xml' }));
    a.download = 'phone-tv.xspf'; document.body.appendChild(a); a.click(); a.remove();
    notice('One more click', 'A browser isn\u2019t allowed to start VLC by itself, so a small file called phone-tv.xspf was saved. Open it from your browser\u2019s downloads and VLC plays it. If another program opens instead: copy the link, then in VLC choose Media, Open Network Stream (File, Open Network on a Mac) and paste it.', [
      ['Copy the link', function () { if (navigator.clipboard) navigator.clipboard.writeText(url); }]]);
  }

  /** The ways to open an address in a player outside of the browser, as buttons for a notice. */
  function handOver(url, name) {
    var phone = /Android/i.test(navigator.userAgent), apple = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
    return [
      ['Open in VLC', function () {
        var bare = url.replace(/#.*$/, '');
        if (phone) location.href = 'intent://' + bare.replace(/^https?:\/\//, '') + '#Intent;scheme=' + bare.split(':')[0] + ';action=android.intent.action.VIEW;package=org.videolan.vlc;type=video/*;S.title=' + encodeURIComponent(name || 'Phone TV') + ';end';
        else if (apple) location.href = 'vlc-x-callback://x-callback-url/stream?url=' + encodeURIComponent(bare);
        else vlcFile(bare, name);
      }],
      ['Download a playlist file', function () { var a = el('a'); a.href = URL.createObjectURL(new Blob(['#EXTM3U\n#EXTINF:-1,' + (name || 'Phone TV') + '\n' + url + '\n'], { type: 'audio/x-mpegurl' })); a.download = 'phone-tv.m3u'; document.body.appendChild(a); a.click(); a.remove(); }],
      ['Copy the link', function () { if (navigator.clipboard) navigator.clipboard.writeText(url); }]];
  }

  var filmLoading = null;
  /** The player for files a browser can't open by itself: about 600 KB, fetched the first time one is met. */
  function filmPlayer() {
    if (window.PhoneTVFilm) return Promise.resolve(window.PhoneTVFilm);
    return filmLoading || (filmLoading = new Promise(function (ok, no) {
      var sc = el('script'); sc.type = 'module'; sc.src = 'film.js';
      sc.onload = function () { if (window.PhoneTVFilm) ok(window.PhoneTVFilm); else no(new Error('not here')); };
      sc.onerror = function () { filmLoading = null; no(new Error('not fetched')); };
      document.head.appendChild(sc);
    }));
  }

  var shutFilm = null; // closes the film that is playing, while there is one
  function play(s, name) {
    if (s.ytId && !s.url) { window.open('https://www.youtube.com/watch?v=' + encodeURIComponent(s.ytId), '_blank', 'noopener'); return; }
    if (!/^https?:\/\//.test(s.url || '')) {
      if (s.externalUrl) { window.open(s.externalUrl, '_blank', 'noopener'); return; }
      notice('This one needs the app', 'It\u2019s a torrent source, and a browser can\u2019t play those. Phone TV on a TV, phone or computer can. Add-ons set up with a download service (Real-Debrid, TorBox, Premiumize) give direct links, which do play here.');
      return;
    }
    var url = s.url, box = el('div'), video = el('video'), top = el('div', 'top'), hls = null, film = null, tried = false, closed = false, note = el('div', 'film-note');
    box.id = 'player'; note.hidden = true; note.setAttribute('role', 'status'); video.controls = true; video.autoplay = true; video.playsInline = true;
    function close() { closed = true; if (hls) hls.destroy(); if (film) film.close(); video.pause(); video.removeAttribute('src'); video.load(); box.remove(); document.removeEventListener('keydown', keys, true); shutFilm = null; }
    shutFilm = close;
    function keys(e) { if (e.key === 'Escape' && !layer.firstChild) { e.stopPropagation(); close(); } }
    function elsewhere(why) {
      notice('Play it in another player', (typeof why === 'string' && why ? why : 'Browsers can\u2019t play every kind of film file (HEVC and DTS sound are common ones).') + ' Or open it in a player on this device instead. The playlist file opens in VLC or any player with a double click.', handOver(url, name));
    }
    top.appendChild(button('pill', 'Back', close)); top.appendChild(el('div', 'one', name)); 
    var other = button('pill', 'Another player', elsewhere); other.style.marginLeft = 'auto'; top.appendChild(other);
    box.appendChild(video); box.appendChild(top); box.appendChild(note); document.body.appendChild(box);
    document.addEventListener('keydown', keys, true);
    // Paused, everything over the picture goes after three seconds; a key, a touch or the mouse brings it back.
    var clearing = 0;
    function back() { clearTimeout(clearing); if (box.classList.contains('clear')) { box.classList.remove('clear'); video.controls = true; } if (video.paused && video.currentTime > 0 && !video.ended) clearing = setTimeout(clear, 3000); }
    function clear() { if (closed || !video.paused || layer.firstChild || video.seeking) { if (!closed && video.paused) back(); return; } box.classList.add('clear'); video.controls = false; if (box.contains(document.activeElement)) video.focus(); }
    video.addEventListener('pause', back); video.addEventListener('play', back);
    video.tabIndex = -1;
    ['pointermove', 'pointerdown', 'touchstart'].forEach(function (k) { box.addEventListener(k, function (e) { if (k !== 'pointermove' || e.movementX || e.movementY) back(); }, { passive: true }); });
    // With the browser's own controls away, their keys are too: these are the ones that count.
    box.addEventListener('keydown', function (e) {
      if (box.classList.contains('clear') && (e.key === ' ' || e.key === 'Enter')) { e.preventDefault(); back(); video.play().catch(function () { }); } else back();
    }, true);
    var failed = false;
    function say(words, ms) { note.textContent = words; note.hidden = !words; if (ms) setTimeout(function () { if (note.textContent === words) note.hidden = true; }, ms); }
    // The same file at other addresses, for a provider whose plain (http) one a web page may not open. Each gets its turn before giving up.
    var others = (s.others || []).slice(), waiting = 0;
    function another() {
      clearTimeout(waiting); if (closed || tried || !others.length) return false;
      video.src = others.shift(); video.play().catch(function () { }); patience(); return true;
    }
    function patience() { clearTimeout(waiting); if (others.length) waiting = setTimeout(function () { if (video.readyState < 1) another(); }, 12000); }
    video.addEventListener('loadedmetadata', function () { clearTimeout(waiting); others = []; });
    function fail(why) {
      if (failed || closed) return; failed = true; close();
      elsewhere(s.others && location.protocol === 'https:' && /^http:/i.test(url) ? 'Your provider sends this over a plain (http) address, and browsers only let a web page play secure ones. A player like VLC has no such rule, and so does Phone TV on a phone, TV or computer.' : why);
    }
    // What the browser can't open by itself (MKV on most of them), or plays without its Dolby sound, goes through film.js.
    function ourWay(forSound) {
      if (tried || closed || hls) { if (!forSound) fail(); return; }
      tried = true; say(forSound ? 'Getting the sound ready\u2026' : 'Getting this file ready for the browser\u2026');
      var at = video.currentTime;
      filmPlayer().then(function (player) { return closed ? null : player.open((s.others || [])[0] || url, video, at, forSound); }).then(function (got) {
        if (!got) return;
        if (closed) { got.close(); return; }
        film = got; say(''); video.play().catch(function () { });
        if (film.sounds().length > 1) top.insertBefore(button('pill', 'Sound', function () {
          notice('Sound', 'Which one to listen to.', film.sounds().map(function (x, i) { return [(x.on ? '\u2713  ' : '') + x.name, function () { film.sound(i); }]; }));
        }), other);
      }, function (e) {
        var why = e && e.kind;
        if (forSound) { say(why === 'silent' ? '' : 'No sound? This file\u2019s sound is in a format this browser doesn\u2019t have' + (why === 'blocked' ? ', and its server doesn\u2019t let a web page turn it into one' : '') + '. Another source, or Another player above, will have it.', 12000); return; }
        fail(why === 'blocked' ? 'Its server only gives the file to a player, not to a web page.' : why === 'picture' ? 'Its picture is ' + (/hevc|h265/i.test(e.message) ? 'HEVC, which' : 'in a format that') + ' this browser can\u2019t show on this device. A 1080p H.264 source will play here.'
          : why === 'sound' ? 'Its sound is DTS or TrueHD, which no browser can play. A source with Dolby or AAC sound will play here.' : '');
      });
    }
    video.addEventListener('filmbroken', function () { fail(); });
    video.addEventListener('error', function () { if (tried) fail(); else if (!another()) ourWay(false); });
    video.addEventListener('timeupdate', function hear() {
      if (tried || video.currentTime < 1) return;
      if (video.played.length && video.played.end(video.played.length - 1) - video.played.start(video.played.length - 1) < 2) return;
      video.removeEventListener('timeupdate', hear);
      if (video.webkitAudioDecodedByteCount === 0 || video.mozHasAudio === false) ourWay(true);
    });
    if (/\.m3u8(\?|$)/i.test(url) && window.Hls && window.Hls.isSupported() && !video.canPlayType('application/vnd.apple.mpegurl')) {
      hls = new window.Hls(); hls.on(window.Hls.Events.ERROR, function (e, d) { if (d.fatal) fail(); }); hls.loadSource(url); hls.attachMedia(video);
    } else { video.src = others.length ? others.shift() : url; patience(); }
    var mark = function () { if (video.currentTime > 120 && seen[idOf()]) { video.removeEventListener('timeupdate', mark); lastWatch = watchedNow(seen[idOf()], isEp ? whole : '', false); } };
    // In this browser's history after two minutes; on to Trakt once it is nearly through, the same rule the TV app uses.
    var lastWatch = null, sentUp = false;
    video.addEventListener('timeupdate', function () {
      if (sentUp || !lastWatch || !isFinite(video.duration) || video.duration <= 0 || video.currentTime / video.duration < 0.9) return;
      sentUp = true; traktSend('/sync/history', [lastWatch]).catch(function () { });
    });
    function idOf() { return decodeURIComponent((location.hash.split('/')[3] || '')).split(':')[0]; }
    // Where it stopped, kept the way the TV app keeps it: picked up here, and carried in a setup file.
    var whole = decodeURIComponent(location.hash.split('/')[3] || ''), isEp = /^(tt\d+|iptv-[^:]+):\d+:\d+$/.test(whole), lastKept = 0;
    function mine() { return setup.progress.filter(function (x) { return x.id === idOf(); })[0]; }
    video.addEventListener('loadedmetadata', function () {
      var p = mine();
      if (p && (p.episodeId || '') === (isEp ? whole : '') && p.duration > 0 && p.position / p.duration < 0.9 && p.position > 60000) video.currentTime = p.position / 1000;
    });
    video.addEventListener('timeupdate', function () {
      if (!/^(tt|iptv-)/.test(idOf()) || video.currentTime < 60 || Date.now() - lastKept < 10000 || !isFinite(video.duration)) return;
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
      if (!setup.addons.length) list.appendChild(el('div', 'dim', 'None added. Phone TV can also use add-ons you bring yourself, by their link.'));
    }
    box.appendChild(el('h2', null, 'Add-ons')); 
    box.appendChild(el('div', 'dim', 'These come ready. Watch opens the service itself, in its app where this device has it, with your own subscription. Turn off the ones you don\u2019t have.'));
    var ready = el('div'); ready.style.margin = '12px 0 24px'; box.appendChild(ready);
    WATCH_AT.forEach(function (s) {
      var line = el('div', 'line ready'), words = el('div'), b = button('pill', '', function () {
        var off = setup.watchOff || [], at = off.indexOf(s.name); if (at < 0) off.push(s.name); else off.splice(at, 1);
        setup.watchOff = off; keep(); label();
      });
      function label() { var off = (setup.watchOff || []).indexOf(s.name) >= 0; words.textContent = s.name + (off ? '  (off)' : ''); b.textContent = off ? 'Turn on' : 'Turn off'; }
      label(); line.appendChild(words); line.appendChild(b); ready.appendChild(line);
    });
    box.appendChild(el('h2', null, 'Your own'));
    form.style.margin = '12px 0 8px'; box.appendChild(form); note.style.marginBottom = '12px'; box.appendChild(note); box.appendChild(list);
    page.appendChild(box); fill();
  }

  // ---- colors: this browser's own, like every device's look
  var PICKS = [['Classic', '#3d8bff'], ['Ember', '#ffb547'], ['Crimson', '#ff6b70'], ['Ocean', '#3e8bff'], ['Violet', '#8e6bff'], ['Emerald', '#2fbf71'], ['Rose', '#f2619c']], look = {};
  try { look = JSON.parse(localStorage.getItem('phonetv.look')) || {}; } catch (e) { look = {}; }
  function paint() {
    var r = document.documentElement.style; r.setProperty('--ring', (PICKS[look.color] || PICKS[0])[1]); r.setProperty('--bg', look.black ? '#000' : '#0b0d12');
    var tint = document.querySelector('meta[name=theme-color]'); if (tint) tint.content = look.black ? '#000000' : '#0b0d12';
  }
  paint();
  function lookSection(box) {
    var acts = el('div', 'actions'), at = look.color || 0;
    function set(k, v) { look[k] = v; try { localStorage.setItem('phonetv.look', JSON.stringify(look)); } catch (e) { /* kept until the tab closes */ } paint(); render(); }
    box.appendChild(el('h2', null, 'Look')); box.appendChild(el('div', 'dim', 'The color around what is picked, and how dark the background is. Each device keeps its own.'));
    PICKS.forEach(function (p, i) { var b = button(i === at ? 'pill primary' : 'pill', p[0], function () { set('color', i); }); b.setAttribute('aria-pressed', i === at); acts.appendChild(b); });
    acts.appendChild(button('pill', 'Pure black: ' + (look.black ? 'on' : 'off'), function () { set('black', !look.black); })); box.appendChild(acts);
  }
  function setupPage() {
    var box = el('div', 'pad'); box.style.display = 'grid'; box.style.gap = '12px'; box.style.maxWidth = '760px';
    box.appendChild(el('h2', null, 'Your setup'));
    box.appendChild(el('div', 'dim', setup.addons.length + ' add-ons and ' + setup.library.titles.length + ' saved titles are kept in this browser. Save a setup file to keep a copy (in Google Drive, iCloud, a USB stick, anywhere you like) or to open it in Phone TV on a TV: Settings, Restore setup from a file.'));
    var acts = el('div', 'actions');
    acts.appendChild(button('pill primary', 'Save a setup file', saveFile));
    acts.appendChild(button('pill', 'Open a setup file', pickFile));
    acts.appendChild(button('pill', 'Forget this browser\u2019s setup', function () {
      notice('Forget everything here?', 'Your add-ons and list are removed from this browser, and it is signed out of your Phone TV account. A setup file you saved stays where you put it.', [['Forget it', function () { localStorage.removeItem('phonetv.setup'); localStorage.removeItem('phonetv.manifests'); accountOut(); live.forget(); localStorage.removeItem('phonetv.account.listOf'); setup = null; manifests = {}; go('#/'); render(); }]]);
    }));
    box.appendChild(acts);
    accountSection(box);
    lookSection(box);
    box.appendChild(el('h2', null, 'What the web version does'));
    box.appendChild(el('div', 'dim', 'It browses, searches, keeps your library (saved titles, history and where you stopped, shared through Trakt if you sign in), and opens a title in Netflix, Prime Video, Disney+ and the other services you have. Add-ons you bring yourself work too: it plays sources that are direct links: MP4, WebM and HLS, and most MKV files and Dolby sound too, right in the page. What a browser can\u2019t do (DTS, TrueHD, and HEVC on some devices) goes to a player on your device. Live TV plays your own playlists, as far as a browser can. Torrents and service sign-ins are in the apps for Android, Windows and Mac, and Plex is in the Android app.'));
    var get = el('a', 'pill', 'Get the apps'); get.href = '../'; get.style.justifySelf = 'start'; box.appendChild(get);
    page.appendChild(box);
  }

  // ---------------------------------------------------------------- getting around

  function render() {
    var parts = location.hash.replace(/^#\/?/, '').split('/'), at = parts[0] || '';
    live.stop(); page.textContent = ''; layer.textContent = ''; window.scrollTo(0, 0);
    var old = document.getElementById('player'); if (old) old.remove();
    // Sent a link to a film, a show or a person: that is what opens, not the first page. Nothing is kept untill they save something.
    if (!setup && /^(title|watch|person|company|search|movies|shows|live)$/.test(at)) setup = tidy({});
    document.getElementById('bar').hidden = !setup;
    if (!setup && at === 'link') { linkPage(parts[1]); return; }
    if (!setup) { start(); return; }
    tabs.textContent = '';
    var under = at === 'person' || at === 'company' ? 'list' : at === 'link' ? 'setup' : at;
    TABS.forEach(function (t) { var a = el('a', 'tab' + (t[0] === under ? ' on' : ''), t[1]); a.href = '#/' + t[0]; tabs.appendChild(a); });
    document.body.classList.toggle('lean', at === '' || at === 'movies' || at === 'shows' || at === 'title' || at === 'watch');
    document.body.classList.toggle('picking', at === 'watch');
    if (at === 'movies') browse('movie');
    else if (at === 'shows') browse('series');
    else if (at === 'list') myList(parts[1]);
    else if (at === 'live') live.show(parts[1]);
    else if (at === 'addons') addonsPage();
    else if (at === 'setup') setupPage();
    else if (at === 'link') linkPage(parts[1]);
    else if (at === 'search') results(decodeURIComponent(parts.slice(1).join('/')));
    else if (at === 'title') title(parts[1], decodeURIComponent(parts[2] || ''));
    else if (at === 'person') person(decodeURIComponent(parts[1] || ''), decodeURIComponent(parts[2] || ''));
    else if (at === 'company') company(decodeURIComponent(parts[1] || ''), decodeURIComponent(parts[2] || ''));
    else if (at === 'watch') watch(parts[1], decodeURIComponent(parts[2] || ''));
    else home();
  }
  window.addEventListener('hashchange', render);
  // Lean back: the arrow keys walk the page the way a TV remote does, to whatever is nearest in that direction.
  function canTake(n) { return !n.disabled && !n.hidden && n.offsetParent !== null && n.getClientRects().length; }
  document.addEventListener('keydown', function (e) {
    var k = e.key, dir = k === 'ArrowLeft' ? [-1, 0] : k === 'ArrowRight' ? [1, 0] : k === 'ArrowUp' ? [0, -1] : k === 'ArrowDown' ? [0, 1] : null;
    if (!dir || e.altKey || e.ctrlKey || e.metaKey || (document.getElementById('player') && !layer.firstChild)) return;
    var from = document.activeElement, typing = from && (from.tagName === 'INPUT' || from.tagName === 'TEXTAREA' || from.tagName === 'SELECT');
    if (typing && (dir[0] || from.tagName !== 'INPUT')) return;
    var scope = layer.firstChild ? layer : document;
    var all = [].filter.call(scope.querySelectorAll('a[href], button, input:not([type=hidden]), select, textarea'), canTake);
    if (!all.length) return;
    if (!from || from === document.body || !scope.contains(from)) { e.preventDefault(); (page.querySelector('.hero button, .card, button') || all[0]).focus(); return; }
    var a = from.getBoundingClientRect(), ax = a.left + a.width / 2, ay = a.top + a.height / 2, best = null, score = Infinity;
    all.forEach(function (n) {
      if (n === from) return;
      var b = n.getBoundingClientRect(), bx = b.left + b.width / 2, by = b.top + b.height / 2, dx = bx - ax, dy = by - ay;
      var along = dx * dir[0] + dy * dir[1], across = Math.abs(dx * dir[1]) + Math.abs(dy * dir[0]);
      if (along < 4) return;
      // Sideways stays in its own row; up and down take the row above or below, nearest across.
      if (dir[0] && (b.bottom < a.top + 4 || b.top > a.bottom - 4)) return;
      var s = along + across * (dir[0] ? 4 : 0.6);
      if (s < score) { score = s; best = n; }
    });
    if (!best) return;
    e.preventDefault();
    best.focus({ preventScroll: true });
    best.scrollIntoView({ block: 'center', inline: 'center', behavior: 'smooth' });
  });
  document.getElementById('searchForm').addEventListener('submit', function (e) {
    e.preventDefault(); var q = document.getElementById('search').value.trim(); if (q) go('#/search/' + encodeURIComponent(q));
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
  live = window.PhoneTVLive({
    el: el, button: button, notice: notice, page: page, go: go, render: render, handOver: handOver,
    card: card, item: item, meta: function (type, id) { return getJson(CINEMETA + '/meta/' + type + '/' + encodeURIComponent(id) + '.json'); },
    search: function (type, q) { return catalog(CINEMETA, type, 'top', 'search=' + encodeURIComponent(q)); },
    watched: function (id, type, title, ep) { return watchedNow({ id: id, type: type, title: title }, ep ? id + ':' + ep[0] + ':' + ep[1] : ''); },
    changed: accountSoon, signedIn: function () { return !!account; },
    noticeOpen: function () { return !!layer.firstChild; }, closeNotice: shut, leave: leave,
    closePlayer: function () { if (shutFilm) shutFilm(); }
  });
  if (setup) tidy(setup);
  render();
  if (account && setup) accountFresh();
})();
