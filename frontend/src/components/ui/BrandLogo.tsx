import { Flame } from 'lucide-react';

interface BrandLogoProps {
  inverted?: boolean;
  size?: 'sm' | 'md' | 'lg';
}

export function BrandLogo({ inverted = false, size = 'md' }: BrandLogoProps) {
  const iconBox =
    size === 'sm' ? 'h-8 w-8 rounded-lg' : size === 'lg' ? 'h-11 w-11 rounded-2xl' : 'h-9 w-9 rounded-xl';
  const iconSize = size === 'sm' ? 'h-4 w-4' : size === 'lg' ? 'h-6 w-6' : 'h-5 w-5';
  const wordmark = size === 'sm' ? 'text-lg' : size === 'lg' ? 'text-2xl' : 'text-xl';

  return (
    <div className="inline-flex items-center gap-2.5 select-none">
      <span
        className={`inline-flex items-center justify-center ${iconBox} ${
          inverted
            ? 'bg-white/20 text-white ring-1 ring-white/30 backdrop-blur-sm'
            : 'bg-brand-500 text-white shadow-[var(--shadow-btn)]'
        }`}
      >
        <Flame className={iconSize} strokeWidth={2.4} />
      </span>
      <span
        className={`font-display font-extrabold tracking-tight ${wordmark} ${
          inverted ? 'text-white' : 'text-ink'
        }`}
      >
        tomato
      </span>
    </div>
  );
}

