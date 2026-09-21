const { chromium } = require('playwright');
(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  await page.goto('file:///D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');
  await page.waitForTimeout(300);
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  // find stackList position and scroll so it's centered, capture parallax
  await page.evaluate(() => {
    const el = document.getElementById('stackList');
    const top = el.getBoundingClientRect().top + document.getElementById('homeScroll').scrollTop - 200;
    document.getElementById('homeScroll').scrollTop = top;
  });
  await page.waitForTimeout(500);
  const phone = await page.$('#phone');
  await phone.screenshot({ path: 'D:/melodyflow-android/design-glass/references/v3-parallax.png' });

  // library deck collapsed
  await page.evaluate(() => document.querySelector('.bn-item[data-tab="library"]').click());
  await page.waitForTimeout(600);
  await phone.screenshot({ path: 'D:/melodyflow-android/design-glass/references/v3-deck-collapsed.png' });

  // expand deck
  await page.evaluate(() => document.querySelector('.pl-stack').click());
  await page.waitForTimeout(700);
  await phone.screenshot({ path: 'D:/melodyflow-android/design-glass/references/v3-deck-expanded.png' });

  await browser.close();
  console.log('shots done');
})();
