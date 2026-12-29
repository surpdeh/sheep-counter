// Runs smoke.mjs against `wrangler dev`, with a stand-in for GitHub. Nothing leaves this machine.
//
//   node scripts/smoke-local.mjs <video.mp4>
import { spawn } from 'node:child_process';
import { randomBytes } from 'node:crypto';
import { startLocalService } from './local-service.mjs';

const video = process.argv[2];
if (!video) {
  console.error('Usage: node scripts/smoke-local.mjs <video.mp4>');
  process.exit(2);
}
const PORT = 8791;
const testerKey = randomBytes(24).toString('hex');
const service = await startLocalService({ port: PORT, testerKey });

const smoke = spawn(process.execPath, ['scripts/smoke.mjs', `http://localhost:${PORT}`, video], {
  stdio: 'inherit',
  env: { ...process.env, TESTER_KEY: testerKey },
});
process.exitCode = await new Promise((resolve) => smoke.on('exit', resolve));
console.log(`\nIssues created: ${service.issues.length}`);
for (const { title, labels, body } of service.issues) console.log(`\n${title}  [${labels}]\n\n${body}`);
if (process.exitCode) console.error(`\nwrangler dev said:\n${service.log()}`);
await service.stop();
