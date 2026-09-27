const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-v3.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter','--use-gl=angle','--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR: ' + e.message));
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(400);

  // greeting red line present
  const greet = await page.$eval('#greet', e => e.textContent);
  const sub = await page.$eval('#greetSub', e => e.textContent);
  console.log('greeting:', greet, '| sub:', sub);

  await page.click('#enterBtn');
  await page.waitForTimeout(800);
  console.log('home visible:', await page.isVisible('#home'));

  // tab switch
  await page.click('#navHome .bn-item[data-tab="search"]');
  await page.waitForTimeout(600);
  console.log('search active:', await page.isVisible('#search'), '| home hidden opacity:', await page.$eval('#home', e => getComputedStyle(e).opacity));
  await page.click('#navSearch .bn-item[data-tab="home"]');
  await page.waitForTimeout(500);

  // open player via song row -> measure circular reveal midpoint
  const before = await page.$eval('#player', e => getComputedStyle(e).clipPath);
  await page.click('#home .song-row');
  await page.waitForTimeout(300);
  const mid = await page.$eval('#player', e => getComputedStyle(e).clipPath);
  await page.waitForTimeout(500);
  const after = await page.$eval('#player', e => getComputedStyle(e).clipPath);
  console.log('clip before:', before, '| mid:', mid, '| after:', after);

  // hero cover matches source art
  const heroArt = await page.$eval('#player .hero-cover .cl-a', e => e.className);
  console.log('hero cover class:', heroArt);

  // close -> reverse
  await page.click('#closePlayer');
  await page.waitForTimeout(700);
  const closed = await page.$eval('#player', e => getComputedStyle(e).clipPath);
  console.log('clip after close:', closed, '| player open:', await page.$eval('#player', e => e.classList.contains('open')));

  // mini player also opens
  await page.click('#miniHome');
  await page.waitForTimeout(700);
  console.log('mini opened player:', await page.$eval('#player', e => e.classList.contains('open')));
  await page.click('#closePlayer');
  await page.waitForTimeout(700);

  // feature tile opens player (placeholder)
  await page.click('#home .tile[data-feat="一起听歌"]');
  await page.waitForTimeout(700);
  console.log('tile opened player:', await page.$eval('#player', e => e.classList.contains('open')));

  console.log('CONSOLE ERRORS:', errors.length ? errors : 'none');
  await browser.close();
})();
