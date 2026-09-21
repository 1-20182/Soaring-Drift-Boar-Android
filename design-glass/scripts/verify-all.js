const { chromium } = require('playwright');
const path = 'file://' + require('path').resolve(__dirname, '../prototypes/prototype-v3.html');

(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader', '--no-sandbox']
  });
  const page = await browser.newPage({ viewport: { width: 460, height: 920 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR: ' + e.message));

  await page.goto(path);
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  // 1) topbar is NOT floating glass: backdrop-filter should be none, bg solid white
  const topbar = await page.evaluate(() => {
    const t = document.querySelector('#home .topbar');
    const cs = getComputedStyle(t);
    return { backdrop: cs.backdropFilter || cs.webkitBackdropFilter, bg: cs.backgroundColor, bb: cs.borderBottomWidth };
  });

  // 2) fan regression on home
  const fan = await page.evaluate(() => ({
    count: document.querySelectorAll('#fanStage .fan-card').length,
    centerScale: getComputedStyle(document.querySelector('#fanStage .fan-card.is-active')).transform
  }));

  // helper to switch tab and read stacks
  async function checkStacks(tab) {
    await page.evaluate(t => {
      document.querySelector(`.bn-item[data-tab="${t}"]`).click();
    }, tab);
    await page.waitForTimeout(450);
    return await page.evaluate(() => {
      const out = {};
      document.querySelectorAll('.screen.active .stack-list').forEach((list, i) => {
        const items = [...list.querySelectorAll('.stack-item')];
        const transforms = items.map(it => getComputedStyle(it).transform);
        const applied = transforms.filter(t => t && t !== 'none').length;
        out['list' + i] = { count: items.length, appliedTransforms: applied };
      });
      return out;
    });
  }

  const homeStacks = await checkStacks('home');
  const searchStacks = await checkStacks('search');
  const libStacks = await checkStacks('library');
  const setStacks = await checkStacks('settings');

  // settings reachable + deck present
  const settingsInfo = await page.evaluate(() => ({
    active: document.getElementById('settings').classList.contains('active'),
    deck: !!document.querySelector('#settings .pl-stack'),
    title: document.querySelector('#settings .topbar .ttl')?.textContent
  }));

  // go back home
  await page.evaluate(() => document.querySelector('.bn-item[data-tab="home"]').click());
  await page.waitForTimeout(400);

  console.log(JSON.stringify({
    errors,
    topbar,
    fan,
    homeStacks, searchStacks, libStacks, setStacks,
    settingsInfo
  }, null, 2));

  await browser.close();
  if (errors.length) process.exit(2);
})();
