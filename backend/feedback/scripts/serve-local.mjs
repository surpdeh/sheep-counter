// Keeps the service running on this computer, with a stand-in for GitHub, so that the debug app can send reports to it.
// It prints "Ready" once it answers, and stops with Ctrl+C.
//
//   node scripts/serve-local.mjs --key <tester key> --issues <file.json> [--port 8790] [--cut-first-upload]
//
// --issues            the file that gets every issue created so far
// --cut-first-upload  drops the connection half way through the first video
import { writeFile } from 'node:fs/promises';
import { createServer, request } from 'node:http';
import { parseArgs } from 'node:util';
import { startLocalService } from './local-service.mjs';

const { values } = parseArgs({
  options: {
    key: { type: 'string' },
    issues: { type: 'string' },
    port: { type: 'string', default: '8790' },
    'cut-first-upload': { type: 'boolean', default: false },
  },
});
if (!values.key || !values.issues) {
  console.error('Usage: node scripts/serve-local.mjs --key <tester key> --issues <file.json> [--port 8790] [--cut-first-upload]');
  process.exit(2);
}
const port = Number(values.port);
const workerPort = port + 1;
const saveIssues = (issues) => writeFile(values.issues, JSON.stringify(issues, null, 2));
await saveIssues([]);

let isCutDue = values['cut-first-upload'];
// Uploads go through this proxy too, because the Worker hands out addresses that begin with publicUrl.
const proxy = createServer((req, res) => {
  const isCut = isCutDue && req.method === 'PUT';
  if (isCut) isCutDue = false;
  const { method, url, headers } = req;
  const forwarded = request({ host: 'localhost', port: workerPort, method, path: url, headers }, (answer) => {
    // The query of an upload address is a signature.
    console.log(`${answer.statusCode} ${method} ${url.split('?')[0]}`);
    res.writeHead(answer.statusCode, answer.headers);
    answer.pipe(res);
  });
  forwarded.on('error', () => res.destroy());
  res.on('close', () => forwarded.destroy());
  req.pipe(forwarded);
  if (isCut) {
    let received = 0;
    req.on('data', (chunk) => {
      received += chunk.length;
      if (received < Number(headers['content-length']) / 2) return;
      console.log(`cut ${method} ${url.split('?')[0]} after ${received} bytes`);
      forwarded.destroy();
      req.socket.destroy();
      received = -Infinity;
    });
  }
});

const service = await startLocalService({
  port: workerPort,
  testerKey: values.key,
  publicUrl: `http://localhost:${port}`,
  onIssue: saveIssues,
});
await new Promise((resolve) => proxy.listen(port, resolve));
console.log(`Ready on http://localhost:${port}`);
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.once(signal, async () => {
    proxy.close();
    proxy.closeAllConnections();
    await service.stop();
    process.exit(0);
  });
}
