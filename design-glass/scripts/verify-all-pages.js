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

  await page.goto(path);
  await page.click('#enterBtn');
  await page.waitForTimeout(500);

  const openPageKey = (key, sel) => page.evaluate(({ k, s }) => {
    const el = s ? document.querySelector(s) : document.body;
    openPage(APP_PAGES[k], el);
  }, { k: key, s: sel });
  const closePageEval = () => page.evaluate(() => closePage());

  const pages = [
    { key:'favorites',  expect:'我的收藏',  sel:'#library [data-page="favorites"]' },
    { key:'playlists',  expect:'我的歌单',  sel:'#library [data-page="playlists"]' },
    { key:'history',    expect:'历史记录',  sel:'#library [data-page="history"]' },
    { key:'artists',    expect:'关注的艺人', sel:'#library [data-page="artists"]' },
    { key:'localsongs', expect:'本地歌曲',  sel:'#library [data-page="localsongs"]' },
    { key:'cached',     expect:'已缓存',    sel:'#library [data-page="cached"]' },
    { key:'downloads',  expect:'下载管理',  sel:'#library [data-page="downloads"]' },
    { key:'storage',    expect:'存储管理',  sel:'#library [data-page="storage"]' },
    { key:'sources',    expect:'音源管理',  sel:'#settings [data-page="sources"]' },
  ];

  const results = [];
  const shot = { artists:true, sources:true, storage:true, localsongs:true, playlists:true, history:true, downloads:true, cached:true, favorites:true };

  for (const p of pages) {
    await openPageKey(p.key, p.sel);
    await page.waitForTimeout(700);
    const info = await page.evaluate(() => {
      const sub = document.getElementById('subPage');
      const bg = getComputedStyle(sub).backgroundImage;
      const bodyKids = document.getElementById('subBody').children.length;
      const firstClass = document.getElementById('subBody').firstElementChild
        ? document.getElementById('subBody').firstElementChild.className : '';
      return {
        subShown: sub.classList.contains('show'),
        subGradient: /gradient/.test(bg),
        title: document.getElementById('subTitle').textContent,
        bodyKids, firstClass
      };
    });
    results.push({ key:p.key, ...info, titleOk: info.title.includes(p.expect) });
    if (shot[p.key]) await page.screenshot({ path: OUT + '/v11-sub-' + p.key + '.png' });
    await closePageEval();
    await page.waitForTimeout(650);
  }

  // real click routing test (does tapping a tile actually open the page?)
  await page.evaluate(() => { document.querySelector('.screen.active .bn-item[data-tab="library"]').click(); });
  await page.waitForTimeout(600);
  await page.click('#library [data-page="favorites"]', { timeout: 4000 }).catch(() => {});
  await page.waitForTimeout(700);
  const realClickOpened = await page.evaluate(() => document.getElementById('subPage').classList.contains('show') && document.getElementById('subTitle').textContent.includes('我的收藏'));
  if (realClickOpened) await closePageEval();

  // multi-level: artists -> tap a cell -> songs detail (level 2)
  await openPageKey('artists', '#library [data-page="artists"]');
  await page.waitForTimeout(650);
  await page.evaluate(() => document.querySelector('#subBody .artist-cell').click());
  await page.waitForTimeout(700);
  const ml = await page.evaluate(() => ({
    lvl2Shown: document.getElementById('subPage').classList.contains('show'),
    lvl2Title: document.getElementById('subTitle').textContent,
    lvl2Songs: document.querySelectorAll('#subBody .song-row').length,
    lvl2Gradient: /gradient/.test(getComputedStyle(document.getElementById('subPage')).backgroundImage)
  }));
  await page.screenshot({ path: OUT + '/v11-sub-artist-detail.png' });
  await closePageEval(); await page.waitForTimeout(650);
  await closePageEval(); await page.waitForTimeout(650);

  // main screens must show the phone gradient (no white break)
  const screenBgs = await page.evaluate(() => {
    const out = {};
    ['home','search','library','settings'].forEach(id => {
      out[id] = getComputedStyle(document.getElementById(id)).backgroundColor + ' | ' + getComputedStyle(document.getElementById(id)).backgroundImage;
    });
    return out;
  });

  console.log(JSON.stringify({
    errors,
    pages: results,
    realClickOpened,
    multilevel: ml,
    screenBgs
  }, null, 2));

  await browser.close();
})();
