const { chromium } = require('playwright');
const path = require('path');

(async () => {
  const file = 'file://' + path.resolve(__dirname, '..', 'prototypes', 'prototype-v3.html').replace(/\\/g, '/');
  const browser = await chromium.launch({ args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader'] });
  const ctx = await browser.newContext({ viewport: { width: 480, height: 920 }, deviceScaleFactor: 2 });
  const page = await ctx.newPage();
  const errs = [];
  page.on('console', m => { if (m.type() === 'error') errs.push(m.text()); });
  page.on('pageerror', e => errs.push(String(e)));

  const ok = (n, c) => { console.log((c ? 'PASS' : 'FAIL') + '  ' + n); if (!c) process.exitCode = 1; };
  const sleep = ms => new Promise(r => setTimeout(r, ms));
  const REF = p => path.resolve(__dirname, '..', 'references', p);
  const goSettings = async () => {
    await page.evaluate(() => {
      const b = document.querySelector('.screen.active .bottomnav .bn-item[data-tab="settings"]')
              || document.querySelector('#navSet .bn-item[data-tab="settings"]');
      b.click();
    });
    await sleep(900);
  };
  const goHome = async () => {
    await page.evaluate(() => {
      const b = document.querySelector('.screen.active .bottomnav .bn-item[data-tab="home"]')
              || document.querySelector('#navHome .bn-item[data-tab="home"]');
      b.click();
    });
    await sleep(800);
  };

  await page.goto(file);
  await page.waitForTimeout(400);
  await page.click('#enterBtn');
  await page.waitForTimeout(400);

  await goSettings();

  const swatches = await page.evaluate(() => {
    const wrap = document.getElementById('bgSwatches');
    if (!wrap) return { n: 0 };
    return { n: wrap.querySelectorAll('.bg-sw').length, names: [...wrap.querySelectorAll('.bg-sw .nm')].map(e => e.textContent) };
  });
  ok('色板渲染 8 个官方预设', swatches.n === 8);
  ok('预设含 粉金/蜜桃/晨雾/薄荷/暮光/琥珀/雾粉/云白', swatches.names.join(',') === '粉金,蜜桃,晨雾,薄荷,暮光,琥珀,雾粉,云白');

  const beforeBg = await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--app-bg').trim());

  await page.evaluate(() => {
    const el = [...document.querySelectorAll('#bgSwatches .bg-sw')].find(s => s.dataset.id === 'mint');
    el.click();
  });
  await sleep(250);
  const afterBg = await page.evaluate(() => getComputedStyle(document.documentElement).getPropertyValue('--app-bg').trim());
  const selMint = await page.evaluate(() => document.querySelector('#bgSwatches .bg-sw.sel')?.dataset.id);
  ok('点选薄荷后 --app-bg 实时变化', beforeBg !== afterBg && afterBg.includes('CDEAF0'));
  ok('薄荷被标记为选中', selMint === 'mint');

  const lsVal = await page.evaluate(() => localStorage.getItem('mf-bg'));
  ok('选择已写入 localStorage(mf-bg=mint)', lsVal === 'mint');

  // snapshot: settings with swatches — scroll bgSwatches into view first
  await page.evaluate(() => { document.querySelector('#bgSwatches').scrollIntoView({ block: 'center' }); });
  await sleep(300);
  await page.screenshot({ path: REF('v10-bg-swatches.png') });

  // reload → should restore mint (persistence)
  await page.reload();
  await page.waitForTimeout(400);
  await page.click('#enterBtn');
  await page.waitForTimeout(300);
  await goSettings();
  const restored = await page.evaluate(() => document.querySelector('#bgSwatches .bg-sw.sel')?.dataset.id);
  ok('刷新后仍为薄荷(记忆保持)', restored === 'mint');

  // go home, apply mint for effect shot
  await goHome();
  await page.evaluate(() => { const e=[...document.querySelectorAll('#bgSwatches .bg-sw')].find(s=>s.dataset.id==='mint'); });
  await page.screenshot({ path: REF('v10-home-mint.png') });

  // apply pinkgold and snapshot home
  await page.evaluate(() => {
    const el = [...document.querySelectorAll('#bgSwatches .bg-sw')].find(s => s.dataset.id === 'pinkgold');
    el.click();
  });
  await sleep(250);
  await page.screenshot({ path: REF('v10-home-pinkgold.png') });

  ok('0 console errors', errs.length === 0);
  if (errs.length) console.log('ERRORS:', errs.slice(0, 5));

  await browser.close();
})();
