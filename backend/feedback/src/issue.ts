import type { ReportRequest } from './schema';

const TITLE_CHARS = 80;

// Control characters, and the invisible ones that reorder or hide text.
const INVISIBLE = /[\p{Cc}\u200b-\u200f\u2028-\u202e\u2060-\u2069\ufeff]+/gu;
const oneLine = (s: string): string => s.replace(INVISIBLE, ' ').trim();

/** A code span that the text cannot close. */
const code = (s: string): string => `\`${oneLine(s).replaceAll('`', "'") || ' '}\``;

/** A code block that the text cannot close. GitHub ignores mentions, links and markup inside one. */
function codeBlock(text: string): string {
  const longestRun = Math.max(0, ...Array.from(text.matchAll(/`+/g), ([run]) => run.length));
  const fence = '`'.repeat(Math.max(3, longestRun + 1));
  return `${fence}text\n${text}\n${fence}`;
}

function title(comment: string): string {
  const line = comment.split('\n').map(oneLine).find(Boolean) ?? 'no comment';
  const chars = Array.from(line);
  const short = chars.length > TITLE_CHARS ? `${chars.slice(0, TITLE_CHARS - 1).join('').trimEnd()}…` : line;
  // A zero-width space after @ stops it reading as a mention.
  return `Feedback: ${short.replaceAll('@', '@\u200b')}`;
}

const signed = (n: number): string => (n > 0 ? `+${n}` : String(n));

export interface Issue {
  title: string;
  body: string;
}

export function renderIssue(report: ReportRequest, tester: string, videoUrl: string): Issue {
  const { automatic, corrections } = report.count;
  const comment = report.comment
    .split(/\r\n|\r|\n/)
    .map((l) => l.replace(INVISIBLE, ' '))
    .join('\n');
  const body = [
    codeBlock(comment),
    '',
    `- **Count:** ${automatic + corrections} (automatic ${automatic}, corrections ${signed(corrections)})`,
    `- **App:** ${code(report.appVersion)}`,
    `- **Model:** ${code(report.modelVersion)}`,
    `- **Phone:** ${code(report.phoneModel)}`,
    `- **Tester:** ${code(tester)}`,
    '',
    `[Video](${videoUrl}) (private, needs sign-in, deleted after 180 days)`,
  ].join('\n');
  return { title: title(comment), body };
}
