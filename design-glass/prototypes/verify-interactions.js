const { chromium } = require('playwright');
const path = require('path');

(async () => {
  const browser = await chromium.launch({ headless: true });
  const page = await browser.newPage({ viewport: { width: 414, height: 896 } });
  const results = [];

  try {
    page.on('console', msg => console.log('PAGE:', msg.text()));
    page.on('pageerror', err => console.log('PAGE ERROR:', err.message));

    await page.goto('http://localhost:8099/prototype-v3.html', { waitUntil: 'networkidle' });
    await page.waitForTimeout(1000);

    await page.screenshot({ path: path.join(__dirname, 'verify-01-home.png') });
    results.push('01 首页截图完成');

    const onboardingVisible = await page.evaluate(() => {
      const ob = document.getElementById('onboarding');
      return ob && !ob.classList.contains('hidden') && window.getComputedStyle(ob).display !== 'none';
    });
    if (onboardingVisible) throw new Error('Onboarding 仍然挡住页面');
    results.push('02 Onboarding 已隐藏 ✓');

    const homeActive = await page.evaluate(() => document.getElementById('home')?.classList.contains('active'));
    if (!homeActive) throw new Error('首页未显示');
    results.push('03 首页已显示 ✓');

    // 点击扇形卡片（用 dispatchEvent 避免被 pointer drag 判定吞掉）
    const fanCard = await page.locator('.fan-card').first();
    await fanCard.waitFor({ state: 'visible' });
    await page.evaluate(() => {
      const card = document.querySelector('.fan-card');
      if (card) card.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, clientX: 0, clientY: 0 }));
    });
    await page.waitForTimeout(900);
    await page.screenshot({ path: path.join(__dirname, 'verify-02-fan-click.png') });
    results.push('04 扇形卡片点击完成');

    const subVisible = await page.evaluate(() => document.getElementById('subPage')?.classList.contains('show'));
    if (!subVisible) throw new Error('点击扇形后二级页未显示');
    results.push('05 扇形点击 → 二级页已显示 ✓');

    // 点击返回
    await page.locator('#closeSub').click();
    await page.waitForTimeout(700);
    const subHidden = await page.evaluate(() => !document.getElementById('subPage')?.classList.contains('show'));
    if (!subHidden) throw new Error('二级页未返回');
    results.push('06 二级页返回 ✓');

    // 点击资料库 tab
    const libraryTab = await page.locator('[data-tab="library"]').first();
    await libraryTab.click();
    await page.waitForTimeout(600);
    await page.screenshot({ path: path.join(__dirname, 'verify-03-library.png') });
    results.push('07 资料库 Tab 点击完成');

    const libraryActive = await page.evaluate(() => document.getElementById('library')?.classList.contains('active'));
    if (!libraryActive) throw new Error('资料库 Tab 未激活');
    results.push('08 资料库 Tab 已激活 ✓');

    // 点击资料库里的本地歌曲入口
    const localTile = await page.locator('[data-page="local"]').first();
    if (localTile) {
      await localTile.click();
      await page.waitForTimeout(900);
      await page.screenshot({ path: path.join(__dirname, 'verify-04-local.png') });
      const localSubVisible = await page.evaluate(() => document.getElementById('subPage')?.classList.contains('show'));
      if (!localSubVisible) throw new Error('资料库本地歌曲入口未打开二级页');
      results.push('09 资料库 → 本地歌曲 二级页已显示 ✓');
    } else {
      results.push('09 未找到本地歌曲入口');
    }

    // 切换背景色板
    await page.locator('#closeSub').click();
    await page.waitForTimeout(600);
    const settingTab = await page.locator('[data-tab="settings"]').first();
    await settingTab.click();
    await page.waitForTimeout(600);
    const swatch = await page.locator('#bgSwatches .bg-sw').nth(2);
    await swatch.click();
    await page.waitForTimeout(300);
    const bgChanged = await page.evaluate(() => {
      const bg = getComputedStyle(document.documentElement).getPropertyValue('--app-bg');
      return bg.includes('#D6E4F0'); // 晨雾预设
    });
    if (!bgChanged) throw new Error('背景色板点击未生效');
    results.push('10 背景色板切换 ✓');

    await page.screenshot({ path: path.join(__dirname, 'verify-05-settings-bg.png') });

    console.log('全部交互验证通过：');
    results.forEach(r => console.log('  ' + r));
  } catch (e) {
    console.error('验证失败：', e.message);
    await page.screenshot({ path: path.join(__dirname, 'verify-error.png') });
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
