import type { ApiErrorResponse } from './types';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/$/, '');

export class ApiError extends Error {
  public readonly status: number;
  public readonly error: string;
  public readonly path: string;
  public readonly timestamp: string;
  public readonly fieldErrors: Record<string, string>;

  constructor(payload: ApiErrorResponse) {
    super(payload.message || payload.error || `Request failed (${payload.status})`);
    this.name = 'ApiError';
    this.status = payload.status;
    this.error = payload.error;
    this.path = payload.path;
    this.timestamp = payload.timestamp;
    this.fieldErrors = payload.fieldErrors ?? {};
  }

  public get isUnauthorized(): boolean {
    return this.status === 401;
  }

  public get isForbidden(): boolean {
    return this.status === 403;
  }

  public get isConflict(): boolean {
    return this.status === 409;
  }

  public get isNetworkError(): boolean {
    return this.status === 0;
  }
}

interface AuthCallbacks {
  getToken: () => string | null;
  onUnauthorized: () => void;
}

let authCallbacks: AuthCallbacks = {
  getToken: () => null,
  onUnauthorized: () => undefined,
};

/**
 * Registers token getter and 401 session-clear handler without creating circular imports
 * between the API client and Zustand store.
 */
export function configureApiAuth(callbacks: AuthCallbacks): void {
  authCallbacks = callbacks;
}

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  body?: unknown;
  /** Set true on public endpoints like /api/auth/login so wrong passwords don't trigger session logout. */
  skipAuth?: boolean;
}

function isApiErrorShape(value: unknown): value is ApiErrorResponse {
  return (
    typeof value === 'object' &&
    value !== null &&
    'status' in value &&
    typeof (value as ApiErrorResponse).status === 'number' &&
    'message' in value &&
    typeof (value as ApiErrorResponse).message === 'string'
  );
}

export interface RequestResult<T> {
  data: T;
  status: number;
  headers: Headers;
}

export async function apiRequestWithMeta<T>(
  path: string,
  options: RequestOptions = {},
): Promise<RequestResult<T>> {
  const { body, headers, skipAuth = false, ...rest } = options;

  const requestHeaders = new Headers(headers);
  if (!requestHeaders.has('Accept')) {
    requestHeaders.set('Accept', 'application/json');
  }
  if (body !== undefined && !requestHeaders.has('Content-Type')) {
    requestHeaders.set('Content-Type', 'application/json');
  }

  let attachedToken = false;
  if (!skipAuth) {
    const token = authCallbacks.getToken();
    if (token) {
      requestHeaders.set('Authorization', `Bearer ${token}`);
      attachedToken = true;
    }
  }

  let response: Response;
  try {
    response = await fetch(`${API_BASE_URL}${path}`, {
      ...rest,
      headers: requestHeaders,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError({
      timestamp: new Date().toISOString(),
      status: 0,
      error: 'Network Error',
      message: API_BASE_URL
        ? 'Cannot reach the TOMATO server. If running on free hosting, the backend may be waking up (please wait ~1 minute and try again) or check CORS/network connectivity.'
        : 'Cannot reach the TOMATO server. Make sure the backend is running on port 8081.',
      path,
      fieldErrors: {},
    });
  }

  const contentType = response.headers.get('content-type') ?? '';
  const isJson = contentType.includes('application/json');
  let parsedBody: unknown = null;

  if (response.status !== 204) {
    const rawText = await response.text();
    if (rawText) {
      if (isJson) {
        try {
          parsedBody = JSON.parse(rawText);
        } catch {
          parsedBody = null;
        }
      } else {
        parsedBody = rawText;
      }
    }
  }

  if (!response.ok) {
    if (response.status === 401 && attachedToken) {
      authCallbacks.onUnauthorized();
    }

    if (isApiErrorShape(parsedBody)) {
      throw new ApiError(parsedBody);
    }

    throw new ApiError({
      timestamp: new Date().toISOString(),
      status: response.status,
      error: response.statusText || 'HTTP Error',
      message:
        typeof parsedBody === 'string' && parsedBody.trim()
          ? parsedBody
          : response.status === 401
            ? 'Your session has expired. Please sign in again.'
            : response.status === 403
              ? 'You do not have permission to perform this action.'
              : `Request failed with status ${response.status}`,
      path,
      fieldErrors: {},
    });
  }

  if (response.status !== 204 && !isJson) {
    throw new ApiError({
      timestamp: new Date().toISOString(),
      status: 502,
      error: 'Invalid Response',
      message: 'API server is not configured or unreachable (expected JSON response).',
      path,
      fieldErrors: {},
    });
  }

  return {
    data: parsedBody as T,
    status: response.status,
    headers: response.headers,
  };
}

export async function apiRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const result = await apiRequestWithMeta<T>(path, options);
  return result.data;
}

export function getFriendlyErrorMessage(error: unknown, fallback = 'Something went wrong. Please try again.'): string {
  if (error instanceof ApiError) {
    return error.message;
  }
  if (error instanceof Error && error.message.trim()) {
    return error.message;
  }
  return fallback;
}

