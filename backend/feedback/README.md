# Feedback service

A Cloudflare Worker that turns a report from the app into a GitHub issue. The video goes to a private bucket. The app holds no GitHub or Cloudflare key.

1. The app opens a report and gets an address to upload the video to. The address lasts 15 minutes and accepts only the declared size and type.
2. The app uploads the video straight to the bucket.
3. The app submits the report. The service checks the video and creates one issue.
4. If GitHub is down, the service keeps the report and tries again after 2 minutes, then after longer waits of up to 6 hours.
5. The service deletes the video 180 days after the report was opened. A report that is never submitted is deleted after 7 days.

Everything in the issue is public once the repository is public: the comment, app and model versions, phone model, count, and tester label. The video link opens only after sign-in through Cloudflare Access.

## Commands

Use Node 22.19 or later. `npm ci` works with npm 10. To change dependencies, use `npx npm@11 install`, because npm 10 crashes on Vitest's peer dependencies.

```bash
npm ci
npm run typecheck
npm test
node scripts/smoke-local.mjs generated.mp4   # the whole flow against wrangler dev, with a stand-in for GitHub
```

To make a test video:

```bash
ffmpeg -f lavfi -i testsrc2=duration=2:size=640x360:rate=15 -pix_fmt yuv420p generated.mp4
```

### Try the app against this computer

`serve-local.mjs` keeps the service running, with the same stand-in for GitHub. It writes every issue to a file. With
`--cut-first-upload` it drops the connection half way through the first video.

```bash
node scripts/serve-local.mjs --key local-test-key --issues issues.json --cut-first-upload
```

To run the app's own sender against it, from the root of the repository while it runs:

```bash
FEEDBACK_URL=http://localhost:8790 FEEDBACK_KEY=local-test-key FEEDBACK_ISSUES="$PWD/backend/feedback/issues.json" \
  ./gradlew :feedback:testDebugUnitTest --tests '*LocalServiceTest'
```

The debug app uses the address in its private file `feedback-url`, and `adb reverse` brings that address to a phone or emulator.
Other builds ignore the file.

```bash
adb reverse tcp:8790 tcp:8790
adb shell "run-as io.github.surpdeh.sheepcounter sh -c 'mkdir -p files; echo http://localhost:8790 > files/feedback-url'"
```

## API

Each request needs `Authorization: Bearer <tester key>`. Failures are `{"error": "<code>"}`, some with extra fields.

### `POST /v1/reports`

```json
{
  "reportId": "602481af-5363-4a76-892c-8da0d5057cbb",
  "comment": "Missed two lambs at the gate",
  "appVersion": "0.1.0",
  "modelVersion": "coco-1",
  "phoneModel": "SM-S908E",
  "count": { "automatic": 98, "corrections": 2 },
  "video": { "contentType": "video/mp4", "sizeBytes": 134611 }
}
```

The app makes `reportId` once for each report, and keeps it for every retry. Sending the same report again is always safe.

| Status | Body | What the app does |
| --- | --- | --- |
| 201 or 200 | `{"state": "awaiting_upload", "upload": {"method", "url", "headers", "expiresAt"}}` | Send the video with exactly those headers, then submit |
| 200 | `{"state": "filed", "issue": {"number", "url"}}` | Finished |
| 202 | `{"state": "queued"}` | Finished. The service creates the issue when GitHub is back |
| 400 | `invalid_report`, with `problems` | Do not retry |
| 401 | `unauthorised` | Ask for a new key |
| 409 | `report_conflict` | Do not retry. The ID belongs to a different report |
| 413 | `request_too_large` | Do not retry |
| 429 | `rate_limited` or `daily_limit` | Retry after a minute, or the next day (UTC) |

### `POST /v1/reports/<reportId>/submit`

This request has no body. It answers `filed` or `queued` as above, or one of these:

| Status | Error | What the app does |
| --- | --- | --- |
| 404 | `not_found` | Open the report again |
| 409 | `upload_missing` | Open the report again for a fresh address, then upload |
| 422 | `upload_rejected`, with `reason` | The video was deleted. Upload it again |

### `GET /videos/<reportId>`

Plays the video for someone signed in through Cloudflare Access. Everyone else is refused.

## Limits

They are in [`src/limits.ts`](src/limits.ts) and [`wrangler.jsonc`](wrangler.jsonc).

| Limit | Value |
| --- | --- |
| Video | 500 MiB, MP4 |
| Comment | 4,000 characters |
| Requests | 30 a minute from one address, 10 a minute from one tester |
| New reports | 30 a day from one tester |

## Set up

Run the commands from this folder, after `npm ci` and `npx wrangler login`.

### 1. Create the private bucket

```bash
npx wrangler r2 bucket create sheep-feedback-videos
npx wrangler r2 bucket lifecycle add sheep-feedback-videos expire videos/ --expire-days 181 --force
```

Leave public access off. The service deletes videos itself. The lifecycle rule catches any that it misses.

### 2. Create the upload key

In the Cloudflare dashboard, open **R2 > Manage API tokens** and create a token with **Object Read & Write** on `sheep-feedback-videos` only. Keep the access key ID and the secret access key for step 4.

### 3. Create the GitHub App

1. Open [this form, already filled in](https://github.com/settings/apps/new?name=sheep-counter-feedback&url=https://github.com/surpdeh/sheep-counter&webhook_active=false&public=false&issues=write). Check that **Issues: Read and write** is the only permission you chose, then create the App.
2. Note the App ID.
3. Install the App on `sheep-counter` only. The installation ID is the number at the end of that page's address.
4. Generate a private key and convert it:

   ```bash
   openssl pkcs8 -topk8 -nocrypt -in downloaded.pem -out key.pem
   ```

5. Create the `feedback` label if the repository does not have one.

### 4. Deploy

Make a key for each tester. Labels appear in the issues, so use something like `t1` rather than a name.

```bash
KEY=$(openssl rand -hex 24)
echo "$KEY"                         # give this to the tester
printf %s "$KEY" | sha256sum        # put this in TESTER_KEY_HASHES
```

Put the secrets in `secrets.json`, which git ignores:

```bash
jq -n --rawfile pem key.pem '{
  TESTER_KEY_HASHES: ({t1: "<sha256>"} | tojson),
  GITHUB_APP_ID: "<number>",
  GITHUB_INSTALLATION_ID: "<number>",
  GITHUB_APP_PRIVATE_KEY: $pem,
  R2_ACCESS_KEY_ID: "<id>",
  R2_SECRET_ACCESS_KEY: "<secret>"
}' > secrets.json
npx wrangler deploy --secrets-file secrets.json
rm secrets.json key.pem downloaded.pem
```

### 5. Protect the videos

In the Cloudflare dashboard, open **Zero Trust > Access > Applications** and add a self-hosted application:

- **Public hostname:** `sheep-feedback.belllap.workers.dev`, path `videos/*`
- **Policy:** allow your own email address only

Until this exists, the service refuses to show any video.

### 6. Check it

```bash
TESTER_KEY=<key> node scripts/smoke.mjs https://sheep-feedback.belllap.workers.dev generated.mp4
```

This creates one real issue. Open its video link in a private window, which must ask you to sign in, and then sign in and play it.

## Add or revoke a tester

Run `npx wrangler secret put TESTER_KEY_HASHES` and paste the whole list again, such as `{"t1": "<sha256>", "t2": "<sha256>"}`. A label that you leave out stops working at once.
