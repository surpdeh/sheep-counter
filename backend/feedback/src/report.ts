import { DurableObject } from 'cloudflare:workers';
import { fileIssue, type FiledIssue } from './github';
import { renderIssue } from './issue';
import { UNSENT_KEPT_MS, VIDEO_KEPT_MS, retryDelay } from './limits';
import type { ReportRequest } from './schema';
import { checkUpload, videoKey, type UploadCheck } from './video';

export type Status =
  | { state: 'awaiting_upload' }
  | { state: 'queued'; since: number; attempts: number; nextAttemptAt: number }
  | { state: 'filed'; issue: FiledIssue; videoDeleted: boolean };

interface Stored {
  request: ReportRequest;
  tester: string;
  createdAt: number;
  status: Status;
}

export type OpenResult = { status: Status; isNew: boolean } | { error: 'report_conflict' | 'daily_limit' };
export type SubmitResult = { status: Status } | { error: 'not_found' } | { error: 'upload_rejected'; reason: UploadCheck };

/**
 * One report, from opening to deletion. There is one instance for each report ID, so nothing else can file the
 * same report. An alarm drives everything that happens later: retries, and deleting the video.
 */
export class Report extends DurableObject<Env> {
  #filing: Promise<void> | undefined;

  get #stored(): Stored | undefined {
    return this.ctx.storage.kv.get<Stored>('report');
  }

  /** Saves the report and sets the alarm its status calls for. */
  async #save(report: Stored): Promise<void> {
    this.ctx.storage.kv.put('report', report);
    const { status } = report;
    if (status.state === 'filed' && status.videoDeleted) await this.ctx.storage.deleteAlarm();
    else if (status.state === 'queued') await this.ctx.storage.setAlarm(Math.min(status.nextAttemptAt, deleteAt(report)));
    else await this.ctx.storage.setAlarm(deleteAt(report));
  }

  async open(tester: string, request: ReportRequest): Promise<OpenResult> {
    const isNew = !this.#stored;
    if (isNew && !(await this.env.TESTERS.getByName(tester).take())) return { error: 'daily_limit' };
    // Read again: the same report can arrive twice while the quota is being checked.
    const report = this.#stored ?? { request, tester, createdAt: Date.now(), status: { state: 'awaiting_upload' } };
    if (report.tester !== tester || JSON.stringify(report.request) !== JSON.stringify(request)) {
      return { error: 'report_conflict' };
    }
    if (isNew) await this.#save(report);
    return { status: report.status, isNew };
  }

  async submit(tester: string): Promise<SubmitResult> {
    const report = this.#stored;
    if (report?.tester !== tester) return { error: 'not_found' };
    if (report.status.state !== 'awaiting_upload') return { status: report.status };

    const check = await checkUpload(this.env.VIDEOS, report.request);
    // Read again: another submit may have got here first during the check.
    const latest = this.#stored?.status;
    if (latest && latest.state !== 'awaiting_upload') return { status: latest };
    if (check !== 'ok') {
      if (check !== 'missing') await this.env.VIDEOS.delete(videoKey(report.request.reportId));
      return { error: 'upload_rejected', reason: check };
    }

    const now = Date.now();
    await this.#save({ ...report, status: { state: 'queued', since: now, attempts: 0, nextAttemptAt: now } });
    await this.#file();
    return { status: this.#stored?.status ?? report.status };
  }

  override async alarm(): Promise<void> {
    const report = this.#stored;
    if (!report) return;
    if (Date.now() >= deleteAt(report)) {
      await this.env.VIDEOS.delete(videoKey(report.request.reportId));
      if (report.status.state === 'filed') await this.#save({ ...report, status: { ...report.status, videoDeleted: true } });
      else await this.ctx.storage.deleteAll();
    } else if (report.status.state === 'queued') {
      await this.#file();
    } else {
      await this.#save(report);
    }
  }

  /** Tries once to create the issue. Callers that overlap share the same try. */
  #file(): Promise<void> {
    this.#filing ??= this.#tryToFile().finally(() => (this.#filing = undefined));
    return this.#filing;
  }

  async #tryToFile(): Promise<void> {
    const report = this.#stored;
    if (report?.status.state !== 'queued') return;
    const { request, tester } = report;
    const { since, attempts } = report.status;
    const retry = (): Status => ({
      state: 'queued', since, attempts: attempts + 1, nextAttemptAt: Date.now() + retryDelay(attempts + 1),
    });
    // Saved before calling GitHub, so a crash part-way still leads to a retry that knows about this try.
    await this.#save({ ...report, status: retry() });
    try {
      const videoUrl = `${this.env.PUBLIC_URL}/videos/${request.reportId}`;
      const issue = await fileIssue(
        this.env, renderIssue(request, tester, videoUrl), videoUrl, attempts > 0 ? { since } : null,
      );
      await this.#save({ ...report, status: { state: 'filed', issue, videoDeleted: false } });
      console.log({ message: 'filed', reportId: request.reportId, issue: issue.number });
    } catch (e) {
      console.error({ message: 'could not file, will retry', reportId: request.reportId, error: String(e) });
      await this.#save({ ...report, status: retry() });
    }
  }
}

const deleteAt = ({ createdAt, status }: Stored): number =>
  createdAt + (status.state === 'awaiting_upload' ? UNSENT_KEPT_MS : VIDEO_KEPT_MS);
