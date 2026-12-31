import { useId, useRef, useState } from 'react';
import { AlertCircle, ShieldCheck } from 'lucide-react';

type FieldBase = { key: string; label: string; help?: string; optional?: boolean };

export type RowActionField =
  | (FieldBase & { kind: 'password' })
  | (FieldBase & { kind: 'text'; placeholder?: string })
  | (FieldBase & { kind: 'textarea'; placeholder?: string })
  | (FieldBase & { kind: 'date' })
  | (FieldBase & { kind: 'select'; options: { value: string; label: string }[]; placeholder?: string });

type Props = {
  label: string;
  /** Shown as the fieldset legend so the operator knows which row they are confirming. */
  summary?: string;
  fields: RowActionField[];
  /** Writes to the ledger or closes a claim permanently: the confirm button reads as destructive. */
  danger?: boolean;
  confirmLabel?: string;
  disabledReason?: string;
  /** Rejects with the backend message; resolves with an optional success line. */
  run: (values: Record<string, string>) => Promise<string | void>;
  onDone: () => void;
};

// Every one of these actions needs the admin's password in the body, not just the session
// cookie: the backend re-checks it with auth.CheckPassword. Rather than each page
// hand-rolling that form, the row expands into this one and the failure text the server
// wrote for the operator is what gets shown.
export function RowAction({ label, summary, fields, danger, confirmLabel, disabledReason, run, onDone }: Props) {
  const [open, setOpen] = useState(false);
  const [values, setValues] = useState<Record<string, string>>({});
  const [error, setError] = useState('');
  const [flash, setFlash] = useState('');
  const [busy, setBusy] = useState(false);
  const id = useId();
  const wrap = useRef<HTMLDivElement>(null);

  const blocked = Boolean(disabledReason);
  const reset = () => {
    setValues({});
    setError('');
  };

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const missing = fields.filter((f) => !f.optional && !(values[f.key] ?? '').trim());
    if (missing.length) {
      setError(`${missing.map((f) => f.label).join(' and ')} ${missing.length === 1 ? 'is' : 'are'} required.`);
      return;
    }
    setBusy(true);
    setError('');
    try {
      const message = await run(values);
      setFlash(typeof message === 'string' && message ? message : 'Done.');
      reset();
      setOpen(false);
      onDone();
    } catch (e) {
      // ApiError carries the server's own sentence ("a written resolution is required").
      // Falling back to a generic label hides the one thing the admin could fix.
      setError(e instanceof Error ? e.message : 'The request failed.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="row-action-wrap">
      {flash && (
        <p className="notice notice-success" role="status">
          <ShieldCheck size={14} aria-hidden="true" />
          <span>{flash}</span>
        </p>
      )}
      {blocked ? (
        <>
          <button type="button" className="row-action" disabled aria-describedby={`${id}-blocked`}>
            {label}
          </button>
          <p className="field-help" id={`${id}-blocked`}>
            {disabledReason}
          </p>
        </>
      ) : !open ? (
        <button
          type="button"
          className="row-action"
          disabled={blocked}
          aria-expanded={false}
          aria-controls={id}
          title={disabledReason ?? label}
          onClick={() => {
            setOpen(true);
            setFlash('');
            // The first control, not the password: an admin is usually correcting the
            // reason text and should not have to tab back through the form to reach it.
            queueMicrotask(() => wrap.current?.querySelector<HTMLElement>('input, textarea, select')?.focus());
          }}
        >
          {label}
        </button>
      ) : (
        <form id={id} className="row-action-form" aria-label={summary ?? label} onSubmit={submit}>
          <p className="section-label">{summary ?? label}</p>
          {fields.map((field) => {
            const fieldId = `${id}-${field.key}`;
            const value = values[field.key] ?? '';
            const shared = {
              id: fieldId,
              name: field.key,
              value,
              disabled: busy,
              'aria-describedby': field.help ? `${fieldId}-help` : undefined,
              onChange: (e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement | HTMLSelectElement>) =>
                setValues((prev) => ({ ...prev, [field.key]: e.target.value })),
            };
            return (
              <div className="field" key={field.key}>
                <label htmlFor={fieldId}>
                  {field.label}
                  {'optional' in field && field.optional ? (
                    <span className="optional">optional</span>
                  ) : (
                    <span className="optional">required</span>
                  )}
                </label>
                {field.kind === 'select' ? (
                  <select {...shared}>
                    <option value="">{field.placeholder ?? 'Choose…'}</option>
                    {field.options.map((o) => (
                      <option key={o.value} value={o.value}>
                        {o.label}
                      </option>
                    ))}
                  </select>
                ) : field.kind === 'textarea' ? (
                  <textarea {...shared} rows={3} placeholder={field.placeholder} />
                ) : (
                  <input
                    {...shared}
                    type={field.kind === 'password' ? 'password' : field.kind === 'date' ? 'date' : 'text'}
                    placeholder={'placeholder' in field ? field.placeholder : undefined}
                    autoComplete={field.kind === 'password' ? 'current-password' : 'off'}
                  />
                )}
                {field.help && (
                  <p className="field-help" id={`${fieldId}-help`}>
                    {field.help}
                  </p>
                )}
              </div>
            );
          })}
          {error && (
            <p className="form-error" role="alert">
              <AlertCircle size={14} aria-hidden="true" />
              <span>{error}</span>
            </p>
          )}
          <div className="button-row">
            <button type="submit" className={`button ${danger ? 'button-danger' : 'button-primary'} button-small`} disabled={busy}>
              {busy ? 'Working…' : confirmLabel ?? 'Confirm'}
            </button>
            <button
              type="button"
              className="button button-secondary button-small"
              disabled={busy}
              onClick={() => {
                setOpen(false);
                reset();
              }}
            >
              Cancel
            </button>
          </div>
        </form>
      )}
    </div>
  );
}
