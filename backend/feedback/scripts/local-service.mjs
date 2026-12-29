// Runs the real Worker in `wrangler dev`, with a stand-in for GitHub. Nothing leaves this machine.
import { spawn } from 'node:child_process';
import { createHash, generateKeyPairSync } from 'node:crypto';
import { mkdtemp, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

/**
 * `publicUrl` is where callers reach the service, when that is not `port` itself. `onIssue` gets all issues after each new one.
 * Returns once the service answers. `stop` ends everything and deletes what was stored.
 */
export async function startLocalService({ port, testerKey, publicUrl = `http://localhost:${port}`, onIssue = () => {} }) {
  const issues = [];
  const github = createServer(async (req, res) => {
    const chunks = [];
    for await (const chunk of req) chunks.push(chunk);
    const answer = (status, body) => res.writeHead(status, { 'Content-Type': 'application/json' }).end(JSON.stringify(body));
    if (req.url.endsWith('/access_tokens')) return answer(201, { token: 'local' });
    if (req.method === 'GET') return answer(200, issues);
    const number = issues.length + 1;
    const issue = { ...JSON.parse(Buffer.concat(chunks)), number, html_url: `http://github.local/issues/${number}` };
    issues.push(issue);
    await onIssue(issues);
    answer(201, issue);
  });
  await new Promise((resolve) => github.listen(0, '127.0.0.1', resolve));

  const state = await mkdtemp(join(tmpdir(), 'sheep-feedback-'));
  const vars = {
    PUBLIC_URL: publicUrl,
    GITHUB_API: `http://127.0.0.1:${github.address().port}`,
    R2_ENDPOINT: `${publicUrl}/cdn-cgi/local/r2/s3`,
  };
  const args = ['dev', '--port', String(port), '--persist-to', state, '--show-interactive-dev-session=false'];
  for (const [name, value] of Object.entries(vars)) args.push('--var', `${name}:${value}`);
  const dev = spawn('node_modules/.bin/wrangler', args, {
    cwd: join(import.meta.dirname, '..'),
    detached: true,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      ...process.env,
      TESTER_KEY_HASHES: JSON.stringify({ local: createHash('sha256').update(testerKey).digest('hex') }),
      GITHUB_APP_ID: '1',
      GITHUB_INSTALLATION_ID: '1',
      GITHUB_APP_PRIVATE_KEY: generateKeyPairSync('rsa', {
        modulusLength: 2048,
        privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
        publicKeyEncoding: { type: 'spki', format: 'pem' },
      }).privateKey,
      R2_ACCESS_KEY_ID: 'local',
      R2_SECRET_ACCESS_KEY: 'local-only',
    },
  });
  let log = '';
  dev.stdout.on('data', (d) => (log += d));
  dev.stderr.on('data', (d) => (log += d));

  const stop = async () => {
    // It may have ended already.
    if (dev.exitCode === null) process.kill(-dev.pid);
    github.close();
    await rm(state, { recursive: true, force: true, maxRetries: 5 });
  };
  for (let i = 0; !(await fetch(`http://localhost:${port}`).catch(() => null)); i++) {
    if (i > 60) {
      await stop();
      throw new Error(`wrangler dev did not start:\n${log}`);
    }
    await new Promise((resolve) => setTimeout(resolve, 500));
  }
  return { issues, log: () => log, stop };
}
