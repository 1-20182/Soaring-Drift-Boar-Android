const { chromium } = require('playwright');

(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 430, height: 932 } });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR ' + e.message));

  await page.goto('file://' + require('path').resolve(__dirname, '../prototypes/prototype-v3.html'));
  await page.click('#enterBtn').catch(() => {});
  await page.waitForTimeout(600);

  const checks = [];
  const ok = (name, cond) => checks.push([name, !!cond]);

  // ---- home order + tighten ----
  const home = await page.evaluate(() => {
    const scroll = document.getElementById('homeScroll');
    const kids = [...scroll.children];
    const secIdx = (txt) => {
      const h = [...scroll.querySelectorAll('.sec-h b')].find(b => b.textContent.trim() === txt);
      return h ? kids.indexOf(h.closest('.sec-h')) : -1;
    };
    const fanSec = scroll.querySelector('.fan-sec');
    const fan = document.getElementById('fanStage');
    const cs = fan ? getComputedStyle(fan) : null;
    const cards = fan ? [...fan.querySelectorAll('.fan-card')] : [];
    const hero = scroll.querySelector('.hero');
    const firstSec = scroll.querySelector('.sec-h');
    const heroBottom = hero.getBoundingClientRect().bottom;
    const firstSecTop = firstSec.getBoundingClientRect().top;
    return {
      radio: secIdx('个性电台'),
      fan: kids.indexOf(fanSec),
      quick: secIdx('快捷入口'),
      chart: secIdx('飙升榜'),
      fanHeight: cs ? parseFloat(cs.height) : 0,
      fanTouch: cs ? cs.touchAction : '',
      fanCardCount: cards.length,
      gapToFirstSec: firstSecTop - heroBottom, // 问候语到第一个板块的间距（收紧后应更小）
    };
  });
  ok('个性电台在首页第2位(order=1)', home.radio === 1);
  ok('今日推荐扇形位置正确(order=4)', home.fan === 4);
  ok('快捷入口位置(order=5)', home.quick === 5);
  ok('飙升榜存在(order=7)', home.chart === 7);
  ok('扇形高度=236px', home.fanHeight === 236);
  ok('扇形touch-action=pan-y(不挡手)', home.fanTouch === 'pan-y');
  ok('扇形7张卡片', home.fanCardCount === 7);

  // ---- scroll not blocked: verify homeScroll is actually scrollable (content not trapped) ----
  const sc2 = await page.evaluate(() => {
    const sc = document.getElementById('homeScroll');
    const max = sc.scrollHeight - sc.clientHeight;
    sc.scrollTop = Math.min(300, max);
    return { set: sc.scrollTop, max };
  });
  ok('竖向可滚动(内容未被挡死,非扇形区不挡手)', sc2.set > 0 && sc2.max > 0);

  // ---- 焦点放大验证：滚到歌单墙，检查 scale 梯度 ----
  const focus = await page.evaluate(() => {
    const sc = document.getElementById('homeScroll');
    const list = document.getElementById('stackList');
    const sr = sc.getBoundingClientRect();
    const lr = list.getBoundingClientRect();
    const delta = (lr.top + lr.height / 2) - (sr.top + sr.height / 2);
    sc.scrollTop += delta;
    sc.dispatchEvent(new Event('scroll'));
    // ensure layout ran
    if (window.layoutAllStacks) window.layoutAllStacks();
    const items = [...list.querySelectorAll('.stack-item')];
    const scales = items.map(it => {
      const m = (it.style.transform || '').match(/scale\(([^)]+)\)/);
      return m ? parseFloat(m[1]) : 1;
    });
    return { scales, count: items.length };
  });
  await page.waitForTimeout(200);
  const maxS = Math.max(...focus.scales);
  const minS = Math.min(...focus.scales);
  ok('歌单墙有5张焦点卡片', focus.count === 5);
  ok('焦点放大:中心张scale≈1(max>0.95)', maxS > 0.95);
  ok('焦点放大:远端张scale<0.9(min<0.9)', minS < 0.9);
  ok('焦点放大:存在明显梯度(max-min>0.08)', (maxS - minS) > 0.08);

  // ---- screenshots ----
  await page.evaluate(() => { document.getElementById('homeScroll').scrollTop = 0; document.getElementById('homeScroll').dispatchEvent(new Event('scroll')); });
  await page.waitForTimeout(300);
  await page.screenshot({ path: require('path').resolve(__dirname, '../references/v7-home-top.png') });

  await page.evaluate(() => {
    const sc = document.getElementById('homeScroll');
    const list = document.getElementById('stackList');
    const sr = sc.getBoundingClientRect();
    const lr = list.getBoundingClientRect();
    sc.scrollTop += (lr.top + lr.height / 2) - (sr.top + sr.height / 2);
    sc.dispatchEvent(new Event('scroll'));
    if (window.layoutAllStacks) window.layoutAllStacks();
  });
  await page.waitForTimeout(350);
  await page.screenshot({ path: require('path').resolve(__dirname, '../references/v7-home-focus.png') });

  ok('console 0 错误', errors.length === 0);

  console.log('\n===== 收紧 + 焦点放大验证 =====');
  let pass = 0;
  for (const [n, c] of checks) { console.log((c ? 'PASS' : 'FAIL') + '  ' + n); if (c) pass++; }
  console.log(`\n${pass}/${checks.length} PASS`);
  if (errors.length) console.log('ERRORS:', errors.slice(0, 5));
  console.log('focus scales:', JSON.stringify(focus.scales));
  console.log('gapToFirstSec:', home.gapToFirstSec.toFixed(1));
  await browser.close();
  process.exit(pass === checks.length ? 0 : 1);
})();
