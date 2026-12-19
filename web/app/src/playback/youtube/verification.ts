/** Kept separate from the lazy-loaded playback engine so the queue can stop on a verification prompt. */
export class YouTubeVerificationError extends Error {
  override readonly name = 'YouTubeVerificationError';

  constructor() {
    super('YouTube needs verification. Complete the check on YouTube and try again.');
  }
}
