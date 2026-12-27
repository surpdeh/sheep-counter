// Sends one report with a generated video to a running service and prints what each request got back.
// It creates a real issue when the service points at GitHub.
//
//   TESTER_KEY=... node scripts/smoke.mjs <service URL> <video.mp4>
import { readFile } from 'node:fs/promises';

const [service, videoPath] = process.argv.slice(2);
const key = process.env.TESTER_KEY;
if (!service || !videoPath || !key) {
  console.error('Usage: TESTER_KEY=... node scripts/smoke.mjs <service URL> <video.mp4>');
  process.exit(2);
}

let failures = 0;
async function step(name, expected, request) {
  const res = await request;
  const text = await res.text();
  const ok = expected.includes(res.status);
  if (!ok) failures++;
  const isJson = res.headers.get('Content-Type')?.includes('json');
  const summary = res.headers.get('Location') ?? (isJson ? text : text.slice(0, 200));
  // Upload addresses are secret until they expire.
  console.log(`${ok ? 'ok  ' : 'FAIL'} ${res.status} ${name}\n         ${summary.replaceAll(/X-Amz-[^"]+/g, '[signature]')}`);
  return isJson ? JSON.parse(text) : null;
}

const video = await readFile(videoPath);
const report = {
  reportId: crypto.randomUUID(),
  comment: 'Smoke test with a generated video. Safe to close.\n@nobody `code` <b>bold</b> #1',
  appVersion: 'smoke-test',
  modelVersion: 'none',
  phoneModel: `node ${process.version}`,
  count: { automatic: 98, corrections: 2 },
  video: { contentType: 'video/mp4', sizeBytes: video.byteLength },
};
const post = (path, body, auth = key) =>
  fetch(`${service}${path}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', ...(auth ? { Authorization: `Bearer ${auth}` } : {}) },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
const open = (change = {}) => post('/v1/reports', { ...report, ...change });
const submit = () => post(`/v1/reports/${report.reportId}/submit`);

await step('refuse: no key', [401], post('/v1/reports', report, null));
await step('refuse: wrong key', [401], post('/v1/reports', report, 'wrong'));
await step('refuse: 501 MiB video', [400], open({ video: { contentType: 'video/mp4', sizeBytes: 501 * 1024 * 1024 } }));
await step('refuse: JPEG', [400], open({ video: { contentType: 'image/jpeg', sizeBytes: 1000 } }));

const { upload } = await step('open report', [201], open());
await step('refuse: submit before upload', [409], submit());
const put = (body, headers = {}) => fetch(upload.url, { method: 'PUT', headers: { 'Content-Type': 'video/mp4', ...headers }, body });
await step('refuse: upload one byte too long', [403], put(Buffer.concat([video, Buffer.from([0])])));
await step('refuse: upload declared as JPEG', [403], put(video, { 'Content-Type': 'image/jpeg' }));
await step('upload video', [200], put(video));

const first = await step('submit', [200], submit());
const second = await step('submit again', [200], submit());
const reopened = await step('open again', [200], open());
if (new Set([first, second, reopened].map((r) => r?.issue?.number)).size !== 1) {
  failures++;
  console.log('FAIL the repeats gave different issues');
}

const videoUrl = `${service}/videos/${report.reportId}`;
await step('refuse: open the video signed out', [302, 403], fetch(videoUrl, { redirect: 'manual' }));
await step('refuse: read the bucket without a signature', [400, 401, 403], fetch(upload.url.split('?')[0]));

console.log(failures === 0 ? '\nAll steps passed.' : `\n${failures} failed.`);
process.exitCode = failures === 0 ? 0 : 1;
