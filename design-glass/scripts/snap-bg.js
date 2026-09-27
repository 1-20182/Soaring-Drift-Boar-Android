const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const file = 'file://' + path.resolve(__dirname, '..', 'prototypes', 'prototype-v3.html').replace(/\\/g, '/');
  const browser = await chromium.launch({ args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 430, height: 932 } });
  await page.goto(file);
  await page.waitForTimeout(500);
  // dismiss splash
  const enter = await page.$('#enterBtn');
  if (enter) { await enter.click(); await page.waitForTimeout(700); }
  // home with pink-gold software background
  await page.screenshot({ path: path.resolve(__dirname, '..', 'references', 'v9-home-bg.png') });
  // open player via search tab (hot list is the most reliable data-song click target)
  const searchNav = await page.$('#navHome .bn-item[data-tab="search"]');
  if (searchNav) { await searchNav.click(); await page.waitForTimeout(700); }
  const song = await page.$('#hotList .song-row');
  if (song) { await song.click(); }
  await page.waitForTimeout(1400); // let ripple + video start
  await page.screenshot({ path: path.resolve(__dirname, '..', 'references', 'v9-player-video.png') });
  console.log('snapped home + player');
  await browser.close();
})();
