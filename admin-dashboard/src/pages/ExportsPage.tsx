import { useEffect, useState } from 'react';
import { Download, RefreshCw } from 'lucide-react';
import { api } from '../lib/api';
import { useApiData } from '../lib/useApiData';
import { ErrorState, Ledger, LoadingRows, PageHead, StatusChip } from '../components/AdminTable';
import { exportDownloadable, exportFileName, exportStatusLabel, formatAdminDate, hasQueuedExports } from '../lib/adminActions';

// The worker renders jobs on its own tick, so a queued export is not a failure and the
// console should show it turning ready without an operator hammering Refresh.
const POLL_MS = 8000;

export function ExportsPage() {
  const { data, loading, error, reload } = useApiData(() => api.getExports());
  const [kinds, setKinds] = useState<string[]>([]);
  const [kindsError, setKindsError] = useState('');
  const [form, setForm] = useState({ kind: '', projectId: '', from: '', to: '', password: '' });
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState('');
  const [failure, setFailure] = useState('');

  const items = data?.items ?? [];

  useEffect(() => {
    api
      .getExportKinds()
      .then((res) => setKinds(res.items ?? []))
      .catch((e) => setKindsError(e instanceof Error ? e.message : 'The supported export kinds could not be loaded.'));
  }, []);

  useEffect(() => {
    if (!hasQueuedExports(items)) return;
    const timer = window.setInterval(reload, POLL_MS);
    return () => window.clearInterval(timer);
  }, [items, reload]);

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (!form.kind) {
      setFailure('Choose what to export.');
      return;
    }
    if (!form.password) {
      setFailure('Your password is required: an export leaves this platform and can carry contact details.');
      return;
    }
    setBusy(true);
    setFailure('');
    setMessage('');
    try {
      const filters: Record<string, string> = {};
      if (form.projectId) filters.projectId = form.projectId;
      if (form.from) filters.from = form.from;
      if (form.to) filters.to = form.to;
      const job = await api.createExport({ kind: form.kind, password: form.password, filters });
      setMessage(`Queued ${job?.kind ?? form.kind}. The worker renders it shortly; this page refreshes on its own.`);
      setForm({ kind: '', projectId: '', from: '', to: '', password: '' });
      reload();
    } catch (e) {
      setFailure(e instanceof Error ? e.message : 'The export could not be queued.');
    } finally {
      setBusy(false);
    }
  };

  const download = async (job: any) => {
    setFailure('');
    try {
      const blob = await api.downloadExport(job.id);
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = exportFileName(job);
      document.body.appendChild(link);
      link.click();
      link.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      setFailure(e instanceof Error ? e.message : 'The export could not be downloaded.');
    }
  };

  if (loading) return <LoadingRows label="export jobs" />;
  if (error) return <ErrorState message={error} onRetry={reload} />;

  return (
    <section>
      <PageHead
        title="Data exports"
        blurb="CSV projections rendered by the background worker, not by the request, so a large register cannot time out. Files are addressed by job id and stop downloading once their window closes."
        count={{ total: items.length, open: items.filter((j) => j.status === 'requested').length }}
        actions={
          <button type="button" className="button button-secondary button-small" onClick={reload}>
            <RefreshCw size={14} aria-hidden="true" />
            Refresh
          </button>
        }
      />

      <div className="panel">
        <div className="panel-header">
          <div>
            <h2>Request an export</h2>
            <p>
              The kinds offered here are the ones the worker supports, read from the API rather than a list copied into
              this page.
            </p>
          </div>
        </div>
        {kindsError && (
          <p className="form-error" role="alert">
            {kindsError}
          </p>
        )}
        {kinds.length === 0 && !kindsError && <p className="field-help">Loading the supported kinds…</p>}
        <form className="form-grid form-grid-3" onSubmit={submit}>
          <div className="field">
            <label htmlFor="export-kind">What to export</label>
            <select
              id="export-kind"
              value={form.kind}
              onChange={(e) => setForm({ ...form, kind: e.target.value })}
              disabled={busy || !kinds.length}
            >
              <option value="">{kinds.length ? 'Choose a dataset…' : 'No kinds loaded'}</option>
              {kinds.map((k) => (
                <option key={k} value={k}>
                  {k.replace(/_/g, ' ')}
                </option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="export-project">
              Project id<span className="optional">optional</span>
            </label>
            <input
              id="export-project"
              value={form.projectId}
              onChange={(e) => setForm({ ...form, projectId: e.target.value })}
              placeholder="Restricts rows to one project"
              autoComplete="off"
            />
          </div>
          <div className="field">
            <label htmlFor="export-from">
              From<span className="optional">optional</span>
            </label>
            <input id="export-from" type="date" value={form.from} onChange={(e) => setForm({ ...form, from: e.target.value })} />
          </div>
          <div className="field">
            <label htmlFor="export-to">
              To<span className="optional">optional</span>
            </label>
            <input id="export-to" type="date" value={form.to} onChange={(e) => setForm({ ...form, to: e.target.value })} />
          </div>
          <div className="field">
            <label htmlFor="export-password">
              Your password<span className="optional">required</span>
            </label>
            <input
              id="export-password"
              type="password"
              autoComplete="current-password"
              value={form.password}
              onChange={(e) => setForm({ ...form, password: e.target.value })}
            />
            <p className="field-help">Some exports contain contact details, so the admin role alone is not enough.</p>
          </div>
          <div className="field">
            <button type="submit" className="button button-primary" disabled={busy}>
              {busy ? 'Queuing…' : 'Queue export'}
            </button>
          </div>
        </form>
        {message && (
          <p className="notice notice-success" role="status">
            {message}
          </p>
        )}
        {failure && (
          <p className="form-error" role="alert">
            {failure}
          </p>
        )}
      </div>

      <div className="panel">
        <div className="panel-header">
          <div>
            <h2>Jobs</h2>
            <p>Newest first. A job that failed keeps the worker's own reason so it can be fixed rather than guessed at.</p>
          </div>
        </div>
        <Ledger
          columns={['Kind', 'Scope', 'Status', 'Rows', 'Requested', 'Download window', 'Action']}
          items={items}
          keyOf={(j) => j.id}
          emptyText="No export has been requested."
          cells={(j) => {
            const status = exportStatusLabel(j);
            const filters = j.filters ?? {};
            const downloadable = exportDownloadable(j);
            return [
              <strong key="k">{String(j.kind).replace(/_/g, ' ')}</strong>,
              <span key="sc" className="cell-note">
                {filters.projectId ? `project ${filters.projectId.slice(0, 8)}… ` : ''}
                {filters.from || filters.to ? `${filters.from || '…'} → ${filters.to || '…'}` : 'all time'}
              </span>,
              <StatusChip key="st" tone={status.tone} value={status.label} />,
              j.status === 'ready' ? j.rowCount.toLocaleString() : '—',
              formatAdminDate(j.createdAt),
              j.expiresAt ? formatAdminDate(j.expiresAt) : '—',
              <div className="cell-stack" key="act">
                {downloadable ? (
                  <button type="button" className="row-action" onClick={() => download(j)}>
                    <Download size={13} aria-hidden="true" />
                    Download CSV
                  </button>
                ) : (
                  <span className="cell-note">
                    {j.status === 'failed' ? `Worker said: ${j.lastError || 'no reason recorded'}` : 'Not available.'}
                  </span>
                )}
                {j.completedAt && <small>Rendered {formatAdminDate(j.completedAt)}</small>}
              </div>,
            ];
          }}
        />
      </div>
    </section>
  );
}
