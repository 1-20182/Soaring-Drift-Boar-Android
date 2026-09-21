const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const file = 'file://' + path.resolve(__dirname, '..', 'prototypes', 'prototype-v3.html').replace(/\\/g, '/');
  const browser = await chromium.launch({ args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 430, height: 932 } });
  const errs = [];
  page.on('console', m => { if (m.type() === 'error') errs.push(m.text()); });
  page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message));
  await page.goto(file);
  await page.waitForTimeout(600);
  const info = await page.evaluate(() => {
    const cs = getComputedStyle(document.documentElement);
    const phone = document.getElementById('phone');
    const pcs = getComputedStyle(phone);
    const video = document.querySelector('#player .player-video');
    const player = document.getElementById('player');
    return {
      appBgVar: cs.getPropertyValue('--app-bg').trim(),
      phoneBg: pcs.backgroundImage,
      videoPresent: !!video,
      videoSrc: video ? (video.currentSrc || (video.querySelector('source') && video.querySelector('source').src)) : null,
      playerBg: getComputedStyle(player).backgroundColor,
    };
  });
  console.log(JSON.stringify({ info, errors: errs }, null, 2));
  await browser.close();
})();
