import { z } from 'zod';
import { MAX_COMMENT_CHARS, MAX_VIDEO_BYTES } from './limits';

const label = (max: number) => z.string().trim().min(1).max(max);

export const ReportRequest = z.object({
  /** Made by the app once for each report, so that sending it again is recognised. */
  reportId: z.uuid().toLowerCase(),
  comment: label(MAX_COMMENT_CHARS),
  appVersion: label(32),
  modelVersion: label(64),
  phoneModel: label(64),
  count: z.object({
    automatic: z.int().min(-100_000).max(100_000),
    /** Net of the −1 and +1 taps. */
    corrections: z.int().min(-100_000).max(100_000),
  }),
  video: z.object({
    contentType: z.literal('video/mp4'),
    sizeBytes: z.int().min(1).max(MAX_VIDEO_BYTES),
  }),
});
export type ReportRequest = z.infer<typeof ReportRequest>;

export const isReportId = (s: string): boolean => /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(s);
