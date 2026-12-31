import { RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { formatAdminDate, shortId, truncateHash } from '../lib/adminActions';

const TONES: Record<string, string> = { confirmed: 'status-success', pending: 'status-info', failed: 'status-danger' };

/**
 * This is the submission log, not the list of claims: one row per attempt to write a
 * commitment, so an event that failed three times appears three times. The claims
 * themselves are on Anchored claims, which is where a retraction belongs.
 */
export function AnchorsPage() {
  const { data, loading, error, reload } = useApiData(() => api.getAnchors());
  if (loading) return <LoadingRows label="anchor attempts" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const failed = items.filter((a) => a.status === 'failed').length;
  const pending = items.filter((a) => a.status === 'pending').length;

  return (
    <section>
      <PageHead
        title="Anchor submissions"
        blurb="Every attempt to put a claim commitment on the ledger, newest first. An attempt records what was asked and what came back; it does not carry a claim, and re-anchoring a claim is done from the activity that owns it, not from here."
        count={{ total: items.length, open: failed + pending }}
        actions={
          <button type="button" className="button button-secondary button-small" onClick={reload}>
            <RefreshCw size={14} aria-hidden="true" />
            Refresh
          </button>
        }
      />
      <Ledger
        columns={['Attempt', 'Claim event', 'Outcome', 'Transaction', 'Failure', 'Recorded']}
        items={items}
        keyOf={(a) => a.id}
        emptyText="Nothing has been submitted to the ledger yet."
        cells={(a) => [
          <span key="n">#{a.attempt}</span>,
          <code className="mono" key="e">
            {shortId(a.provenanceEventId)}
          </code>,
          <StatusChip key="s" tone={TONES[a.status] ?? 'status-neutral'} value={a.status} />,
          a.transactionReference ? (
            <code className="mono" key="t">
              {truncateHash(a.transactionReference, 22)}
            </code>
          ) : (
            <span key="t" className="cell-note">
              No reference returned.
            </span>
          ),
          a.error ? (
            <span key="f" className="cell-note">
              {a.error}
            </span>
          ) : (
            <span key="f" className="cell-note">
              —
            </span>
          ),
          formatAdminDate(a.createdAt),
        ]}
      />
    </section>
  );
}
