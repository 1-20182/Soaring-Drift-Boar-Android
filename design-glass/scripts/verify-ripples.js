const { chromium } = require('playwright');
const path = 'file://' + require('path').resolve('D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');
const OUT = 'D:/melodyflow-android/design-glass/references';

(async () => {
  const errors = [];
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader']
  });
  const page = await browser.newPage({ viewport: { width: 440, height: 920 }, deviceScaleFactor: 2 });
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR: ' + e.message));

  const goHome = async () => {
    // ensure home tab active so home sections are clickable; click the home
    // button that lives inside whichever screen is currently active (visible)
    if (await page.evaluate(() => document.getElementById('home').classList.contains('active'))) return;
    await page.click('.screen.active .bn-item[data-tab="home"]');
    await page.waitForTimeout(600);
  };

  await page.goto(path);
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  // 1) new sections present
  const radioCount = await page.locator('#home .radio-card').count();
  const chartCount = await page.locator('#chartStack .stack-item').count();
  const fanCount = await page.locator('#fanStage .fan-card').count();

  // 2) settings entry ripples from 设置
  await page.click('#navHome .bn-item[data-tab="settings"]');
  await page.waitForTimeout(250);
  const settingsMidClip = await page.evaluate(() => getComputedStyle(document.getElementById('settings')).clipPath);
  await page.waitForTimeout(500);
  const settingsActive = await page.evaluate(() => document.getElementById('settings').classList.contains('active'));
  const settingsClip = await page.evaluate(() => getComputedStyle(document.getElementById('settings')).clipPath);
  await page.screenshot({ path: OUT + '/v5-settings.png' });

  // 3) settings sub-item -> tertiary page
  await page.click('#settings #settingsStack .stack-item');
  await page.waitForTimeout(700);
  const subTitle1 = await page.locator('#subTitle').textContent();
  const subShown1 = await page.evaluate(() => document.getElementById('subPage').classList.contains('show'));
  await page.screenshot({ path: OUT + '/v5-sub-settings.png' });
  await page.click('#closeSub');
  await page.waitForTimeout(700);

  // 4) 个性电台 -> secondary page
  await goHome();
  await page.click('#home .radio-card[data-feat="网易云电台"]');
  await page.waitForTimeout(700);
  const subTitle2 = await page.locator('#subTitle').textContent();
  const subShown2 = await page.evaluate(() => document.getElementById('subPage').classList.contains('show'));
  await page.screenshot({ path: OUT + '/v5-sub-radio.png' });

  // 5) 排行榜 -> secondary page (has songs) then into player (tertiary round-trip)
  await page.click('#closeSub');
  await page.waitForTimeout(600);
  await goHome();
  await page.evaluate(() => document.getElementById('homeScroll').scrollTo(0, 9999));
  await page.waitForTimeout(300);
  await page.click('#chartStack .stack-item[data-feat="飙升榜"]');
  await page.waitForTimeout(700);
  const subTitle3 = await page.locator('#subTitle').textContent();
  const subShown3 = await page.evaluate(() => document.getElementById('subPage').classList.contains('show'));

  const songCount = await page.locator('#subBody .song-row').count();
  let playerOpen = false, playerTitle = '';
  if (songCount > 0) {
    await page.click('#subBody .song-row');
    await page.waitForTimeout(700);
    playerOpen = await page.evaluate(() => document.getElementById('player').classList.contains('open'));
    playerTitle = await page.locator('#player .ptitle').textContent();
    await page.screenshot({ path: OUT + '/v5-player-from-sub.png' });
    if (playerOpen) { await page.click('#closePlayer'); await page.waitForTimeout(700); }
    // back to secondary after closing player
    const backToSub = await page.evaluate(() => document.getElementById('subPage').classList.contains('show'));
    var returnedToSub = backToSub;
  }

  console.log(JSON.stringify({
    errors, radioCount, chartCount, fanCount,
    settingsMidClip, settingsActive, settingsClip,
    subTitle1, subShown1, subTitle2, subShown2,
    subTitle3, subShown3, songCount, playerOpen, playerTitle,
    returnedToSub: typeof returnedToSub !== 'undefined' ? returnedToSub : null
  }, null, 2));

  await browser.close();
})();
