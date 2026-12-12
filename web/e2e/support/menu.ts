import { type Page, expect } from '@playwright/test';

/**
 * The side menu is an accordion (ADR-0020): an entry is in the page only while its group is open. Open the group that holds the
 * entry (the one open stays open) and click it. An entry listed in two groups (the books) is opened from the first.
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
