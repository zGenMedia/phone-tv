// The three ways: scrolling walks along the street. Only transforms change, and only while the scene is on screen.
(function () {
  var box = document.getElementById('ways'); if (!box) return;
  var stage = box.querySelector('.ways-stage'), world = box.querySelector('.ways-world'), says = box.querySelectorAll('.ways-say article'), dots = box.querySelectorAll('.ways-dots button');
  var lay = ['far', 'mid', 'main', 'near'].map(function (n) { return box.querySelector('.lay.' + n); }), speed = [0.32, 0.6, 1, 1.38];
  var apps = box.querySelectorAll('.app'), one = box.querySelector('.one'), packs = box.querySelectorAll('.pack'), wire = box.querySelector('.wire'), cable = box.querySelector('.cable'), old = box.querySelector('.old');
  var calm = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches, long = wire.getTotalLength(), unit = 1, wide = 0, asked = false, shown = 0, near = false;
  // Where the walk is at each part of the scroll: how far down the page, and the middle of the picture on the street.
  var WALK = [[0, 720], [0.24, 720], [0.38, 1800], [0.50, 1840], [0.64, 2720], [0.76, 2730], [0.90, 3740], [1, 3760]];
  function between(a, b, v) { return Math.max(0, Math.min(1, (v - a) / (b - a))); }
  function soft(v) { return v * v * (3 - 2 * v); }
  function measure() { unit = world.clientHeight / 800; wide = world.clientWidth; }
  function where(p) {
    for (var i = 1; i < WALK.length; i++) if (p <= WALK[i][0]) { var a = WALK[i - 1], b = WALK[i]; return a[1] + (b[1] - a[1]) * soft(between(a[0], b[0], p)); }
    return WALK[WALK.length - 1][1];
  }
  function draw(p) {
    var step = p < 0.3 ? 0 : p < 0.8 ? 1 : 2, x = where(p), half = wide / unit / 2;
    document.body.classList.toggle('in-ways', p > 0 && p < 1);
    if (calm) { p = [0.24, 0.76, 1][step]; x = [720, 2250, 3760][step]; }
    if (half < 460 && x > 3722) x = 3722; // on a phone, keep the old phone and the TV both in the picture
    x = Math.max(half - 200, Math.min(4500 - half, x));
    for (var i = 0; i < lay.length; i++) lay[i].style.transform = 'translate3d(' + (-(x * speed[i] - half * (i < 2 ? speed[i] : 1)) * unit).toFixed(1) + 'px,0,0)';
    var fold = soft(between(0.05, 0.16, p));
    for (i = 0; i < apps.length; i++) {
      var ax = +apps[i].dataset.x, ay = +apps[i].dataset.y;
      apps[i].setAttribute('transform', 'translate(' + (ax + (720 - ax) * fold) + ' ' + (ay + (190 - ay) * fold) + ') scale(' + (1 - fold * 0.55) + ')');
      apps[i].style.opacity = 1 - between(0.6, 1, fold); apps[i].lastElementChild.style.opacity = 1 - between(0, 0.35, fold);
    }
    var up = soft(between(0.13, 0.19, p)); one.setAttribute('transform', 'translate(720 190) scale(' + up + ')');
    for (i = 0; i < packs.length; i++) {
      var way = between(0.45 + i * 0.045, 0.61 + i * 0.045, p), at = wire.getPointAtLength(long * soft(way));
      packs[i].setAttribute('transform', 'translate(' + at.x.toFixed(1) + ' ' + at.y.toFixed(1) + ') scale(' + (1.15 - between(0.85, 1, way) * 0.7).toFixed(3) + ')');
      packs[i].style.opacity = Math.min(between(0, 0.06, way), 1 - between(0.93, 1, way));
    }
    var out = soft(between(0.80, 0.87, p)), join = between(0.86, 0.94, p);
    old.setAttribute('transform', 'translate(3452 ' + (560 - 170 * out) + ') scale(' + (0.7 + 0.3 * out) + ')'); old.style.opacity = between(0, 0.25, out);
    cable.style.strokeDashoffset = 1 - join; cable.style.opacity = join > 0 ? 1 : 0;
    stage.classList.toggle('lit1', p > 0.17); stage.classList.toggle('lit2', p > 0.655); stage.classList.toggle('lit3', p > 0.935);
    if (step !== shown || !dots[step].classList.contains('on')) { shown = step; for (i = 0; i < 3; i++) { stage.classList.toggle('s' + i, i === step); says[i].classList.toggle('on', i === step); dots[i].classList.toggle('on', i === step); dots[i].setAttribute('aria-current', i === step); } }
  }
  function look() { asked = false; if (window.WAYS_AT != null) { draw(window.WAYS_AT); return; } var r = box.getBoundingClientRect(); draw(between(0, r.height - stage.clientHeight, -r.top)); }
  function ask() { if (!asked && near) { asked = true; requestAnimationFrame(look); } }
  dots.forEach(function (d, i) { d.addEventListener('click', function () { var r = box.getBoundingClientRect(); scrollTo({ top: scrollY + r.top + (r.height - stage.clientHeight) * [0.2, 0.7, 0.97][i], behavior: calm ? 'auto' : 'smooth' }); }); });
  addEventListener('scroll', ask, { passive: true });
  addEventListener('resize', function () { measure(); ask(); });
  if ('IntersectionObserver' in window) new IntersectionObserver(function (e) { near = e[0].isIntersecting; box.classList.toggle('near', near); if (near) { measure(); ask(); } }, { rootMargin: '200px' }).observe(box);
  else { near = true; box.classList.add('near'); }
  measure(); look();
  window.waysDraw = look;
})();
