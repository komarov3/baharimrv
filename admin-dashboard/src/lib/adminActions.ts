// Pure rules behind the admin console's write actions. The backend is the authority on
// all of these; this module only mirrors them so a form can say "not possible" before a
// request is spent, and so the outcome strings stay one list rather than a literal in
// each page.

export type Option = { value: string; label: string; hint: string };

// Exactly the values verification.ResolveDispute and ResolveCorrection accept. Anything
// else is a 422, so the picker offers no free text.
export const DISPUTE_OUTCOMES: Option[] = [
  { value: 'upheld', label: 'Upheld', hint: 'The challenge stands; the claim stays withdrawn from reporting.' },
  { value: 'dismissed', label: 'Dismissed', hint: 'The claim was sound; the activity returns to its previous status.' },
];

export const CORRECTION_OUTCOMES: Option[] = [
  { value: 'satisfied', label: 'Satisfied', hint: 'The corrected submission landed and the activity moved back to verification.' },
  { value: 'withdrawn', label: 'Withdrawn', hint: 'The requester abandoned the correction; the original claim stands.' },
];

export function outcomeOptions(kind: 'dispute' | 'correction'): Option[] {
  return kind === 'dispute' ? DISPUTE_OUTCOMES : CORRECTION_OUTCOMES;
}

/** The statuses the backend will accept a revocation for; anything else is a 409. */
const REVOCABLE_STATUSES = ['anchored', 'superseded', 'disputed'];

export type RevocationState = 'none' | 'published' | 'unpublished';

// The state itself comes from the API: /admin/provenance-events projects provenance.
// RevocationState, and a second copy of that rule in the browser would only drift.
export function revocationLabel(state: unknown): { label: string; tone: string; blurb: string } {
  switch (state) {
    case 'published':
      return {
        label: 'Revoked on ledger',
        tone: 'status-danger',
        blurb: 'An AnchorRevoked event was published, so any reader of the commitment can see the retraction.',
      };
    case 'unpublished':
      return {
        label: 'Revoked, not on ledger',
        tone: 'status-warning',
        blurb: 'Retracted here only. The ledger still presents the claim as intact, so a buyer verifying independently will not see this.',
      };
    default:
      return { label: 'Not revoked', tone: 'status-neutral', blurb: '' };
  }
}

export function revokeAvailability(event: any): { enabled: boolean; reason: string } {
  if (event?.revocation && event.revocation !== 'none') {
    return { enabled: false, reason: 'This claim has already been revoked.' };
  }
  if (!REVOCABLE_STATUSES.includes(event?.status)) {
    return {
      enabled: false,
      reason: 'Only an anchored, superseded or disputed claim can be revoked; this one never reached the ledger.',
    };
  }
  return { enabled: true, reason: '' };
}

/**
 * Which control an account row earns. Closure is decisive on either marker: the erasure
 * writes both status='closed' and closedAt, so a row carrying one without the other was
 * edited outside the API, and offering "Re-enable" for it would spend a password and come
 * back 409 account_closed.
 */
export type AccountState = 'closed' | 'suspended' | 'active';

export function accountState(user: { status?: string; closedAt?: string | null }): AccountState {
  if (user.status === 'closed' || user.closedAt) return 'closed';
  if (user.status === 'disabled') return 'suspended';
  return 'active';
}

/** Export job statuses written by internal/exports: requested -> ready | failed | expired. */
export function exportDownloadable(job: any, now: number = Date.now()): boolean {
  if (job?.status !== 'ready' || !job?.fileRef) return false;
  if (!job?.expiresAt) return true;
  const expires = Date.parse(job.expiresAt);
  return Number.isFinite(expires) && expires > now;
}

export function exportStatusLabel(job: any): { label: string; tone: string } {
  switch (job?.status) {
    case 'ready':
      return exportDownloadable(job)
        ? { label: 'Ready', tone: 'status-success' }
        : { label: 'Download window closed', tone: 'status-warning' };
    case 'failed':
      return { label: 'Failed', tone: 'status-danger' };
    case 'expired':
      return { label: 'Expired', tone: 'status-neutral' };
    default:
      return { label: 'Queued', tone: 'status-info' };
  }
}

/** The worker renders on its own tick, so a queued job is worth polling for. */
export function hasQueuedExports(items?: any[]): boolean {
  return (items ?? []).some((job) => job?.status === 'requested');
}

export function exportFileName(job: any): string {
  const kind = String(job?.kind ?? 'export').replace(/[^a-z0-9-]/gi, '-');
  const stamp = String(job?.createdAt ?? '').slice(0, 10).replace(/-/g, '') || 'unknown';
  return `${kind}-${stamp}.csv`;
}

/**
 * Why a submission cannot be retried, in the row instead of after a wasted password. The
 * decision itself is the server's: /admin/anchors projects canRetry from the status of the
 * claim the attempt belongs to, because an activity can carry an early failed attempt under
 * a claim that later anchored. Mirroring that rule from the attempt status here would say
 * "retry" about a commitment the ledger already holds.
 */
export function anchorRetryReason(eventStatus: unknown): string {
  switch (String(eventStatus ?? '')) {
    case 'anchored':
      return 'On the ledger. A confirmed commitment is never submitted a second time.';
    case 'superseded':
      return 'Replaced by a newer version of this claim, which carries its own anchor.';
    case 'revoked':
      return 'Retracted from the ledger. A retraction is answered by a new claim, not a repeat.';
    case 'disputed':
      return 'Under dispute; resolve the dispute before submitting again.';
    case '':
      return 'The claim behind this attempt is no longer recorded.';
    default:
      return 'This claim is not waiting on a submission.';
  }
}

export type AnchorRetry = {
  status: string;
  attempts: number;
  transactionReference?: string;
  explorerUrl?: string;
};

/** The row the operator acted on is never rewritten, so this names the attempt that was added. */
export function anchorRetrySummary(retry: AnchorRetry): string {
  const reference = retry.transactionReference ? ` · ${retry.transactionReference}` : '';
  return `Submitted again as attempt ${retry.attempts}; it ended ${retry.status}${reference}.`;
}

/** Go renders RFC 3339; the console shows a minute-precision UTC stamp instead. */
export function formatAdminDate(value: unknown): string {
  if (!value) return '';
  const text = String(value);
  const parsed = Date.parse(text);
  if (!Number.isFinite(parsed)) return text;
  const d = new Date(parsed);
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getUTCFullYear()}-${pad(d.getUTCMonth() + 1)}-${pad(d.getUTCDate())} ${pad(d.getUTCHours())}:${pad(d.getUTCMinutes())} UTC`;
}

/** Keys come straight off the API model, so the fallback tables caption themselves. */
export function humanizeColumn(key: string): string {
  return key
    .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
    .replace(/\bId\b/g, 'ID')
    .replace(/^./, (c) => c.toUpperCase());
}

const ISO_STAMP = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}/;

export function cellText(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (value instanceof Date) return formatAdminDate(value.toISOString());
  if (typeof value === 'string') return ISO_STAMP.test(value) ? formatAdminDate(value) : value;
  if (typeof value === 'object') return JSON.stringify(value);
  return String(value);
}

export function shortId(value: unknown): string {
  const text = String(value ?? '');
  return text.length <= 12 ? text : `${text.slice(0, 8)}…${text.slice(-4)}`;
}

/** A hash is only useful to an operator if it can be read and copied, so never ellipsised. */
export function truncateHash(value: unknown, max = 20): string {
  const text = String(value ?? '');
  return text.length <= max ? text : `${text.slice(0, max)}…`;
}
