const MiB = 1024 * 1024;
const DAY_MS = 24 * 60 * 60 * 1000;

export const MAX_VIDEO_BYTES = 500 * MiB;
export const MAX_REQUEST_BYTES = 16 * 1024;
export const MAX_COMMENT_CHARS = 4000;
export const REPORTS_PER_TESTER_PER_DAY = 30;

export const UPLOAD_URL_TTL_S = 15 * 60;
export const VIDEO_KEPT_MS = 180 * DAY_MS;
/** A report whose upload never finishes is forgotten after this. */
export const UNSENT_KEPT_MS = 7 * DAY_MS;

export const GITHUB_TIMEOUT_MS = 20_000;
const FIRST_RETRY_MS = 2 * 60 * 1000;
const LONGEST_RETRY_MS = 6 * 60 * 60 * 1000;

/** Wait before the next try, after `attempts` tries: 2 minutes, doubling up to 6 hours. */
export const retryDelay = (attempts: number): number =>
  Math.min(FIRST_RETRY_MS * 2 ** (attempts - 1), LONGEST_RETRY_MS);
