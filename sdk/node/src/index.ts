/**
 * Official client for the [Seadanse](https://seadanse.com) API: create AI
 * videos from text or an image. It uploads a starting image, submits a video,
 * waits for it and downloads the MP4.
 *
 * You need a Seadanse account that has made a purchase, and an API key from
 * [Settings → Security](https://seadanse.com/settings/security) in the
 * `SEADANSE_API_KEY` environment variable. Each video uses credits.
 *
 * On npm the same package is called `seadanse`.
 *
 * @example Make a video from an image
 * ```ts
 * import { Seadanse } from '@seadanse/seadanse';
 *
 * const seadanse = new Seadanse(); // reads SEADANSE_API_KEY
 *
 * const result = await seadanse.generateVideo({
 *   model: 'seedance-2.0-mini',
 *   durationSeconds: 4,
 *   resolution: '480p',
 *   prompt: 'The woman turns to the camera and smiles, slow push-in',
 *   image: './photo.jpg', // leave out for text to video
 *   maxCredits: 100, // your spending limit
 *   requestId: 'order-1042-video-1', // one per video, so a retry is safe
 *   outputPath: './video.mp4',
 * });
 *
 * console.log(result.runId, result.credits);
 * ```
 *
 * The [README](https://github.com/opensource-works/seadanse/tree/main/sdk/node)
 * covers waiting, retries, error codes and all options.
 *
 * @module
 */
export { Seadanse } from './client.ts';
export { SeadanseError } from './errors.ts';
export { VERSION } from './version.ts';
export type {
  Account,
  AspectRatio,
  CreateGenerationOptions,
  Credits,
  GenerateVideoParams,
  GeneratedVideo,
  Generation,
  GenerationFile,
  GenerationParams,
  GenerationStatus,
  GenerationSubmission,
  ImageContentType,
  ImageInput,
  Model,
  ModelId,
  Quote,
  QuoteParams,
  RequestOptions,
  Resolution,
  SeadanseOptions,
  UploadedImage,
  UploadParams,
  UploadTicket,
  WaitOptions,
} from './types.ts';
