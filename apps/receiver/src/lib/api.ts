import type { ApiErrorBody, JoinSessionRequest, JoinSessionResponse } from '../../../../shared/protocol.ts';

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

export async function joinSession(sessionId: string, input: JoinSessionRequest): Promise<JoinSessionResponse> {
  let response: Response;
  try {
    response = await fetch(`/api/sessions/${encodeURIComponent(sessionId)}/join`, {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(input),
      cache: 'no-store',
    });
  } catch {
    throw new ApiRequestError(0, 'network_error', 'Cannot reach the CamLink server.');
  }

  const text = await response.text();
  let body: unknown = null;
  try {
    body = text ? JSON.parse(text) : null;
  } catch {
    // Proxy errors may not be JSON.
  }

  if (!response.ok) {
    const error = (body as ApiErrorBody | null)?.error;
    throw new ApiRequestError(
      response.status,
      error?.code ?? 'join_failed',
      error?.message ?? `Unable to join broadcast (${response.status}).`,
    );
  }
  return body as JoinSessionResponse;
}
