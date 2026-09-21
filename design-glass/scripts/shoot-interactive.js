const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-interactive.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter','--use-gl=angle','--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(400);
  await page.screenshot({ path: '../references/interactive/01-splash.png' });
  await page.click('#enterBtn'); await page.waitForTimeout(800);
  await page.screenshot({ path: '../references/interactive/02-home.png' });
  // open a song -> player
  await page.click('#home .song-row'); await page.waitForTimeout(850);
  await page.screenshot({ path: '../references/interactive/03-player.png' });
  // close -> back home, then search tab
  await page.click('#closePlayer'); await page.waitForTimeout(800);
  await page.click('#home .bn-item[data-tab="search"]'); await page.waitForTimeout(700);
  await page.screenshot({ path: '../references/interactive/04-search.png' });
  await browser.close();
  console.log('shots done');
})();
