import { ShieldAlert } from 'lucide-react';
import { Link } from 'react-router-dom';
import { AppShell } from '../components/layout/AppShell';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { getRoleHomePath, ROLE_META } from '../lib/roleConfig';
import { useAuthStore } from '../stores/authStore';

export function UnauthorizedPage() {
  const user = useAuthStore((s) => s.user);
  const homePath = user ? getRoleHomePath(user.role) : '/login';
  const roleLabel = user ? ROLE_META[user.role].label : 'Guest';

  return (
    <AppShell>
      <div className="mx-auto max-w-lg py-10">
        <Card className="text-center">
          <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-brand-50 text-brand-600">
            <ShieldAlert className="h-7 w-7" />
          </div>
          <h1 className="font-display text-2xl font-extrabold text-ink">Access restricted</h1>
          <p className="mt-2 text-sm leading-relaxed text-ink-muted">
            Your account is signed in as <strong>{roleLabel}</strong>, which does not have
            permission to view that workspace.
          </p>
          <div className="mt-6 flex justify-center">
            <Link to={homePath}>
              <Button>Go to my dashboard</Button>
            </Link>
          </div>
        </Card>
      </div>
    </AppShell>
  );
}

