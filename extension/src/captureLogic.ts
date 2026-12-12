export interface CapturePayload {
  site: string;
  company: string;
  role: string;
  url: string;
  timestamp: string;
}

const SESSION_KEY = 'careerdb_pending_job_context';

export const ALLOWLISTED_SUFFIXES: Array<[string, string]> = [
  ['greenhouse.io', 'Greenhouse'],
  ['lever.co', 'Lever'],
  ['ashbyhq.com', 'Ashby'],
  ['myworkdayjobs.com', 'Workday'],
  ['smartrecruiters.com', 'SmartRecruiters'],
  ['workable.com', 'Workable'],
  ['bamboohr.com', 'BambooHR'],
  ['recruitee.com', 'Recruitee'],
  ['wellfound.com', 'Wellfound'],
  ['naukri.com', 'Naukri'],
  ['indeed.com', 'Indeed'],
  ['internshala.com', 'Internshala'],
  ['unstop.com', 'Unstop'],
  ['instahyre.com', 'Instahyre'],
  ['cutshort.io', 'Cutshort'],
  ['foundit.in', 'Foundit'],
];

// Site-specific DOM hooks for boards whose pages lack JobPosting JSON-LD
const SITE_SELECTORS: Array<[string, { company: string; role: string }]> = [
  [
    'internshala.com',
    {
      company: '.individual_internship_header .company_name, .company_and_premium .company_name, .company_name a, .company_name',
      role: '.individual_internship_header .profile, .heading_4_5.profile, .profile_on_detail_page, .profile',
    },
  ],
];

// Explicitly disabled domains whose terms disallow client tools
export const DISALLOWED_HOSTS = new Set<string>([
  'www.linkedin.com',
  'linkedin.com',
]);

const CONFIRMATION_TEXT_RE =
  /\b(application (?:has been )?(?:submitted|received)|thank you for applying|thanks for applying|we(?:'ve| have)? received your application|successfully applied|applied successfully|you(?:'ve| have) successfully applied|application (?:sent|submitted) successfully|your application to .+ was sent)\b/i;

export function getAllowedSiteName(hostname: string, allowAllWebsites = false): string | null {
  const lower = hostname.toLowerCase();
  if (DISALLOWED_HOSTS.has(lower)) {
    return null;
  }
  for (const [suffix, siteName] of ALLOWLISTED_SUFFIXES) {
    if (lower === suffix || lower.endsWith('.' + suffix)) {
      return siteName;
    }
  }
  if (allowAllWebsites && lower && lower !== 'localhost' && lower !== '127.0.0.1') {
    return 'Direct';
  }
  return allowAllWebsites && (lower === 'localhost' || lower === '127.0.0.1') ? 'Direct' : null;
}

export function isConfirmationPage(url: string, bodyText: string): boolean {
  if (/\/(thank[-_]?you|confirmation|applied|submitted|application[-_]complete)\b/i.test(url)) {
    return true;
  }
  return CONFIRMATION_TEXT_RE.test(bodyText);
}

export function extractJobMetadata(hostname: string, href: string, doc: Document): {
  company: string;
  role: string;
} {
  let company = '';
  let role = '';

  // 1. JSON-LD JobPosting schema (widely used on career pages and ATS boards)
  const ldScripts = doc.querySelectorAll('script[type="application/ld+json"]');
  for (const script of ldScripts) {
    try {
      const parsed = JSON.parse(script.textContent || '{}');
      const items = Array.isArray(parsed) ? parsed : [parsed];
      for (const item of items) {
        if (item && (item['@type'] === 'JobPosting' || String(item['@type']).includes('JobPosting'))) {
          if (!role && typeof item.title === 'string') {
            role = item.title.trim();
          }
          if (!company && typeof item.hiringOrganization?.name === 'string') {
            company = item.hiringOrganization.name.trim();
          }
        }
      }
    } catch {
      // Ignore malformed JSON-LD
    }
  }

  // 2. Site-specific selectors (e.g. Internshala)
  const lowerHost = hostname.toLowerCase();
  for (const [suffix, selectors] of SITE_SELECTORS) {
    if (lowerHost === suffix || lowerHost.endsWith('.' + suffix)) {
      if (!company) company = doc.querySelector<HTMLElement>(selectors.company)?.textContent?.trim() || '';
      if (!role) {
        const siteRole = doc.querySelector<HTMLElement>(selectors.role)?.textContent?.trim() || '';
        if (siteRole && !CONFIRMATION_TEXT_RE.test(siteRole) && siteRole.length <= 90) role = siteRole;
      }
    }
  }

  // 3. Explicit hooks and semantic DOM metadata
  if (!company) {
    const companyEl = doc.querySelector<HTMLElement>(
      '[data-careerdb-company], .company-name, meta[property="og:site_name"]',
    );
    company =
      companyEl?.getAttribute('content')?.trim() ||
      companyEl?.getAttribute('data-careerdb-company')?.trim() ||
      companyEl?.textContent?.trim() ||
      '';
  }

  if (!role) {
    const roleEl = doc.querySelector<HTMLElement>('[data-careerdb-role], .role-title, h1');
    const candidateRole =
      roleEl?.getAttribute('data-careerdb-role')?.trim() || roleEl?.textContent?.trim() || '';
    if (candidateRole && !CONFIRMATION_TEXT_RE.test(candidateRole) && candidateRole.length <= 90) {
      role = candidateRole;
    }
  }

  // 4. Fallback to document.title patterns ("Backend Engineer at Stripe", "Backend Engineer - Acme | Careers")
  if ((!company || !role) && doc.title) {
    const title = doc.title.trim();
    const atMatch = title.match(/^(.{3,70}?)\s+(?:at|@)\s+([A-Z][A-Za-z0-9&.' -]{1,50})/);
    if (atMatch) {
      if (!role) role = atMatch[1].replace(/^Application for\s+/i, '').trim();
      if (!company) company = atMatch[2].split(/[|–-]/)[0].trim();
    } else {
      const sepParts = title.split(/\s*[|\-–]\s*/).map((s) => s.trim()).filter(Boolean);
      if (sepParts.length >= 2) {
        if (!role && sepParts[0].length <= 80 && !CONFIRMATION_TEXT_RE.test(sepParts[0])) {
          role = sepParts[0];
        }
        if (!company && !/^(careers|jobs|apply)$/i.test(sepParts[1])) {
          company = sepParts[1];
        }
      }
    }
  }

  // 5. Hostname / ATS path fallback (e.g. boards.greenhouse.io/stripe or careers.razorpay.com)
  if (!company) {
    company = inferCompanyFromUrl(hostname, href);
  }

  return { company, role };
}

function inferCompanyFromUrl(hostname: string, href: string): string {
  const lower = hostname.toLowerCase();
  const isAts = ALLOWLISTED_SUFFIXES.some(([s]) => lower === s || lower.endsWith('.' + s));
  if (isAts) {
    if (lower.endsWith('myworkdayjobs.com') || lower.endsWith('bamboohr.com') || lower.endsWith('recruitee.com')) {
      const sub = lower.split('.')[0];
      return sub ? capitalizeWord(sub) : '';
    }
    try {
      const pathParts = new URL(href).pathname.split('/').filter(Boolean);
      if (pathParts.length > 0 && !['jobs', 'job', 'apply', 'viewjob'].includes(pathParts[0].toLowerCase())) {
        return capitalizeWord(pathParts[0]);
      }
    } catch {
      return '';
    }
    return '';
  }

  const labels = lower.replace(/^(www|careers|jobs|apply|talent)\./, '').split('.');
  return labels[0] ? capitalizeWord(labels[0]) : '';
}

function capitalizeWord(raw: string): string {
  return raw
    .replace(/[-_]+/g, ' ')
    .replace(/\b\w/g, (c) => c.toUpperCase())
    .trim();
}

export function rememberPreSubmitJobContext(hostname: string, href: string, doc: Document): void {
  try {
    const bodyText = doc.body?.innerText ?? doc.body?.textContent ?? '';
    if (isConfirmationPage(href, bodyText)) {
      return;
    }
    const hasApplicationSignals =
      !!doc.querySelector('form, input[type="file"], [data-careerdb-role]') ||
      /\/(jobs?|careers?|apply|application)\b/i.test(href);
    if (!hasApplicationSignals) {
      return;
    }
    const meta = extractJobMetadata(hostname, href, doc);
    if (meta.company || meta.role) {
      sessionStorage.setItem(
        SESSION_KEY,
        JSON.stringify({ ...meta, savedAt: Date.now() }),
      );
    }
  } catch {
    // Ignore restricted sessionStorage contexts
  }
}

export function extractCapturePayload(
  hostname: string,
  href: string,
  doc: Document,
  allowAllWebsites = false,
): CapturePayload | null {
  const site = getAllowedSiteName(hostname, allowAllWebsites);
  if (!site) {
    return null;
  }
  const bodyText = doc.body?.innerText ?? doc.body?.textContent ?? '';
  if (!isConfirmationPage(href, bodyText)) {
    return null;
  }

  const meta = extractJobMetadata(hostname, href, doc);
  let company = meta.company;
  let role = meta.role;

  // Recover role/company remembered right before navigating to thank-you page
  try {
    const rawSaved = sessionStorage.getItem(SESSION_KEY);
    if (rawSaved) {
      const saved = JSON.parse(rawSaved) as { company?: string; role?: string; savedAt?: number };
      if (!saved.savedAt || Date.now() - saved.savedAt < 30 * 60 * 1000) {
        if (!company && saved.company) company = saved.company;
        if (!role && saved.role) role = saved.role;
      }
    }
  } catch {
    // Ignore storage read issues
  }

  let cleanUrl = href;
  try {
    const parsed = new URL(href);
    cleanUrl = `${parsed.origin}${parsed.pathname}`;
  } catch {
    // Keep original href if relative
  }

  return {
    site,
    company,
    role,
    url: cleanUrl,
    timestamp: new Date().toISOString(),
  };
}
