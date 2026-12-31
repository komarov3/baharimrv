import { useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, IdCell, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { RowAction } from '../components/RowAction';
import { formatAdminDate, outcomeOptions, shortId } from '../lib/adminActions';

const TONES: Record<string, string> = {
  open: 'status-warning',
  satisfied: 'status-success',
  withdrawn: 'status-neutral',
};

export function CorrectionsPage() {
  const { data, loading, error, reload } = useApiData(() => api.getCorrections());
  const [onlyOpen, setOnlyOpen] = useState(true);
  if (loading) return <LoadingRows label="corrections" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const open = items.filter((c) => c.status === 'open').length;
  const visible = onlyOpen ? items.filter((c) => c.status === 'open') : items;

  return (
    <section>
      <PageHead
        title="Correction requests"
        blurb="A verifier asked for changes rather than rejecting a claim. Marking a request satisfied puts the activity back in the verification queue; withdrawn leaves the original claim standing. The backend refuses to mark a request satisfied once its verification request has moved on, and says so."
        count={{ total: items.length, open }}
        actions={
          <>
            <button
              type="button"
              className="button button-secondary button-small"
              aria-pressed={onlyOpen}
              onClick={() => setOnlyOpen((v) => !v)}
            >
              {onlyOpen ? 'Showing open only' : 'Showing all'}
            </button>
            <button type="button" className="button button-secondary button-small" onClick={reload}>
              <RefreshCw size={14} aria-hidden="true" />
              Refresh
            </button>
          </>
        }
      />
      <Ledger
        columns={['Activity', 'Project', 'Requested changes', 'Status', 'Written resolution', 'Action']}
        items={visible}
        keyOf={(c) => c.id}
        emptyText="No verifier has requested corrections."
        cells={(c) => [
          <div className="cell-stack" key="a">
            <strong>{c.activityTitle || 'Unknown activity'}</strong>
            <small>{shortId(c.activityId)}</small>
          </div>,
          c.projectName || '—',
          <div className="cell-stack" key="r">
            <span>{c.reason}</span>
            <small>
              {c.verifierName || 'Verifier'} asked {formatAdminDate(c.createdAt)}
            </small>
            {c.supersedingEventId && <small>Superseding event {shortId(c.supersedingEventId)}</small>}
          </div>,
          <StatusChip key="s" tone={TONES[c.status] ?? 'status-neutral'} value={c.status} />,
          c.resolvedAt ? (
            <div className="cell-stack" key="w">
              <span>{c.resolution}</span>
              <small>{formatAdminDate(c.resolvedAt)}</small>
            </div>
          ) : (
            <span className="cell-note">Nothing recorded yet.</span>
          ),
          c.status === 'open' ? (
            <RowAction
              key="act"
              label="Resolve request"
              summary={`Resolve the correction request on ${c.activityTitle || shortId(c.activityId)}`}
              confirmLabel="Record resolution"
              fields={[
                {
                  key: 'outcome',
                  label: 'Outcome',
                  kind: 'select',
                  placeholder: 'Satisfied or withdrawn',
                  options: outcomeOptions('correction').map((o) => ({ value: o.value, label: o.label })),
                  help: outcomeOptions('correction')
                    .map((o) => `${o.label}: ${o.hint}`)
                    .join(' '),
                },
                {
                  key: 'resolution',
                  label: 'Written resolution',
                  kind: 'textarea',
                  placeholder: 'What changed, or why the request was dropped.',
                },
                { key: 'password', label: 'Your password', kind: 'password', help: 'Confirms this decision.' },
              ]}
              run={async (v) => {
                await api.resolveCorrection(c.id, {
                  password: v.password,
                  outcome: v.outcome,
                  resolution: v.resolution,
                });
                return `Correction request on ${c.activityTitle || shortId(c.activityId)} recorded as ${v.outcome}.`;
              }}
              onDone={reload}
            />
          ) : (
            <IdCell value={shortId(c.id)} sub="Already closed" />
          ),
        ]}
      />
    </section>
  );
}
