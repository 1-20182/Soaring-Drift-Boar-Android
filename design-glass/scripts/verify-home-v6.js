const { chromium } = require('playwright');

(async () => {
  const errors = [];
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader'],
  });
  const page = await browser.newPage({ viewport: { width: 430, height: 932 }, deviceScaleFactor: 2 });
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));

  const fileUrl = 'file://' + require('path').resolve('design-glass/prototypes/prototype-v3.html');
  await page.goto(fileUrl);
  await page.waitForTimeout(1200);

  // dismiss splash via the real enter button
  const enter = await page.$('#enterBtn');
  if (enter) { await enter.click(); await page.waitForTimeout(700); }

  const home = await page.evaluate(() => {
    const scroll = document.getElementById('homeScroll');
    if (!scroll) return { ok: false, why: 'no homeScroll' };
    const kids = [...scroll.children];
    const secIdx = (txt) => {
      const h = [...scroll.querySelectorAll('.sec-h b')].find(b => b.textContent.trim() === txt);
      return h ? kids.indexOf(h.closest('.sec-h')) : -1;
    };
    const fanSecIdx = kids.indexOf(scroll.querySelector('.fan-sec'));
    const featured = scroll.querySelector('.featured');
    const featuredText = featured ? featured.textContent : '';
    const fanStage = document.getElementById('fanStage');
    const cs = fanStage ? getComputedStyle(fanStage) : null;
    const cards = fanStage ? [...fanStage.querySelectorAll('.fan-card')] : [];
    const activeScale = cards.length ? getComputedStyle(cards.find(c => c.classList.contains('is-active')) || cards[0]).transform : '';
    return {
      ok: true,
      order: {
        radio: secIdx('个性电台'),
        fan: fanSecIdx,
        quick: secIdx('快捷入口'),
        chart: secIdx('飙升榜'),
      },
      featuredPresent: !!featured,
      featuredHasText: featuredText.includes('为你推荐'),
      radioCards: scroll.querySelectorAll('.radio-card[data-feat]').length,
      fanHeight: cs ? cs.height : null,
      fanTouch: cs ? cs.touchAction : null,
      fanCardCount: cards.length,
      activeTransform: activeScale,
    };
  });

  console.log('HOME RESTRUCTURE:', JSON.stringify(home, null, 2));

  // assertions
  const checks = [];
  checks.push(['个性电台在今日推荐之前', home.order.radio > -1 && home.order.fan > -1 && home.order.radio < home.order.fan]);
  checks.push(['快捷入口在今日推荐之后', home.order.quick > home.order.fan]);
  checks.push(['飙升榜在快捷入口之后', home.order.chart > home.order.quick]);
  checks.push(['为你推荐已删除', !home.featuredPresent || !home.featuredHasText]);
  checks.push(['个性电台 2 卡', home.radioCards === 2]);
  checks.push(['扇形高度已缩小(<=250px)', parseFloat(home.fanHeight) <= 250]);
  checks.push(['touch-action=pan-y(竖向可滚动)', home.fanTouch === 'pan-y']);
  checks.push(['扇形 7 卡', home.fanCardCount === 7]);
  checks.push(['中心卡 scale=1', /matrix\(1,/.test(home.activeTransform) || home.activeTransform === 'none']);

  await page.screenshot({ path: 'design-glass/references/v6-home.png' });

  // simulate vertical scroll over the fan region to confirm page still scrolls (no block)
  await page.mouse.move(215, 500);
  await page.mouse.wheel(0, 600);
  await page.waitForTimeout(400);
  const scrolled = await page.evaluate(() => document.getElementById('homeScroll').scrollTop);
  checks.push(['竖向滚动未被扇形挡手(scrollTop>0)', scrolled > 0]);
  await page.screenshot({ path: 'design-glass/references/v6-home-scrolled.png' });

  console.log('\nCHECKS:');
  let pass = true;
  for (const [name, ok] of checks) { console.log((ok ? 'PASS ' : 'FAIL ') + name); if (!ok) pass = false; }
  console.log('\nCONSOLE ERRORS:', errors.length);
  if (errors.length) errors.forEach(e => console.log('  ' + e));
  console.log('\nRESULT:', pass && errors.length === 0 ? 'ALL PASS' : 'FAILED');

  await browser.close();
  process.exit(pass && errors.length === 0 ? 0 : 1);
})();
