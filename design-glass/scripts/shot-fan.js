const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');
  const browser = await chromium.launch({ args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox'] });
  const page = await browser.newPage({ viewport: { width: 460, height: 920 }, deviceScaleFactor: 2 });
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(300);
  await page.click('#enterBtn').catch(() => {});
  await page.waitForTimeout(700);
  // drag a bit so a couple side cards peek, then settle on a non-edge active
  const box = await page.locator('#fanStage').boundingBox();
  const cx = box.x + box.width / 2, cy = box.y + box.height / 2;
  await page.mouse.move(cx, cy); await page.mouse.down();
  await page.mouse.move(cx + 90, cy, { steps: 10 }); await page.mouse.up();
  await page.waitForTimeout(700);
  await page.screenshot({ path: 'D:/melodyflow-android/design-glass/references/v3-fan.png' });
  await browser.close();
  console.log('shot saved');
})();
