import { describe, expect, it } from 'vitest';
import {
  CORRECTION_OUTCOMES,
  DISPUTE_OUTCOMES,
  accountState,
  anchorRetryReason,
  anchorRetrySummary,
  exportDownloadable,
  exportFileName,
  exportStatusLabel,
  cellText,
  formatAdminDate,
  hasQueuedExports,
  humanizeColumn,
  outcomeOptions,
  revocationLabel,
  revokeAvailability,
  shortId,
  truncateHash,
} from './adminActions';

// These values are the backend's, not the console's preference. verification.ResolveDispute
// accepts upheld|dismissed and ResolveCorrection accepts satisfied|withdrawn, so a rename
// on either side has to fail here rather than 422 in front of an operator.
describe('outcome vocabulary', () => {
  it('matches the strings the resolution routes accept', () => {
    expect(DISPUTE_OUTCOMES.map((o) => o.value)).toEqual(['upheld', 'dismissed']);
    expect(CORRECTION_OUTCOMES.map((o) => o.value)).toEqual(['satisfied', 'withdrawn']);
    expect(outcomeOptions('dispute')).toBe(DISPUTE_OUTCOMES);
    expect(outcomeOptions('correction')).toBe(CORRECTION_OUTCOMES);
  });
});

describe('revokeAvailability', () => {
  it('offers an anchored claim and refuses one already revoked', () => {
    expect(revokeAvailability({ status: 'anchored', revocation: 'none' }).enabled).toBe(true);
    expect(revokeAvailability({ status: 'superseded', revocation: 'none' }).enabled).toBe(true);
    expect(revokeAvailability({ status: 'disputed', revocation: 'none' }).enabled).toBe(true);
    const twice = revokeAvailability({ status: 'revoked', revocation: 'published' });
    expect(twice.enabled).toBe(false);
    expect(twice.reason).toMatch(/already been revoked/);
  });

  it('refuses a claim that never reached the ledger', () => {
    const pending = revokeAvailability({ status: 'pending', revocation: 'none' });
    expect(pending.enabled).toBe(false);
    // Same sentence the 409 carries, so the console cannot offer an action it knows fails.
    expect(pending.reason).toMatch(/never reached the ledger/);
  });
});

describe('revocationLabel', () => {
  it('keeps an unpublished retraction visibly different from a published one', () => {
    const published = revocationLabel('published');
    const unpublished = revocationLabel('unpublished');
    expect(published.tone).toBe('status-danger');
    expect(unpublished.tone).toBe('status-warning');
    expect(unpublished.label).toMatch(/not on ledger/i);
    // A buyer verifying independently sees nothing, and the admin has to know that here.
    expect(unpublished.blurb).toMatch(/ledger still presents the claim as intact/);
    expect(revocationLabel('none').label).toBe('Not revoked');
  });
});

describe('export jobs', () => {
  const now = Date.parse('2026-12-31T12:00:00Z');
  const future = new Date(now + 60_000).toISOString();
  const past = new Date(now - 60_000).toISOString();

  it('only offers a download for a rendered file inside its window', () => {
    expect(exportDownloadable({ status: 'ready', fileRef: 'a.csv', expiresAt: future }, now)).toBe(true);
    expect(exportDownloadable({ status: 'ready', fileRef: 'a.csv', expiresAt: past }, now)).toBe(false);
    expect(exportDownloadable({ status: 'ready', fileRef: '', expiresAt: future }, now)).toBe(false);
    expect(exportDownloadable({ status: 'requested', fileRef: 'a.csv', expiresAt: future }, now)).toBe(false);
    // No expiry means the artefact is permanent for this deployment.
    expect(exportDownloadable({ status: 'ready', fileRef: 'a.csv' }, now)).toBe(true);
  });

  it('names the closed window as its own state rather than Ready', () => {
    const expired = exportStatusLabel({ status: 'ready', fileRef: 'a.csv', expiresAt: past });
    expect(expired.label).toBe('Download window closed');
    expect(expired.tone).toBe('status-warning');
    expect(exportStatusLabel({ status: 'nonsense' }).label).toBe('Queued');
    expect(exportStatusLabel({ status: 'failed' }).tone).toBe('status-danger');
    expect(exportStatusLabel({ status: 'expired' }).tone).toBe('status-neutral');
  });

  it('polls only while something is still queued', () => {
    expect(hasQueuedExports([{ status: 'requested' }, { status: 'ready' }])).toBe(true);
    expect(hasQueuedExports([{ status: 'ready' }, { status: 'failed' }])).toBe(false);
    expect(hasQueuedExports([])).toBe(false);
    expect(hasQueuedExports()).toBe(false);
  });

  it('builds a filename that cannot escape into a path', () => {
    expect(exportFileName({ kind: 'activities', createdAt: '2026-12-31T10:00:00Z' })).toBe('activities-20261231.csv');
    expect(exportFileName({ kind: '../../etc/passwd', createdAt: '' })).toBe('------etc-passwd-unknown.csv');
  });
});

describe('fallback table rendering', () => {
  it('turns model keys into readable captions', () => {
    expect(humanizeColumn('activityTitle')).toBe('Activity Title');
    expect(humanizeColumn('provenanceEventId')).toBe('Provenance Event ID');
    expect(humanizeColumn('sha256')).toBe('Sha256');
  });

  it('formats values a raw String() would mangle', () => {
    expect(cellText('2026-12-31T18:04:07Z')).toBe('2026-12-31 18:04 UTC');
    expect(cellText({ projectId: 'p1' })).toBe('{"projectId":"p1"}');
    expect(cellText(null)).toBe('');
    expect(cellText(12)).toBe('12');
    // Free text that merely starts like a timestamp must not be rewritten.
    expect(cellText('anchored on testnet')).toBe('anchored on testnet');
  });
});

describe('formatting', () => {
  it('renders Go timestamps at minute precision in UTC', () => {
    expect(formatAdminDate('2026-12-31T18:04:07.123Z')).toBe('2026-12-31 18:04 UTC');
    expect(formatAdminDate('2026-06-01T03:07:00+03:00')).toBe('2026-06-01 00:07 UTC');
    expect(formatAdminDate(null)).toBe('');
    // A non-timestamp stays visible instead of silently becoming "Invalid date".
    expect(formatAdminDate('not a date')).toBe('not a date');
  });

  it('shortens ids but never the readable part of a hash', () => {
    const id = '0f9e8d7c-1b2a-4d5e-9f01-23456789abcd';
    expect(shortId(id)).toBe(`${id.slice(0, 8)}…${id.slice(-4)}`);
    expect(shortId('abc')).toBe('abc');
    expect(truncateHash('0x' + 'a'.repeat(40), 20)).toBe(`0x${'a'.repeat(18)}…`);
    expect(truncateHash('short', 20)).toBe('short');
  });
});

describe('account state', () => {
  it('separates a reversible suspension from a final closure', () => {
    expect(accountState({ status: 'active' })).toBe('active');
    expect(accountState({ status: 'disabled' })).toBe('suspended');
    expect(accountState({ status: 'closed' })).toBe('closed');
    // Either marker alone is enough: re-enabling an erased account is not a thing.
    expect(accountState({ status: 'disabled', closedAt: '2026-12-31T18:00:00Z' })).toBe('closed');
    expect(accountState({ status: 'active', closedAt: '2026-12-31T18:00:00Z' })).toBe('closed');
    expect(accountState({})).toBe('active');
  });
});

describe('anchor retry', () => {
  it('explains each refusal in the row instead of after the password', () => {
    expect(anchorRetryReason('anchored')).toMatch(/never submitted a second time/);
    expect(anchorRetryReason('superseded')).toMatch(/newer version/);
    expect(anchorRetryReason('revoked')).toMatch(/Retracted/);
    expect(anchorRetryReason('disputed')).toMatch(/dispute/);
    // An attempt whose claim row is gone must not read as a transient failure. The join
    // returns an empty status for it, and a payload without the field means the same thing.
    expect(anchorRetryReason('')).toMatch(/no longer recorded/);
    expect(anchorRetryReason(undefined)).toMatch(/no longer recorded/);
    // A status this build does not know is still explained as a refusal, never as retryable.
    expect(anchorRetryReason('queued_later')).toMatch(/not waiting on a submission/);
  });

  it('names the attempt that was added, not the row that was clicked', () => {
    expect(
      anchorRetrySummary({ status: 'anchored', attempts: 3, transactionReference: '0xabc' }),
    ).toBe('Submitted again as attempt 3; it ended anchored · 0xabc.');
    // The sandbox returns no reference, and the line must not end with a dangling separator.
    expect(anchorRetrySummary({ status: 'failed', attempts: 4 })).toBe(
      'Submitted again as attempt 4; it ended failed.',
    );
  });
});
