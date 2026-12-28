import { SignJWT, importPKCS8 } from 'jose';
import { GITHUB_TIMEOUT_MS } from './limits';
import type { Issue } from './issue';

export interface FiledIssue {
  number: number;
  url: string;
}

interface ApiIssue {
  number: number;
  html_url: string;
  body: string | null;
}

const LABEL = 'feedback';
const PAGE = 100;

async function call<T>(env: Env, bearer: string, method: 'GET' | 'POST', path: string, body?: unknown): Promise<T> {
  const res = await fetch(`${env.GITHUB_API}${path}`, {
    method,
    headers: {
      Accept: 'application/vnd.github+json',
      'X-GitHub-Api-Version': '2022-11-28',
      'User-Agent': 'sheep-feedback',
      Authorization: `Bearer ${bearer}`,
    },
    signal: AbortSignal.timeout(GITHUB_TIMEOUT_MS),
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  });
  if (!res.ok) {
    await res.body?.cancel();
    throw new Error(`GitHub answered ${res.status} to ${method} ${path}`);
  }
  return res.json<T>();
}

/** A token that lasts an hour and can only touch issues in this one repository. */
async function installationToken(env: Env): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const jwt = await new SignJWT({})
    .setProtectedHeader({ alg: 'RS256' })
    .setIssuedAt(now - 60)
    .setExpirationTime(now + 540)
    .setIssuer(env.GITHUB_APP_ID)
    .sign(await importPKCS8(env.GITHUB_APP_PRIVATE_KEY, 'RS256'));
  const { token } = await call<{ token: string }>(
    env, jwt, 'POST', `/app/installations/${env.GITHUB_INSTALLATION_ID}/access_tokens`,
    { repositories: [env.GITHUB_REPO], permissions: { issues: 'write' } },
  );
  return token;
}

/**
 * Creates the issue, unless `earlierTry` is set and that try turns out to have worked.
 * GitHub can create an issue and still fail to answer, so a retry looks for `marker` first.
 */
export async function fileIssue(
  env: Env, issue: Issue, marker: string, earlierTry: { since: number } | null,
): Promise<FiledIssue> {
  const token = await installationToken(env);
  const issues = `/repos/${env.GITHUB_OWNER}/${env.GITHUB_REPO}/issues`;
  if (earlierTry) {
    const query = new URLSearchParams({
      state: 'all', sort: 'created', direction: 'desc', per_page: String(PAGE),
      since: new Date(earlierTry.since).toISOString(),
    });
    for (let page = 1; ; page++) {
      const found = await call<ApiIssue[]>(env, token, 'GET', `${issues}?${query}&page=${page}`);
      const match = found.find((i) => i.body?.includes(marker));
      if (match) return { number: match.number, url: match.html_url };
      if (found.length < PAGE) break;
    }
  }
  const created = await call<ApiIssue>(env, token, 'POST', issues, { ...issue, labels: [LABEL] });
  return { number: created.number, url: created.html_url };
}
