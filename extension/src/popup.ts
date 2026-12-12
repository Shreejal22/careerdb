const apiUrlInput = document.getElementById('apiUrl') as HTMLInputElement;
const tokenInput = document.getElementById('token') as HTMLInputElement;
const autoLogInput = document.getElementById('autoLog') as HTMLInputElement;
const saveBtn = document.getElementById('saveBtn') as HTMLButtonElement;
const allSitesBtn = document.getElementById('allSitesBtn') as HTMLButtonElement;
const statusEl = document.getElementById('status') as HTMLDivElement;

chrome.storage.local.get(['apiUrl', 'extensionToken', 'autoLog', 'allowAllWebsites'], (stored) => {
  apiUrlInput.value = (stored.apiUrl as string | undefined) || 'http://localhost:8080';
  tokenInput.value = (stored.extensionToken as string | undefined) || '';
  autoLogInput.checked = Boolean(stored.autoLog);
  if (stored.allowAllWebsites) {
    allSitesBtn.textContent = 'All Career Sites Enabled (Click to Re-verify)';
  }
});

saveBtn.addEventListener('click', () => {
  chrome.storage.local.set(
    {
      apiUrl: apiUrlInput.value.trim() || 'http://localhost:8080',
      extensionToken: tokenInput.value.trim(),
      autoLog: autoLogInput.checked,
    },
    () => {
      statusEl.textContent = 'Settings saved locally.';
    },
  );
});

allSitesBtn.addEventListener('click', () => {
  chrome.permissions.request({ origins: ['https://*/*'] }, (granted) => {
    if (!granted) {
      statusEl.textContent = 'Site permission not granted; ATS-only mode active.';
      return;
    }
    chrome.storage.local.set({ allowAllWebsites: true }, () => {
      chrome.runtime.sendMessage({ type: 'CAREERDB_SYNC_SCRIPTS', enable: true }, () => {
        allSitesBtn.textContent = 'All Career Sites Enabled';
        statusEl.textContent = 'Enabled on all HTTPS career websites (excluding LinkedIn).';
      });
    });
  });
});
