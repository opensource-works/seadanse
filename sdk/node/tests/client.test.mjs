import assert from 'node:assert/strict';
import { mkdtemp, readFile, readdir, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, test } from 'node:test';
import { inspect } from 'node:util';
import { Seadanse, SeadanseError, VERSION } from '../dist/index.js';
import {
  ASSET_ID,
  FILE_ID,
  MP4,
  RUN_ID,
  accepted,
  drop,
  fail,
  hang,
  json,
  ok,
  processing,
  startMock,
} from './mock-api.mjs';

const API_KEY = `sd_live_${'k'.repeat(43)}`;
const PNG = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  Buffer.alloc(24, 1),
]);
const JPEG = Buffer.concat([Buffer.from([0xff, 0xd8, 0xff]), Buffer.alloc(9)]);
const WEBP = Buffer.from('RIFF\x10\0\0\0WEBPVP8 ', 'latin1');
const SUBMIT = 'POST /api/v1/generations';
const STATUS = `GET /api/v1/generations/${RUN_ID}`;
const FILE = `${STATUS}/files/${FILE_ID}`;
const JOB = { model: 'seedance-2.0-mini', prompt: 'A sunrise', maxCredits: 24 };

let mock;
afterEach(async () => {
  await mock?.close();
  mock = undefined;
});

async function setup(script, options = {}) {
  mock = await startMock(script);
  return new Seadanse({
    apiKey: API_KEY,
    baseUrl: mock.baseUrl,
    retryDelayMs: 1,
    ...options,
  });
}

/** Runs `action`, expects a SeadanseError and returns it for inspection. */
async function rejected(action, code) {
  try {
    await action();
  } catch (error) {
    assert.ok(error instanceof SeadanseError, inspect(error));
    assert.equal(error.code, code);
    assert.ok(!inspect(error).includes(API_KEY), 'error exposes the API key');
    return error;
  }
  assert.fail(`expected ${code}`);
}

test('VERSION matches package.json and jsr.json', async () => {
  for (const name of ['package.json', 'jsr.json']) {
    const manifest = JSON.parse(
      await readFile(new URL(`../${name}`, import.meta.url), 'utf8')
    );
    assert.equal(VERSION, manifest.version, name);
  }
});

test('the built files import each other as .js', async () => {
  const dist = new URL('../dist/', import.meta.url);
  for (const name of await readdir(dist)) {
    const text = await readFile(new URL(name, dist), 'utf8');
    assert.doesNotMatch(text, /from ['"]\.[^'"]*\.ts['"]/, name);
  }
});

test('account, models, credits and quote', async () => {
  const client = await setup();
  assert.deepEqual(await client.getAccount(), {
    id: 'user-1',
    scopes: ['account:read'],
  });
  assert.equal((await client.listModels())[0].id, 'seedance-2.0-mini');
  assert.deepEqual(await client.getCredits(), {
    credits: 500,
    canDownload: true,
  });
  const quote = await client.quote({
    model: 'seedance-2.0-mini',
    durationSeconds: 4,
    resolution: '480p',
  });
  assert.equal(quote.credits, 24);
  assert.deepEqual(JSON.parse(mock.to('POST /api/v1/quotes')[0].body), {
    model: 'seedance-2.0-mini',
    durationSeconds: 4,
    resolution: '480p',
  });
  for (const seen of mock.api.requests) {
    assert.equal(seen.headers.authorization, `Bearer ${API_KEY}`);
    assert.equal(seen.headers['user-agent'], `seadanse-node/${VERSION}`);
  }
});

test('image to MP4, with the API key sent to the API only', async () => {
  const client = await setup();
  const folder = await mkdtemp(join(tmpdir(), 'seadanse-test-'));
  const image = join(folder, 'photo.png');
  const outputPath = join(folder, 'video.mp4');
  await writeFile(image, PNG);
  const statuses = [];
  const result = await client.generateVideo({
    ...JOB,
    durationSeconds: 4,
    resolution: '480p',
    aspectRatio: '9:16',
    image,
    outputPath,
    requestId: 'order-0001',
    intervalMs: 1,
    onUpdate: (generation) => statuses.push(generation.status),
  });

  assert.equal(result.runId, RUN_ID);
  assert.equal(result.requestId, 'order-0001');
  assert.equal(result.credits, 24);
  assert.equal(result.fileId, FILE_ID);
  assert.equal(result.imageAssetId, ASSET_ID);
  assert.deepEqual(Buffer.from(result.video), MP4);
  assert.deepEqual(await readFile(outputPath), MP4);
  assert.deepEqual(statuses, ['queued', 'queued', 'processing', 'succeeded']);

  const [ticket] = mock.to('POST /api/v1/uploads');
  assert.deepEqual(JSON.parse(ticket.body), {
    contentType: 'image/png',
    contentLength: PNG.length,
  });
  const [submit] = mock.to(SUBMIT);
  assert.equal(submit.headers['idempotency-key'], 'order-0001');
  assert.deepEqual(JSON.parse(submit.body), {
    ...JOB,
    durationSeconds: 4,
    resolution: '480p',
    aspectRatio: '9:16',
    imageAssetId: ASSET_ID,
  });

  const [upload, media] = mock.external.requests;
  assert.equal(mock.external.requests.length, 2);
  assert.equal(upload.path, '/upload');
  assert.equal(upload.headers['x-upload-token'], 'upload-token');
  assert.equal(upload.headers['content-type'], 'image/png');
  assert.equal(upload.headers['content-length'], String(PNG.length));
  assert.deepEqual(upload.body, PNG);
  assert.equal(media.path, '/media/video.mp4?grant=signed');
  for (const seen of [upload, media]) {
    assert.equal(seen.headers.authorization, undefined);
    assert.ok(!JSON.stringify(seen.headers).includes(API_KEY));
  }
  for (const seen of mock.api.requests)
    assert.equal(seen.headers.authorization, `Bearer ${API_KEY}`);
});

test('an unexpected API redirect is not followed', async () => {
  const client = await setup(
    {
      'GET /api/v1/me': [
        (response) => {
          response.writeHead(302, { Location: `${mock.external.url}/steal` });
          response.end();
        },
      ],
    },
    { maxRetries: 0 }
  );
  await rejected(() => client.getAccount(), 'INVALID_RESPONSE');
  assert.equal(mock.external.requests.length, 0);
});

test('a lost answer is retried with the same request ID and body', async () => {
  const client = await setup({
    [SUBMIT]: [
      drop,
      fail(500, 'SERVER_ERROR'),
      accepted({ 'Idempotency-Replayed': 'true' }),
    ],
  });
  const submission = await client.createGeneration(JOB);
  const attempts = mock.to(SUBMIT);
  assert.equal(attempts.length, 3);
  assert.equal(submission.replayed, true);
  assert.match(submission.requestId, /^[0-9a-f-]{36}$/);
  for (const attempt of attempts) {
    assert.equal(attempt.headers['idempotency-key'], submission.requestId);
    assert.deepEqual(attempt.body, attempts[0].body);
  }
});

test('SUBMISSION_PENDING honors Retry-After and keeps the request ID', async () => {
  const client = await setup({
    [SUBMIT]: [
      fail(409, 'SUBMISSION_PENDING', 'pending', { 'Retry-After': '1' }),
      accepted(),
    ],
  });
  const startedAt = Date.now();
  await client.createGeneration(JOB, { requestId: 'order-0002' });
  assert.ok(Date.now() - startedAt >= 950);
  assert.deepEqual(
    mock.to(SUBMIT).map((seen) => seen.headers['idempotency-key']),
    ['order-0002', 'order-0002']
  );
});

test('an unresolved submission reports how to resume it', async () => {
  const client = await setup({ [SUBMIT]: [drop] }, { maxRetries: 1 });
  const error = await rejected(
    () => client.generateVideo({ ...JOB, image: PNG, requestId: 'order-0003' }),
    'NETWORK_ERROR'
  );
  assert.equal(mock.to(SUBMIT).length, 2);
  assert.equal(error.submissionUncertain, true);
  assert.equal(error.requestId, 'order-0003');
  assert.equal(error.imageAssetId, ASSET_ID);
  assert.match(error.message, /order-0003/);
  assert.match(error.message, new RegExp(ASSET_ID));
});

test('a stored rejection is final', async () => {
  const client = await setup({
    [SUBMIT]: [
      fail(503, 'SUBMISSION_INTERRUPTED', 'stopped', {
        'Idempotency-Replayed': 'true',
      }),
    ],
  });
  const error = await rejected(
    () => client.createGeneration(JOB),
    'SUBMISSION_INTERRUPTED'
  );
  assert.equal(mock.to(SUBMIT).length, 1);
  assert.equal(error.replayed, true);
  assert.equal(error.submissionUncertain, false);
});

for (const [status, code] of [
  [400, 'INVALID_JSON'],
  [401, 'UNAUTHORIZED'],
  [402, 'PAYMENT_REQUIRED'],
  [402, 'INSUFFICIENT_CREDITS'],
  [403, 'FORBIDDEN'],
  [403, 'CONTENT_BLOCKED'],
  [404, 'NOT_FOUND'],
  [409, 'BUDGET_EXCEEDED'],
  [409, 'IDEMPOTENCY_CONFLICT'],
  [409, 'ASSET_NOT_READY'],
  [413, 'PAYLOAD_TOO_LARGE'],
  [422, 'VALIDATION_ERROR'],
  [429, 'CONCURRENCY_LIMIT'],
]) {
  test(`${status} ${code} is reported once, without a retry`, async () => {
    const client = await setup({
      [SUBMIT]: [fail(status, code, `Reason: ${code}`)],
    });
    const error = await rejected(
      () => client.createGeneration(JOB, { requestId: 'order-0004' }),
      code
    );
    assert.equal(error.status, status);
    assert.equal(error.message, `Reason: ${code}`);
    assert.equal(error.traceId, 'trace-1');
    assert.equal(error.requestId, 'order-0004');
    assert.equal(error.submissionUncertain, false);
    assert.equal(mock.to(SUBMIT).length, 1);
  });
}

test('RATE_LIMITED is retried, then reported with Retry-After', async () => {
  const limited = fail(429, 'RATE_LIMITED', 'slow down', {
    'Retry-After': '0',
  });
  const client = await setup({
    'GET /api/v1/me': [limited, ok({ id: 'user-1', scopes: [] })],
    'GET /api/v1/credits': [limited],
  });
  assert.equal((await client.getAccount()).id, 'user-1');
  const error = await rejected(() => client.getCredits(), 'RATE_LIMITED');
  assert.equal(error.status, 429);
  assert.equal(error.retryAfterSeconds, 0);
  assert.equal(mock.to('GET /api/v1/credits').length, 3);
});

test('a non-JSON error page becomes HTTP_ERROR', async () => {
  const client = await setup(
    {
      'GET /api/v1/me': [
        (response) => {
          response.writeHead(502);
          response.end('<html>bad gateway</html>');
        },
      ],
    },
    { maxRetries: 0 }
  );
  const error = await rejected(() => client.getAccount(), 'HTTP_ERROR');
  assert.equal(error.status, 502);
});

test('a silent API ends in REQUEST_TIMEOUT', async () => {
  const client = await setup(
    { 'GET /api/v1/me': [hang] },
    { timeoutMs: 40, maxRetries: 1 }
  );
  await rejected(() => client.getAccount(), 'REQUEST_TIMEOUT');
  assert.equal(mock.to('GET /api/v1/me').length, 2);
});

test('waiting stops at the deadline and names the uncancelled run', async () => {
  const client = await setup({ [STATUS]: [processing] });
  const error = await rejected(
    () =>
      client.generateVideo({ ...JOB, intervalMs: 100, waitTimeoutMs: 1500 }),
    'WAIT_TIMEOUT'
  );
  assert.equal(error.runId, RUN_ID);
  assert.match(error.message, new RegExp(RUN_ID));
  assert.match(error.message, /not cancelled/);
  assert.equal(mock.to(SUBMIT).length, 1);
  const polls = mock.to(STATUS).length;
  assert.ok(polls >= 2 && polls <= 16, `${polls} polls`);
});

test('a failed status check does not abandon the run', async () => {
  const client = await setup(
    {
      [STATUS]: [
        drop,
        fail(503, 'SERVICE_UNAVAILABLE'),
        fail(429, 'RATE_LIMITED', 'slow', { 'Retry-After': '0' }),
        json(200, {
          success: true,
          data: { runId: RUN_ID, status: 'succeeded', files: [] },
        }),
      ],
    },
    { maxRetries: 0 }
  );
  const generation = await client.waitForGeneration(RUN_ID, { intervalMs: 1 });
  assert.equal(generation.status, 'succeeded');
});

test('a failed run throws with its run ID', async () => {
  const client = await setup({
    [STATUS]: [
      ok({
        runId: RUN_ID,
        status: 'failed',
        files: [],
        error: { code: 'GENERATION_FAILED', message: 'Generation failed.' },
      }),
    ],
  });
  const error = await rejected(
    () => client.generateVideo(JOB),
    'GENERATION_FAILED'
  );
  assert.equal(error.runId, RUN_ID);
  assert.equal(error.status, null);
});

test('an expired media address is replaced by a fresh one', async () => {
  const client = await setup({
    'GET /media/video.mp4': [
      (response) => {
        response.writeHead(403);
        response.end();
      },
      (response) => response.end(MP4),
    ],
  });
  const video = await client.downloadFile(RUN_ID, FILE_ID);
  assert.deepEqual(Buffer.from(video), MP4);
  assert.equal(mock.to(FILE).length, 2);
});

test('a refused download keeps the run ID', async () => {
  const client = await setup({ [FILE]: [fail(402, 'PAYMENT_REQUIRED')] });
  const error = await rejected(
    () => client.generateVideo({ ...JOB, intervalMs: 1 }),
    'PAYMENT_REQUIRED'
  );
  assert.equal(error.runId, RUN_ID);
});

test('JPEG, PNG and WebP are recognized from their bytes', async () => {
  const client = await setup();
  for (const [bytes, type] of [
    [JPEG, 'image/jpeg'],
    [new Uint8Array(PNG), 'image/png'],
    [new Blob([WEBP]), 'image/webp'],
  ])
    assert.equal((await client.uploadImage(bytes)).contentType, type);
});

test('images are checked before anything is sent', async () => {
  const client = await setup();
  const limit = 10 * 1024 * 1024;
  const sized = (size) => {
    const bytes = Buffer.alloc(size);
    PNG.copy(bytes);
    return bytes;
  };
  const gif = Buffer.from('GIF89a..........');
  await rejected(
    () => client.generateVideo({ ...JOB, image: gif }),
    'UNSUPPORTED_IMAGE_TYPE'
  );
  await rejected(() => client.uploadImage(sized(limit + 1)), 'IMAGE_TOO_LARGE');
  await rejected(
    () => client.uploadImage(new Uint8Array()),
    'INVALID_ARGUMENT'
  );
  await rejected(() => client.uploadImage('/no/such.png'), 'INVALID_ARGUMENT');
  await rejected(
    () => client.createUpload({ contentType: 'image/gif', contentLength: 9 }),
    'UNSUPPORTED_IMAGE_TYPE'
  );
  assert.equal(mock.api.requests.length, 0);
  assert.equal((await client.uploadImage(sized(limit))).contentLength, limit);
});

test('a rejected upload stops before the generation', async () => {
  const client = await setup({
    'POST /upload': [json(401, { error: 'content_length_mismatch' })],
  });
  const error = await rejected(
    () => client.generateVideo({ ...JOB, image: PNG }),
    'UPLOAD_FAILED'
  );
  assert.equal(error.status, 401);
  assert.match(error.message, /content_length_mismatch/);
  assert.equal(mock.to(SUBMIT).length, 0);
});

test('bad arguments are caught before spending', async () => {
  const client = await setup();
  for (const extra of [
    { requestId: 'short' },
    { image: PNG, imageAssetId: ASSET_ID },
    { outputPath: '/no/such/folder/video.mp4' },
    { intervalMs: 0 },
    { waitTimeoutMs: Number.NaN },
  ])
    await rejected(
      () => client.generateVideo({ ...JOB, ...extra }),
      'INVALID_ARGUMENT'
    );
  await rejected(() => client.getGeneration('../me'), 'INVALID_ARGUMENT');
  assert.equal(mock.api.requests.length, 0);
});

test('an abort signal stops the wait and keeps the run ID', async () => {
  const client = await setup({ [STATUS]: [processing] });
  const controller = new AbortController();
  const error = await rejected(
    () =>
      client.generateVideo({
        ...JOB,
        intervalMs: 60_000,
        signal: controller.signal,
        onUpdate: ({ status }) => {
          if (status === 'processing') controller.abort();
        },
      }),
    'ABORTED'
  );
  assert.equal(error.runId, RUN_ID);
});

test('client options are validated and the key stays private', async () => {
  const create = (options) => async () => new Seadanse(options);
  const saved = process.env.SEADANSE_API_KEY;
  process.env.SEADANSE_API_KEY = '';
  await rejected(create({}), 'INVALID_ARGUMENT');
  process.env.SEADANSE_API_KEY = API_KEY;
  assert.ok(new Seadanse());
  if (saved === undefined)
    Reflect.deleteProperty(process.env, 'SEADANSE_API_KEY');
  else process.env.SEADANSE_API_KEY = saved;
  await rejected(create({ apiKey: `Bearer ${API_KEY}` }), 'INVALID_ARGUMENT');
  await rejected(
    create({ apiKey: API_KEY, baseUrl: 'http://example.com/api/v1' }),
    'INVALID_ARGUMENT'
  );
  const client = new Seadanse({ apiKey: API_KEY });
  assert.ok(!inspect(client, { showHidden: true }).includes(API_KEY));
  assert.ok(!JSON.stringify(client).includes(API_KEY));
});
