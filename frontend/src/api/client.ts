// 개발 중에는 화면을 연 주소(localhost 또는 같은 네트워크의 내 IP)의 8080 포트가 backend다
const API_BASE_URL =
  import.meta.env.VITE_API_BASE_URL ?? `${window.location.protocol}//${window.location.hostname}:8080`;

export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(`${API_BASE_URL}${path}`, { credentials: 'include', ...init });
  if (!res.ok) {
    const body = await res.json().catch(() => null);
    throw new ApiError(res.status, body?.message ?? `요청에 실패했습니다 (${res.status})`);
  }
  const text = await res.text();
  return (text ? JSON.parse(text) : null) as T;
}

export function apiGet<T>(path: string): Promise<T> {
  return request<T>(path);
}

export function apiPost<T>(path: string, body?: unknown): Promise<T> {
  return request<T>(path, {
    method: 'POST',
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

export function apiPut<T>(path: string, body: unknown): Promise<T> {
  return request<T>(path, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
}

// SSE로 오는 이벤트를 하나씩 넘겨준다(event 이름, JSON data). error 이벤트는 예외로 바꾼다
// 스트림 도중 실패는 이미 200 응답이 시작된 뒤라 상태 코드 대신 error 이벤트로 온다
export async function apiEvents(
  path: string,
  body: unknown,
  onEvent: (event: string, data: unknown) => void,
): Promise<void> {
  const res = await fetch(`${API_BASE_URL}${path}`, {
    method: 'POST',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    body: JSON.stringify(body ?? {}),
  });
  if (!res.ok || !res.body) {
    const json = await res.json().catch(() => null);
    throw new ApiError(res.status, json?.message ?? `요청에 실패했습니다 (${res.status})`);
  }
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = '';
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffer += value.replace(/\r\n/g, '\n');
    let end;
    while ((end = buffer.indexOf('\n\n')) >= 0) {
      const block = buffer.slice(0, end);
      buffer = buffer.slice(end + 2);
      let event = 'message';
      const data: string[] = [];
      for (const line of block.split('\n')) {
        if (line.startsWith('event:')) event = line.slice(6).trim();
        else if (line.startsWith('data:')) data.push(line.slice(5));
      }
      if (data.length === 0) continue;
      const parsed = JSON.parse(data.join('\n')) as unknown;
      if (event === 'error') throw new ApiError(503, (parsed as { text: string }).text);
      onEvent(event, parsed);
    }
  }
}

export function apiDelete<T>(path: string): Promise<T> {
  return request<T>(path, { method: 'DELETE' });
}

export function apiUpload<T>(path: string, form: FormData): Promise<T> {
  return request<T>(path, { method: 'POST', body: form });
}

export function googleLoginUrl(): string {
  return `${API_BASE_URL}/oauth2/authorization/google`;
}

// Google은 내부 IP 주소로 돌아오는 로그인을 받지 않아서, 같은 네트워크에서 IP로 접속한 개발 화면은 게스트만 쓸 수 있다
export function googleLoginAvailable(): boolean {
  return import.meta.env.VITE_API_BASE_URL !== undefined || ['localhost', '127.0.0.1'].includes(window.location.hostname);
}
