import { type Page, expect } from '@playwright/test';

/**
 * The side menu is a rail of group headers and a side panel (ADR-0028): an entry is in the page only while its group's panel is
 * open, and the panel closes when an entry is chosen. Open the group that holds the entry (the header carries `aria-expanded`) and
 * click it. An entry listed in two groups (the books) is opened from the first.
 */
export async function openMenuEntry(page: Page, id: string): Promise<void> {
  const head = page.locator(`[data-group-head][data-entries~="${id}"]`).first();
  await head.waitFor();
  if ((await head.getAttribute('aria-expanded')) !== 'true') await head.click();
  await page.locator(`[data-menu="${id}"]`).first().click();
}

/** The entries every signed-in user has, with no permission (`rail.ts`, `ALWAYS`): left out of `menuIds`. */
const ALWAYS_IDS = ['pending', 'executive-home', 'fx-rates', 'integrations-centre', 'my-account'];

/**
 * The ids of every screen the user's menu offers, open group or not, without "Por atender", "Inicio ejecutivo", "Tipo de cambio ·
 * Banguat" (slice 16a), "Centro de integraciones" (slice 23c) and "Mi cuenta" (`rail.ts`,
 * `ALWAYS`): read from the groups'
 * headings, which list their built entries. "Próximamente" entries are not among them.
 */
export async function menuIds(page: Page): Promise<string[]> {
  await expect(page.locator('[data-testid="company-name"]')).toBeVisible();
  const lists = await page
    .locator('[data-group-head]')
    .evaluateAll((heads) => heads.map((head) => head.getAttribute('data-entries') ?? ''));
  return [...new Set(lists.flatMap((list) => list.split(' ')).filter((id) => id && !ALWAYS_IDS.includes(id)))].sort();
}

/**
 * The entry is the active one (ADR-0028): its group's header carries `data-current` and, with the panel open, the entry
 * `aria-current="page"`. The panel closes on navigation, so this opens it, checks, and presses Escape, leaving the page as it was.
 */
export async function expectCurrentEntry(page: Page, id: string): Promise<void> {
  const head = page.locator(`[data-group-head][data-entries~="${id}"][data-current]`).first();
  await expect(head).toBeVisible();
  if ((await head.getAttribute('aria-expanded')) !== 'true') await head.click();
  await expect(page.locator(`[data-menu="${id}"]`)).toHaveAttribute('aria-current', 'page');
  await page.keyboard.press('Escape');
  await expect(head).toHaveAttribute('aria-expanded', 'false');
}
