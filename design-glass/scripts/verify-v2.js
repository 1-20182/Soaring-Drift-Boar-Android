const { chromium } = require('playwright');
const path = require('path');
(async () => {
  const fileUrl = 'file://' + path.resolve('../prototypes/prototype-v2.html');
  const browser = await chromium.launch({ headless: true, args: ['--enable-features=BackdropFilter','--use-gl=angle','--use-angle=swiftshader'] });
  const page = await browser.newPage({ viewport: { width: 900, height: 1000 }, deviceScaleFactor: 2 });
  const errors = [];
  page.on('console', m => { if (m.type()==='error') errors.push(m.text()); });
  page.on('pageerror', e => errors.push('PAGEERR: '+e.message));
  await page.goto(fileUrl, { waitUntil: 'networkidle' });
  await page.waitForTimeout(300);

  // greeting red line present?
  const greet = await page.$eval('#greet', e => e.textContent);
  const REDLINE = ["早上好呀主人～☀️","早安～新的一天开始啦！🌟","早上好！今天也要元气满满哦～✨","早安～微风和旋律都在等你呢！","早上好呀～用一首歌唤醒今天吧！🎶","中午好呀～该吃午饭啦！🍜","午安～记得休息一下哦！💕","中午好！吃饱了才有力气听歌呀～😋","午安～让音乐陪你度过悠闲午休吧！","中午好呀～饭后听首歌最舒服啦～💤","下午好呀～来首好歌提提神？🎵","午安～人家陪你度过下午时光！💖","下午好！继续加油哦～🌟","下午好～来杯下午茶配音乐如何？☕","午后时光～让人家的旋律驱赶困意吧！","晚上好呀～今天辛苦啦！🌙","晚上好～让人家陪你放松一下吧！✨","晚上好！今晚想听什么歌呀？🎶","晚上好～夜色温柔，音乐更配哦！","晚安前再来一首吧～人家舍不得你走！🥺"];
  const isRedline = REDLINE.includes(greet);
  const sub = await page.$eval('#greetSub', e => e.textContent);
  console.log('greeting:', greet, '| redline?', isRedline, '| sub:', sub);

  await page.click('#enterBtn');
  await page.waitForTimeout(700);
  console.log('home active:', await page.isVisible('#home'));

  // tab switch
  await page.click('#navHome .bn-item[data-tab="search"]');
  await page.waitForTimeout(600);
  console.log('search active:', await page.isVisible('#search'), '| home hidden:', (await page.$eval('#home', e=>getComputedStyle(e).opacity))==='0');

  await page.click('#navSearch .bn-item[data-tab="home"]');
  await page.waitForTimeout(500);

  // open player via song row -> circular reveal
  await page.click('#home .song-row');
  await page.waitForTimeout(120);
  const midClip = await page.$eval('#player', e => getComputedStyle(e).clipPath);
  await page.waitForTimeout(800);
  const open = await page.$eval('#player', e => e.classList.contains('open'));
  console.log('player clip mid:', midClip, '| open:', open);
  // shared element art
  const heroArt = await page.$eval('#player .hero-cover .cl-a', e => e.className);
  console.log('hero art:', heroArt);

  await page.click('#closePlayer');
  await page.waitForTimeout(800);
  console.log('player closed:', !(await page.$eval('#player', e=>e.classList.contains('open'))));

  // mini player trigger
  await page.click('#home .miniplayer');
  await page.waitForTimeout(800);
  console.log('mini->player open:', await page.$eval('#player', e=>e.classList.contains('open')));
  await page.click('#closePlayer');
  await page.waitForTimeout(700);

  console.log('CONSOLE ERRORS:', errors.length ? errors : 'none');
  await browser.close();
})();
