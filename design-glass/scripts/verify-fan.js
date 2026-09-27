const { chromium } = require('playwright');
const path = require('path');

(async () => {
  const fileUrl = 'file://' + path.resolve('D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 460, height: 920 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));

  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(400);

  // enter from splash
  await page.click('#enterBtn').catch(() => {});
  await page.waitForTimeout(600);

  const cardCount = await page.locator('#fanStage .fan-card').count();
  const activeInfo = await page.evaluate(() => {
    const cards = [...document.querySelectorAll('#fanStage .fan-card')];
    const active = cards.find(c => c.classList.contains('is-active'));
    const t = active ? getComputedStyle(active).transform : null;
    // scale from matrix
    let scale = null;
    if (t && t.startsWith('matrix')) {
      const m = t.match(/matrix\(([^)]+)\)/);
      if (m) scale = parseFloat(m[1].split(',')[0]);
    }
    return { count: cards.length, activeTitle: document.getElementById('fanCapT').textContent, scale };
  });

  // click center card on a FRESH tap (no prior drag) -> player should open
  await page.evaluate(() => {
    const active = document.querySelector('#fanStage .fan-card.is-active');
    active.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true })); // resets fanWasDrag
    active.click();
  });
  await page.waitForTimeout(700);
  const playerOpen = await page.evaluate(() => document.getElementById('player').classList.contains('open'));
  const playerTitle = await page.evaluate(() => document.querySelector('#player .ptitle').textContent);
  await page.evaluate(() => document.getElementById('closePlayer').click());
  await page.waitForTimeout(700);

  // simulate a drag to the right (next cards) via mouse
  const box = await page.locator('#fanStage').boundingBox();
  const cx = box.x + box.width / 2, cy = box.y + box.height / 2;
  await page.mouse.move(cx, cy);
  await page.mouse.down();
  await page.mouse.move(cx - 180, cy, { steps: 12 });
  await page.mouse.up();
  await page.waitForTimeout(600);
  const afterDrag = await page.evaluate(() => ({
    activeTitle: document.getElementById('fanCapT').textContent,
    count: document.querySelectorAll('#fanStage .fan-card').length
  }));

  console.log(JSON.stringify({ errors, cardCount, activeInfo, playerOpen, playerTitle, afterDrag }, null, 2));
  await browser.close();
})();
