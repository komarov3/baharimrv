import { useState } from 'react';
import { ExternalLink, RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { RowAction } from '../components/RowAction';
import { formatAdminDate, revocationLabel, revokeAvailability, shortId, truncateHash } from '../lib/adminActions';

const STATUS_TONES: Record<string, string> = {
  anchored: 'status-success',
  pending: 'status-info',
  failed: 'status-danger',
  superseded: 'status-info',
  disputed: 'status-warning',
  revoked: 'status-danger',
};

const FILTERS = [
  { value: '', label: 'All claims' },
  { value: 'anchored', label: 'Anchored' },
  { value: 'revoked', label: 'Revoked' },
  { value: 'pending', label: 'Not anchored yet' },
];

export function ProvenancePage() {
  const { data, loading, error, reload } = useApiData(() => api.getProvenanceEvents());
  const [filter, setFilter] = useState('');
  if (loading) return <LoadingRows label="provenance events" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const pending = items.filter((e) => e.status === 'pending' || e.status === 'failed').length;
  const revoked = items.filter((e) => e.revocation && e.revocation !== 'none').length;
  const visible = filter ? items.filter((e) => (filter === 'pending' ? e.status === 'pending' || e.status === 'failed' : e.status === filter)) : items;

  return (
    <section>
      <PageHead
        title="Anchored claims"
        blurb="One row per claim version submitted to the ledger. Anchoring is the commitment, not the data: the hash is what sits on-chain. Revoking is the only way to retract a published claim, and it publishes an AnchorRevoked event rather than changing the anchor, which is why the ledger was told is stated per row."
        count={{ total: items.length, open: revoked }}
        actions={
          <>
            <label className="sr-only" htmlFor="provenance-filter">
              Filter claim status
            </label>
            <select id="provenance-filter" className="button button-secondary button-small" value={filter} onChange={(e) => setFilter(e.target.value)}>
              {FILTERS.map((f) => (
                <option key={f.value} value={f.value}>
                  {f.label}
                  {f.value === 'pending' && pending ? ` (${pending})` : ''}
                </option>
              ))}
            </select>
            <button type="button" className="button button-secondary button-small" onClick={reload}>
              <RefreshCw size={14} aria-hidden="true" />
              Refresh
            </button>
          </>
        }
      />
      <Ledger
        columns={['Activity', 'Claim', 'Ledger reference', 'Status', 'Revocation', 'Action']}
        items={visible}
        keyOf={(e) => e.id}
        emptyText={filter ? 'No claim versions match this filter.' : 'No provenance events have been recorded yet.'}
        cells={(e) => {
          const revocation = revocationLabel(e.revocation);
          return [
            <div className="cell-stack" key="a">
              <strong>{e.activityTitle || 'Unknown activity'}</strong>
              <small>{e.projectName || shortId(e.activityId)}</small>
            </div>,
            <div className="cell-stack" key="c">
              <span>{e.claimType}</span>
              <small>
                v{e.version} · {e.issuerDid ? shortId(e.issuerDid) : 'no DID'}
              </small>
            </div>,
            <div className="cell-stack" key="l">
              <code className="mono">{e.objectId ? truncateHash(e.objectId, 24) : '—'}</code>
              <small>{e.network}</small>
              {e.transactionReference && e.explorerUrl && (
                <a className="mono" href={e.explorerUrl} target="_blank" rel="noreferrer">
                  <ExternalLink size={11} aria-hidden="true" />
                  {truncateHash(e.transactionReference, 18)}
                </a>
              )}
            </div>,
            <StatusChip key="s" tone={STATUS_TONES[e.status] ?? 'status-neutral'} value={e.status} />,
            <div className="cell-stack" key="rv">
              <StatusChip tone={revocation.tone} value={revocation.label} />
              {e.revokedAt && <small>{formatAdminDate(e.revokedAt)}</small>}
              {revocation.blurb && <small>{revocation.blurb}</small>}
              {e.revokeError && <small>Publication failed: {e.revokeError}</small>}
            </div>,
            <RowAction
              key="act"
              label="Revoke claim"
              summary={`Revoke ${e.claimType} v${e.version} on ${e.activityTitle || shortId(e.activityId)}`}
              danger
              confirmLabel="Revoke this claim"
              disabledReason={revokeAvailability(e).enabled ? '' : revokeAvailability(e).reason}
              fields={[
                {
                  key: 'reason',
                  label: 'Reason',
                  kind: 'textarea',
                  placeholder: 'Why the published claim is being retracted. Recorded permanently; never shown on a public proof.',
                },
                { key: 'password', label: 'Your password', kind: 'password', help: 'Revocation is irreversible from this console.' },
              ]}
              run={async (v) => {
                const out = await api.revokeAnchor(e.id, { password: v.password, reason: v.reason });
                return out?.revocation === 'published'
                  ? `Revoked and published${out?.transactionRef ? ` (${shortId(out.transactionRef)})` : ''}.`
                  : `Revoked locally. The ledger was not told${out?.revocationError ? `: ${out.revocationError}` : ''}.`;
              }}
              onDone={reload}
            />
          ];
        }}
      />
    </section>
  );
}
