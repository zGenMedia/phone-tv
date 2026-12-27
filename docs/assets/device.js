// Which device this page is open on, and the one line that helps on it. Every page asks here, so they all say the same.
(function () {
  'use strict';
  var ua = navigator.userAgent, plat = navigator.platform || '';
  var home = 'https://zgenmedia.github.io/phone-tv/', apk = home + 'downloads/PhoneTV.apk';
  var ios = /iPhone|iPad|iPod/.test(ua) || (plat === 'MacIntel' && navigator.maxTouchPoints > 1);
  // Fire TVs name their model (AFT...). Their browser can also ask for desktop pages and then only says Silk on Linux, with no touch screen.
  var fire = /\bAFT[A-Z0-9]+\b/.test(ua) || (/Silk\//.test(ua) && !/Mobile|\bKF[A-Z]+\b/.test(ua) && !navigator.maxTouchPoints);
  // These run Android and can install the app. Samsung, LG, Roku and others can't, whatever they call themselves.
  var closed = /Tizen|Web0S|webOS|SMART-TV|NetCast|Roku|VIDAA|HbbTV|PlayStation|Xbox/i.test(ua) && !/Android/i.test(ua);
  var android = /Android/i.test(ua);
  var tv = !fire && !closed && android && (/Android TV|Google ?TV|BRAVIA|SHIELD|Chromecast|\bTV\b|ADT-|MiTV|MIBOX|AQUOS/i.test(ua) || (!/Mobile/.test(ua) && !navigator.maxTouchPoints && window.matchMedia && !matchMedia('(any-pointer:coarse)').matches));
  var tablet = android && !/Mobile/.test(ua);
  var kind = fire ? 'fire' : closed ? 'smarttv' : ios ? 'ios' : tv ? 'tv' : android ? 'android' : /Windows/i.test(ua) ? 'windows' : /Macintosh|Mac OS X/i.test(ua) ? 'mac' : /CrOS|Linux/i.test(ua) ? 'other' : '';
  // "row" is the kind the download cards and the device list know: a Fire TV is a TV there.
  window.PhoneTVDevice = { kind: kind, row: kind === 'fire' ? 'tv' : kind === 'smarttv' || kind === 'other' ? '' : kind, tv: fire || tv || closed, tablet: tablet };
  // Certain it's a TV, not a guess: the device or its system says so by name.
  var sureTv = closed || /\bAFT[A-Z0-9]+\b|Android TV|Google ?TV|BRAVIA|SHIELD|Chromecast|MiTV|MIBOX|AQUOS/i.test(ua);

  var say = {
    fire: ['You\u2019re on a Fire TV', 'First let this browser install it: Settings, My Fire TV, Developer options, Install unknown apps, and turn on this browser. No Developer options? In My Fire TV choose About and press the middle button on the device\u2019s name seven times. Then download and open the file.', 'Download for this Fire TV', apk],
    tv: ['You\u2019re on an Android TV', 'Download it, open the file, and allow installs from this browser when the TV asks (Settings, Apps, Security & restrictions, Unknown sources).', 'Download for this TV', apk],
    smarttv: ['This TV can\u2019t install Android apps', 'Samsung, LG and Roku TVs have their own systems. Plug in a Fire TV, Google TV or Shield, or open Phone TV here in the browser.', 'Open Phone TV here', home + 'app/'],
    ios: ['You\u2019re on an iPhone or iPad', 'Phone TV runs in Safari today. Nothing to install.', 'Open the web version', home + 'app/'],
    android: [tablet ? 'You\u2019re on an Android tablet' : 'You\u2019re on an Android phone', 'Download it, open the file, and allow Install unknown apps for this browser when Android asks.', tablet ? 'Download for this tablet' : 'Download for this phone', apk],
    windows: ['You\u2019re on a Windows PC', 'There is a Windows app with its own player. No emulator needed.', 'Get it for Windows', home + 'download.html#c-windows'],
    mac: ['You\u2019re on a Mac', 'There is a Mac app for Apple chip and Intel Macs. No emulator needed.', 'Get it for Mac', home + 'download.html#c-mac'],
    other: ['Nothing to install on this computer', 'Phone TV runs in this browser.', 'Open the web version', home + 'app/']
  }[kind];
  window.PhoneTVDevice.say = say || null;

  function strip() {
    var at = document.querySelector('[data-device-strip]'); if (!at || !say) return;
    var words = document.createElement('div'), b = document.createElement('b'), p = document.createElement('span'), a = document.createElement('a');
    b.textContent = say[0]; p.textContent = say[1]; a.textContent = say[2]; a.href = say[3]; a.className = 'btn btn-gold btn-primary';
    if (say[3] === apk) a.setAttribute('download', '');
    words.appendChild(b); words.appendChild(p); at.appendChild(words); at.appendChild(a);
    at.className = 'device-strip'; at.hidden = false;
    if (window.PhoneTVDevice.tv) document.documentElement.classList.add('on-tv');
  }
  // Paying on a TV means typing with a remote, so a TV shows a code for a phone. Everything else follows the link.
  if (sureTv) document.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('a[href*="ko-fi.com"]'); if (!a || a.hasAttribute('data-go')) return;
    e.preventDefault();
    var back = document.createElement('div'), box = document.createElement('div'), img = new Image(), t = document.createElement('b'), p = document.createElement('p'), row = document.createElement('div'), shut = document.createElement('button'), go = document.createElement('a');
    back.style.cssText = 'position:fixed;inset:0;z-index:999;display:grid;place-items:center;background:rgba(4,5,14,.86)';
    box.style.cssText = 'text-align:center;color:#fff;font:18px/1.5 Manrope,system-ui,sans-serif;padding:20px';
    img.src = home + 'assets/support-qr.svg'; img.alt = 'QR code for ko-fi.com/zgenmedia'; img.style.cssText = 'width:min(300px,48vh);height:auto;border-radius:16px;display:block;margin:0 auto 16px';
    t.textContent = 'Support Phone TV'; t.style.fontSize = '24px';
    p.textContent = 'Point your phone\u2019s camera at the code. The page opens there.'; p.style.margin = '4px 0 18px';
    row.style.cssText = 'display:flex;gap:12px;justify-content:center;flex-wrap:wrap';
    shut.type = 'button'; shut.textContent = 'Close'; go.textContent = 'Open it here'; go.href = a.href; go.setAttribute('data-go', '');
    [shut, go].forEach(function (x) { x.style.cssText = 'font:600 16px Manrope,system-ui,sans-serif;padding:12px 26px;border-radius:999px;border:0;background:' + (x === shut ? '#fff;color:#12131c' : 'rgba(255,255,255,.14);color:#fff') + ';text-decoration:none;cursor:pointer'; row.appendChild(x); });
    function close() { back.remove(); document.removeEventListener('keydown', key); a.focus(); }
    function key(k) { if (k.key === 'Escape' || k.key === 'Backspace' || k.key === 'GoBack') { k.preventDefault(); close(); } }
    shut.onclick = close; document.addEventListener('keydown', key);
    [img, t, p, row].forEach(function (x) { box.appendChild(x); }); back.appendChild(box); document.body.appendChild(back); shut.focus();
  });
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', strip); else strip();
})();
