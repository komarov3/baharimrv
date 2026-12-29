import { useEffect, useState } from 'react';
import { api } from '../lib/api';

export function CreditBatchesPage() {
  const [batches, setBatches] = useState<any[]>([]);
  const [statusFilter, setStatusFilter] = useState('');
  const [cases, setCases] = useState<any[]>([]);
  const [forwardOrders, setForwardOrders] = useState<any[]>([]);
  const [password, setPassword] = useState('');
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);

  const load = async () => {
    setLoading(true);
    setError('');
    try {
      const [b, c, fo] = await Promise.all([api.getCreditBatches(), api.getReconciliationCases(), api.getForwardOrders()]);
      setBatches(b.items ?? []);
      setCases(c.items ?? []);
      setForwardOrders(fo.items ?? []);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load credit batches.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { load(); }, []);

  const reconcile = async (id: string) => {
    if (!password) { setError('Enter your admin password to confirm reconciliation.'); return; }
    setError('');
    setMessage('');
    try {
      await api.reconcileCreditBatch(id, { password });
      setMessage(`Batch ${id} marked reconciled.`);
      setPassword('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Reconciliation failed.');
    }
  };

  const setCaseStatus = async (id: string, status: 'open' | 'resolved') => {
    if (!password) { setError('Enter your admin password to update reconciliation cases.'); return; }
    setError('');
    setMessage('');
    try {
      await api.resolveReconciliationCase(id, status, password);
      setMessage(`Case ${id} set to ${status}.`);
      setPassword('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Case update failed.');
    }
  };

  const downloadCert = async (batchId: string, name?: string) => {
    setError('');
    try {
      const blob = await api.downloadBatchCertificate(batchId);
      const url = URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = name || `certificate-${batchId}.pdf`;
      document.body.appendChild(a);
      a.click();
      a.remove();
      URL.revokeObjectURL(url);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Certificate download failed.');
    }
  };

  const fulfillOrder = async (id: string) => {
    setError('');
    setMessage('');
    try {
      await api.fulfillForwardOrder(id);
      setMessage(`Forward order ${id} marked fulfilled.`);
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Forward order fulfillment failed.');
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '20px' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px' }}>
        <h1>Credit batches &amp; reconciliation</h1>
        <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
          <input
            type="password"
            placeholder="Admin password for actions"
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            style={{ padding: '6px 10px' }}
          />
          <button onClick={load} disabled={loading}>Refresh</button>
        </div>
      </div>
      {message && <div style={{ color: '#08775e', fontWeight: 600 }}>{message}</div>}
      {error && <div style={{ color: '#b91c1c', fontWeight: 600 }}>{error}</div>}

      <section>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '8px' }}>
          <h2>Credit batches ({batches.length})</h2>
          <select value={statusFilter} onChange={(e) => setStatusFilter(e.target.value)} style={{ padding: '4px 8px' }}>
            <option value="">All statuses</option>
            <option value="pending_reconciliation">Pending reconciliation</option>
            <option value="issued">Issued</option>
            <option value="partially_sold">Partially sold</option>
            <option value="sold_out">Sold out</option>
          </select>
        </div>
        <div style={{ overflowX: 'auto' }}>
          <table>
            <thead>
              <tr>
                <th>Batch ID</th>
                <th>Registry</th>
                <th>Issuance ID</th>
                <th>Activity</th>
                <th>Vintage</th>
                <th>Serial Range</th>
                <th>Available / Total</th>
                <th>Mode</th>
                <th>Certificate</th>
                <th>Chain ID</th>
                <th>Status</th>
                <th>Reconciled</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody>
              {batches.filter((b) => !statusFilter || b.status === statusFilter).map((b) => (
                <tr key={b.id}>
                  <td><code>{String(b.id).slice(0, 8)}</code></td>
                  <td>{b.registryName}</td>
                  <td><code>{b.registryIssuanceId}</code></td>
                  <td>{b.activityId ? <code>{String(b.activityId).slice(0, 8)}</code> : '—'}</td>
                  <td>{b.vintage}</td>
                  <td><code>{b.serialStart} - {b.serialEnd}</code></td>
                  <td>{b.availableQuantity} / {b.quantity}</td>
                  <td>{b.adapterMode}</td>
                  <td>
                    {b.certificateName ? (
                      <button onClick={() => downloadCert(b.id, b.certificateName)}>{b.certificateName}</button>
                    ) : '—'}
                  </td>
                  <td>{b.chainCreditObjectId ? <code>{String(b.chainCreditObjectId).slice(0, 10)}</code> : '—'}</td>
                  <td>{b.status}</td>
                  <td>{b.reconciledAt ? String(b.reconciledAt).slice(0, 10) : 'Pending'}</td>
                  <td>
                    {!b.reconciledAt && b.status !== 'partially_sold' && b.status !== 'sold_out' ? (
                      <button onClick={() => reconcile(b.id)}>Mark reconciled</button>
                    ) : (
                      <span>{b.reconciledAt ? 'Reconciled' : b.status}</span>
                    )}
                  </td>
                </tr>
              ))}
              {!loading && batches.length === 0 && (
                <tr><td colSpan={13}>No credit batches registered.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2>Reconciliation cases ({cases.length})</h2>
        <div style={{ overflowX: 'auto' }}>
          <table>
            <thead>
              <tr>
                <th>Case ID</th>
                <th>Batch ID</th>
                <th>Reason</th>
                <th>Status</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody>
              {cases.map((c) => (
                <tr key={c.id}>
                  <td><code>{String(c.id).slice(0, 8)}</code></td>
                  <td><code>{String(c.batchId).slice(0, 8)}</code></td>
                  <td>{c.reason}</td>
                  <td>{c.status}</td>
                  <td>
                    {c.status === 'open' ? (
                      <button onClick={() => setCaseStatus(c.id, 'resolved')}>Resolve</button>
                    ) : (
                      <button onClick={() => setCaseStatus(c.id, 'open')}>Reopen</button>
                    )}
                  </td>
                </tr>
              ))}
              {!loading && cases.length === 0 && (
                <tr><td colSpan={5}>No reconciliation cases.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </section>

      <section>
        <h2>Forward orders ({forwardOrders.length})</h2>
        <div style={{ overflowX: 'auto' }}>
          <table>
            <thead>
              <tr>
                <th>Order ID</th>
                <th>Batch ID</th>
                <th>Quantity</th>
                <th>Total</th>
                <th>Status</th>
                <th>Action</th>
              </tr>
            </thead>
            <tbody>
              {forwardOrders.map((f) => (
                <tr key={f.id}>
                  <td><code>{String(f.id).slice(0, 8)}</code></td>
                  <td><code>{String(f.batchId).slice(0, 8)}</code></td>
                  <td>{f.quantity} tCO2e</td>
                  <td>{f.currency} {f.grossAmount}</td>
                  <td>{f.status}</td>
                  <td>
                    {f.status === 'reserved' ? (
                      <button onClick={() => fulfillOrder(f.id)}>Mark fulfilled</button>
                    ) : '—'}
                  </td>
                </tr>
              ))}
              {!loading && forwardOrders.length === 0 && (
                <tr><td colSpan={6}>No forward orders.</td></tr>
              )}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
