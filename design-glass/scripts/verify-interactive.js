const { chromium } = require('playwright');
const path = require('path');

(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-interactive.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERROR: ' + e.message));

  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(400);

  // 1) splash + home visible
  const splashVisible = await page.isVisible('#splash');
  const homeVisible = await page.isVisible('#home');
  console.log('splash visible:', splashVisible, '| home visible:', homeVisible);

  // 2) enter app
  await page.click('#enterBtn');
  await page.waitForTimeout(700);
  const splashGone = !(await page.isVisible('#splash'));
  console.log('after enter -> splash gone:', splashGone, '| home visible:', await page.isVisible('#home'));

  // 3) switch tab to search (click the VISIBLE search-screen bottomnav)
  await page.click('#home .bn-item[data-tab="search"]');
  await page.waitForTimeout(600);
  console.log('search active:', await page.isVisible('#search'), '| home hidden(opacity):', await page.$eval('#home', e => getComputedStyle(e).opacity));

  // back to home (click visible search-screen bottomnav)
  await page.click('#search .bn-item[data-tab="home"]');
  await page.waitForTimeout(500);

  // 4) click a song row -> player open (clip-path grows)
  const row = await page.$('#home .song-row');
  await row.click();
  await page.waitForTimeout(300); // mid animation
  const clipMid = await page.$eval('#player', e => getComputedStyle(e).clipPath || e.style.clipPath);
  await page.waitForTimeout(500); // after
  const playerOpen = await page.$eval('#player', e => e.classList.contains('open'));
  const ptTitle = await page.$eval('#ptTitle', e => e.textContent);
  const heroArt = await page.$eval('#player .hero-cover .cl-a', e => e.className);
  const mediaArt = await page.$eval('#player .player-media .cl-a', e => e.className);
  console.log('player mid-clip:', clipMid);
  console.log('player open:', playerOpen, '| title:', ptTitle, '| hero art:', heroArt, '| media art:', mediaArt);

  // 5) close player
  await page.click('#closePlayer');
  await page.waitForTimeout(800);
  const playerClosed = !(await page.$eval('#player', e => e.classList.contains('open')));
  console.log('player closed (no .open):', playerClosed, '| home visible again:', await page.isVisible('#home'));

  // 6) cover switcher updates tint
  await page.click('.cover-btn[data-cover="satur"]');
  await page.waitForTimeout(200);
  const tint = await page.$eval('#stage', e => getComputedStyle(e).getPropertyValue('--cover-tint'));
  console.log('cover-tint after satur:', tint.trim());

  // 7) miniplayer opens player with ripple
  await page.click('#home .miniplayer');
  await page.waitForTimeout(300);
  console.log('player open via mini:', await page.$eval('#player', e => e.classList.contains('open')));

  console.log('CONSOLE ERRORS:', errors.length ? errors : 'NONE');
  await browser.close();
})();
