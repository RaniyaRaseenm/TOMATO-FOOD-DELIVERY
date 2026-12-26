import { Loader2 } from 'lucide-react';
import { BrandLogo } from './BrandLogo';

interface FullPageLoaderProps {
  label?: string;
}

export function FullPageLoader({ label = 'Loading your workspace…' }: FullPageLoaderProps) {
  return (
    <div className="flex min-h-screen flex-col items-center justify-center gap-4 bg-canvas px-4 text-center">
      <BrandLogo size="lg" />
      <div className="inline-flex items-center gap-2 text-sm font-medium text-ink-muted">
        <Loader2 className="h-4 w-4 animate-spin text-brand-500" aria-hidden="true" />
        <span>{label}</span>
      </div>
    </div>
  );
}

