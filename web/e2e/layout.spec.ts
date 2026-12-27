import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test, type Page } from "@playwright/test";

const sizes = [
  { name: "phone-portrait", width: 390, height: 844 },
  { name: "phone-landscape", width: 844, height: 390 },
  { name: "tablet-portrait", width: 820, height: 1180 },
  { name: "tablet-landscape", width: 1180, height: 820 },
];

const invite = () => readFileSync(join(import.meta.dirname, ".invite"), "utf8");

async function noSidewaysScroll(page: Page) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
  expect(overflow, "page scrolls sideways").toBeLessThanOrEqual(1);
}

async function bigEnough(page: Page, selector: string) {
  for (const box of await page.locator(selector).evaluateAll((els) => els.filter((e) => (e as HTMLElement).offsetParent !== null).map((e) => e.getBoundingClientRect().toJSON()))) {
    expect(box.height, `${selector} is too short to tap`).toBeGreaterThanOrEqual(44);
    expect(box.width, `${selector} is too narrow to tap`).toBeGreaterThanOrEqual(44);
  }
}

for (const size of sizes) {
  test(`table works on ${size.name}`, async ({ page }, info) => {
    await page.setViewportSize({ width: size.width, height: size.height });
    await page.goto(`/${invite()}`);
    await noSidewaysScroll(page);
    await page.getByLabel("Your name").fill(`P-${size.name}`.slice(0, 32));
    await page.getByLabel("PIN").fill("2468");
    await bigEnough(page, ".join button");
    await page.getByRole("button", { name: "Join" }).click();

    await expect(page.locator("svg.map")).toBeVisible();
    await expect(page.locator(".prompt").first()).toBeVisible({ timeout: 10_000 });
    await noSidewaysScroll(page);
    await bigEnough(page, ".tool");
    await bigEnough(page, ".tabs button");
    await bigEnough(page, ".choice");
    await page.screenshot({ path: info.outputPath(`${size.name}-table.png`), fullPage: true });

    await page.getByRole("tab", { name: "Settings" }).click();
    await expect(page.locator(".settings")).toBeVisible();
    await noSidewaysScroll(page);
    await page.screenshot({ path: info.outputPath(`${size.name}-settings.png`), fullPage: true });
  });
}
