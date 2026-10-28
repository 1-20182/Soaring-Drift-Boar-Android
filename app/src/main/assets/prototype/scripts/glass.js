/* ==========================================================================
   液态玻璃：真实边缘折射（不做色散，只做几何位移）

   参考 rdev/liquid-glass-react 的核心技巧：对背景做 feDisplacementMap 像素位移，
   于是玻璃边缘会真实地「掰弯」背后的画面，而不是靠高光假装。

   关键实测结论（Chrome 129 / Edge 129，见验证脚本 debug7.js）：
   `filter: url(#f)` 挂在同时有 backdrop-filter 的元素上【完全无效】——
   逐像素比对与无滤镜完全相同（mean 0）。位移函数必须写进 backdrop-filter
   的函数列表里（`backdrop-filter: blur(10px) ... url(#f)`）才会作用到背景。
   reference 项目两个属性都写，是因为 Firefox 走另一条路径；本项目只保留
   backdrop-filter 里的 url()。

   与参考项目的三处差异：
   1) 不生成色散（aberrationIntensity）——三通道分离会在每条边上留下红/蓝
      细边，读作渲染瑕疵而不是光学，且要做三次位移（开销三倍）。
   2) 位移贴图不用那张 256×256 的固定方图：它用 slice 铺在高侧栏 / 宽底栏上
      会裁掉两侧或上下边缘，导致折射失效。这里按每个元素的实际尺寸与圆角
      用 Canvas 现算法线贴图，feImage 再拉伸到元素尺寸。
   3) 只保留一次 feDisplacementMap；参考项目的三通道 + blend + blur 链过重，
      在只有两块玻璃的场景里没必要。

   浏览器边界（诚实说明）：
   Chrome / Edge 的 backdrop-filter 允许函数列表里带 url(#f)，折射成立；
   Safari / Firefox 对 backdrop-filter 内的 SVG 滤镜支持不完整，会退化为
   「模糊 + 薄膜 + 镜面边」，即没有位移，但仍是一块玻璃。
   ========================================================================== */
(function () {
  'use strict';

  var NS = 'http://www.w3.org/2000/svg';
  var MAP_MAX = 420;   /* 位移贴图最长边（CSS px），其余等比缩放后由 feImage 拉伸 */
  var BAND_MIN = 16;   /* 折射带最小宽度（px） */
  var BAND_MAX = 64;   /* 折射带最大宽度（px） */

  var defsSvg = null;
  var defs = null;
  var seq = 0;
  var entries = [];
  var timer = 0;
  var observer = null;

  function clamp(v, min, max) {
    return v < min ? min : v > max ? max : v;
  }

  function supported() {
    try {
      return (
        !!document.createElementNS(NS, 'feDisplacementMap') &&
        !!document.createElementNS(NS, 'feImage') &&
        !!(window.CSS && CSS.supports && CSS.supports('backdrop-filter', 'blur(4px)'))
      );
    } catch (e) {
      return false;
    }
  }

  /* ---------- 圆角矩形有向距离场（SDF） ---------- */

  function makeSdf(w, h, r) {
    var hw = w / 2;
    var hh = h / 2;
    var rr = clamp(r, 0, Math.min(hw, hh));
    return function (x, y) {
      var cx = Math.abs(x - hw) - (hw - rr);
      var cy = Math.abs(y - hh) - (hh - rr);
      var ax = cx > 0 ? cx : 0;
      var ay = cy > 0 ? cy : 0;
      return Math.min(Math.max(cx, cy), 0) + Math.sqrt(ax * ax + ay * ay) - rr;
    };
  }

  /* ---------- 生成法线贴图 ----------
     R 通道 = 横向位移量（128 为不位移），B 通道 = 纵向位移量。
     边缘处按外法线方向反向采样（即向玻璃内部取色），形成凸透镜式的放大感；
     距边缘超过 band 后平滑衰减到 128，中心完全不位移。 */
  function buildMap(w, h, radius) {
    var scale = Math.min(1, MAP_MAX / Math.max(w, h));
    var mw = Math.max(8, Math.round(w * scale));
    var mh = Math.max(8, Math.round(h * scale));

    var cv = document.createElement('canvas');
    cv.width = mw;
    cv.height = mh;
    var ctx = cv.getContext('2d');
    if (!ctx) return '';

    var img = ctx.createImageData(mw, mh);
    var data = img.data;

    var sdf = makeSdf(w, h, radius);
    var band = clamp(Math.min(w, h) * 0.34, BAND_MIN, BAND_MAX);
    var sx = w / mw;
    var sy = h / mh;
    var eps = 0.75;

    for (var j = 0; j < mh; j++) {
      var py = (j + 0.5) * sy;
      for (var i = 0; i < mw; i++) {
        var px = (i + 0.5) * sx;
        var d = -sdf(px, py); /* 距边缘的向内距离 */
        var t = 0;
        if (d < band) {
          var u = d > 0 ? d / band : 0;
          var s = u * u * (3 - 2 * u); /* smoothstep */
          t = 1 - s;
        }

        var o = (j * mw + i) * 4;
        if (t === 0) {
          data[o] = 128;
          data[o + 1] = 128;
          data[o + 2] = 128;
          data[o + 3] = 255;
          continue;
        }

        /* SDF 的数值梯度即外法线方向 */
        var gx = sdf(px + eps, py) - sdf(px - eps, py);
        var gy = sdf(px, py + eps) - sdf(px, py - eps);
        var len = Math.sqrt(gx * gx + gy * gy) || 1;
        var nx = gx / len;
        var ny = gy / len;

        data[o] = clamp(Math.round(128 - nx * 127 * t), 0, 255);
        data[o + 1] = 128;
        data[o + 2] = clamp(Math.round(128 - ny * 127 * t), 0, 255);
        data[o + 3] = 255;
      }
    }

    ctx.putImageData(img, 0, 0);
    try {
      return cv.toDataURL('image/png');
    } catch (e) {
      return '';
    }
  }

  /* ---------- SVG 滤镜容器 ---------- */

  function ensureDefs() {
    if (defsSvg) return;
    defsSvg = document.createElementNS(NS, 'svg');
    defsSvg.setAttribute('class', 'mf-glass-defs');
    defsSvg.setAttribute('aria-hidden', 'true');
    defsSvg.setAttribute('focusable', 'false');
    defsSvg.setAttribute('width', '0');
    defsSvg.setAttribute('height', '0');
    defs = document.createElementNS(NS, 'defs');
    defsSvg.appendChild(defs);
    document.body.appendChild(defsSvg);
  }

  function buildFilter(id, href, w, h, scale) {
    var f = document.createElementNS(NS, 'filter');
    f.setAttribute('id', id);
    f.setAttribute('filterUnits', 'objectBoundingBox');
    f.setAttribute('x', '0');
    f.setAttribute('y', '0');
    f.setAttribute('width', '100%');
    f.setAttribute('height', '100%');
    f.setAttribute('color-interpolation-filters', 'sRGB');

    var fe = document.createElementNS(NS, 'feImage');
    fe.setAttribute('href', href);
    fe.setAttributeNS('http://www.w3.org/1999/xlink', 'xlink:href', href);
    fe.setAttribute('x', '0');
    fe.setAttribute('y', '0');
    fe.setAttribute('width', w);
    fe.setAttribute('height', h);
    fe.setAttribute('preserveAspectRatio', 'none');
    fe.setAttribute('result', 'mf-map');

    var dm = document.createElementNS(NS, 'feDisplacementMap');
    dm.setAttribute('in', 'SourceGraphic');
    dm.setAttribute('in2', 'mf-map');
    dm.setAttribute('scale', scale);
    dm.setAttribute('xChannelSelector', 'R');
    dm.setAttribute('yChannelSelector', 'B');

    f.appendChild(fe);
    f.appendChild(dm);
    return f;
  }

  /* ---------- 每个玻璃元素的挂载与更新 ---------- */

  function setup(el) {
    if (el.__mfGlass) return el.__mfGlass;

    var clip = document.createElement('div');
    clip.className = 'glass__clip';
    clip.setAttribute('aria-hidden', 'true');
    var warp = document.createElement('div');
    warp.className = 'glass__warp';
    clip.appendChild(warp);
    el.insertBefore(clip, el.firstChild);

    var entry = {
      el: el,
      warp: warp,
      id: 'mf-glass-' + ++seq,
      node: null,
      w: 0,
      h: 0
    };
    el.__mfGlass = entry;
    entries.push(entry);
    return entry;
  }

  function update(entry) {
    var el = entry.el;
    var w = el.clientWidth;
    var h = el.clientHeight;
    if (w < 8 || h < 8) return;
    if (entry.w === w && entry.h === h && entry.node) return;

    var cs = window.getComputedStyle(el);
    var r = 0;
    ['borderTopLeftRadius', 'borderTopRightRadius', 'borderBottomRightRadius', 'borderBottomLeftRadius'].forEach(
      function (key) {
        var v = parseFloat(cs[key]);
        if (v > r) r = v;
      }
    );

    var href = buildMap(w, h, r);
    if (!href) return;

    ensureDefs();
    var scale = Math.round(clamp(Math.min(w, h) * 0.45, 28, 70));
    var node = buildFilter(entry.id, href, w, h, scale);
    if (entry.node) defs.replaceChild(node, entry.node);
    else defs.appendChild(node);

    entry.node = node;
    entry.w = w;
    entry.h = h;
    /* 滤镜节点先入 DOM，再挂引用；顺序反了会有一帧「滤镜缺失」导致闪烁。
       引用走 --mf-refract：CSS 侧把它拼在 backdrop-filter 的函数列表末尾。 */
    entry.warp.style.setProperty('--mf-refract', 'url(#' + entry.id + ')');
  }

  function updateAll() {
    for (var i = 0; i < entries.length; i++) update(entries[i]);
  }

  /* 尺寸变化（断点切换 / 播放页打开 / 面板展开）才重建贴图，用防抖合并连续事件 */
  function schedule() {
    if (timer) return;
    timer = window.setTimeout(function () {
      timer = 0;
      updateAll();
    }, 180);
  }

  function init() {
    if (!supported()) {
      document.documentElement.classList.add('no-refraction');
      return;
    }

    /* 接管成功后关掉 .glass 自身的兜底 backdrop-filter，
       否则兜底与 warp 会各采样一次，等于双层模糊，折射细节全被抹平 */
    document.documentElement.classList.add('glass-refract');

    var nodes = document.querySelectorAll('.glass');
    for (var i = 0; i < nodes.length; i++) setup(nodes[i]);

    if (window.ResizeObserver) {
      observer = new ResizeObserver(schedule);
      entries.forEach(function (entry) {
        observer.observe(entry.el);
      });
    }

    window.addEventListener('resize', schedule, { passive: true });
    window.addEventListener('orientationchange', schedule, { passive: true });
    window.addEventListener('load', schedule, { passive: true });

    /* 不用 requestAnimationFrame 等首帧：headless / 后台标签页里首帧可能迟迟不来，
       一旦错过就没有第二次机会，玻璃会永远停在未接管状态。直接用定时器兜底。 */
    schedule();

    window.MFGlass = { refresh: schedule };
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();
