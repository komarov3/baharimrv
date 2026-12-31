import { RefreshCw } from 'lucide-react';
import { useApiData } from '../lib/useApiData';
import { ErrorState, Ledger, LoadingRows } from './AdminTable';
import { cellText, humanizeColumn } from '../lib/adminActions';

// The fallback view for a collection with no dedicated page: it renders whatever the API
// returns, with captions and timestamps that an operator can read rather than raw keys and
// RFC 3339 strings.
export function ResourceTable({ title, loader }: { title: string; loader: () => Promise<{ items: any[] }> }) {
  const { data, loading, error, reload } = useApiData(loader);
  if (loading) return <LoadingRows label={title} />;
  if (error) return <ErrorState message={error} onRetry={reload} />;
  const items = data?.items ?? [];
  const columns = items.length ? Object.keys(items[0]).map(humanizeColumn) : [];
  return (
    <section>
      <div className="page-header">
        <div className="page-heading">
          <div className="page-title-row">
            <h1>{title}</h1>
            <span className="count-label">{items.length} record{items.length === 1 ? '' : 's'}</span>
          </div>
        </div>
        <div className="page-actions">
          <button type="button" className="button button-secondary button-small" onClick={reload}>
            <RefreshCw size={14} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>
      <Ledger
        columns={columns}
        items={items}
        keyOf={(row, idx) => row.id ?? String(idx)}
        emptyText="No records."
        cells={(row) => Object.keys(row).map((key) => <span className="hash-value" key={key}>{cellText(row[key])}</span>)}
      />
    </section>
  );
}
