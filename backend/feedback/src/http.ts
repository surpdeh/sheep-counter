export const json = (status: number, body: unknown, headers: Record<string, string> = {}): Response =>
  Response.json(body, { status, headers: { 'Cache-Control': 'no-store', ...headers } });

export const fail = (status: number, error: string, extra: Record<string, unknown> = {}): Response =>
  json(status, { error, ...extra });

/** Reads the body as text, or returns null once it passes `max` bytes, whatever Content-Length claimed. */
export async function readBounded(req: Request, max: number): Promise<string | null> {
  const decoder = new TextDecoder();
  let text = '';
  let total = 0;
  for await (const chunk of req.body ?? []) {
    total += chunk.byteLength;
    if (total > max) return null;
    text += decoder.decode(chunk, { stream: true });
  }
  return text + decoder.decode();
}
