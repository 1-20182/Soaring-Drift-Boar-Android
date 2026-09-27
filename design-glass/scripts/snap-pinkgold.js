const { chromium } = require('playwright-core');
const path = require('path');
const URL = 'file://' + path.resolve(__dirname, '..', 'prototypes', 'prototype-v3.html').replace(/\\/g, '/');
(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader'],
  });
  const ctx = await browser.newContext({ viewport: { width: 430, height: 904 } });
  const page = await ctx.newPage();
  page.on('console', m => { if (m.type() === 'error') console.log('PAGE-ERR:', m.text()); });
  await page.goto(URL);
  await page.waitForTimeout(400);
  // dismiss splash
  await page.click('#enterBtn').catch(() => {});
  await page.waitForTimeout(500);
  // open player by clicking a miniplayer (art-1)
  await page.click('.miniplayer[data-song="art-1"]');
  await page.waitForTimeout(900);
  // full player screenshot
  await page.screenshot({ path: 'design-glass/references/v8-player-pinkgold.png' });
  // also a zoom on player bg
  await page.screenshot({ path: 'design-glass/references/v8-player-pinkgold-zoom.png', clip: { x: 30, y: 90, width: 370, height: 760 } });
  // sanity: confirm computed background of #player
  const bg = await page.evaluate(() => getComputedStyle(document.getElementById('player')).background);
  const dim = await page.evaluate(() => getComputedStyle(document.querySelector('#player .player-dim')).background);
  const media = await page.evaluate(() => getComputedStyle(document.querySelector('#player .player-media .cl-a')).opacity);
  console.log('player bg =', bg.slice(0, 200));
  console.log('player dim =', dim.slice(0, 200));
  console.log('media opacity =', media);
  await browser.close();
})();
