import { create } from 'zustand';
import { configureApiAuth } from '../api/client';
import type { AuthResponse, UserRole, UserSummaryResponse } from '../api/types';

const STORAGE_KEY = 'tomato_auth_session';

interface StoredSession {
  token: string;
  expiresAt: number;
  user: UserSummaryResponse;
}

function readStoredSession(): StoredSession | null {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<StoredSession>;
    if (
      typeof parsed.token !== 'string' ||
      !parsed.token ||
      typeof parsed.expiresAt !== 'number' ||
      !parsed.user ||
      typeof parsed.user.id !== 'string' ||
      typeof parsed.user.role !== 'string'
    ) {
      window.localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    if (parsed.expiresAt <= Date.now()) {
      window.localStorage.removeItem(STORAGE_KEY);
      return null;
    }
    return parsed as StoredSession;
  } catch {
    return null;
  }
}

function persistSession(session: StoredSession | null): void {
  try {
    if (!session) {
      window.localStorage.removeItem(STORAGE_KEY);
    } else {
      window.localStorage.setItem(STORAGE_KEY, JSON.stringify(session));
    }
  } catch {
    // Ignore storage quota/privacy mode errors gracefully
  }
}

interface AuthState {
  token: string | null;
  expiresAt: number | null;
  user: UserSummaryResponse | null;
  sessionExpiredNotice: boolean;
  setSession: (response: AuthResponse) => void;
  setUser: (user: UserSummaryResponse) => void;
  clearSession: (expired?: boolean) => void;
  clearExpiredNotice: () => void;
  isAuthenticated: () => boolean;
  hasRole: (...roles: UserRole[]) => boolean;
}

const initial = typeof window !== 'undefined' ? readStoredSession() : null;

export const useAuthStore = create<AuthState>((set, get) => ({
  token: initial?.token ?? null,
  expiresAt: initial?.expiresAt ?? null,
  user: initial?.user ?? null,
  sessionExpiredNotice: false,

  setSession: (response: AuthResponse) => {
    const expiresAt = Date.now() + Math.max(response.expiresInMs, 0);
    const session: StoredSession = {
      token: response.accessToken,
      expiresAt,
      user: response.user,
    };
    persistSession(session);
    set({
      token: session.token,
      expiresAt: session.expiresAt,
      user: session.user,
      sessionExpiredNotice: false,
    });
  },

  setUser: (user: UserSummaryResponse) => {
    const { token, expiresAt } = get();
    if (!token || !expiresAt) return;
    persistSession({ token, expiresAt, user });
    set({ user });
  },

  clearSession: (expired = false) => {
    persistSession(null);
    set({
      token: null,
      expiresAt: null,
      user: null,
      sessionExpiredNotice: expired,
    });
  },

  clearExpiredNotice: () => set({ sessionExpiredNotice: false }),

  isAuthenticated: () => {
    const { token, expiresAt, user } = get();
    if (!token || !user || !expiresAt) return false;
    if (expiresAt <= Date.now()) {
      get().clearSession(true);
      return false;
    }
    return true;
  },

  hasRole: (...roles: UserRole[]) => {
    const { user } = get();
    if (!user || !get().isAuthenticated()) return false;
    return roles.includes(user.role);
  },
}));

// Wire API client Bearer injection + global 401 session cleanup
configureApiAuth({
  getToken: () => {
    const state = useAuthStore.getState();
    if (!state.token || !state.expiresAt) return null;
    if (state.expiresAt <= Date.now()) {
      state.clearSession(true);
      return null;
    }
    return state.token;
  },
  onUnauthorized: () => {
    useAuthStore.getState().clearSession(true);
  },
});

