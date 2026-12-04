import type {
  ApiErrorBody,
  CreateSessionRequest,
  CreateSessionResponse,
  JoinSessionRequest,
  JoinSessionResponse,
  RotateSessionResponse,
  SessionStatusResponse,
} from '../../../../shared/protocol.ts';

export class ApiRequestError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = 'ApiRequestError';
    this.status = status;
    this.code = code;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      headers: {
        'content-type': 'application/json',
        ...(init?.headers ?? {}),
      },
      cache: 'no-store',
    });
  } catch {
    throw new ApiRequestError(0, 'network_error', 'Cannot reach the CamLink server. Check your connection.');
  }

  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    // Non-JSON proxy errors are reported below.
  }

  if (!response.ok) {
    const error = (body as ApiErrorBody | null)?.error;
    throw new ApiRequestError(
      response.status,
      error?.code ?? 'request_failed',
      error?.message ?? `Request failed (${response.status}).`,
    );
  }
  return body as T;
}

export function createSession(input: CreateSessionRequest): Promise<CreateSessionResponse> {
  return request('/api/sessions', { method: 'POST', body: JSON.stringify(input) });
}

export function joinSession(
  sessionId: string,
  input: JoinSessionRequest,
): Promise<JoinSessionResponse> {
  return request(`/api/sessions/${encodeURIComponent(sessionId)}/join`, {
    method: 'POST',
    body: JSON.stringify(input),
  });
}

export function rotateSession(sessionId: string, broadcasterKey: string): Promise<RotateSessionResponse> {
  return request(`/api/sessions/${encodeURIComponent(sessionId)}/rotate`, {
    method: 'POST',
    headers: { authorization: `Bearer ${broadcasterKey}` },
    body: '{}',
  });
}

export function revokeSession(sessionId: string, broadcasterKey: string): Promise<{ revoked: true }> {
  return request(`/api/sessions/${encodeURIComponent(sessionId)}/revoke`, {
    method: 'POST',
    headers: { authorization: `Bearer ${broadcasterKey}` },
    body: '{}',
  });
}

export function getSessionStatus(sessionId: string, broadcasterKey: string): Promise<SessionStatusResponse> {
  return request(`/api/sessions/${encodeURIComponent(sessionId)}/status`, {
    headers: { authorization: `Bearer ${broadcasterKey}` },
  });
}
