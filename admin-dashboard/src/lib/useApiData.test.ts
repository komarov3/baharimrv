import { act, renderHook, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { useApiData } from './useApiData';

// Every page passes an inline loader (`useApiData(() => api.getUsers())`), which is a new
// function identity on every render. If the effect keys on that identity, each completed
// fetch re-renders and re-runs the effect, so the console fetches the same admin endpoint
// forever. These tests hold that boundary.
describe('useApiData', () => {
  it('fetches once even though the loader identity changes every render', async () => {
    const loader = vi.fn(async () => ({ items: [{ id: '1' }] }));
    const { rerender, result } = renderHook(() => useApiData(() => loader()));

    await waitForLoad(result);
    expect(result.current.data).toEqual({ items: [{ id: '1' }] });
    expect(loader).toHaveBeenCalledTimes(1);

    rerender();
    rerender();
    await act(async () => {
      await Promise.resolve();
    });
    expect(loader).toHaveBeenCalledTimes(1);
  });

  it('refetches exactly once per reload', async () => {
    const loader = vi.fn(async () => ({ items: [] as unknown[] }));
    const { result } = renderHook(() => useApiData(() => loader()));
    await waitForLoad(result);
    expect(loader).toHaveBeenCalledTimes(1);

    act(() => result.current.reload());
    await waitForLoad(result);
    expect(loader).toHaveBeenCalledTimes(2);
  });

  it('reports the server sentence rather than a bare status', async () => {
    const loader = vi.fn(async () => {
      throw new Error('Recent password confirmation is required.');
    });
    const { result } = renderHook(() => useApiData(() => loader()));
    await act(async () => {
      await Promise.resolve();
    });
    expect(result.current.error).toBe('Recent password confirmation is required.');
    expect(result.current.loading).toBe(false);
  });

  it('stops writing state once unmounted', async () => {
    let resolve: (value: { items: unknown[] }) => void = () => {};
    const loader = vi.fn(() => new Promise<{ items: unknown[] }>((r) => { resolve = r; }));
    const { result, unmount } = renderHook(() => useApiData(() => loader()));
    unmount();
    await act(async () => {
      resolve({ items: [{ id: 'late' }] });
      await Promise.resolve();
    });
    expect(result.current.data).toBeNull();
  });
});

async function waitForLoad(result: { current: { loading: boolean } }) {
  await waitFor(() => expect(result.current.loading).toBe(false));
}
