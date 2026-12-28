import { MAX_REQUEST_BYTES } from './limits';
import { fail, json, readBounded } from './http';
import type { Status } from './report';
import { ReportRequest, isReportId } from './schema';
import { testerFor } from './testers';
import { serveVideo, uploadAddress } from './video';

export { Report } from './report';
export { TesterQuota } from './testers';

/** Returns the tester's label, or the refusal to send. */
async function signIn(req: Request, env: Env): Promise<string | Response> {
  const ip = req.headers.get('CF-Connecting-IP') ?? 'unknown';
  if (!(await env.IP_LIMITER.limit({ key: ip })).success) return fail(429, 'rate_limited');
  const tester = await testerFor(req.headers.get('Authorization'), env.TESTER_KEY_HASHES);
  if (!tester) return fail(401, 'unauthorised');
  if (!(await env.TESTER_LIMITER.limit({ key: tester })).success) return fail(429, 'rate_limited');
  return tester;
}

/** What the app is told once its report is past the upload. */
const progress = (status: Exclude<Status, { state: 'awaiting_upload' }>): Response =>
  status.state === 'filed' ? json(200, { state: 'filed', issue: status.issue }) : json(202, { state: 'queued' });

async function openReport(req: Request, env: Env): Promise<Response> {
  const tester = await signIn(req, env);
  if (tester instanceof Response) return tester;

  const text = await readBounded(req, MAX_REQUEST_BYTES);
  if (text === null) return fail(413, 'request_too_large', { maxBytes: MAX_REQUEST_BYTES });
  let body: unknown;
  try {
    body = JSON.parse(text);
  } catch {
    return fail(400, 'invalid_report', { problems: [{ path: '', message: 'not valid JSON' }] });
  }
  const parsed = ReportRequest.safeParse(body);
  if (!parsed.success) {
    const problems = parsed.error.issues.map((i) => ({ path: i.path.join('.'), message: i.message }));
    return fail(400, 'invalid_report', { problems });
  }

  const report = parsed.data;
  const opened = await env.REPORTS.getByName(report.reportId).open(tester, report);
  if ('error' in opened) return fail(opened.error === 'daily_limit' ? 429 : 409, opened.error);
  if (opened.status.state !== 'awaiting_upload') return progress(opened.status);
  return json(opened.isNew ? 201 : 200, { state: 'awaiting_upload', upload: await uploadAddress(env, report) });
}

async function submitReport(req: Request, env: Env, reportId: string): Promise<Response> {
  const tester = await signIn(req, env);
  if (tester instanceof Response) return tester;

  const result = await env.REPORTS.getByName(reportId).submit(tester);
  if ('error' in result) {
    if (result.error === 'not_found') return fail(404, 'not_found');
    return result.reason === 'missing' ? fail(409, 'upload_missing') : fail(422, 'upload_rejected', { reason: result.reason });
  }
  return result.status.state === 'awaiting_upload' ? fail(409, 'upload_missing') : progress(result.status);
}

async function route(req: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
  const { pathname } = new URL(req.url);
  const [, id, action] = /^\/v1\/reports(?:\/([^/]+)\/(submit))?$/.exec(pathname) ?? [];
  const videoId = /^\/videos\/([^/]+)$/.exec(pathname)?.[1];

  if (pathname === '/v1/reports' || (action && id && isReportId(id))) {
    if (req.method !== 'POST') return json(405, { error: 'method_not_allowed' }, { Allow: 'POST' });
    return id ? submitReport(req, env, id) : openReport(req, env);
  }
  if (videoId && isReportId(videoId)) {
    if (req.method !== 'GET' && req.method !== 'HEAD') {
      return json(405, { error: 'method_not_allowed' }, { Allow: 'GET, HEAD' });
    }
    return serveVideo(req, env, ctx, videoId);
  }
  return fail(404, 'not_found');
}

export default {
  async fetch(req, env, ctx) {
    try {
      return await route(req, env, ctx);
    } catch (e) {
      console.error({ message: 'unhandled', error: String(e) });
      return fail(500, 'internal');
    }
  },
} satisfies ExportedHandler<Env>;
