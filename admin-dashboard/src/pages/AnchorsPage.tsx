import { RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, IdCell, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { RowAction } from '../components/RowAction';
import { anchorRetryReason, anchorRetrySummary, formatAdminDate, shortId, truncateHash } from '../lib/adminActions';

// The service writes "anchored" when the readback confirms and "submitted" when the
// transaction went out but the object could not be read back yet; neither of those was in
// this map, so a successful submission rendered as neutral grey.
const TONES: Record<string, string> = {
  anchored: 'status-success',
  confirmed: 'status-success',
  submitted: 'status-info',
  pending: 'status-info',
  failed: 'status-danger',
};

/**
 * This is the submission log, not the list of claims: one row per attempt to write a
 * commitment, so an event that failed three times appears three times. Retrying belongs
 * here, because it re-submits an attempt that never landed. Retracting a claim that did
 * land is a different act and lives on Provenance.
 */
export function AnchorsPage() {
  const { data, loading, error, reload } = useApiData(() => api.getAnchors());
  if (loading) return <LoadingRows label="anchor attempts" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  // Counted from the server's flag rather than the row statuses, so the header cannot claim
  // work is waiting on an operator while every row below reads "not retryable".
  const actionable = items.filter((a) => a.canRetry).length;

  return (
    <section>
      <PageHead
        title="Anchor submissions"
        blurb="Every attempt to put a claim commitment on the ledger, newest first. An attempt records what was asked and what came back; it does not carry a claim. Retrying a submission that never landed sends the same commitment again and writes a new attempt row: the rows below are history and are never rewritten."
        count={{ total: items.length, open: actionable }}
        actions={
          <button type="button" className="button button-secondary button-small" onClick={reload}>
            <RefreshCw size={14} aria-hidden="true" />
            Refresh
          </button>
        }
      />
      <Ledger
        columns={['Attempt', 'Claim event', 'Outcome', 'Transaction', 'Failure', 'Recorded', 'Action']}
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
          a.canRetry ? (
            <RowAction
              key="act"
              label="Retry submission"
              summary={`Retry attempt #${a.attempt} for claim ${shortId(a.provenanceEventId)}`}
              confirmLabel="Submit again"
              fields={[
                {
                  key: 'password',
                  label: 'Your password',
                  kind: 'password',
                  help: 'The claim is re-submitted with its original commitment, and a new attempt row is written for it. This row stays as the record of the attempt that failed.',
                },
              ]}
              run={async (values) => anchorRetrySummary(await api.retryAnchor(a.id, values.password))}
              onDone={reload}
            />
          ) : (
            <IdCell key="act" value="Not retryable" sub={anchorRetryReason(a.eventStatus)} />
          ),
        ]}
      />
    </section>
  );
}
