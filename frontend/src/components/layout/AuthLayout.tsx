import { Bike, Clock, ShieldCheck, Store } from 'lucide-react';
import type { ReactNode } from 'react';
import { BrandLogo } from '../ui/BrandLogo';

interface AuthLayoutProps {
  title: string;
  subtitle: string;
  children: ReactNode;
}

const HIGHLIGHTS = [
  {
    icon: Store,
    title: 'Multi-role platform',
    desc: 'Dedicated workspaces for customers, restaurants, riders, and admins.',
  },
  {
    icon: Bike,
    title: 'Automatic dispatch & live ETA',
    desc: 'Powered by Redis GEO, durable dispatch jobs, and real-time SSE streams.',
  },
  {
    icon: ShieldCheck,
    title: 'Secure stateless JWT auth',
    desc: 'Role-protected REST APIs backed by Spring Security and PostgreSQL.',
  },
];

export function AuthLayout({ title, subtitle, children }: AuthLayoutProps) {
  return (
    <div className="min-h-screen bg-canvas lg:grid lg:grid-cols-12">
      {/* Left Brand Showcase Panel (Desktop) */}
      <aside className="tomato-hero-pattern relative hidden overflow-hidden px-12 py-10 text-white lg:col-span-5 lg:flex lg:flex-col lg:justify-between xl:col-span-5 xl:px-14">
        {/* Decorative background rings */}
        <div
          aria-hidden="true"
          className="pointer-events-none absolute -right-24 -top-24 h-80 w-80 rounded-full border border-white/15 bg-white/5"
        />
        <div
          aria-hidden="true"
          className="pointer-events-none absolute -bottom-28 -left-20 h-96 w-96 rounded-full border border-white/10 bg-white/5"
        />

        <div className="relative z-10">
          <BrandLogo inverted size="lg" />
        </div>

        <div className="relative z-10 my-10 space-y-8">
          <div className="space-y-4">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-white/15 px-3 py-1 text-xs font-semibold tracking-wide text-white/95 ring-1 ring-white/25 backdrop-blur-sm">
              <Clock className="h-3.5 w-3.5" />
              Real-time food delivery
            </span>
            <h1 className="font-display text-4xl font-extrabold leading-tight tracking-tight xl:text-[2.65rem]">
              Fresh food, delivered right when you crave it.
            </h1>
            <p className="max-w-md text-base leading-relaxed text-white/85">
              Sign in or create an account to connect directly to the TOMATO Spring Boot backend
              with live order workflows and role-based access.
            </p>
          </div>

          <ul className="space-y-4">
            {HIGHLIGHTS.map(({ icon: Icon, title: itemTitle, desc }) => (
              <li key={itemTitle} className="flex items-start gap-3.5">
                <span className="mt-0.5 flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-white/15 ring-1 ring-white/20">
                  <Icon className="h-4.5 w-4.5 text-white" />
                </span>
                <div>
                  <p className="text-sm font-semibold text-white">{itemTitle}</p>
                  <p className="text-sm leading-snug text-white/75">{desc}</p>
                </div>
              </li>
            ))}
          </ul>
        </div>

        <p className="relative z-10 text-xs text-white/65">
          TOMATO Food Delivery • Connected to Spring Boot REST API
        </p>
      </aside>

      {/* Right Auth Form Column */}
      <main className="flex min-h-screen flex-col justify-between px-5 py-8 sm:px-8 lg:col-span-7 lg:px-14 lg:py-10">
        <div className="flex items-center justify-between lg:justify-end">
          <div className="lg:hidden">
            <BrandLogo size="md" />
          </div>
          <span className="rounded-full border border-line bg-surface px-3 py-1 text-xs font-medium text-ink-muted">
            Phase 1 • Auth &amp; Roles
          </span>
        </div>

        <div className="mx-auto my-8 w-full max-w-md">
          <div className="mb-6 space-y-1.5">
            <h2 className="font-display text-2xl font-extrabold tracking-tight text-ink sm:text-3xl">
              {title}
            </h2>
            <p className="text-sm leading-relaxed text-ink-muted">{subtitle}</p>
          </div>
          {children}
        </div>

        <p className="text-center text-xs text-ink-subtle lg:text-right">
          Authenticated securely using stateless Bearer JWT tokens.
        </p>
      </main>
    </div>
  );
}

