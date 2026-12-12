import {
  extractCapturePayload,
  rememberPreSubmitJobContext,
  type CapturePayload,
} from './captureLogic';

const TOAST_ID = 'careerdb-capture-prompt';
const LOGGED_KEY_PREFIX = 'careerdb_logged_url:';

export interface MountOptions {
  allowAllWebsites?: boolean;
  autoLog?: boolean;
  undoDelayMs?: number;
}

export function mountCapturePromptIfEligible(
  hostnameOverride?: string,
  onSend: (payload: CapturePayload) => Promise<void> = (payload) =>
    new Promise((resolve) => {
      chrome.runtime.sendMessage({ type: 'CAREERDB_INGEST', payload }, () => resolve());
    }),
  options: MountOptions = {},
): boolean {
  const hostname = hostnameOverride ?? window.location.hostname;
  rememberPreSubmitJobContext(hostname, window.location.href, document);

  if (document.getElementById(TOAST_ID)) {
    return false;
  }

  const payload = extractCapturePayload(
    hostname,
    window.location.href,
    document,
    Boolean(options.allowAllWebsites),
  );
  if (!payload) {
    return false;
  }

  try {
    const dedupeKey = `${LOGGED_KEY_PREFIX}${payload.url}`;
    if (sessionStorage.getItem(dedupeKey)) {
      return false;
    }
  } catch {
    // Ignore sessionStorage errors
  }

  const toast = document.createElement('div');
  toast.id = TOAST_ID;
  toast.setAttribute('role', 'dialog');
  toast.style.cssText =
    'position:fixed;bottom:20px;right:20px;z-index:999999;background:#fff;border:1px solid #cbd5e1;border-radius:10px;padding:14px;box-shadow:0 10px 25px rgba(0,0,0,.15);font-family:system-ui,sans-serif;max-width:340px;color:#0f172a;';

  const title = document.createElement('div');
  title.style.cssText = 'font-weight:700;font-size:13px;margin-bottom:4px;';

  const summary = document.createElement('div');
  summary.style.cssText = 'font-size:12px;color:#475569;margin-bottom:10px;';
  summary.textContent = `${payload.company || 'Company'} — ${payload.role || 'Role'} (${payload.site})`;

  const actions = document.createElement('div');
  actions.style.cssText = 'display:flex;gap:8px;justify-content:flex-end;';

  const markHandled = () => {
    try {
      sessionStorage.setItem(`${LOGGED_KEY_PREFIX}${payload.url}`, '1');
    } catch {
      // Ignore
    }
  };

  if (options.autoLog) {
    const delayMs = options.undoDelayMs ?? 5000;
    title.textContent = 'Auto-logging application to CareerDB...';
    let cancelled = false;
    const undoBtn = document.createElement('button');
    undoBtn.type = 'button';
    undoBtn.textContent = 'Undo';
    undoBtn.style.cssText =
      'padding:6px 12px;border:1px solid #cbd5e1;background:#f8fafc;border-radius:6px;cursor:pointer;font-size:12px;font-weight:600;';

    const timer = window.setTimeout(async () => {
      if (cancelled) return;
      await onSend(payload);
      markHandled();
      toast.remove();
    }, delayMs);

    undoBtn.addEventListener('click', () => {
      cancelled = true;
      window.clearTimeout(timer);
      markHandled();
      toast.remove();
    });

    actions.append(undoBtn);
    toast.append(title, summary, actions);
    document.body.appendChild(toast);
    return true;
  }

  title.textContent = 'Log this application to CareerDB?';

  const noBtn = document.createElement('button');
  noBtn.type = 'button';
  noBtn.textContent = 'No';
  noBtn.style.cssText =
    'padding:6px 12px;border:1px solid #cbd5e1;background:#f8fafc;border-radius:6px;cursor:pointer;font-size:12px;';
  noBtn.addEventListener('click', () => {
    markHandled();
    toast.remove();
  });

  const yesBtn = document.createElement('button');
  yesBtn.type = 'button';
  yesBtn.textContent = 'Yes';
  yesBtn.style.cssText =
    'padding:6px 12px;border:0;background:#4f46e5;color:#fff;border-radius:6px;cursor:pointer;font-size:12px;font-weight:600;';
  yesBtn.addEventListener('click', async () => {
    yesBtn.disabled = true;
    await onSend(payload);
    markHandled();
    toast.remove();
  });

  actions.append(noBtn, yesBtn);
  toast.append(title, summary, actions);
  document.body.appendChild(toast);
  return true;
}

(globalThis as Record<string, unknown>).__careerdbMount = mountCapturePromptIfEligible;

function startObserver(opts: MountOptions) {
  mountCapturePromptIfEligible(undefined, undefined, opts);
  let debounceTimer: number | undefined;
  const observer = new MutationObserver(() => {
    window.clearTimeout(debounceTimer);
    debounceTimer = window.setTimeout(() => {
      mountCapturePromptIfEligible(undefined, undefined, opts);
    }, 350);
  });
  if (document.body) {
    observer.observe(document.body, { childList: true, subtree: true });
  }
}

if (typeof chrome !== 'undefined' && chrome.runtime?.id) {
  chrome.storage.local.get(['allowAllWebsites', 'autoLog'], (stored) => {
    startObserver({
      allowAllWebsites: Boolean(stored.allowAllWebsites),
      autoLog: Boolean(stored.autoLog),
    });
  });
}
