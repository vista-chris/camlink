import type { ReactNode } from 'react';
import { Icon, type IconName } from './Icons.tsx';
import { Switch } from './ui/switch.tsx';
import { ToggleGroup, ToggleGroupItem } from './ui/toggle-group.tsx';
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from './ui/dialog.tsx';

export function Toggle({
  checked,
  onChange,
  label,
}: {
  checked: boolean;
  onChange: (value: boolean) => void;
  label: string;
}) {
  return <Switch checked={checked} onCheckedChange={onChange} aria-label={label} />;
}

export function Segmented<T extends string>({
  options,
  value,
  onChange,
  accent = false,
  ariaLabel,
}: {
  options: Array<{ value: T; label: string; disabled?: boolean }>;
  value: T;
  onChange: (value: T) => void;
  accent?: boolean;
  ariaLabel: string;
}) {
  return (
    <ToggleGroup
      type="single"
      value={value}
      onValueChange={(next) => {
        if (next) onChange(next as T);
      }}
      aria-label={ariaLabel}
      className={accent ? 'border-primary/30 bg-primary/5' : undefined}
    >
      {options.map((option) => (
        <ToggleGroupItem key={option.value} value={option.value} disabled={option.disabled}>
          {option.label}
        </ToggleGroupItem>
      ))}
    </ToggleGroup>
  );
}

export function SettingRow({
  title,
  sub,
  children,
}: {
  title: string;
  sub?: string;
  children?: ReactNode;
}) {
  return (
    <div className="setting-row">
      <div className="setting-row__body">
        <div className="setting-row__title">{title}</div>
        {sub ? <div className="setting-row__sub">{sub}</div> : null}
      </div>
      {children}
    </div>
  );
}

export function Field({ label, hint, children }: { label: string; hint?: string; children: ReactNode }) {
  return (
    <label className="field">
      <span className="field__label">
        <span>{label}</span>
        {hint ? <span className="faint tiny">{hint}</span> : null}
      </span>
      {children}
    </label>
  );
}

export function Stat({
  label,
  value,
  unit,
  small = false,
}: {
  label: string;
  value: ReactNode;
  unit?: string;
  small?: boolean;
}) {
  return (
    <div className="stat">
      <span className="stat__label">{label}</span>
      <span className={`stat__value ${small ? 'stat__value--sm' : ''}`}>
        {value}
        {unit ? <small> {unit}</small> : null}
      </span>
    </div>
  );
}

export function EmptyState({
  icon = 'camera',
  title,
  children,
  action,
}: {
  icon?: IconName;
  title: string;
  children?: ReactNode;
  action?: ReactNode;
}) {
  return (
    <div className="empty">
      <div className="empty__icon">
        <Icon name={icon} size={26} />
      </div>
      <h3>{title}</h3>
      {children ? <p>{children}</p> : null}
      {action}
    </div>
  );
}

export function Modal({
  open,
  onClose,
  title,
  children,
  closeLabel = 'Close',
}: {
  open: boolean;
  onClose: () => void;
  title: string;
  children: ReactNode;
  closeLabel?: string;
}) {
  return (
    <Dialog open={open} onOpenChange={(next) => { if (!next) onClose(); }}>
      <DialogContent className="max-h-[88dvh] overflow-y-auto border-white/12 bg-[#0d1013]/98 p-5 backdrop-blur-2xl max-sm:top-auto max-sm:bottom-0 max-sm:max-w-none max-sm:translate-y-0 max-sm:rounded-b-none max-sm:border-x-0 max-sm:border-b-0">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
          <DialogDescription className="sr-only">{title}</DialogDescription>
        </DialogHeader>
        {children}
      </DialogContent>
      <span className="sr-only">{closeLabel}</span>
    </Dialog>
  );
}

export function Banner({
  tone = 'warning',
  icon = 'warning',
  children,
}: {
  tone?: 'warning' | 'danger' | 'info';
  icon?: IconName;
  children: ReactNode;
}) {
  return (
    <div className={`banner ${tone === 'danger' ? 'banner--danger' : tone === 'info' ? 'banner--info' : ''}`} role="status">
      <Icon name={icon} size={17} />
      <div>{children}</div>
    </div>
  );
}

export function CopyButton({
  value,
  label = 'Copy',
  onCopied,
  className = 'btn btn--sm',
}: {
  value: string;
  label?: string;
  onCopied?: (ok: boolean) => void;
  className?: string;
}) {
  const copy = async () => {
    let ok = false;
    try {
      await navigator.clipboard.writeText(value);
      ok = true;
    } catch {
      try {
        const textarea = document.createElement('textarea');
        textarea.value = value;
        textarea.style.position = 'fixed';
        textarea.style.opacity = '0';
        document.body.append(textarea);
        textarea.select();
        ok = document.execCommand('copy');
        textarea.remove();
      } catch {
        ok = false;
      }
    }
    onCopied?.(ok);
  };
  return (
    <button type="button" className={className} onClick={() => void copy()}>
      <Icon name="copy" size={14} />
      {label}
    </button>
  );
}

export interface ToastMessage {
  id: number;
  tone: 'info' | 'success' | 'error';
  message: string;
}

export function ToastStack({ toasts }: { toasts: ToastMessage[] }) {
  return (
    <div className="toast-stack" aria-live="polite" aria-atomic="true">
      {toasts.map((toast) => (
        <div key={toast.id} className="toast" data-tone={toast.tone}>
          <Icon
            name={toast.tone === 'error' ? 'warning' : toast.tone === 'success' ? 'circle-check' : 'info'}
            size={16}
          />
          <span>{toast.message}</span>
        </div>
      ))}
    </div>
  );
}
