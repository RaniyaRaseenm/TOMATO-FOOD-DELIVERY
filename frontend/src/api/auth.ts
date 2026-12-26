import { ApiError, apiRequest } from './client';
import type {
  AuthResponse,
  HealthResponse,
  LoginRequest,
  RegisterRequest,
  UserSummaryResponse,
} from './types';

function assertValidAuthResponse(response: AuthResponse, path: string): AuthResponse {
  if (!response?.accessToken || !response?.user?.role) {
    throw new ApiError({
      timestamp: new Date().toISOString(),
      status: 502,
      error: 'Invalid Response',
      message: 'Received an unexpected response from the server. Please verify the API URL.',
      path,
      fieldErrors: {},
    });
  }
  return response;
}

export async function loginApi(payload: LoginRequest): Promise<AuthResponse> {
  const response = await apiRequest<AuthResponse>('/api/auth/login', {
    method: 'POST',
    body: payload,
    skipAuth: true,
  });
  return assertValidAuthResponse(response, '/api/auth/login');
}

export async function registerApi(payload: RegisterRequest): Promise<AuthResponse> {
  const response = await apiRequest<AuthResponse>('/api/auth/register', {
    method: 'POST',
    body: payload,
    skipAuth: true,
  });
  return assertValidAuthResponse(response, '/api/auth/register');
}

export function getCurrentUserApi(): Promise<UserSummaryResponse> {
  return apiRequest<UserSummaryResponse>('/api/auth/me', {
    method: 'GET',
  });
}

export function checkHealthApi(): Promise<HealthResponse> {
  return apiRequest<HealthResponse>('/api/health', {
    method: 'GET',
    skipAuth: true,
  });
}

