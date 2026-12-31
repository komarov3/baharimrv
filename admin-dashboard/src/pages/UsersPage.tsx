import { useState } from 'react';
import { RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { useAuth } from '../auth/AuthContext';
import { ErrorState, IdCell, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { RowAction } from '../components/RowAction';
import { accountState, formatAdminDate, shortId } from '../lib/adminActions';

// 'closed' and 'disabled' both leave the account unable to sign in. Only one of them can
// be undone from this screen, and the difference has to be visible before the click.
const TONES: Record<string, string> = {
  active: 'status-success',
  disabled: 'status-warning',
  closed: 'status-danger',
};

export function UsersPage() {
  const { data, loading, error, reload } = useApiData(() => api.getUsers());
  const { user } = useAuth();
  const [hideClosed, setHideClosed] = useState(false);
  if (loading) return <LoadingRows label="users" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const states = new Map(items.map((u) => [u.id, accountState(u)]));
  const closed = items.filter((u) => states.get(u.id) === 'closed').length;
  const visible = hideClosed ? items.filter((u) => states.get(u.id) !== 'closed') : items;

  return (
    <section>
      <PageHead
        title="Users"
        blurb="Suspending an account ends its sessions, refresh grants and issued OAuth grants now; re-enabling does not hand any of them back, so the person needs their password to return. An account closed by its holder cannot be re-enabled: its identity fields were replaced in place."
        count={{ total: items.length, open: closed }}
        actions={
          <>
            {closed > 0 && (
              <button
                type="button"
                className="button button-secondary button-small"
                aria-pressed={hideClosed}
                onClick={() => setHideClosed((v) => !v)}
              >
                {hideClosed ? 'Showing active accounts only' : `Hiding nothing (${closed} closed)`}
              </button>
            )}
            <button type="button" className="button button-secondary button-small" onClick={reload}>
              <RefreshCw size={14} aria-hidden="true" />
              Refresh
            </button>
          </>
        }
      />
      <Ledger
        columns={['Account', 'Role', 'Status', 'Identity', 'Action']}
        items={visible}
        keyOf={(u) => u.id}
        emptyText="No accounts have been registered yet."
        cells={(u) => [
          <div className="cell-stack" key="a">
            <strong>{u.name}</strong>
            <small>{u.email}</small>
            <small>{shortId(u.id)} · joined {formatAdminDate(u.createdAt)}</small>
          </div>,
          u.role,
          <div className="cell-stack" key="s">
            <StatusChip tone={TONES[u.status] ?? 'status-neutral'} value={u.status} />
            {u.closedAt && <small>Closed {formatAdminDate(u.closedAt)}</small>}
          </div>,
          <span key="i">{(u as any).identityState ?? 'unknown'}</span>,
          states.get(u.id) === 'closed' ? (
            <IdCell key="act" value="Closed by holder" sub="Not reversible; records stay for claim verification" />
          ) : states.get(u.id) === 'suspended' ? (
            <RowAction
              key="act"
              label="Re-enable"
              summary={`Restore access for ${u.name || shortId(u.id)}`}
              confirmLabel="Re-enable account"
              fields={[
                {
                  key: 'password',
                  label: 'Your password',
                  kind: 'password',
                  help: 'Their previous sessions and tokens stay revoked, so they sign in again with their own password.',
                },
              ]}
              run={async (v) => {
                await api.enableUser(u.id, v.password);
                return `${u.name || shortId(u.id)} can sign in again.`;
              }}
              onDone={reload}
            />
          ) : (
            <RowAction
              key="act"
              label="Suspend"
              summary={`Suspend ${u.name || shortId(u.id)}`}
              danger
              confirmLabel="Suspend account"
              disabledReason={u.id === user?.id ? 'Suspending your own account would sign you out with no administrator left to reverse it.' : ''}
              fields={[
                {
                  key: 'password',
                  label: 'Your password',
                  kind: 'password',
                  help: 'Ends every live session, refresh grant and OAuth grant for this account. Their records, claims and anchors are untouched.',
                },
              ]}
              run={async (v) => {
                await api.disableUser(u.id, v.password);
                return `${u.name || shortId(u.id)} is suspended and signed out.`;
              }}
              onDone={reload}
            />
          ),
        ]}
      />
    </section>
  );
}
