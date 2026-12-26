import { AlertCircle, Check, Copy, Info, Lock, RefreshCw } from 'lucide-react';
import { useState, type ReactNode } from 'react';
import { Alert } from '../ui/Alert';
import { Button } from '../ui/Button';

interface AdminSectionHeaderProps {
  title: string;
  description: string;
  endpoint?: string;
  readOnly?: boolean;
  actions?: ReactNode;
}

export function AdminSectionHeader({
  title,
  description,
  endpoint,
  readOnly = true,
  actions,
}: AdminSectionHeaderProps) {
  return (
    <div className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
      <div className="space-y-1.5">
        <div className="flex flex-wrap items-center gap-2">
          <h2 className="font-display text-xl font-extrabold tracking-tight text-ink sm:text-2xl">
            {title}
          </h2>
          {readOnly && <ReadOnlyPill />}
        </div>
        <p className="max-w-2xl text-sm leading-relaxed text-ink-muted">{description}</p>
        {endpoint && (
          <p className="inline-flex items-center gap-1.5 rounded-lg border border-line bg-surface px-2.5 py-0.5 font-mono text-[11px] font-medium text-ink-subtle">
            <span className="h-1.5 w-1.5 rounded-full bg-brand-500" aria-hidden="true" />
            {endpoint}
          </p>
        )}
      </div>
      {actions && <div className="flex shrink-0 flex-wrap items-center gap-2">{actions}</div>}
    </div>
  );
}

export function ReadOnlyPill({ label = 'Read-only' }: { label?: string }) {
  return (
    <span className="inline-flex items-center gap-1 rounded-full bg-stone-100 px-2.5 py-0.5 text-[11px] font-semibold text-stone-700 ring-1 ring-stone-200">
      <Lock className="h-3 w-3 text-stone-500" aria-hidden="true" />
      {label}
    </span>
  );
}

interface AdminStatCardProps {
  label: string;
  value: number | string | null;
  caption?: string;
  icon: ReactNode;
  accentClass?: string;
  loading?: boolean;
  error?: boolean;
  onClick?: () => void;
}

export function AdminStatCard({
  label,
  value,
  caption,
  icon,
  accentClass = 'bg-brand-50 text-brand-600',
  loading = false,
  error = false,
  onClick,
}: AdminStatCardProps) {
  const interactive = Boolean(onClick);
  const content = (
    <div className="flex items-start justify-between gap-3">
      <div className="min-w-0 space-y-1">
        <p className="text-xs font-semibold uppercase tracking-wide text-ink-subtle">{label}</p>
        {loading ? (
          <div className="h-8 w-16 animate-pulse rounded-lg bg-stone-200/80" />
        ) : (
          <p className="font-display text-3xl font-extrabold tracking-tight text-ink">
            {error ? '—' : value === null ? '—' : value}
          </p>
        )}
        {caption && (
          <p className={`text-xs leading-snug ${error ? 'text-red-600' : 'text-ink-muted'}`}>
            {error ? 'Unable to load' : caption}
          </p>
        )}
      </div>
      <div
        className={`flex h-11 w-11 shrink-0 items-center justify-center rounded-2xl ${accentClass}`}
      >
        {icon}
      </div>
    </div>
  );

  if (interactive) {
    return (
      <button
        type="button"
        onClick={onClick}
        className="w-full cursor-pointer rounded-2xl border border-line bg-surface p-5 text-left shadow-[var(--shadow-card)] transition-all duration-150 hover:border-brand-200 hover:shadow-[var(--shadow-elevated)] focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-brand-500/20"
      >
        {content}
      </button>
    );
  }

  return (
    <div className="rounded-2xl border border-line bg-surface p-5 shadow-[var(--shadow-card)]">
      {content}
    </div>
  );
}

interface AdminDataNoticeProps {
  title: string;
  children: ReactNode;
  tone?: 'info' | 'warning';
}

export function AdminDataNotice({ title, children, tone = 'info' }: AdminDataNoticeProps) {
  return (
    <Alert tone={tone} title={title} className="text-xs sm:text-sm">
      {children}
    </Alert>
  );
}

interface AdminEmptyStateProps {
  icon?: ReactNode;
  title: string;
  description: string;
  action?: ReactNode;
}

export function AdminEmptyState({ icon, title, description, action }: AdminEmptyStateProps) {
  return (
    <div className="flex flex-col items-center justify-center gap-3 rounded-2xl border border-dashed border-line-strong bg-canvas/60 px-6 py-12 text-center">
      <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-surface text-ink-subtle shadow-sm ring-1 ring-line">
        {icon ?? <Info className="h-5 w-5" />}
      </div>
      <div className="max-w-md space-y-1">
        <p className="font-display text-base font-bold text-ink">{title}</p>
        <p className="text-sm text-ink-muted">{description}</p>
      </div>
      {action}
    </div>
  );
}

interface AdminErrorStateProps {
  title?: string;
  message: string;
  onRetry?: () => void;
  retrying?: boolean;
}

export function AdminErrorState({
  title = 'Unable to load data',
  message,
  onRetry,
  retrying = false,
}: AdminErrorStateProps) {
  return (
    <div
      role="alert"
      className="flex flex-col gap-4 rounded-2xl border border-red-200 bg-red-50/80 p-5 sm:flex-row sm:items-center sm:justify-between"
    >
      <div className="flex items-start gap-3">
        <AlertCircle className="mt-0.5 h-5 w-5 shrink-0 text-red-600" />
        <div className="space-y-0.5">
          <p className="text-sm font-bold text-red-900">{title}</p>
          <p className="text-sm text-red-800/90">{message}</p>
        </div>
      </div>
      {onRetry && (
        <Button
          variant="outline"
          size="sm"
          onClick={onRetry}
          isLoading={retrying}
          leftIcon={<RefreshCw className="h-3.5 w-3.5" />}
          className="shrink-0 border-red-200 bg-white text-red-800 hover:bg-red-100"
        >
          Retry
        </Button>
      )}
    </div>
  );
}

export function AdminLoadingRows({ rows = 5 }: { rows?: number }) {
  return (
    <div className="space-y-3" aria-busy="true" aria-label="Loading records">
      {Array.from({ length: rows }).map((_, idx) => (
        <div
          key={idx}
          className="flex items-center justify-between gap-4 rounded-xl border border-line bg-surface p-4"
        >
          <div className="flex-1 space-y-2">
            <div className="h-4 w-1/3 animate-pulse rounded bg-stone-200/80" />
            <div className="h-3 w-1/2 animate-pulse rounded bg-stone-100" />
          </div>
          <div className="h-6 w-20 animate-pulse rounded-full bg-stone-200/70" />
        </div>
      ))}
    </div>
  );
}

export function CopyIdButton({ value, label }: { value: string; label?: string }) {
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard API unavailable in restricted contexts; ignore silently
    }
  };

  return (
    <button
      type="button"
      onClick={handleCopy}
      title={`Copy ${value}`}
      aria-label={`Copy full ID ${value}`}
      className="group inline-flex cursor-pointer items-center gap-1 rounded-md bg-stone-100 px-1.5 py-0.5 font-mono text-[11px] font-medium text-ink-muted transition-colors hover:bg-brand-50 hover:text-brand-700"
    >
      <span>{label ?? value.slice(0, 8).toUpperCase()}</span>
      {copied ? (
        <Check className="h-3 w-3 text-emerald-600" />
      ) : (
        <Copy className="h-3 w-3 opacity-60 group-hover:opacity-100" />
      )}
    </button>
  );
}

