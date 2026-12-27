import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "e2e",
  timeout: 60_000,
  fullyParallel: false,
  workers: 1,
  reporter: [["list"]],
  outputDir: "e2e-results",
  use: { baseURL: "http://127.0.0.1:4173", hasTouch: true, browserName: "chromium" },
  webServer: {
    command: "npx tsx e2e/server.ts",
    url: "http://127.0.0.1:4173",
    reuseExistingServer: false,
    timeout: 60_000,
  },
});
