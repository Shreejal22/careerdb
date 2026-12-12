import { test, expect } from '@playwright/test';
import { readFileSync } from 'fs';
import { resolve } from 'path';

const distContentJs = () =>
  readFileSync(resolve(process.cwd(), 'dist/content.js'), 'utf8');

test.describe('CareerDB Extension Capture Prompt Fixtures', () => {
  test('renders confirmation prompt on allow-listed site and sends nothing until Yes is clicked', async ({ page }) => {
    const requests: string[] = [];
    await page.route('http://localhost:8080/api/applications/ingest', async (route) => {
      requests.push(route.request().postData() ?? '');
      await route.fulfill({ status: 201, body: '{"status":"LOGGED"}' });
    });

    await page.setContent(`
      <html>
        <body>
          <div data-careerdb-company="Acme Cloud">Acme Cloud</div>
          <h1>Backend Engineer</h1>
          <p>Thank you for applying! Your application has been submitted.</p>
        </body>
      </html>
    `);

    await page.addScriptTag({ content: distContentJs() });
    await page.evaluate(() => {
      const mount = (window as unknown as { __careerdbMount: (h: string, cb: (p: unknown) => Promise<void>) => boolean }).__careerdbMount;
      mount('boards.greenhouse.io', async (payload: unknown) => {
        await fetch('http://localhost:8080/api/applications/ingest', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: 'Bearer cdbx_test' },
          body: JSON.stringify(payload),
        });
      });
    });

    const dialog = page.locator('#careerdb-capture-prompt');
    await expect(dialog).toBeVisible();
    await expect(dialog).toContainText('Log this application to CareerDB?');
    expect(requests).toHaveLength(0);

    await dialog.getByRole('button', { name: 'Yes' }).click();
    await expect(dialog).toBeHidden();
    expect(requests).toHaveLength(1);
    const sent = JSON.parse(requests[0]);
    expect(sent.site).toBe('Greenhouse');
    expect(sent.company).toBe('Acme Cloud');
    expect(sent.role).toBe('Backend Engineer');
  });

  test('clicking No dismisses prompt and sends zero network requests', async ({ page }) => {
    const requests: string[] = [];
    await page.route('http://localhost:8080/api/applications/ingest', async (route) => {
      requests.push(route.request().postData() ?? '');
      await route.fulfill({ status: 201, body: '{"status":"LOGGED"}' });
    });

    await page.setContent(`
      <html>
        <body>
          <div data-careerdb-company="NovaGrid">NovaGrid</div>
          <h1>Data Analyst</h1>
          <p>We received your application.</p>
        </body>
      </html>
    `);

    await page.addScriptTag({ content: distContentJs() });
    await page.evaluate(() => {
      const mount = (window as unknown as { __careerdbMount: (h: string, cb: (p: unknown) => Promise<void>) => boolean }).__careerdbMount;
      mount('jobs.lever.co', async (payload: unknown) => {
        await fetch('http://localhost:8080/api/applications/ingest', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: 'Bearer cdbx_test' },
          body: JSON.stringify(payload),
        });
      });
    });

    const dialog = page.locator('#careerdb-capture-prompt');
    await expect(dialog).toBeVisible();
    await dialog.getByRole('button', { name: 'No' }).click();
    await expect(dialog).toBeHidden();
    expect(requests).toHaveLength(0);
  });

  test('auto-log mode sends automatically on custom career site using JSON-LD and can be undone', async ({ page }) => {
    const requests: string[] = [];
    await page.route('http://localhost:8080/api/applications/ingest', async (route) => {
      requests.push(route.request().postData() ?? '');
      await route.fulfill({ status: 201, body: '{"status":"LOGGED"}' });
    });

    await page.setContent(`
      <html>
        <head>
          <script type="application/ld+json">
            {"@type":"JobPosting","title":"Payments Backend Engineer","hiringOrganization":{"name":"Razorpay"}}
          </script>
        </head>
        <body>
          <p>Thank you for applying! Your application has been received.</p>
        </body>
      </html>
    `);

    await page.addScriptTag({ content: distContentJs() });
    await page.evaluate(() => {
      const mount = (window as unknown as {
        __careerdbMount: (
          h: string,
          cb: (p: unknown) => Promise<void>,
          opts: { allowAllWebsites?: boolean; autoLog?: boolean; undoDelayMs?: number },
        ) => boolean;
      }).__careerdbMount;
      mount(
        'careers.razorpay.com',
        async (payload: unknown) => {
          await fetch('http://localhost:8080/api/applications/ingest', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', Authorization: 'Bearer cdbx_test' },
            body: JSON.stringify(payload),
          });
        },
        { allowAllWebsites: true, autoLog: true, undoDelayMs: 250 },
      );
    });

    const dialog = page.locator('#careerdb-capture-prompt');
    await expect(dialog).toContainText('Razorpay');
    await expect(dialog).toContainText('Payments Backend Engineer');
    await expect(dialog).toBeHidden({ timeout: 3000 });
    expect(requests).toHaveLength(1);
    const sent = JSON.parse(requests[0]);
    expect(sent.site).toBe('Direct');
    expect(sent.company).toBe('Razorpay');
    expect(sent.role).toBe('Payments Backend Engineer');
  });

  test('auto-logs Internshala applications using site-specific selectors', async ({ page }) => {
    const requests: string[] = [];
    await page.route('http://localhost:8080/api/applications/ingest', async (route) => {
      requests.push(route.request().postData() ?? '');
      await route.fulfill({ status: 201, body: '{"status":"LOGGED"}' });
    });

    await page.setContent(`
      <html>
        <head><title>Python Development Internship at Acme Labs in Bangalore - Internshala</title></head>
        <body>
          <div class="individual_internship_header">
            <div class="heading_4_5 profile">Python Development</div>
            <div class="company_name"><a>Acme Labs</a></div>
          </div>
          <div class="modal">Your application has been submitted successfully</div>
        </body>
      </html>
    `);

    await page.addScriptTag({ content: distContentJs() });
    await page.evaluate(() => {
      const mount = (window as unknown as {
        __careerdbMount: (
          h: string,
          cb: (p: unknown) => Promise<void>,
          opts: { autoLog?: boolean; undoDelayMs?: number },
        ) => boolean;
      }).__careerdbMount;
      mount(
        'internshala.com',
        async (payload: unknown) => {
          await fetch('http://localhost:8080/api/applications/ingest', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', Authorization: 'Bearer cdbx_test' },
            body: JSON.stringify(payload),
          });
        },
        { autoLog: true, undoDelayMs: 250 },
      );
    });

    const dialog = page.locator('#careerdb-capture-prompt');
    await expect(dialog).toContainText('Acme Labs');
    await expect(dialog).toBeHidden({ timeout: 3000 });
    expect(requests).toHaveLength(1);
    const sent = JSON.parse(requests[0]);
    expect(sent.site).toBe('Internshala');
    expect(sent.company).toBe('Acme Labs');
    expect(sent.role).toBe('Python Development');
  });

  test('does nothing on disallowed or non-allowlisted sites', async ({ page }) => {
    await page.setContent(`
      <html>
        <body>
          <h1>Software Engineer</h1>
          <p>Thank you for applying! Your application has been submitted.</p>
        </body>
      </html>
    `);

    await page.addScriptTag({ content: distContentJs() });
    const mountedLinkedIn = await page.evaluate(() => {
      const mount = (window as unknown as {
        __careerdbMount: (
          h: string,
          cb: (p: unknown) => Promise<void>,
          opts?: { allowAllWebsites?: boolean },
        ) => boolean;
      }).__careerdbMount;
      return mount('www.linkedin.com', async () => {}, { allowAllWebsites: true });
    });
    expect(mountedLinkedIn).toBe(false);
    await expect(page.locator('#careerdb-capture-prompt')).toHaveCount(0);
  });
});
