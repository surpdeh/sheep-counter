import { AwsClient } from 'aws4fetch';
import { UPLOAD_URL_TTL_S } from './limits';
import { fail } from './http';
import type { ReportRequest } from './schema';

export const videoKey = (reportId: string): string => `videos/${reportId}.mp4`;

export interface Upload {
  method: 'PUT';
  url: string;
  headers: Record<string, string>;
  expiresAt: string;
}

/** An address the app can send this one video to. R2 refuses any other size or type, because both are signed. */
export async function uploadAddress(env: Env, { reportId, video }: ReportRequest): Promise<Upload> {
  const client = new AwsClient({
    accessKeyId: env.R2_ACCESS_KEY_ID,
    secretAccessKey: env.R2_SECRET_ACCESS_KEY,
    service: 's3',
    region: 'auto',
  });
  const headers = { 'Content-Type': video.contentType, 'Content-Length': String(video.sizeBytes) };
  const expiresAt = new Date(Date.now() + UPLOAD_URL_TTL_S * 1000).toISOString();
  const url = `${env.R2_ENDPOINT}/${env.R2_BUCKET}/${videoKey(reportId)}?X-Amz-Expires=${UPLOAD_URL_TTL_S}`;
  // aws4fetch leaves Content-Type and Content-Length unsigned unless allHeaders is set.
  const signed = await client.sign(url, { method: 'PUT', headers, aws: { signQuery: true, allHeaders: true } });
  return { method: 'PUT', url: signed.url, headers, expiresAt };
}

export type UploadCheck = 'ok' | 'missing' | 'wrong_size' | 'not_mp4';

export async function checkUpload(bucket: R2Bucket, { reportId, video }: ReportRequest): Promise<UploadCheck> {
  const object = await bucket.get(videoKey(reportId), { range: { offset: 0, length: 8 } });
  if (!object) return 'missing';
  // An MP4 file starts with a box size (4 bytes) and then the box type "ftyp".
  const boxType = new TextDecoder().decode((await object.arrayBuffer()).slice(4));
  if (object.size !== video.sizeBytes) return 'wrong_size';
  return boxType === 'ftyp' ? 'ok' : 'not_mp4';
}

/** Plays a video for someone Cloudflare Access has signed in. */
export async function serveVideo(req: Request, env: Env, ctx: ExecutionContext, reportId: string): Promise<Response> {
  // Access stops signed-out visitors before the Worker runs. This also refuses them if Access is ever turned off.
  if (!ctx.access) return fail(403, 'sign_in_required');

  const object = await env.VIDEOS.head(videoKey(reportId));
  if (!object) return fail(404, 'video_not_found');
  const headers = new Headers({
    'Content-Type': 'video/mp4',
    'X-Content-Type-Options': 'nosniff',
    'Cache-Control': 'private, no-store',
    'Accept-Ranges': 'bytes',
  });

  const range = byteRange(req.headers.get('Range'), object.size);
  if (range === 'unsatisfiable') {
    headers.set('Content-Range', `bytes */${object.size}`);
    return new Response(null, { status: 416, headers });
  }
  const { offset, length } = range ?? { offset: 0, length: object.size };
  headers.set('Content-Length', String(length));
  if (range) headers.set('Content-Range', `bytes ${offset}-${offset + length - 1}/${object.size}`);
  const status = range ? 206 : 200;
  if (req.method === 'HEAD') return new Response(null, { status, headers });

  const body = await env.VIDEOS.get(videoKey(reportId), { range: { offset, length } });
  return body ? new Response(body.body, { status, headers }) : fail(404, 'video_not_found');
}

/** Reads a single `bytes=` range. Anything else is ignored, which HTTP allows. */
function byteRange(header: string | null, size: number): { offset: number; length: number } | 'unsatisfiable' | null {
  const match = /^bytes=(\d*)-(\d*)$/.exec(header ?? '');
  if (!match || (match[1] === '' && match[2] === '')) return null;
  const last = size - 1;
  const [from, to] =
    match[1] === ''
      ? [Math.max(0, size - Number(match[2])), last]
      : [Number(match[1]), match[2] === '' ? last : Math.min(Number(match[2]), last)];
  return from > last || from > to ? 'unsatisfiable' : { offset: from, length: to - from + 1 };
}
