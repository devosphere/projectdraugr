import { expect, test, type Page } from '@playwright/test';

/**
 * #1203 — the Chronicle menu answers a mouse, not only a keyboard.
 *
 * The narration dock (`.playthrough-bottom`) is absolutely positioned, full-width, and follows the header in the DOM.
 * With the timeline at its tallest it reaches to within 19px of the top of a 1280x800 window, so its EMPTY grid space
 * lay over the hamburger: `elementFromPoint` at the icon's centre was the dock, every click went to it, and only
 * keyboard activation (focus does not hit-test) opened the menu. Measured in a real browser before the fix.
 *
 * Playwright's own `click()` refuses an element whose centre another element intercepts, so these fail by name on the
 * old stylesheet ("... intercepts pointer events") rather than passing on a synthetic event.
 */

const VIEWPORTS = [
  { name: 'laptop', width: 1280, height: 800 },
  { name: 'phone', width: 375, height: 812 },
];

async function enterTheWorld(page: Page) {
  await page.goto('./');
  await page.locator('.menu-button.primary').click();
  await page.getByRole('button', { name: 'OK' }).click();
  await expect(page.locator('#action')).toBeVisible();
}

/** What a pointer at the centre of `selector` actually lands on. */
async function whatTheMouseHits(page: Page, selector: string): Promise<string> {
  return page.evaluate(sel => {
    const el = document.querySelector(sel);
    if (!el) return 'missing';
    const r = el.getBoundingClientRect();
    const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
    return hit === el || (hit && el.contains(hit)) ? 'itself' : String(hit?.className || hit?.tagName);
  }, selector);
}

for (const viewport of VIEWPORTS) {
  test.describe(`${viewport.name} (${viewport.width}×${viewport.height})`, () => {
    test.use({ viewport: { width: viewport.width, height: viewport.height } });

    test('the hamburger opens and closes the menu with the mouse', async ({ page }) => {
      await enterTheWorld(page);
      const hamburger = page.getByRole('button', { name: 'Open menus' });
      expect(await whatTheMouseHits(page, '[aria-label="Open menus"]')).toBe('itself');

      await hamburger.click();
      await expect(page.getByRole('complementary', { name: 'Chronicle menu' })).toBeVisible();
      await hamburger.click();
      await expect(page.getByRole('complementary', { name: 'Chronicle menu' })).toHaveCount(0);
    });

    test('with a multi-line action half-written and a detail panel open, it still closes the menu', async ({ page }) => {
      await enterTheWorld(page);
      const composer = page.locator('#action');
      await composer.click();
      await composer.type('gather the dry branches by the stream');
      for (let i = 0; i < 4; i++) await composer.press('Shift+Enter');
      await composer.type('then build a windbreak');

      const hamburger = page.getByRole('button', { name: 'Open menus' });
      await hamburger.click();
      await page.getByRole('button', { name: 'Equipment' }).click();
      await expect(page.getByRole('button', { name: 'Back to menu' })).toBeVisible();
      await hamburger.click();
      await expect(page.getByRole('complementary', { name: 'Chronicle menu' })).toHaveCount(0);
      await expect(composer).toHaveValue(/then build a windbreak/);
    });

    test('the narration still scrolls and the composer still types under the mouse', async ({ page }) => {
      await enterTheWorld(page);
      expect(await whatTheMouseHits(page, '.narration-timeline')).toBe('itself');
      expect(await whatTheMouseHits(page, '#action')).toBe('itself');
      await page.locator('#action').click();
      await page.keyboard.type('look around');
      await expect(page.locator('#action')).toHaveValue('look around');
    });
  });
}
