import { useCallback, useEffect, useRef, useState } from 'react';

export function useApiData<T>(loader: () => Promise<T>) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [revision, setRevision] = useState(0);
  // Every caller passes an inline closure, so `loader` is a new function on every render.
  // Keying the effect on it refetches forever: a response re-renders, which makes a new
  // closure, which runs the effect again. The current closure is read through a ref instead,
  // which leaves reload() as the only thing that refetches.
  const load = useRef(loader);
  load.current = loader;
  const reload = useCallback(() => setRevision((v) => v + 1), []);
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    load.current().then((result) => { if (active) setData(result); }).catch((e) => { if (active) setError(e instanceof Error ? e.message : 'Failed to load'); }).finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, [revision]);
  return { data, error, loading, reload };
}
