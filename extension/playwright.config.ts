import { defineConfig } from '@playwright/test';
import { existsSync } from 'fs';

const systemChromium = ['/usr/bin/chromium', '/usr/bin/google-chrome', '/usr/bin/brave'].find((p) =>
  existsSync(p),
);

export default defineConfig({
  testDir: './tests',
  use: {
    headless: true,
    launchOptions: systemChromium ? { executablePath: systemChromium } : {},
  },
});
