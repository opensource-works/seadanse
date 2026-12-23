// Two local HTTP servers: one stands in for the API, the other for the upload
// and media hosts. Every request is recorded so tests can inspect headers.
import { createServer } from 'node:http';

export const RUN_ID = '589c6998-b288-467f-bcb5-4abf8a5ab7e1';
export const FILE_ID = '5aff93de-6204-4fea-91dc-910c7cb8a783';
export const ASSET_ID = 'f8ecfbeb-98bb-45ad-ab96-0bc791b8b542';
export const MP4 = Buffer.from('\0\0\0\x18ftypmp42 test video');

function listen(handler) {
  const requests = [];
  const server = createServer((request, response) => {
    const chunks = [];
    request.on('data', (chunk) => chunks.push(chunk));
    request.on('end', () => {
      const seen = {
        method: request.method,
        path: request.url,
        headers: request.headers,
        body: Buffer.concat(chunks),
      };
      requests.push(seen);
      handler(seen, response);
    });
  });
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      resolve({
        requests,
        url: `http://127.0.0.1:${server.address().port}`,
        close() {
          server.closeAllConnections();
          return new Promise((done) => server.close(done));
        },
      });
    });
  });
}

export function json(status, body, headers = {}) {
  return (response) => {
    response.writeHead(status, {
      'Content-Type': 'application/json',
      'X-Request-Id': 'trace-1',
      ...headers,
    });
    response.end(JSON.stringify(body));
  };
}
export const ok = (data, status = 200, headers = {}) =>
  json(status, { success: true, data }, headers);
export const fail = (status, code, message = code, headers = {}) =>
  json(status, { success: false, error: { code, message } }, headers);
/** Accepts the request, then drops the connection without an answer. */
export const drop = (response) => response.destroy();
/** Accepts the request and never answers. */
export const hang = () => {};

const generation = (status, files = []) => ok({ runId: RUN_ID, status, files });
export const queued = generation('queued');
export const processing = generation('processing');
export const succeeded = generation('succeeded', [
  {
    id: FILE_ID,
    downloadUrl: `/api/v1/generations/${RUN_ID}/files/${FILE_ID}`,
  },
]);
export const accepted = (headers) =>
  ok(
    {
      runId: RUN_ID,
      status: 'queued',
      credits: 24,
      statusUrl: `/api/v1/generations/${RUN_ID}`,
    },
    202,
    headers
  );

/**
 * `script` maps "METHOD /path" to a list of answers. The last one repeats.
 * Routes that are not listed use the successful defaults below.
 */
export async function startMock(script = {}) {
  const counters = {};
  const defaults = {};
  const answer = (seen, response) => {
    const route = `${seen.method} ${seen.path.split('?')[0]}`;
    const steps = script[route] ?? defaults[route] ?? [fail(404, 'NOT_FOUND')];
    const index = counters[route] ?? 0;
    counters[route] = index + 1;
    steps[Math.min(index, steps.length - 1)](response);
  };
  const api = await listen(answer);
  const external = await listen(answer);
  Object.assign(defaults, {
    'GET /api/v1/me': [ok({ id: 'user-1', scopes: ['account:read'] })],
    'GET /api/v1/models': [
      ok({
        models: [
          {
            id: 'seedance-2.0-mini',
            operations: ['text-to-video', 'image-to-video'],
            resolutions: ['480p', '720p'],
            durationSeconds: { min: 4, max: 15 },
          },
        ],
      }),
    ],
    'GET /api/v1/credits': [ok({ credits: 500, canDownload: true })],
    'POST /api/v1/quotes': [ok({ credits: 24, currency: 'credits' })],
    'POST /api/v1/uploads': [
      ok({
        assetId: ASSET_ID,
        uploadUrl: `${external.url}/upload`,
        token: 'upload-token',
        expiresAt: '2030-01-01T00:00:00.000Z',
      }),
    ],
    'POST /upload': [ok({ url: 'https://media.example/x', key: 'x' })],
    'POST /api/v1/generations': [accepted()],
    [`GET /api/v1/generations/${RUN_ID}`]: [queued, processing, succeeded],
    [`GET /api/v1/generations/${RUN_ID}/files/${FILE_ID}`]: [
      (response) => {
        response.writeHead(307, {
          Location: `${external.url}/media/video.mp4?grant=signed`,
        });
        response.end();
      },
    ],
    'GET /media/video.mp4': [
      (response) => {
        response.writeHead(200, { 'Content-Type': 'video/mp4' });
        response.end(MP4);
      },
    ],
  });
  return {
    api,
    external,
    baseUrl: `${api.url}/api/v1`,
    to: (route) =>
      [...api.requests, ...external.requests].filter(
        (seen) => `${seen.method} ${seen.path.split('?')[0]}` === route
      ),
    close: () => Promise.all([api.close(), external.close()]),
  };
}
