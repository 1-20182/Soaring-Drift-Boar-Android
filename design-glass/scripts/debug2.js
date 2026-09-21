const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-interactive.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(300);
  await page.click('#enterBtn');
  await page.waitForTimeout(700);
  const out = await page.evaluate(() => {
    const item = document.querySelector('#home .bn-item[data-tab="search"]');
    const r = item.getBoundingClientRect();
    const cx = r.left + r.width/2, cy = r.top + r.height/2;
    const hit = document.elementFromPoint(cx, cy);
    function chain(el){ const a=[]; while(el){ a.push(el.id?('#'+el.id):(el.className||el.tagName)); el=el.parentElement; } return a; }
    const bn = document.querySelector('#home .bottomnav');
    return {
      cx, cy,
      hitChain: chain(hit),
      itemChain: chain(item),
      itemStyle: { pe: getComputedStyle(item).pointerEvents, z: getComputedStyle(item).zIndex, op: getComputedStyle(item).opacity, vis: getComputedStyle(item).visibility },
      bnStyle: { pe: getComputedStyle(bn).pointerEvents, z: getComputedStyle(bn).zIndex, op: getComputedStyle(bn).opacity },
      homeStyle: { z: getComputedStyle(document.getElementById('home')).zIndex, op: getComputedStyle(document.getElementById('home')).opacity, overflow: getComputedStyle(document.getElementById('home')).overflow },
      playerStyle: { z: getComputedStyle(document.getElementById('player')).zIndex, pe: getComputedStyle(document.getElementById('player')).pointerEvents }
    };
  });
  console.log(JSON.stringify(out, null, 2));
  await browser.close();
})();
