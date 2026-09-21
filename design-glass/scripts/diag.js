const { chromium } = require('playwright');
const path = 'file://' + require('path').resolve('D:/melodyflow-android/design-glass/prototypes/prototype-v3.html');

(async () => {
  const browser = await chromium.launch({
    args: ['--enable-features=BackdropFilter', '--use-gl=angle', '--use-angle=swiftshader']
  });
  const page = await browser.newPage({ viewport: { width: 440, height: 920 }, deviceScaleFactor: 2 });
  const logs = [];
  page.on('console', m => logs.push(m.type() + ': ' + m.text()));
  page.on('pageerror', e => logs.push('PAGEERR: ' + e.message));

  await page.goto(path);
  await page.click('#enterBtn');
  await page.waitForTimeout(400);

  await page.click('#navHome .bn-item[data-tab="settings"]');
  await page.waitForTimeout(800);
  // try physical click
  await page.addStyleTag({ content: '.stack-list{perspective:1100px !important;transform-style:flat !important}' });
  await page.evaluate(()=>{
    document.addEventListener('click', function cap(e){
      console.log('CLICK-TARGET', e.target.className || e.target.id || e.target.tagName, 'closestStack=', !!e.target.closest('.stack-item'));
      document.removeEventListener('click', cap, true);
    }, true);
  });
  await page.click('#settings #settingsStack .stack-item');
  await page.waitForTimeout(300);
  const afterPhysical = await page.evaluate(()=>document.getElementById('subPage').classList.contains('show'));
  // try programmatic click
  await page.evaluate(()=>document.querySelector('#settings #settingsStack .stack-item').click());
  await page.waitForTimeout(500);
  const afterProgrammatic = await page.evaluate(()=>document.getElementById('subPage').classList.contains('show'));

  const info = await page.evaluate(() => {
    const sub = document.getElementById('subPage');
    const cs = getComputedStyle(sub);
    const closeSub = document.getElementById('closeSub');
    const r = closeSub.getBoundingClientRect();
    const cx = r.left + r.width / 2, cy = r.top + r.height / 2;
    const elAt = document.elementFromPoint(cx, cy);
    const settings = document.getElementById('settings');
    return {
      subClass: sub.className,
      subClipPath: cs.clipPath,
      subZIndex: cs.zIndex,
      subPointerEvents: cs.pointerEvents,
      settingsClass: settings.className,
      settingsZIndex: getComputedStyle(settings).zIndex,
      settingsPointerEvents: getComputedStyle(settings).pointerEvents,
      settingsTransform: getComputedStyle(settings).transform,
      closeSubRect: { x: r.left, y: r.top, w: r.width, h: r.height },
      elAtCloseSub: elAt ? (elAt.id || elAt.className || elAt.tagName) : null,
      elAtCloseSubClosestSection: elAt ? (elAt.closest('section')?.id || 'none') : null
    };
  });
  console.log(JSON.stringify({ ...info, afterPhysical, afterProgrammatic }, null, 2));
  console.log('--- console logs ---');
  console.log(logs.join('\n'));
  await browser.close();
})();
