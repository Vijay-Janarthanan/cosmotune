// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Innertube } from 'youtubei.js/web';
import { CLIENT_ATTEMPTS, clientsFor, onSessionChanged, resolvePlayer, unplayableReason } from './resolver';

// Only the transport is fake. YouTube.js parses these /player responses, including its ERROR exception.
const refusal = (reason: string, status = 'LOGIN_REQUIRED') => ({
  success: true, status_code: 200, data: { playabilityStatus: { status, reason } },
});
const playable = {
  success: true, status_code: 200,
  data: {
    playabilityStatus: { status: 'OK' },
    streamingData: { serverAbrStreamingUrl: 'https://example.invalid/audio', adaptiveFormats: [], formats: [] },
  },
};
const videoId = 'exampleSong';
const challenge = 'Sign in to confirm you’re not a bot';
const execute = vi.fn();
const yt = { actions: { execute }, session: { context: { client: {} } } } as unknown as Innertube;

beforeEach(() => {
  onSessionChanged();
  execute.mockReset();
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('YouTube player refusals', () => {
  it.each([
    { signed: false, reason: challenge },
    { signed: true, reason: "Sign in to confirm you're not a bot" },
    { signed: true, reason: 'Confirm you are not a bot' },
    { signed: false, reason: 'Verify that you are human' },
  ])('stops on a temporary verification prompt ($reason, signed=$signed)', async ({ signed, reason }) => {
    vi.useFakeTimers({ toFake: ['Date'] });
    const order = clientsFor(videoId, signed);
    const play = () => resolvePlayer(yt, videoId, new Set(), signed);
    execute.mockResolvedValue(refusal(reason));

    await expect(play()).rejects.toMatchObject({
      name: 'YouTubeVerificationError', message: expect.stringMatching(/verification.*try again/i),
    });
    expect(unplayableReason(videoId, signed)).toBeNull();
    expect(clientsFor(videoId, signed)).toEqual(order);
    // Repeated Automix and crossfade attempts must not restart the client walk.
    await expect(play()).rejects.toMatchObject({ name: 'YouTubeVerificationError' });
    expect(execute).toHaveBeenCalledOnce();
    vi.advanceTimersByTime(15_001);
    execute.mockResolvedValue(playable);
    await expect(play()).resolves.toMatchObject({ client: order[0], signed });
    expect(execute).toHaveBeenCalledTimes(2);
  });

  it('keeps a verification prompt separate from the other identity and clears it when the session changes', async () => {
    execute.mockResolvedValueOnce(refusal(challenge)).mockResolvedValue(playable);
    await expect(resolvePlayer(yt, videoId)).rejects.toMatchObject({ name: 'YouTubeVerificationError' });
    await expect(resolvePlayer(yt, videoId, new Set(), true)).resolves.toMatchObject({ signed: true });
    onSessionChanged();
    await expect(resolvePlayer(yt, videoId)).resolves.toMatchObject({ signed: false });
  });

  it('stops even when YouTube.js throws for ERROR after an earlier age refusal', async () => {
    execute.mockResolvedValueOnce(refusal('Sign in to confirm your age')).mockResolvedValue(refusal(challenge, 'ERROR'));
    await expect(resolvePlayer(yt, videoId)).rejects.toMatchObject({ name: 'YouTubeVerificationError' });
    expect(execute).toHaveBeenCalledTimes(2);
    expect(unplayableReason(videoId)).toBeNull();
  });

  it('does not infer an age restriction from a generic sign-in prompt', async () => {
    execute.mockResolvedValue(refusal('Sign in to confirm your account'));
    await expect(resolvePlayer(yt, videoId)).rejects.toMatchObject({ name: 'Error', message: 'Sign in to confirm your account' });
    expect(unplayableReason(videoId)).toBeNull();
  });

  it.each([
    { signed: false, reason: 'Sign in to confirm your age', advice: /Sign in to YouTube Music/ },
    { signed: true, reason: 'This video is age-restricted', advice: /age is verified/ },
    { signed: false, reason: 'This video may be inappropriate for some users', advice: /Sign in to YouTube Music/ },
  ])('retains a genuine age verdict ($reason, signed=$signed)', async ({ signed, reason, advice }) => {
    execute.mockResolvedValue(refusal(reason));
    const play = () => resolvePlayer(yt, videoId, new Set(), signed);
    await expect(play()).rejects.toMatchObject({ name: 'UnplayableError', ageGated: true });
    expect(unplayableReason(videoId, signed)).toMatch(advice);
    expect(unplayableReason(videoId, !signed)).toBeNull();
    await expect(play()).rejects.toMatchObject({ name: 'UnplayableError', ageGated: true });
    expect(execute).toHaveBeenCalledTimes(CLIENT_ATTEMPTS);
  });
});
