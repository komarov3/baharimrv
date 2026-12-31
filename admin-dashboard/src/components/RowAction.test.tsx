import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { RowAction } from './RowAction';
import { ApiError } from '../lib/api';

const fields = [
  { key: 'outcome', label: 'Outcome', kind: 'select' as const, options: [{ value: 'upheld', label: 'Upheld' }] },
  { key: 'resolution', label: 'Written resolution', kind: 'textarea' as const },
  { key: 'password', label: 'Your password', kind: 'password' as const },
];

function open(label = 'Resolve dispute') {
  fireEvent.click(screen.getByRole('button', { name: label }));
}

describe('RowAction', () => {
  it('shows the sentence the backend wrote instead of a status code', async () => {
    const onDone = vi.fn();
    const run = vi.fn(async () => {
      throw new ApiError('a written resolution is required', 422, 'invalid_resolution');
    });
    render(<RowAction label="Resolve dispute" fields={fields} run={run} onDone={onDone} confirmLabel="Record resolution" />);
    open();
    fireEvent.change(screen.getByLabelText(/Outcome/), { target: { value: 'upheld' } });
    fireEvent.change(screen.getByLabelText(/Written resolution/), { target: { value: 'checked the plot ledger' } });
    fireEvent.change(screen.getByLabelText(/Your password/), { target: { value: 'hunter2' } });
    fireEvent.click(screen.getByRole('button', { name: 'Record resolution' }));

    const alert = await screen.findByRole('alert');
    // A bare "Request failed: 422" would leave the admin with nothing to fix.
    expect(alert).toHaveTextContent('a written resolution is required');
    expect(alert).not.toHaveTextContent('422');
    expect(onDone).not.toHaveBeenCalled();
    // The form stays open with the typed text so only the rejected part needs changing.
    expect(screen.getByLabelText(/Written resolution/)).toHaveValue('checked the plot ledger');
  });

  it('refuses to send a half-filled confirmation', async () => {
    const run = vi.fn(async () => 'done');
    render(<RowAction label="Revoke claim" fields={fields} run={run} onDone={vi.fn()} />);
    open('Revoke claim');
    fireEvent.click(screen.getByRole('button', { name: 'Confirm' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Written resolution and Your password are required.');
    expect(run).not.toHaveBeenCalled();
  });

  it('reports success, drops the password and refreshes the list', async () => {
    const onDone = vi.fn();
    let sent: Record<string, string> = {};
    const run = vi.fn(async (values: Record<string, string>) => {
      sent = values;
      return 'Dispute recorded as upheld.';
    });
    render(<RowAction label="Resolve dispute" fields={fields} run={run} onDone={onDone} />);
    open();
    fireEvent.change(screen.getByLabelText(/Outcome/), { target: { value: 'upheld' } });
    fireEvent.change(screen.getByLabelText(/Written resolution/), { target: { value: 'counts confirmed' } });
    fireEvent.change(screen.getByLabelText(/Your password/), { target: { value: 'hunter2' } });
    fireEvent.click(screen.getByRole('button', { name: 'Confirm' }));

    await waitFor(() => expect(onDone).toHaveBeenCalledTimes(1));
    expect(await screen.findByRole('status')).toHaveTextContent('Dispute recorded as upheld.');
    // Collapsed back to the trigger, so the next row starts from an empty password box.
    expect(screen.getByRole('button', { name: 'Resolve dispute' })).toBeInTheDocument();
    const again = screen.queryByLabelText(/Your password/);
    expect(again).toBeNull();
    expect(sent).toMatchObject({ outcome: 'upheld', resolution: 'counts confirmed', password: 'hunter2' });
  });

  it('explains why an impossible action cannot be taken', () => {
    render(
      <RowAction
        label="Revoke claim"
        fields={fields}
        disabledReason="This claim has already been revoked."
        run={vi.fn()}
        onDone={vi.fn()}
      />,
    );
    const trigger = screen.getByRole('button', { name: 'Revoke claim' });
    expect(trigger).toBeDisabled();
    // The reason is on the page, not only in a tooltip a keyboard user never sees.
    expect(trigger).toHaveAccessibleDescription('This claim has already been revoked.');
  });
});
