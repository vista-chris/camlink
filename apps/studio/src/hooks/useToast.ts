import { useCallback, useEffect, useRef, useState } from 'react';
import type { ToastMessage } from '../components/ui.tsx';

export type ToastTone = 'info' | 'success' | 'error';

export function useToast() {
  const [toasts, setToasts] = useState<ToastMessage[]>([]);
  const idRef = useRef(0);
  const timers = useRef<Map<number, number>>(new Map());

  const dismiss = useCallback((id: number) => {
    setToasts((current) => current.filter((toast) => toast.id !== id));
    const timer = timers.current.get(id);
    if (timer) window.clearTimeout(timer);
    timers.current.delete(id);
  }, []);

  const push = useCallback(
    (message: string, tone: ToastTone = 'info') => {
      const id = ++idRef.current;
      setToasts((current) => [...current.slice(-2), { id, tone, message }]);
      const timer = window.setTimeout(() => dismiss(id), tone === 'error' ? 5200 : 3200);
      timers.current.set(id, timer);
    },
    [dismiss],
  );

  useEffect(() => {
    return () => {
      for (const timer of timers.current.values()) window.clearTimeout(timer);
      timers.current.clear();
    };
  }, []);

  return { toasts, push, dismiss };
}
