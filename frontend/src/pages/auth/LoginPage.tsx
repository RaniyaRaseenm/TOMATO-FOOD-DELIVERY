import { useMutation } from '@tanstack/react-query';
import { Lock, Mail } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { loginApi } from '../../api/auth';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Alert } from '../../components/ui/Alert';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { Input } from '../../components/ui/Input';
import { getRoleHomePath } from '../../lib/roleConfig';
import { useAuthStore } from '../../stores/authStore';

interface FieldErrors {
  email?: string;
  password?: string;
}

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function LoginPage() {
  const navigate = useNavigate();
  const location = useLocation();
  const setSession = useAuthStore((s) => s.setSession);
  const sessionExpiredNotice = useAuthStore((s) => s.sessionExpiredNotice);
  const clearExpiredNotice = useAuthStore((s) => s.clearExpiredNotice);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});

  const fromPath = (location.state as { from?: string } | null)?.from;

  const loginMutation = useMutation({
    mutationFn: loginApi,
    onSuccess: (response) => {
      setSession(response);
      const roleHome = getRoleHomePath(response.user.role);
      const target = fromPath && fromPath.startsWith(roleHome) ? fromPath : roleHome;
      navigate(target, { replace: true });
    },
    onError: (error) => {
      if (error instanceof ApiError && Object.keys(error.fieldErrors).length > 0) {
        setFieldErrors({
          email: error.fieldErrors.email,
          password: error.fieldErrors.password,
        });
      }
    },
  });

  const validate = (): boolean => {
    const next: FieldErrors = {};
    const trimmedEmail = email.trim();
    if (!trimmedEmail) {
      next.email = 'Please enter your email address.';
    } else if (!EMAIL_PATTERN.test(trimmedEmail)) {
      next.email = 'Please enter a valid email address.';
    }
    if (!password) {
      next.password = 'Please enter your password.';
    }
    setFieldErrors(next);
    return Object.keys(next).length === 0;
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    clearExpiredNotice();
    if (!validate()) return;
    loginMutation.mutate({
      email: email.trim(),
      password,
    });
  };

  return (
    <AuthLayout
      title="Welcome back"
      subtitle="Sign in with your TOMATO account to access your role-specific dashboard."
    >
      <Card className="shadow-[var(--shadow-elevated)]">
        <form onSubmit={handleSubmit} noValidate className="space-y-4">
          {sessionExpiredNotice && !loginMutation.isError && (
            <Alert tone="warning" title="Session expired">
              Please sign in again to continue.
            </Alert>
          )}

          {loginMutation.isError && (
            <Alert tone="error" title="Could not sign in">
              {getFriendlyErrorMessage(
                loginMutation.error,
                'Invalid email or password. Please check your credentials and try again.',
              )}
            </Alert>
          )}

          <Input
            label="Email address"
            name="email"
            type="email"
            autoComplete="email"
            placeholder="you@example.com"
            leftIcon={<Mail className="h-4 w-4" />}
            value={email}
            onChange={(e) => {
              setEmail(e.target.value);
              if (fieldErrors.email) setFieldErrors((prev) => ({ ...prev, email: undefined }));
            }}
            error={fieldErrors.email}
            required
          />

          <Input
            label="Password"
            name="password"
            type="password"
            autoComplete="current-password"
            placeholder="Enter your password"
            leftIcon={<Lock className="h-4 w-4" />}
            value={password}
            onChange={(e) => {
              setPassword(e.target.value);
              if (fieldErrors.password) setFieldErrors((prev) => ({ ...prev, password: undefined }));
            }}
            error={fieldErrors.password}
            required
          />

          <div className="pt-1">
            <Button
              type="submit"
              fullWidth
              size="lg"
              isLoading={loginMutation.isPending}
              loadingText="Signing in…"
            >
              Sign in
            </Button>
          </div>
        </form>

        <div className="mt-6 border-t border-line pt-5 text-center text-sm text-ink-muted">
          New to TOMATO?{' '}
          <Link
            to="/register"
            className="font-semibold text-brand-600 transition-colors hover:text-brand-700 hover:underline"
          >
            Create an account
          </Link>
        </div>
      </Card>
    </AuthLayout>
  );
}

