const STATUS_LABELS: Record<string, string> = {
  APPLIED: 'Applied',
  ACKNOWLEDGED: 'Received',
  REPLIED: 'Replied',
  INTERVIEWING: 'Interviewing',
  OFFERED: 'Offer',
  REJECTED: 'Rejected',
  NO_RESPONSE: 'No response',
};

const SPECIAL_WORDS: Record<string, string> = { IT: 'IT', AI: 'AI' };

/** "IT_SERVICES" -> "IT services", "FOOD_DELIVERY" -> "Food delivery" */
export function humanize(value: string | null | undefined): string {
  if (!value) return '';
  if (!/^[A-Z0-9_]+$/.test(value)) return value;
  const words = value.split('_').map((w) => SPECIAL_WORDS[w] ?? w.toLowerCase());
  const first = words[0] ?? '';
  words[0] = SPECIAL_WORDS[first.toUpperCase()] ?? first.charAt(0).toUpperCase() + first.slice(1);
  return words.join(' ');
}

export function statusLabel(status: string | null | undefined): string {
  if (!status) return '';
  return STATUS_LABELS[status] ?? humanize(status);
}

export function sourceKindLabel(kind: string | null | undefined): string {
  if (!kind) return '';
  if (kind.toUpperCase().includes('EMAIL') || kind.toUpperCase().includes('GMAIL')) return 'From email';
  if (kind.toUpperCase().includes('EXTENSION')) return 'From browser';
  return humanize(kind);
}
