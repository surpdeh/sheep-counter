import { createHash, generateKeyPairSync } from 'node:crypto';
import { cloudflareTest } from '@cloudflare/vitest-plugin';
import { defineConfig } from 'vitest/config';

// Throwaway credentials, made fresh for each run. Tests take testers in turn, so that they do not share rate limits.
const githubApp = generateKeyPairSync('rsa', {
  modulusLength: 2048,
  privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
  publicKeyEncoding: { type: 'spki', format: 'pem' },
});
const testers = Array.from({ length: 60 }, (_, i) => `t${i + 1}`);
const sha256 = (s: string): string => createHash('sha256').update(s).digest('hex');

export default defineConfig({
  plugins: [
    cloudflareTest({
      wrangler: { configPath: './wrangler.jsonc' },
      miniflare: {
        bindings: {
          TESTER_KEY_HASHES: JSON.stringify(Object.fromEntries(testers.map((t) => [t, sha256(`key-of-${t}`)]))),
          GITHUB_APP_ID: '424242',
          GITHUB_INSTALLATION_ID: '777',
          GITHUB_APP_PRIVATE_KEY: githubApp.privateKey,
          GITHUB_APP_PUBLIC_KEY: githubApp.publicKey,
          R2_ACCESS_KEY_ID: 'local',
          R2_SECRET_ACCESS_KEY: 'local-only',
        },
      },
    }),
  ],
});
