import type { ReactNode } from 'react';
import { RefreshCw, TriangleAlert } from 'lucide-react';

export function LoadingRows({ label }: { label: string }) {
  return (
    <div className="skeleton-stack" aria-busy="true">
      <p className="sr-only">Loading {label}…</p>
      <div className="skeleton skeleton-heading" />
      <div className="skeleton skeleton-row" />
      <div className="skeleton skeleton-row skeleton-row-1" />
      <div className="skeleton skeleton-row skeleton-row-2" />
    </div>
  );
}

export function ErrorState({ message, onRetry }: { message: string; onRetry?: () => void }) {
  return (
    <div className="state-panel state-error" role="alert">
      <TriangleAlert size={18} aria-hidden="true" />
      <div className="state-copy">
        <h3>Could not load this view</h3>
        <p>{message}</p>
        {onRetry && (
          <div className="state-actions">
            <button type="button" className="button button-secondary button-small" onClick={onRetry}>
              <RefreshCw size={14} aria-hidden="true" />
              Try again
            </button>
          </div>
        )}
      </div>
    </div>
  );
}

export function StatusChip({ value, tone = 'status-neutral' }: { value: ReactNode; tone?: string }) {
  return (
    <span className={`status ${tone}`}>
      <span className="status-dot" aria-hidden="true" />
      {value}
    </span>
  );
}

export function PageHead({
  title,
  blurb,
  count,
  actions,
}: {
  title: string;
  blurb: string;
  count?: { total: number; open?: number };
  actions?: ReactNode;
}) {
  return (
    <div className="page-header">
      <div className="page-heading">
        <div className="page-title-row">
          <h1>{title}</h1>
          {count && (
            <span className="count-label">
              {count.open !== undefined ? `${count.open} needing action · ${count.total} total` : `${count.total} total`}
            </span>
          )}
        </div>
        <p>{blurb}</p>
      </div>
      {actions && <div className="page-actions">{actions}</div>}
    </div>
  );
}

/**
 * Rows are rendered as label/value cells rather than bare values because below 640px the
 * ledger table becomes stacked cards, and a card cell with no caption is unreadable.
 */
export function Ledger({
  columns,
  items,
  keyOf,
  cells,
  emptyText,
}: {
  columns: string[];
  items: any[];
  keyOf: (item: any, index: number) => string;
  cells: (item: any) => ReactNode[];
  emptyText: string;
}) {
  if (!items.length) {
    return (
      <div className="state-panel">
        <p className="table-empty">{emptyText}</p>
      </div>
    );
  }
  return (
    <div className="table-scroll">
      <table className="ledger-table">
        <thead>
          <tr>
            {columns.map((c) => (
              <th key={c}>{c}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {items.map((item, index) => {
            const values = cells(item);
            return (
              <tr key={keyOf(item, index)}>
                {columns.map((label, i) => (
                  <td key={label} data-label={label}>
                    {values[i]}
                  </td>
                ))}
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}

export function IdCell({ value, sub }: { value: string; sub?: ReactNode }) {
  return (
    <div className="cell-stack">
      <code className="mono">{value}</code>
      {sub && <small>{sub}</small>}
    </div>
  );
}
