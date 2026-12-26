import { Compass } from 'lucide-react';
import { Link } from 'react-router-dom';
import { BrandLogo } from '../components/ui/BrandLogo';
import { Button } from '../components/ui/Button';
import { Card } from '../components/ui/Card';
import { getRoleHomePath } from '../lib/roleConfig';
import { useAuthStore } from '../stores/authStore';

export function NotFoundPage() {
  const user = useAuthStore((s) => s.user);
  const homePath = user ? getRoleHomePath(user.role) : '/login';

  return (
    <div className="flex min-h-screen flex-col items-center justify-center gap-6 bg-canvas px-4 py-12">
      <BrandLogo size="lg" />
      <Card className="w-full max-w-md text-center">
        <div className="mx-auto mb-4 flex h-14 w-14 items-center justify-center rounded-2xl bg-stone-100 text-ink-muted">
          <Compass className="h-7 w-7" />
        </div>
        <h1 className="font-display text-2xl font-extrabold text-ink">Page not found</h1>
        <p className="mt-2 text-sm text-ink-muted">
          The page you are looking for does not exist in this Phase 1 workspace.
        </p>
        <div className="mt-6">
          <Link to={homePath}>
            <Button>{user ? 'Back to dashboard' : 'Go to sign in'}</Button>
          </Link>
        </div>
      </Card>
    </div>
  );
}

