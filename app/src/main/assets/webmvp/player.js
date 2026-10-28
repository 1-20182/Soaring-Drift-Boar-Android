/* ==========================================================================
   播放页交互（手势 + 面板 + 动效）。依赖 index.html 里已有的 openPlayer/closePlayer/
   paintPlayer（数据填充）与 window.Native 桥。
   手势：
     · 左右滑 = 上一首 / 下一首（跟手 translate + rotate，超过阈值甩出）
     · 上下滑 = 收起播放页（下拉 >90px 或上拉 >70px 都收）
   方向判定：第一次 move 按 |dx| vs |dy| 定主轴，之后整段手势只走一个方向，避免抖动。
   ========================================================================== */
(function () {
  'use strict';
  try {

  var bridge = window.Native || null;
  var modeOrder = ['SEQUENCE', 'RANDOM', 'SINGLE', 'LOOP'];
  var modeLabel = { SEQUENCE: '顺序播放', RANDOM: '随机播放', SINGLE: '单曲循环', LOOP: '列表循环' };
  var sleepMinutes = 0;

  function $(id) { return document.getElementById(id); }
  function card() { return document.querySelector('.pf-card'); }
  function pf() { return document.querySelector('.pf'); }

  function toast(msg) {
    var t = $('pfToast');
    if (!t) return;
    t.textContent = msg;
    t.classList.add('on');
    clearTimeout(toast._t);
    toast._t = setTimeout(function () { t.classList.remove('on'); }, 2200);
  }

  /* ---------------- 背景弥散光：跟着封面换 ---------------- */
  function paintAura(pic) {
    var aura = $('pfAura');
    if (!aura) return;
    if (pic) aura.style.backgroundImage = 'url("' + pic.replace(/"/g, '') + '")';
  }

  /* ---------------- 打开 / 收起：接管原来的 openPlayer/closePlayer ---------------- */
  window.__pfOpen = function () {
    var p = pf();
    if (!p) return;
    p.hidden = false;
    p.classList.remove('leaving');
    void p.offsetWidth;           // 强制重排，让入场动画每次都从起点播
    p.classList.add('open');
    document.body.classList.add('pf-lock');
  };

  window.__pfClose = function () {
    var p = pf();
    if (!p) return;
    p.classList.add('leaving');
    closeSheet();
    closeWheel();
    setTimeout(function () {
      p.hidden = true;
      p.classList.remove('open', 'leaving');
      document.body.classList.remove('pf-lock');
      var c = card();
      if (c) {
        c.style.transform = '';
        c.style.opacity = '';
      }
    }, 260);
  };

  /* ---------------- 切歌：横甩 + 新卡滑入 ---------------- */
  var switching = false;
  function switchSong(dir) {
    if (!bridge || switching) return;
    switching = true;
    var c = card();
    var outClass = dir > 0 ? 'fly-left' : 'fly-right';
    var inClass = dir > 0 ? 'enter-left' : 'enter-right';
    c.classList.remove('enter-left', 'enter-right');
    c.classList.add(outClass);

    setTimeout(function () {
      if (dir > 0) bridge.next(); else bridge.prev();
      c.classList.remove(outClass);
      c.classList.add(inClass);
      // 下一帧刷新数据（原生切歌有延迟，这里给 260ms 缓冲再让旧数据淡入）
      setTimeout(function () {
        if (window.__pfRefresh) window.__pfRefresh();
        c.classList.remove(inClass);
        switching = false;
      }, 320);
    }, 290);
  }

  /* ---------------- 轮盘（一级「更多」） ---------------- */
  /**
   * 以「用户点击的那个按钮」为环心打开轮盘。
   * 之前的实现固定在屏幕正中，跟"从按钮处长出来"的直觉不符。
   * 半径自适应：点击点越靠边，环越小，保证 6 个钮都不出屏。
   */
  /**
   * 轮盘定位：以点击处为环心，但**先把环心夹进安全区**。
   *
   * 之前用「扫描起始角找放得下的方向」，点在屏幕角落时经常无解（半径 80 要求任何角度
   * 都在屏内，物理上不可能），最后 fallback 又没夹环心 → 右侧/下侧的钮被屏幕裁掉。
   * 现在的做法简单可靠：
   *   ① 半径只由屏宽决定（52~84px），与点击位置无关；
   *   ② 环心距四边至少 `R + 34`（> 钮半径 29 + 阴影），因此任何角度都不会出界；
   *   ③ 六个钮固定 60° 间隔、起始 -90°（正上方），方位感稳定。
   * 代价是点最角落时环心会向内收一点（最多 ~60px），仍是从按钮处长出来。
   */
  function openWheel(x, y) {
    var w = $('pfWheel'), sc = $('pfWheelScrim');
    if (!w) return;
    closeSheet();

    var box = w.getBoundingClientRect();
    var W = box.width || window.innerWidth;
    var H = box.height || window.innerHeight;
    var px = (typeof x === 'number' ? x - box.left : W * 0.5);
    var py = (typeof y === 'number' ? y - box.top : H * 0.72);

    var items = w.querySelectorAll('.pf-wheel-item');
    var count = items.length || 6;
    var step = 360 / count;

    // 半径只跟屏宽走；环心夹进安全区（距边 ≥ R + 34），保证任何方向都不出屏
    var radius = Math.max(52, Math.min(84, Math.min(W, H) * 0.15));
    var pad = radius + 34;
    var cx = Math.min(Math.max(px, pad), Math.max(pad, W - pad));
    var cy = Math.min(Math.max(py, pad), Math.max(pad, H - pad));

    // 每个钮直接给「钮心坐标 - 半钮径」的 left/top（不再依赖百分比容器与 translate 组合）
    var HALF = 29;
    for (var k = 0; k < count; k++) {
      var a = (-90 + k * step) * Math.PI / 180;
      var ix = cx + Math.cos(a) * radius;
      var iy = cy + Math.sin(a) * radius;
      items[k].style.left = Math.round(ix - HALF) + 'px';
      items[k].style.top = Math.round(iy - HALF) + 'px';
      items[k].style.margin = '0';
      items[k].style.transform = 'none';
      items[k].style.transitionDelay = (k * 38) + 'ms';
    }
    var closeBtn = $('pfWheelClose');
    if (closeBtn) {
      closeBtn.style.left = Math.round(cx - 24) + 'px';
      closeBtn.style.top = Math.round(cy - 24) + 'px';
      closeBtn.style.margin = '0';
      closeBtn.style.transform = 'none';
    }
    var ring = w.querySelector('.pf-wheel-ring');
    if (ring) {
      var d = radius * 2 + 10;
      ring.style.left = Math.round(cx - d / 2) + 'px';
      ring.style.top = Math.round(cy - d / 2) + 'px';
      ring.style.width = d + 'px';
      ring.style.height = d + 'px';
      ring.style.transform = 'none';
    }

    w.hidden = false;
    void w.offsetWidth;
    w.classList.add('on');
    if (sc) sc.classList.add('on');

    var m = $('wiMode');
    if (m) m.textContent = modeLabel[currentMode()] || '模式';
  }

  function closeWheel() {
    var w = $('pfWheel'), sc = $('pfWheelScrim');
    if (!w || w.hidden) return;
    w.classList.remove('on');
    if (sc) sc.classList.remove('on');
    setTimeout(function () { w.hidden = true; }, 240);
  }

  /* ---------------- 面板（更多功能） ---------------- */
  function openSheet() {
    var s = $('pfSheet'), sc = $('pfSheetScrim');
    if (!s) return;
    s.hidden = false;
    void s.offsetWidth;
    s.classList.add('on');
    sc.classList.add('on');
    paintSheet();
  }
  function closeSheet() {
    var s = $('pfSheet'), sc = $('pfSheetScrim');
    if (!s || s.hidden) return;
    s.classList.remove('on');
    sc.classList.remove('on');
    setTimeout(function () { s.hidden = true; }, 300);
  }

  function currentMode() {
    // 本地值优先：点完模式立刻重绘，不等 600ms 轮询（否则「切了没反应」）
    if (window.__pfPendingMode) return window.__pfPendingMode;
    var st = window.__pfState ? window.__pfState() : null;
    return (st && st.mode) || (window.__pfLastMode || 'SEQUENCE');
  }

  function paintSheet() {
    var st = window.__pfState ? window.__pfState() : null;
    var mode = (st && st.mode) || currentMode();
    window.__pfLastMode = mode;
    var chips = document.querySelectorAll('.pf-chip[data-mode]');
    for (var i = 0; i < chips.length; i++) {
      chips[i].classList.toggle('on', chips[i].getAttribute('data-mode') === mode);
    }
    var sl = document.querySelectorAll('.pf-chip[data-sleep]');
    for (var j = 0; j < sl.length; j++) {
      var v = Number(sl[j].getAttribute('data-sleep'));
      sl[j].classList.toggle('on', v === sleepMinutes);
    }
    var sMode = $('pfModeLabel');
    if (sMode) sMode.textContent = modeLabel[mode] || '顺序播放';

    // 队列
    var ul = $('pfQueue');
    if (!bridge || !bridge.queue) return;
    var q = null;
    try { q = JSON.parse(bridge.queue()); } catch (e) {}
    var items = (q && q.items) || [];
    if (!ul) return;
    var cur = st && st.hasSong ? st.title + '|' + st.artist : '';
    ul.innerHTML = items.slice(0, 40).map(function (s, i) {
      var on = (s.name + '|' + s.artist) === cur ? ' class="on"' : '';
      return '<li' + on + '><span class="n">' + (i + 1) + '</span>' +
        '<span class="t">' + esc(s.name) + ' · ' + esc(s.artist) + '</span></li>';
    }).join('') || '<li><span class="t">队列为空</span></li>';
  }
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  /* ---------------- 手势：左右切歌 / 上下收起 ---------------- */
  (function gestures() {
    var startX = 0, startY = 0, dx = 0, dy = 0;
    var axis = null, active = false, t0 = 0;
    var SWIPE_X = 78;    // 横向甩出阈值
    var CLOSE_Y = 96;    // 竖向收起阈值

    function isHandle(el) {
      // 进度条 / 按钮 / 歌词滚动区不吃手势
      return !(el.closest && el.closest('input, button, .pf-sheet, .pf-range'));
    }

    function onStart(e) {
      if (e.touches.length !== 1) return;
      if (!isHandle(e.target)) return;
      active = true; axis = null;
      startX = e.touches[0].clientX;
      startY = e.touches[0].clientY;
      dx = dy = 0; t0 = Date.now();
    }

    function onMove(e) {
      if (!active) return;
      var x = e.touches[0].clientX;
      var y = e.touches[0].clientY;
      dx = x - startX;
      dy = y - startY;
      if (!axis) {
        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) {
          axis = Math.abs(dx) > Math.abs(dy) ? 'x' : 'y';
        } else {
          return;
        }
      }
      var c = card(), p = pf();
      if (axis === 'x') {
        // 横向：卡片跟手位移 + 轻微旋转，露出去向提示
        var rot = dx / 26;
        c.style.transform = 'translateX(' + dx + 'px) rotate(' + rot + 'deg)';
        c.style.opacity = String(Math.max(0.45, 1 - Math.abs(dx) / 520));
        p.classList.toggle('sw-left', dx < -18);
        p.classList.toggle('sw-right', dx > 18);
        if (e.cancelable) e.preventDefault();
      } else {
        // 竖向：下拉/上拉都跟手，越拉越淡
        c.style.transform = 'translateY(' + dy + 'px) scale(' + Math.max(0.9, 1 - Math.abs(dy) / 2600) + ')';
        c.style.opacity = String(Math.max(0.4, 1 - Math.abs(dy) / 620));
        if (e.cancelable) e.preventDefault();
      }
    }

    function onEnd() {
      if (!active) return;
      active = false;
      var c = card(), p = pf();
      p.classList.remove('sw-left', 'sw-right');
      var fastX = Date.now() - t0 < 260 && Math.abs(dx) > 40;
      var fastY = Date.now() - t0 < 260 && Math.abs(dy) > 50;

      if (axis === 'x' && (Math.abs(dx) > SWIPE_X || fastX)) {
        c.style.transform = '';
        c.style.opacity = '';
        switchSong(dx < 0 ? 1 : -1);        // 左滑 = 下一首
        return;
      }
      if (axis === 'y' && (Math.abs(dy) > CLOSE_Y || fastY)) {
        window.__pfClose();
        return;
      }
      // 回弹
      c.style.transform = '';
      c.style.opacity = '';
    }

    var host = pf();
    if (host) {
      host.addEventListener('touchstart', onStart, { passive: true });
      host.addEventListener('touchmove', onMove, { passive: false });
      host.addEventListener('touchend', onEnd);
      host.addEventListener('touchcancel', onEnd);
    }
  })();

  /* ---------------- 按钮绑定 ---------------- */
  document.addEventListener('click', function (e) {
    var t = e.target;

    if (t.closest && t.closest('#pfClose')) { window.__pfClose(); return; }
    if (t.closest && (t.closest('#pfMore') || t.closest('#pfMore2'))) { openWheel(e.clientX, e.clientY); return; }
    if (t.closest && t.closest('#pfSheetScrim')) { closeSheet(); return; }

    if (t.closest && t.closest('#pfSheetGrab')) { closeSheet(); return; }

    if (t.closest && t.closest('#pfWheelClose')) { closeWheel(); return; }
    if (t.closest && t.closest('#pfWheelScrim')) { closeWheel(); return; }

    var witem = t.closest && t.closest('.pf-wheel-item');
    if (witem) {
      var act = witem.getAttribute('data-act');
      closeWheel();
      if (act === 'fav') {
        var st0 = window.__pfState ? window.__pfState() : null;
        if (st0 && st0.hasSong && bridge && bridge.toggleFavorite) bridge.toggleFavorite(st0.id || '');
        else toast('还没有在播放的歌曲');
        return;
      }
      if (act === 'search') {
        if (window.__pfClose) window.__pfClose();
        if (window.__showTab) window.__showTab('search');
        return;
      }
      // 其余三项都在详情面板里，打开并滚到对应区块
      setTimeout(function () {
        openSheet();
        setTimeout(function () {
          var target = act === 'queue' ? $('pQueueList') : (act === 'info' ? $('pfInfo') : null);
          if (target && target.scrollIntoView) target.scrollIntoView({ block: 'center', behavior: 'smooth' });
        }, 320);
      }, 160);
      return;
    }

    var modeChip = t.closest && t.closest('.pf-chip[data-mode]');
    if (modeChip) {
      var want = modeChip.getAttribute('data-mode');
      // 循环到目标模式
      if (bridge && bridge.cyclePlayMode) {
        var guard = 0;
        while (currentMode() !== want && guard++ < 5) {
          var res = bridge.cyclePlayMode();
          window.__pfPendingMode = res || want;
          if ((res || want) === want) break;
        }
      }
      window.__pfPendingMode = want;
      window.__pfLastMode = want;
      paintSheet();
      toast(modeLabel[want] || '');
      // 200ms 后放开本地值，交回真实状态校准
      setTimeout(function () { window.__pfPendingMode = null; }, 600);
      return;
    }

    var sleepChip = t.closest && t.closest('.pf-chip[data-sleep]');
    if (sleepChip) {
      var mins = Number(sleepChip.getAttribute('data-sleep'));
      sleepMinutes = mins;
      if (bridge && bridge.sleepTimer) bridge.sleepTimer(mins);
      paintSheet();
      toast(mins > 0 ? (mins + ' 分钟后停止播放') : '已取消定时关闭');
      return;
    }
  });

  /* ---------------- 与主脚本的桥接（数据变化时同步 UI） ---------------- */
  window.__pfOnState = function (st) {
    if (!st) return;
    paintAura(st.pic || '');
    var p = pf();
    if (p) p.classList.toggle('pf-playing', !!st.playing);

    // 收藏心形
    var fav = $('pfFav');
    if (fav) {
      fav.classList.toggle('on', !!st.favorite);
      fav.setAttribute('aria-pressed', st.favorite ? 'true' : 'false');
    }
    // 播放键呼吸/图标
    var play = $('pfPlay');
    if (play) {
      var want = st.playing ? '\u275A\u275A' : '\u25B6';
      if (play.textContent !== want) {
        play.textContent = want;
        play.classList.remove('pop');
        void play.offsetWidth;
        play.classList.add('pop');
      }
    }
    if (st.mode) {
      window.__pfLastMode = st.mode;
      if (window.__pfPendingMode && window.__pfPendingMode === st.mode) window.__pfPendingMode = null;
    }
  };

  // 暴露给主脚本做兜底绑定（点击「更多」时若 IIFE 内监听没生效也能打开）
  window.__pfWheelOpen = openWheel;
  window.__pfWheelClose = closeWheel;
  window.__pfLoaded = true;

  window.__pfToast = toast;
  } catch (err) {
    try { if (window.Native && window.Native.jsError) window.Native.jsError('player.js: ' + err); } catch (e) {}
  }
})();
