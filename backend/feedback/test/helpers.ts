import { createExecutionContext, env } from 'cloudflare:test';
import { importSPKI, jwtVerify } from 'jose';
import { vi } from 'vitest';
import worker from '../src/index';
import { videoKey } from '../src/video';

let testers = 0;
export const newTester = (): string => `t${++testers}`;
export const keyOf = (tester: string): string => `key-of-${tester}`;

let ips = 0;
const freshIp = (): string => `2001:db8::${(++ips).toString(16)}`;

export interface CallOptions {
  method?: string;
  key?: string | null;
  body?: unknown;
  headers?: Record<string, string>;
  signedIn?: boolean;
  ip?: string;
}

export async function call(path: string, opts: CallOptions = {}): Promise<Response> {
  const headers = new Headers({ 'CF-Connecting-IP': opts.ip ?? freshIp(), ...opts.headers });
  if (opts.key) headers.set('Authorization', `Bearer ${opts.key}`);
  const req = new Request(`https://feedback.test${path}`, {
    method: opts.method ?? 'POST',
    headers,
    ...(opts.body === undefined ? {} : { body: typeof opts.body === 'string' ? opts.body : JSON.stringify(opts.body) }),
  });
  const ctx = createExecutionContext();
  // Cloudflare sets ctx.access only for a request that Access has signed in.
  if (opts.signedIn) Object.defineProperty(ctx, 'access', { value: { aud: 'test', getIdentity: async () => undefined } });
  return worker.fetch(req as Request<unknown, IncomingRequestCfProperties>, env, ctx);
}

/** Bytes that start like an MP4 file. */
export function fakeMp4(size = 64): Uint8Array {
  const bytes = Uint8Array.from({ length: size }, (_, i) => i % 256);
  bytes.set(new TextEncoder().encode('ftyp'), 4);
  return bytes;
}

export function report(overrides: Record<string, unknown> = {}) {
  return {
    reportId: crypto.randomUUID() as string,
    comment: 'Missed two lambs at the gate',
    appVersion: '0.1.0',
    modelVersion: 'coco-1',
    phoneModel: 'SM-S908E',
    count: { automatic: 98, corrections: 2 },
    video: { contentType: 'video/mp4', sizeBytes: 64 },
    ...overrides,
  };
}

export const upload = (reportId: string, bytes = fakeMp4()): Promise<unknown> => env.VIDEOS.put(videoKey(reportId), bytes);

interface FakeIssue {
  number: number;
  html_url: string;
  title: string;
  body: string;
  labels: string[];
}

/** Stands in for GitHub. `mode` chooses how it treats a request to create an issue. */
export class FakeGitHub {
  mode: 'up' | 'down' | 'creates-then-fails' = 'up';
  issues: FakeIssue[] = [];
  tokenRequests: unknown[] = [];

  constructor() {
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input, init) => this.#answer(new Request(input, init)));
  }

  async #answer(req: Request): Promise<Response> {
    const { pathname } = new URL(req.url);
    const bearer = (req.headers.get('Authorization') ?? '').replace('Bearer ', '');
    if (this.mode === 'down') return new Response('unavailable', { status: 503 });
    if (pathname === '/app/installations/777/access_tokens') {
      const publicKey = await importSPKI((env as unknown as Record<string, string>).GITHUB_APP_PUBLIC_KEY ?? '', 'RS256');
      await jwtVerify(bearer, publicKey, { issuer: '424242' });
      this.tokenRequests.push(await req.json());
      return Response.json({ token: 'installation-token' }, { status: 201 });
    }
    if (pathname !== '/repos/surpdeh/sheep-counter/issues' || bearer !== 'installation-token') {
      throw new Error(`unexpected ${req.method} ${req.url}`);
    }
    if (req.method === 'GET') return Response.json(this.issues);
    const number = 100 + this.issues.length;
    const issue = { ...(await req.json<FakeIssue>()), number, html_url: `https://github.com/surpdeh/sheep-counter/issues/${number}` };
    this.issues.push(issue);
    if (this.mode === 'creates-then-fails') return new Response('bad gateway', { status: 502 });
    return Response.json(issue, { status: 201 });
  }
}
