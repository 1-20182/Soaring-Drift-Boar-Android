const { chromium } = require('playwright');
(async () => {
  const errors = [];
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 900, height: 900 }, deviceScaleFactor: 2 });
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR: ' + e.message));
  await page.goto('file:///D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');
  await page.waitForTimeout(300);

  // enter home
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  // --- parallax stack: scroll home and check transforms vary ---
  await page.evaluate(() => { document.getElementById('homeScroll').scrollTop = 700; });
  await page.waitForTimeout(400);
  const stack = await page.evaluate(() => {
    const items = [...document.querySelectorAll('#stackList .stack-item')];
    return items.map(it => ({
      op: parseFloat(getComputedStyle(it).opacity),
      hasT: it.style.transform && it.style.transform !== 'none' && it.style.transform.length > 4
    }));
  });

  // --- library overlay deck: expand toggle ---
  await page.evaluate(() => { document.querySelector('.bn-item[data-tab="library"]').click(); });
  await page.waitForTimeout(500);
  const before = await page.evaluate(() => {
    const s = document.querySelector('.pl-stack');
    const c = s.querySelector('.psc:nth-child(1)');
    return getComputedStyle(c).transform;
  });
  await page.evaluate(() => { document.querySelector('.pl-stack').click(); });
  await page.waitForTimeout(650);
  const expanded = await page.evaluate(() => document.querySelector('.pl-stack').classList.contains('expanded'));
  const after = await page.evaluate(() => {
    const s = document.querySelector('.pl-stack');
    const c = s.querySelector('.psc:nth-child(1)');
    return getComputedStyle(c).transform;
  });

  await browser.close();
  console.log(JSON.stringify({
    errors,
    stackCount: stack.length,
    stackAllTransformed: stack.every(s => s.hasT),
    stackOpacityVaries: new Set(stack.map(s => s.op.toFixed(2))).size > 1,
    deckExpanded: expanded,
    deckTransformChanged: before !== after
  }, null, 2));
})();
