import type { ReactNode } from 'react';
import { cn } from '../lib/utils';
import { Badge } from './ui/badge.tsx';
import { Card, CardContent, CardHeader, CardTitle } from './ui/card.tsx';

export function StudioPage({
  eyebrow,
  title,
  description,
  actions,
  children,
  className,
}: {
  eyebrow: string;
  title: string;
  description?: string;
  actions?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <div className={cn('pro-page', className)}>
      <header className="pro-page__head">
        <div className="flex min-w-0 flex-col gap-1">
          <span className="pro-eyebrow">{eyebrow}</span>
          <h1>{title}</h1>
          {description ? <p>{description}</p> : null}
        </div>
        {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
      </header>
      {children}
    </div>
  );
}

export function Panel({
  title,
  eyebrow,
  action,
  children,
  className,
}: {
  title?: string;
  eyebrow?: string;
  action?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <Card className={cn('pro-panel border-white/10 bg-[#090c0f]', className)}>
      {title || eyebrow || action ? (
        <CardHeader className="pro-panel__head">
          <div className="flex flex-col gap-0.5">
            {eyebrow ? <span className="pro-eyebrow">{eyebrow}</span> : null}
            {title ? <CardTitle className="text-sm font-semibold tracking-tight text-white">{title}</CardTitle> : null}
          </div>
          {action}
        </CardHeader>
      ) : null}
      <CardContent className="pro-panel__body">{children}</CardContent>
    </Card>
  );
}

export function MetricTile({
  label,
  value,
  unit,
  tone = 'default',
}: {
  label: string;
  value: ReactNode;
  unit?: string;
  tone?: 'default' | 'success' | 'warning' | 'danger' | 'accent';
}) {
  return (
    <div className="pro-metric-tile" data-tone={tone}>
      <span>{label}</span>
      <strong>
        {value}
        {unit ? <small> {unit}</small> : null}
      </strong>
    </div>
  );
}

export function SectionLabel({ children, action }: { children: ReactNode; action?: ReactNode }) {
  return (
    <div className="pro-section-label">
      <span>{children}</span>
      {action}
    </div>
  );
}

export function LiveBadge({ live, label }: { live: boolean; label?: string }) {
  return (
    <Badge variant={live ? 'live' : 'outline'} className="gap-1.5">
      <span className="size-1 rounded-full bg-current" data-live={live} />
      {label ?? (live ? 'On air' : 'Standby')}
    </Badge>
  );
}
