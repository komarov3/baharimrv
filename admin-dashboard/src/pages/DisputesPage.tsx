import { useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, IdCell, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { RowAction } from '../components/RowAction';
import { formatAdminDate, outcomeOptions, shortId } from '../lib/adminActions';

const TONES: Record<string, string> = { open: 'status-warning', resolved: 'status-neutral' };

export function DisputesPage() {
  const { data, loading, error, reload } = useApiData(() => api.getDisputes());
  const [onlyOpen, setOnlyOpen] = useState(true);
  if (loading) return <LoadingRows label="disputes" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const open = items.filter((d) => d.status === 'open').length;
  const visible = onlyOpen ? items.filter((d) => d.status === 'open') : items;

  return (
    <section>
      <PageHead
        title="Disputes"
        blurb="A challenge against a submitted claim. The activity is held out of reporting while it is open: upholding it keeps the claim withdrawn, dismissing it restores the activity to the status it held before the dispute."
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
        columns={['Activity', 'Project', 'Contested', 'Status', 'Written resolution', 'Action']}
        items={visible}
        keyOf={(d) => d.id}
        emptyText="No disputes have been raised against any submitted claim."
        cells={(d) => [
          <div className="cell-stack" key="a">
            <strong>{d.activityTitle || 'Unknown activity'}</strong>
            <small>{shortId(d.activityId)}</small>
          </div>,
          d.projectName || '—',
          <div className="cell-stack" key="r">
            <span>{d.reason}</span>
            <small>Raised {formatAdminDate(d.createdAt)}</small>
            {d.previousStatus && <small>Displaced status: {d.previousStatus}</small>}
          </div>,
          <StatusChip
            key="s"
            tone={TONES[d.status] ?? 'status-neutral'}
            value={d.status === 'resolved' && d.outcome ? `Resolved · ${d.outcome}` : d.status}
          />,
          d.resolvedAt ? (
            <div className="cell-stack" key="w">
              <span>{d.resolution}</span>
              <small>{formatAdminDate(d.resolvedAt)}</small>
            </div>
          ) : (
            <span className="cell-note">Nothing recorded yet.</span>
          ),
          d.status === 'open' ? (
            <RowAction
              key="act"
              label="Resolve dispute"
              summary={`Resolve the dispute on ${d.activityTitle || shortId(d.activityId)}`}
              danger
              confirmLabel="Record resolution"
              fields={[
                {
                  key: 'outcome',
                  label: 'Outcome',
                  kind: 'select',
                  placeholder: 'Upheld or dismissed',
                  options: outcomeOptions('dispute').map((o) => ({ value: o.value, label: o.label })),
                  help: outcomeOptions('dispute')
                    .map((o) => `${o.label}: ${o.hint}`)
                    .join(' '),
                },
                {
                  key: 'resolution',
                  label: 'Written resolution',
                  kind: 'textarea',
                  placeholder: 'What was checked, what was found, and what happens to the claim.',
                },
                { key: 'password', label: 'Your password', kind: 'password', help: 'Confirms this decision; it overrides a field record.' },
              ]}
              run={async (v) => {
                await api.resolveDispute(d.id, {
                  password: v.password,
                  outcome: v.outcome,
                  resolution: v.resolution,
                });
                return `Dispute on ${d.activityTitle || shortId(d.activityId)} recorded as ${v.outcome}.`;
              }}
              onDone={reload}
            />
          ) : (
            <IdCell value={shortId(d.id)} sub="Already closed" />
          ),
        ]}
      />
    </section>
  );
}
