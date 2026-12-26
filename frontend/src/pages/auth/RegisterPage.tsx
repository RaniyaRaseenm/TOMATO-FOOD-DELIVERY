import { useMutation } from '@tanstack/react-query';
import { Bike, Lock, Mail, ShoppingBag, Store, User } from 'lucide-react';
import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { registerApi } from '../../api/auth';
import { ApiError, getFriendlyErrorMessage } from '../../api/client';
import type { SelfRegisterRole } from '../../api/types';
import { AuthLayout } from '../../components/layout/AuthLayout';
import { Alert } from '../../components/ui/Alert';
import { Button } from '../../components/ui/Button';
import { Card } from '../../components/ui/Card';
import { Input } from '../../components/ui/Input';
import { getRoleHomePath, ROLE_META, SELF_REGISTER_ROLES } from '../../lib/roleConfig';
import { useAuthStore } from '../../stores/authStore';

interface FieldErrors {
  fullName?: string;
  email?: string;
  password?: string;
  confirmPassword?: string;
  role?: string;
}

const ROLE_ICONS: Record<SelfRegisterRole, typeof User> = {
  CUSTOMER: ShoppingBag,
  RESTAURANT: Store,
  RIDER: Bike,
};

const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function RegisterPage() {
  const navigate = useNavigate();
  const setSession = useAuthStore((s) => s.setSession);

  const [role, setRole] = useState<SelfRegisterRole>('CUSTOMER');
  const [fullName, setFullName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});

  const registerMutation = useMutation({
    mutationFn: registerApi,
    onSuccess: (response) => {
      setSession(response);
      navigate(getRoleHomePath(response.user.role), { replace: true });
    },
    onError: (error) => {
      if (error instanceof ApiError && Object.keys(error.fieldErrors).length > 0) {
        setFieldErrors({
          fullName: error.fieldErrors.fullName,
          email: error.fieldErrors.email,
          password: error.fieldErrors.password,
          role: error.fieldErrors.role,
        });
      }
    },
  });

  const validate = (): boolean => {
    const next: FieldErrors = {};
    const trimmedName = fullName.trim();
    const trimmedEmail = email.trim();

    if (!trimmedName) {
      next.fullName = 'Full name is required.';
    } else if (trimmedName.length > 255) {
      next.fullName = 'Full name must not exceed 255 characters.';
    }

    if (!trimmedEmail) {
      next.email = 'Email address is required.';
    } else if (!EMAIL_PATTERN.test(trimmedEmail)) {
      next.email = 'Please enter a valid email address.';
    }

    if (!password) {
      next.password = 'Password is required.';
    } else if (password.length < 8) {
      next.password = 'Password must be at least 8 characters.';
    } else if (password.length > 72) {
      next.password = 'Password must not exceed 72 characters.';
    }

    if (confirmPassword !== password) {
      next.confirmPassword = 'Passwords do not match.';
    }

    setFieldErrors(next);
    return Object.keys(next).length === 0;
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!validate()) return;
    registerMutation.mutate({
      fullName: fullName.trim(),
      email: email.trim(),
      password,
      role,
    });
  };

  return (
    <AuthLayout
      title="Create your account"
      subtitle="Choose your role to get started. Admin accounts cannot be self-registered."
    >
      <Card className="shadow-[var(--shadow-elevated)]">
        <form onSubmit={handleSubmit} noValidate className="space-y-4">
          {registerMutation.isError && (
            <Alert tone="error" title="Registration failed">
              {getFriendlyErrorMessage(
                registerMutation.error,
                'Could not create your account. Please review the details and try again.',
              )}
            </Alert>
          )}

          {/* Visual Role Selector */}
          <fieldset className="space-y-2">
            <legend className="text-sm font-medium text-ink">I am joining as</legend>
            <div className="grid grid-cols-3 gap-2.5">
              {SELF_REGISTER_ROLES.map((candidate) => {
                const Icon = ROLE_ICONS[candidate];
                const meta = ROLE_META[candidate];
                const selected = role === candidate;
                return (
                  <button
                    key={candidate}
                    type="button"
                    aria-pressed={selected}
                    onClick={() => {
                      setRole(candidate);
                      if (fieldErrors.role) setFieldErrors((prev) => ({ ...prev, role: undefined }));
                    }}
                    className={`flex cursor-pointer flex-col items-center gap-1.5 rounded-xl border px-2 py-3 text-center transition-all ${
                      selected
                        ? 'border-brand-500 bg-brand-50 text-brand-700 ring-2 ring-brand-500/20'
                        : 'border-line bg-surface text-ink-muted hover:border-line-strong hover:bg-stone-50'
                    }`}
                  >
                    <span
                      className={`flex h-9 w-9 items-center justify-center rounded-lg ${
                        selected ? 'bg-brand-500 text-white' : 'bg-stone-100 text-ink-muted'
                      }`}
                    >
                      <Icon className="h-4.5 w-4.5" />
                    </span>
                    <span className="text-xs font-semibold leading-tight">
                      {candidate === 'CUSTOMER'
                        ? 'Customer'
                        : candidate === 'RESTAURANT'
                          ? 'Restaurant'
                          : 'Rider'}
                    </span>
                    <span className="sr-only">{meta.shortTagline}</span>
                  </button>
                );
              })}
            </div>
            <p className="text-xs text-ink-subtle">{ROLE_META[role].shortTagline}</p>
            {fieldErrors.role && <p className="text-xs font-medium text-red-600">{fieldErrors.role}</p>}
          </fieldset>

          <Input
            label="Full name"
            name="fullName"
            type="text"
            autoComplete="name"
            placeholder="Aarav Sharma"
            leftIcon={<User className="h-4 w-4" />}
            value={fullName}
            onChange={(e) => {
              setFullName(e.target.value);
              if (fieldErrors.fullName) setFieldErrors((prev) => ({ ...prev, fullName: undefined }));
            }}
            error={fieldErrors.fullName}
            required
          />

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

          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <Input
              label="Password"
              name="password"
              type="password"
              autoComplete="new-password"
              placeholder="Min. 8 chars"
              hint="8 to 72 characters"
              leftIcon={<Lock className="h-4 w-4" />}
              value={password}
              onChange={(e) => {
                setPassword(e.target.value);
                if (fieldErrors.password) setFieldErrors((prev) => ({ ...prev, password: undefined }));
              }}
              error={fieldErrors.password}
              required
            />

            <Input
              label="Confirm password"
              name="confirmPassword"
              type="password"
              autoComplete="new-password"
              placeholder="Re-enter password"
              leftIcon={<Lock className="h-4 w-4" />}
              value={confirmPassword}
              onChange={(e) => {
                setConfirmPassword(e.target.value);
                if (fieldErrors.confirmPassword) {
                  setFieldErrors((prev) => ({ ...prev, confirmPassword: undefined }));
                }
              }}
              error={fieldErrors.confirmPassword}
              required
            />
          </div>

          <div className="pt-1">
            <Button
              type="submit"
              fullWidth
              size="lg"
              isLoading={registerMutation.isPending}
              loadingText="Creating account…"
            >
              Create account
            </Button>
          </div>
        </form>

        <div className="mt-6 border-t border-line pt-5 text-center text-sm text-ink-muted">
          Already have an account?{' '}
          <Link
            to="/login"
            className="font-semibold text-brand-600 transition-colors hover:text-brand-700 hover:underline"
          >
            Sign in
          </Link>
        </div>
      </Card>
    </AuthLayout>
  );
}

