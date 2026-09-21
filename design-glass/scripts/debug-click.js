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
  const info = await page.evaluate(() => {
    const bn = document.querySelector('#home .bottomnav');
    const item = document.querySelector('#home .bn-item[data-tab="search"]');
    const cs = getComputedStyle(bn);
    const r = item.getBoundingClientRect();
    const phone = document.getElementById('phone').getBoundingClientRect();
    // hit-test at item center
    const cx = r.left + r.width/2, cy = r.top + r.height/2;
    const hit = document.elementFromPoint(cx, cy);
    return {
      bottomnavHeight: cs.height, bottomnavDisplay: cs.display,
      itemRect: {x:r.x,y:r.y,w:r.width,h:r.height},
      phoneRect: {x:phone.x,y:phone.y,w:phone.width,h:phone.height},
      hitTag: hit ? (hit.id||hit.className) : null,
      hitIsItemOrChild: hit ? (hit===item || item.contains(hit)) : false
    };
  });
  console.log(JSON.stringify(info, null, 2));
  await browser.close();
})();
