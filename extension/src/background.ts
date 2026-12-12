import type { CapturePayload } from './captureLogic';

const DYNAMIC_SCRIPT_ID = 'careerdb-all-sites';

async function syncAllSitesRegistration(enable: boolean) {
  if (!chrome.scripting) return;
  try {
    await chrome.scripting.unregisterContentScripts({ ids: [DYNAMIC_SCRIPT_ID] });
  } catch {
    // Not registered yet
  }
  if (!enable) return;
  const hasPerm = await chrome.permissions.contains({ origins: ['https://*/*'] });
  if (!hasPerm) return;
  await chrome.scripting.registerContentScripts([
    {
      id: DYNAMIC_SCRIPT_ID,
      matches: ['https://*/*'],
      excludeMatches: ['https://www.linkedin.com/*', 'https://linkedin.com/*'],
      js: ['content.js'],
      runAt: 'document_idle',
    },
  ]);
}

chrome.runtime.onInstalled.addListener(() => {
  chrome.storage.local.get(['allowAllWebsites'], (stored) => {
    void syncAllSitesRegistration(Boolean(stored.allowAllWebsites));
  });
});

chrome.runtime.onMessage.addListener((message, _sender, sendResponse) => {
  if (message?.type === 'CAREERDB_SYNC_SCRIPTS') {
    void syncAllSitesRegistration(Boolean(message.enable)).then(() => sendResponse({ ok: true }));
    return true;
  }

  if (message?.type !== 'CAREERDB_INGEST') {
    return false;
  }
  const payload = message.payload as CapturePayload;
  chrome.storage.local.get(['apiUrl', 'extensionToken'], async (stored) => {
    const apiUrl = (stored.apiUrl as string | undefined) || 'http://localhost:8080';
    const token = (stored.extensionToken as string | undefined) || '';
    if (!token) {
      sendResponse({ ok: false, error: 'Missing extension token' });
      return;
    }
    try {
      const res = await fetch(`${apiUrl.replace(/\/$/, '')}/api/applications/ingest`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify(payload),
      });
      sendResponse({ ok: res.ok, status: res.status });
    } catch (err) {
      sendResponse({ ok: false, error: String(err) });
    }
  });
  return true;
});
