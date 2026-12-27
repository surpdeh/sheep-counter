import { DurableObject } from 'cloudflare:workers';
import { z } from 'zod';
import { REPORTS_PER_TESTER_PER_DAY } from './limits';

const KeyHashes = z.record(z.string().regex(/^[a-z0-9-]{1,32}$/), z.string().regex(/^[0-9a-f]{64}$/));

/** Returns the label of the tester whose key this is, or null. */
export async function testerFor(authorization: string | null, keyHashes: string): Promise<string | null> {
  const key = /^Bearer (\S+)$/.exec(authorization ?? '')?.[1];
  if (!key) return null;
  const hash = new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(key))).toHex();
  // Comparing hashes of a random key leaks nothing useful through timing.
  return Object.entries(KeyHashes.parse(JSON.parse(keyHashes))).find(([, h]) => h === hash)?.[0] ?? null;
}

/** Caps how many new reports one tester's key can open in a UTC day. */
export class TesterQuota extends DurableObject<Env> {
  take(): boolean {
    const day = new Date().toISOString().slice(0, 10);
    const stored = this.ctx.storage.kv.get<{ day: string; used: number }>('quota');
    const used = stored?.day === day ? stored.used : 0;
    if (used >= REPORTS_PER_TESTER_PER_DAY) return false;
    this.ctx.storage.kv.put('quota', { day, used: used + 1 });
    return true;
  }
}
