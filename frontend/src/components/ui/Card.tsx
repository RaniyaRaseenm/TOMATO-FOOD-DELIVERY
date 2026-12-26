import type { HTMLAttributes, ReactNode } from 'react';

interface CardProps extends HTMLAttributes<HTMLDivElement> {
  children: ReactNode;
  padded?: boolean;
}

export function Card({ children, padded = true, className = '', ...props }: CardProps) {
  return (
    <div
      className={`rounded-2xl border border-line bg-surface shadow-[var(--shadow-card)] ${padded ? 'p-6 sm:p-7' : ''} ${className}`}
      {...props}
    >
      {children}
    </div>
  );
}

