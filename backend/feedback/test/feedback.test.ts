import { env, runDurableObjectAlarm, runInDurableObject } from 'cloudflare:test';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MAX_REQUEST_BYTES, MAX_VIDEO_BYTES, REPORTS_PER_TESTER_PER_DAY } from '../src/limits';
import { videoKey } from '../src/video';
import { FakeGitHub, call, fakeMp4, keyOf, newTester, report, upload } from './helpers';

const DAY = 24 * 60 * 60 * 1000;

let github: FakeGitHub;
let key: string;
let tester: string;

beforeEach(() => {
  vi.spyOn(console, 'log').mockImplementation(() => {});
  vi.spyOn(console, 'error').mockImplementation(() => {});
  github = new FakeGitHub();
  tester = newTester();
  key = keyOf(tester);
});
afterEach(() => {
  vi.restoreAllMocks();
});

const open = (body: unknown): Promise<Response> => call('/v1/reports', { key, body });
const submit = (id: string): Promise<Response> => call(`/v1/reports/${id}/submit`, { key });
const stubFor = (id: string) => env.REPORTS.getByName(id);
const alarmTime = (id: string) => runInDurableObject(stubFor(id), (_, state) => state.storage.getAlarm());

/** Opens, uploads and submits, and returns the last response. */
async function send(body = report()): Promise<Response> {
  expect((await open(body)).status).toBe(201);
  await upload(body.reportId);
  return submit(body.reportId);
}

/** Moves the clock forward and runs the report's alarm, as Cloudflare would. */
async function runAlarmAfter(id: string, ms: number): Promise<void> {
  const later = Date.now() + ms;
  vi.spyOn(Date, 'now').mockReturnValue(later);
  await runDurableObjectAlarm(stubFor(id));
}

describe('sending a report', () => {
  it('gives an upload address, then files one issue', async () => {
    const body = report();
    const opened = await open(body);
    expect(opened.status).toBe(201);
    const { state, upload: address } = await opened.json<{ state: string; upload: { url: string; headers: object } }>();
    expect(state).toBe('awaiting_upload');
    expect(address.headers).toEqual({ 'Content-Type': 'video/mp4', 'Content-Length': '64' });
    const url = new URL(address.url);
    expect(url.pathname).toBe(`/sheep-feedback-videos/videos/${body.reportId}.mp4`);
    expect(url.searchParams.get('X-Amz-Expires')).toBe('900');
    expect(url.searchParams.get('X-Amz-SignedHeaders')).toBe('content-length;content-type;host');

    await upload(body.reportId);
    const submitted = await submit(body.reportId);
    expect(submitted.status).toBe(200);
    expect(await submitted.json()).toEqual({
      state: 'filed',
      issue: { number: 100, url: 'https://github.com/surpdeh/sheep-counter/issues/100' },
    });
    expect(github.issues[0]).toMatchObject({ title: 'Feedback: Missed two lambs at the gate', labels: ['feedback'] });
    expect(github.issues[0]?.body).toContain(`https://sheep-feedback.belllap.workers.dev/videos/${body.reportId}`);
    expect(github.issues[0]?.body).toContain('**Count:** 100 (automatic 98, corrections +2)');
    expect(github.tokenRequests).toEqual([{ repositories: ['sheep-counter'], permissions: { issues: 'write' } }]);
  });

  it('creates one issue when everything is sent twice', async () => {
    const body = report();
    await send(body);
    const again = await open(body);
    expect(again.status).toBe(200);
    expect(await again.json()).toMatchObject({ state: 'filed', issue: { number: 100 } });
    expect(await (await submit(body.reportId)).json()).toMatchObject({ state: 'filed', issue: { number: 100 } });
    expect(github.issues).toHaveLength(1);
  });

  it('creates one issue when submits overlap', async () => {
    const body = report();
    await open(body);
    await upload(body.reportId);
    const statuses = (await Promise.all([1, 2, 3, 4].map(() => submit(body.reportId)))).map((r) => r.status);
    expect(statuses).toContain(200);
    expect(statuses.every((s) => s === 200 || s === 202)).toBe(true);
    expect(github.issues).toHaveLength(1);
  });

  it('gives a fresh upload address when an unfinished report is opened again', async () => {
    const body = report();
    await open(body);
    const again = await open(body);
    expect(again.status).toBe(200);
    expect(await again.json()).toMatchObject({ state: 'awaiting_upload' });
  });

  it('refuses a report ID that was used for something else', async () => {
    const body = report();
    await open(body);
    expect((await open({ ...body, comment: 'different' })).status).toBe(409);
  });
});

describe('when GitHub is down', () => {
  it('keeps the report and files it later', async () => {
    github.mode = 'down';
    const body = report();
    const res = await send(body);
    expect(res.status).toBe(202);
    expect(await res.json()).toEqual({ state: 'queued' });

    await runAlarmAfter(body.reportId, 2 * 60 * 1000);
    expect((await submit(body.reportId)).status).toBe(202);
    // Second failure, so the next try is 4 minutes away.
    expect(await alarmTime(body.reportId)).toBe(Date.now() + 4 * 60 * 1000);

    github.mode = 'up';
    await runAlarmAfter(body.reportId, 4 * 60 * 1000);
    expect(await (await submit(body.reportId)).json()).toMatchObject({ state: 'filed', issue: { number: 100 } });
    expect(github.issues).toHaveLength(1);
  });

  it('does not file twice when GitHub created the issue but its answer was lost', async () => {
    github.mode = 'creates-then-fails';
    const body = report();
    expect((await send(body)).status).toBe(202);
    expect(github.issues).toHaveLength(1);

    github.mode = 'up';
    await runAlarmAfter(body.reportId, 2 * 60 * 1000);
    expect(await (await submit(body.reportId)).json()).toMatchObject({ state: 'filed', issue: { number: 100 } });
    expect(github.issues).toHaveLength(1);
  });
});

describe('refusals', () => {
  it.each([
    ['no key', null],
    ['an unknown key', 'key-of-nobody'],
  ])('refuses %s', async (_, badKey) => {
    expect((await call('/v1/reports', { key: badKey, body: report() })).status).toBe(401);
    expect((await call(`/v1/reports/${crypto.randomUUID()}/submit`, { key: badKey })).status).toBe(401);
  });

  it("refuses another tester's report", async () => {
    const body = report();
    await open(body);
    expect((await call(`/v1/reports/${body.reportId}/submit`, { key: keyOf(newTester()) })).status).toBe(404);
  });

  it.each([
    ['a video that is too large', { video: { contentType: 'video/mp4', sizeBytes: MAX_VIDEO_BYTES + 1 } }, 'video.sizeBytes'],
    ['a file that is not MP4', { video: { contentType: 'image/jpeg', sizeBytes: 64 } }, 'video.contentType'],
    ['a report without a video', { video: undefined }, 'video'],
    ['a comment that is too long', { comment: 'a'.repeat(4001) }, 'comment'],
    ['an ID that is not a UUID', { reportId: '../../secret' }, 'reportId'],
  ])('refuses %s', async (_, change, path) => {
    const res = await open(report(change));
    expect(res.status).toBe(400);
    const { problems } = await res.json<{ problems: { path: string }[] }>();
    expect(problems.map((p) => p.path)).toEqual([path]);
  });

  it('refuses a request body that is too large or not JSON', async () => {
    expect((await open('a'.repeat(MAX_REQUEST_BYTES + 1))).status).toBe(413);
    expect((await open('{')).status).toBe(400);
  });

  it('refuses to submit before the upload', async () => {
    const body = report();
    await open(body);
    expect((await submit(body.reportId)).status).toBe(409);
    expect((await submit(crypto.randomUUID())).status).toBe(404);
    expect(github.issues).toHaveLength(0);
  });

  it.each([
    ['is not really MP4', new Uint8Array(64), 'not_mp4'],
    ['has a different size', fakeMp4(65), 'wrong_size'],
  ])('deletes an upload that %s, and lets the app try again', async (_, bytes, reason) => {
    const body = report();
    await open(body);
    await upload(body.reportId, bytes);
    const res = await submit(body.reportId);
    expect(res.status).toBe(422);
    expect(await res.json()).toEqual({ error: 'upload_rejected', reason });
    expect(await env.VIDEOS.head(videoKey(body.reportId))).toBeNull();
    await upload(body.reportId);
    expect((await submit(body.reportId)).status).toBe(200);
  });

  it('limits requests per minute from one address and one tester', async () => {
    const fromOneAddress = [];
    for (let i = 0; i < 31; i++) fromOneAddress.push((await call('/v1/reports', { ip: '192.0.2.1' })).status);
    expect(fromOneAddress).toContain(429);
    const fromOneTester = [];
    for (let i = 0; i < 11; i++) fromOneTester.push((await submit(crypto.randomUUID())).status);
    expect(fromOneTester).toContain(429);
  });

  it('limits new reports per tester per day', async () => {
    const quota = env.TESTERS.getByName(tester);
    for (let i = 0; i < REPORTS_PER_TESTER_PER_DAY; i++) expect(await quota.take()).toBe(true);
    const res = await open(report());
    expect(res.status).toBe(429);
    expect(await res.json()).toEqual({ error: 'daily_limit' });
  });

  it('answers other paths and methods with 404 and 405', async () => {
    expect((await call('/')).status).toBe(404);
    expect((await call('/v1/reports/not-an-id/submit', { key })).status).toBe(404);
    expect((await call('/v1/reports', { method: 'GET', key })).status).toBe(405);
  });
});

describe('the issue text', () => {
  it('makes a hostile comment harmless', async () => {
    const body = report({
      comment: '@surpdeh look\n```\n<img src=x> [a](http://evil.test) #1\n````\n\u202egnp.exe',
      phoneModel: '\\`|@surpdeh\\|\n- x',
    });
    await send(body);
    const issue = github.issues[0]!;
    expect(issue.title).toBe('Feedback: @\u200bsurpdeh look');
    const lines = issue.body.split('\n');
    // The fence is longer than any run of backticks inside, so the block ends only where it should.
    expect(lines[0]).toBe('`````text');
    expect(lines.indexOf('`````')).toBe(6);
    expect(issue.body).not.toContain('\u202e');
    expect(issue.body).toContain("\n- **Phone:** `\\'|@surpdeh\\| - x`\n");
  });
});

describe('watching a video', () => {
  const watch = (id: string, opts = {}) => call(`/videos/${id}`, { method: 'GET', signedIn: true, ...opts });

  it('refuses everyone who is not signed in', async () => {
    const body = report();
    await send(body);
    for (const attempt of [{}, { key }, { headers: { 'Cf-Access-Jwt-Assertion': 'forged' } }]) {
      const res = await watch(body.reportId, { signedIn: false, ...attempt });
      expect(res.status).toBe(403);
      expect(await res.json()).toEqual({ error: 'sign_in_required' });
    }
  });

  it('plays for someone signed in, including part of the file', async () => {
    const body = report();
    await send(body);
    const whole = await watch(body.reportId);
    expect(whole.status).toBe(200);
    expect(whole.headers.get('Content-Type')).toBe('video/mp4');
    expect(whole.headers.get('Cache-Control')).toBe('private, no-store');
    expect(new Uint8Array(await whole.arrayBuffer())).toEqual(fakeMp4());

    for (const [range, from, to] of [['bytes=10-19', 10, 19], ['bytes=60-', 60, 63], ['bytes=-4', 60, 63]] as const) {
      const part = await watch(body.reportId, { headers: { Range: range } });
      expect(part.status).toBe(206);
      expect(part.headers.get('Content-Range')).toBe(`bytes ${from}-${to}/64`);
      expect(new Uint8Array(await part.arrayBuffer())).toEqual(fakeMp4().slice(from, to + 1));
    }
    expect((await watch(body.reportId, { headers: { Range: 'bytes=64-' } })).status).toBe(416);
    expect((await watch(crypto.randomUUID())).status).toBe(404);
  });
});

describe('deleting', () => {
  it('deletes the video after 180 days and still remembers the issue', async () => {
    const body = report();
    const openedAt = Date.now();
    await send(body);
    const due = await alarmTime(body.reportId);
    expect(Math.abs(due! - openedAt - 180 * DAY)).toBeLessThan(5000);

    await runAlarmAfter(body.reportId, 179 * DAY);
    expect(await env.VIDEOS.head(videoKey(body.reportId))).not.toBeNull();
    await runAlarmAfter(body.reportId, DAY + 5000);
    expect(await env.VIDEOS.head(videoKey(body.reportId))).toBeNull();
    expect(await alarmTime(body.reportId)).toBeNull();
    expect(await (await submit(body.reportId)).json()).toMatchObject({ state: 'filed' });
  });

  it('forgets a report that was never submitted after 7 days', async () => {
    const body = report();
    await open(body);
    await upload(body.reportId);
    await runAlarmAfter(body.reportId, 7 * DAY + 5000);
    expect(await env.VIDEOS.head(videoKey(body.reportId))).toBeNull();
    expect((await submit(body.reportId)).status).toBe(404);
  });
});
