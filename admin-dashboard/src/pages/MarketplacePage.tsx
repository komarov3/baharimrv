import { useEffect, useState } from 'react';
import { api } from '../lib/api';

export function MarketplacePage() {
  const [items, setItems] = useState<any[]>([]);
  const [priceDrafts, setPriceDrafts] = useState<Record<string, string>>({});
  const [currencyDrafts, setCurrencyDrafts] = useState<Record<string, string>>({});
  const [password, setPassword] = useState('');
  const [message, setMessage] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);

  const load = async () => {
    setLoading(true);
    setError('');
    try {
      const res = await api.getListings();
      setItems(res.items ?? []);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load listings.');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => { load(); }, []);

  const updateStatus = async (id: string, status: string) => {
    if (!password) { setError('Enter your admin password to update listing status.'); return; }
    setError('');
    setMessage('');
    try {
      await api.updateListing(id, { password, status });
      setMessage(`Listing ${id} set to ${status}.`);
      setPassword('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Listing update failed.');
    }
  };

  const updatePrice = async (id: string) => {
    if (!password) { setError('Enter your admin password to update listing price.'); return; }
    const pricePerTonne = priceDrafts[id]?.trim();
    const currency = currencyDrafts[id]?.trim().toUpperCase();
    if (!pricePerTonne) { setError('Enter a price before saving.'); return; }
    setError('');
    setMessage('');
    try {
      await api.updateListing(id, { password, pricePerTonne, currency: currency || undefined });
      setMessage(`Listing ${id} price updated.`);
      setPassword('');
      await load();
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Price update failed.');
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '12px' }}>
        <h1>Marketplace listings ({items.length})</h1>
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
      <div style={{ overflowX: 'auto' }}>
        <table>
          <thead>
            <tr>
              <th>Listing ID</th>
              <th>Batch ID</th>
              <th>Product Type</th>
              <th>Price / tCO2e</th>
              <th>Edit Price</th>
              <th>Status</th>
              <th>Actions</th>
            </tr>
          </thead>
          <tbody>
            {items.map((item) => (
              <tr key={item.id}>
                <td><code>{String(item.id).slice(0, 8)}</code></td>
                <td><code>{String(item.batchId).slice(0, 8)}</code></td>
                <td>{item.productType}</td>
                <td>{item.pricePerTonne} {item.currency}</td>
                <td style={{ display: 'flex', gap: '4px', alignItems: 'center' }}>
                  <input
                    style={{ width: '76px', padding: '4px' }}
                    placeholder={item.pricePerTonne}
                    value={priceDrafts[item.id] ?? ''}
                    onChange={(e) => setPriceDrafts((prev) => ({ ...prev, [item.id]: e.target.value }))}
                  />
                  <input
                    style={{ width: '48px', padding: '4px' }}
                    maxLength={3}
                    placeholder={item.currency}
                    value={currencyDrafts[item.id] ?? ''}
                    onChange={(e) => setCurrencyDrafts((prev) => ({ ...prev, [item.id]: e.target.value.toUpperCase() }))}
                  />
                  <button onClick={() => updatePrice(item.id)}>Save</button>
                </td>
                <td>{item.status}</td>
                <td style={{ display: 'flex', gap: '6px' }}>
                  {item.status !== 'active' && item.status !== 'sold_out' && (
                    <button onClick={() => updateStatus(item.id, 'active')}>Activate</button>
                  )}
                  {item.status === 'active' && (
                    <button onClick={() => updateStatus(item.id, 'paused')}>Pause</button>
                  )}
                  {item.status !== 'delisted' && item.status !== 'sold_out' && (
                    <button onClick={() => updateStatus(item.id, 'delisted')}>Delist</button>
                  )}
                </td>
              </tr>
            ))}
            {!loading && items.length === 0 && (
              <tr><td colSpan={7}>No marketplace listings.</td></tr>
            )}
          </tbody>
        </table>
      </div>
    </div>
  );
}
