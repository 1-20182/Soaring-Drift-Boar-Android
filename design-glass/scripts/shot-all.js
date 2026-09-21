const { chromium } = require('playwright');
const path = 'file://' + require('path').resolve(__dirname, '../prototypes/prototype-v3.html');
const out = p => require('path').resolve(__dirname, '../references/' + p);

(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 460, height: 920 }, deviceScaleFactor: 2 });
  await page.goto(path);
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  // HOME top (connected header + greeting + fan)
  await page.screenshot({ path: out('v4-home-top.png') });

  // SETTINGS top
  await page.evaluate(() => document.querySelector('.bn-item[data-tab="settings"]').click());
  await page.waitForTimeout(500);
  await page.screenshot({ path: out('v4-settings-top.png') });

  // SETTINGS scrolled to show parallax stacks
  await page.evaluate(() => { const s = document.querySelector('#settings .scroll'); s.scrollTop = 240; });
  await page.waitForTimeout(400);
  await page.screenshot({ path: out('v4-settings-stack.png') });

  // SEARCH with stacks
  await page.evaluate(() => document.querySelector('.bn-item[data-tab="search"]').click());
  await page.waitForTimeout(500);
  await page.evaluate(() => { const s = document.querySelector('#search .scroll'); s.scrollTop = 200; });
  await page.waitForTimeout(400);
  await page.screenshot({ path: out('v4-search-stack.png') });

  await browser.close();
  console.log('shots done');
})();
