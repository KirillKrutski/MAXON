(function () {
  var root = document.documentElement;
  // Готовые фоны. Картины положите в public/images/bg/ - если файла нет, превью скрывается.
  var BACKGROUNDS = [
    { id: 'none', name: 'Без фона' },
    { id: 'dusk', name: 'Закат', css: 'linear-gradient(135deg,#f6d365,#fda085 55%,#8e6bbf)' },
    { id: 'forest', name: 'Лес', css: 'linear-gradient(160deg,#0f5132,#3a8f5c 55%,#bfe3a5)' },
    { id: 'sea', name: 'Море', css: 'linear-gradient(160deg,#0a2a5e,#1676bf 55%,#8fd3f4)' },
    { id: 'hunters', name: 'Охотники на снегу', premium: true, file: '/images/The_Hunters_in_the_Snow.jpg' },
    { id: 'miami', name: 'Майами', premium: true, file: '/images/miami_beach.jpg' },
    { id: 'pink', name: 'Розовый лес', premium: true, file: '/images/pink_forest.jpg' },
    { id: 'sopranos', name: 'Сопрано', premium: true, file: '/images/sopranos.jpg' }
  ];
  var MAX_SOURCE = 15 * 1024 * 1024; // исходный файл до 15 МБ

  function get(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
  function set(k, v) { try { localStorage.setItem(k, v); return true; } catch (e) { return false; } }
  function del(k) { try { localStorage.removeItem(k); } catch (e) {} }
  function notify(t) { if (typeof window.notifyUser === 'function') window.notifyUser(t); }

  // Premium определяется так же, как в самом приложении: по кнопке #premiumButton.
  function premiumBtn() { return document.getElementById('premiumButton'); }
  function hasPremiumUi() { return !!premiumBtn(); }
  function isPremium() { var p = premiumBtn(); return !!p && p.dataset.active === 'true'; }
  var verified = false; // стали ли известны данные о Premium

  function applyTheme(t) { root.dataset.theme = t; set('fluppy-theme', t); }

  // Только визуальное применение фона
  function paint(id) {
    var bg = BACKGROUNDS.filter(function (b) { return b.id === id; })[0];
    var value = null;
    if (id === 'custom') { var d = get('fluppy-bg-custom'); if (d) value = 'url("' + d + '")'; }
    else if (bg && bg.file) value = 'url("' + bg.file + '")';
    else if (bg && bg.css) value = bg.css;
    if (value) {
      root.style.setProperty('--bg-image', value);
      root.style.setProperty('--bg-size', get('fluppy-bg-fit') === 'contain' ? 'contain' : 'cover');
      root.classList.add('has-bg');
    }
    else { root.style.removeProperty('--bg-image'); root.classList.remove('has-bg'); }
  }
  // Показываем сохранённый выбор с учётом Premium
  function refresh() {
    var id = get('fluppy-bg') || 'none';
    var needsPremium = id === 'custom' || BACKGROUNDS.some(function (b) { return b.id === id && b.premium; });
    if (needsPremium && hasPremiumUi() && verified && !isPremium()) id = 'none';
    paint(id);
  }
  function chooseBg(id) { set('fluppy-bg', id); refresh(); }

  var prefersDark = window.matchMedia && matchMedia('(prefers-color-scheme: dark)').matches;
  applyTheme(get('fluppy-theme') || (prefersDark ? 'dark' : 'light'));
  refresh();

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text) n.textContent = text;
    return n;
  }

  // Уменьшаем фото и сохраняем как JPEG, чтобы поместиться в хранилище браузера
  function processFile(file, done) {
    if (!/^image\//.test(file.type)) return done('Выберите файл изображения');
    if (file.size > MAX_SOURCE) return done('Файл слишком большой (до 15 МБ)');
    var url = URL.createObjectURL(file), img = new Image();
    img.onerror = function () { URL.revokeObjectURL(url); done('Не удалось открыть изображение'); };
    img.onload = function () {
      URL.revokeObjectURL(url);
      var attempts = [[1920, 0.82], [1600, 0.7], [1280, 0.6]];
      for (var i = 0; i < attempts.length; i++) {
        var scale = Math.min(1, attempts[i][0] / Math.max(img.width, img.height));
        var c = document.createElement('canvas');
        c.width = Math.round(img.width * scale); c.height = Math.round(img.height * scale);
        c.getContext('2d').drawImage(img, 0, 0, c.width, c.height);
        var data = c.toDataURL('image/jpeg', attempts[i][1]);
        if (set('fluppy-bg-custom', data)) return done(null);
      }
      done('Изображение не помещается в память браузера, выберите файл поменьше');
    };
    img.src = url;
  }

  function openPanel() {
    var overlay = el('div', 'theme-overlay');
    var panel = el('div', 'theme-panel');
    panel.setAttribute('role', 'dialog'); panel.setAttribute('aria-label', 'Тема и фон');
    panel.appendChild(el('h3', null, 'Оформление'));
    panel.appendChild(el('h4', null, 'Тема'));
    var modes = el('div', 'theme-modes'), mb = {};
    [['light', 'Светлая'], ['dark', 'Тёмная']].forEach(function (m) {
      var b = el('button', null, m[1]); b.type = 'button'; mb[m[0]] = b;
      b.onclick = function () { applyTheme(m[0]); sync(); };
      modes.appendChild(b);
    });
    panel.appendChild(modes);
    panel.appendChild(el('h4', null, 'Фон'));
    var grid = el('div', 'theme-bgs'), gb = {};
    BACKGROUNDS.forEach(function (bg) {
      if (bg.premium && !hasPremiumUi()) return;
      var b = el('button'); b.type = 'button'; gb[bg.id] = b;
      if (bg.css) b.style.backgroundImage = bg.css;
      if (bg.file) {
        var probe = new Image();
        probe.onload = function () { b.style.backgroundImage = 'url("' + bg.file + '")'; };
        probe.onerror = function () { b.hidden = true; };
        probe.src = bg.file;
      }
      if (bg.id === 'none') b.textContent = bg.name; else b.appendChild(el('span', null, bg.name));
            b.onclick = function () {
        if (bg.premium && !isPremium()) { shut(); if (typeof window.openPremium === 'function') window.openPremium(); return; }
        chooseBg(bg.id); sync();
      };
      grid.appendChild(b);
    });

    // Плитка «Свой фон» есть только там, где есть Premium (в чате)
    var actions = null, fileInput = null, customBtn = null;
    if (hasPremiumUi()) {
      customBtn = el('button'); customBtn.type = 'button';
      fileInput = el('input'); fileInput.type = 'file'; fileInput.accept = 'image/*'; fileInput.hidden = true;
      fileInput.onchange = function () {
        var f = fileInput.files && fileInput.files[0]; fileInput.value = '';
        if (!f) return;
        processFile(f, function (err) {
          if (err) return notify(err);
          chooseBg('custom'); sync(); notify('Свой фон установлен');
        });
      };
      customBtn.onclick = function () {
        if (!isPremium()) { shut(); if (typeof window.openPremium === 'function') window.openPremium(); return; }
        if (get('fluppy-bg-custom')) { chooseBg('custom'); sync(); } else fileInput.click();
      };
      grid.appendChild(customBtn);
      actions = el('div', 'theme-actions');
      var replace = el('button', null, 'Заменить свой фон'); replace.type = 'button';
      replace.onclick = function () { if (isPremium()) fileInput.click(); };
      var remove = el('button', null, 'Удалить'); remove.type = 'button';
      remove.onclick = function () {
        del('fluppy-bg-custom');
        if (get('fluppy-bg') === 'custom') chooseBg('none');
        sync();
      };
      actions.appendChild(replace); actions.appendChild(remove);
    }
    panel.appendChild(grid);
    if (actions) { panel.appendChild(actions); panel.appendChild(fileInput); }
    panel.appendChild(el('h4', null, 'Размер фона'));
    var fits = el('div', 'theme-modes'), fb = {};
    [['cover', 'Заполнить'], ['contain', 'Вписать целиком']].forEach(function (m) {
      var b = el('button', null, m[1]); b.type = 'button'; fb[m[0]] = b;
      b.onclick = function () { set('fluppy-bg-fit', m[0]); refresh(); sync(); };
      fits.appendChild(b);
    });
    panel.appendChild(fits);
    if (customBtn) panel.appendChild(el('p', 'theme-hint', 'Свой фон доступен с Premium и хранится в этом браузере.'));

    var close = el('button', 'theme-close', 'Готово'); close.type = 'button';
    panel.appendChild(close);
    overlay.appendChild(panel);

    function sync() {
      for (var k in mb) mb[k].setAttribute('aria-pressed', String(root.dataset.theme === k));
      var fit = get('fluppy-bg-fit') === 'contain' ? 'contain' : 'cover';
      for (var f in fb) fb[f].setAttribute('aria-pressed', String(fit === f));
      var cur = get('fluppy-bg') || 'none';
            BACKGROUNDS.forEach(function (bg) {
        var b = gb[bg.id];
        if (!b) return;
        var locked = !!bg.premium && !isPremium();
        if (bg.premium) {
          b.classList.toggle('locked', locked);
          b.querySelector('span').textContent = (locked ? '🔒 ' : '') + bg.name;
        }
        b.setAttribute('aria-pressed', String(cur === bg.id && !locked));
      });
      if (customBtn) {
        var data = get('fluppy-bg-custom'), prem = isPremium();
        customBtn.className = ''; customBtn.textContent = '';
        customBtn.style.backgroundImage = data && prem ? 'url("' + data + '")' : '';
        if (!prem) { customBtn.className = 'locked'; customBtn.appendChild(el('span', null, '\uD83D\uDD12 Свой фон · Premium')); }
        else if (data) customBtn.appendChild(el('span', null, 'Свой фон'));
        else { customBtn.className = 'custom-empty'; customBtn.textContent = '+'; customBtn.setAttribute('aria-label', 'Загрузить свой фон'); }
        customBtn.setAttribute('aria-pressed', String(cur === 'custom'));
        actions.hidden = !(prem && data);
      }
    }
    function shut() { overlay.remove(); document.removeEventListener('keydown', onKey); }
    function onKey(e) { if (e.key === 'Escape') shut(); }
    close.onclick = shut;
    overlay.onclick = function (e) { if (e.target === overlay) shut(); };
    document.addEventListener('keydown', onKey);
    sync();
    document.body.appendChild(overlay);
  }

  document.addEventListener('DOMContentLoaded', function () {
    var menu = document.querySelector('#settings .menu');
    if (menu) { // в чате: пункт в меню настроек
      var item = el('button'); item.type = 'button';
      var svgNS = 'http://www.w3.org/2000/svg';
      var svg = document.createElementNS(svgNS, 'svg');
      svg.setAttribute('viewBox', '0 0 24 24'); svg.setAttribute('aria-hidden', 'true'); svg.setAttribute('class', 'ico');
      var path = document.createElementNS(svgNS, 'path');
      path.setAttribute('d', 'M12 3a9 9 0 1 0 0 18c1.5 0 2-1 1.5-2s0-2 1.5-2h2a4 4 0 0 0 4-4c0-5-4.5-10-9-10ZM7.5 11h.01M10 7.5h.01M14 7.5h.01');
      svg.appendChild(path); item.appendChild(svg); item.appendChild(document.createTextNode('Тема и фон'));
      item.onclick = function () { var d = document.getElementById('settings'); if (d) d.open = false; openPanel(); };
      menu.insertBefore(item, menu.firstChild);
    } else { // на остальных страницах: плавающая кнопка
      var fab = el('button', 'theme-fab', '\uD83C\uDFA8'); fab.type = 'button';
      fab.title = 'Тема и фон'; fab.setAttribute('aria-label', 'Тема и фон');
      fab.onclick = openPanel; document.body.appendChild(fab);
    }
    // Следим за статусом Premium: потеряли Premium - свой фон отключается
    var p = premiumBtn();
    if (p) {
      new MutationObserver(function () { verified = true; refresh(); }).observe(p, { attributes: true, attributeFilter: ['data-active'] });
      setTimeout(function () { verified = true; refresh(); }, 4000);
    }
  });
})();
