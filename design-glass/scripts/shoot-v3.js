const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-v3.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter','--use-gl=angle','--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(400);
  await page.screenshot({ path: '../references/v3-proto/01-splash.png' });
  await page.click('#enterBtn'); await page.waitForTimeout(900);
  await page.screenshot({ path: '../references/v3-proto/02-home.png' });
  await page.click('#home .song-row'); await page.waitForTimeout(900);
  await page.screenshot({ path: '../references/v3-proto/03-player.png' });
  await page.click('#closePlayer'); await page.waitForTimeout(900);
  await page.click('#navHome .bn-item[data-tab="search"]'); await page.waitForTimeout(700);
  await page.screenshot({ path: '../references/v3-proto/04-search.png' });
  await browser.close();
  console.log('shots done');
})();
