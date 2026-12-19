// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Innertube } from 'youtubei.js/web';
import { fetchTrackAudio } from '../automix/fetchAudio';
import { getAudio, partyPlayer, usePlayer } from '@/state/player';
import { YouTubeEngine, type LoadedTrack } from './engine';
import { getInnertube, getSignedInnertube } from './innertube';
import { CLIENT_ATTEMPTS, onSessionChanged } from './resolver';
import { YouTubeVerificationError } from './verification';

vi.mock('@/lib/queryClient', () => ({ queryClient: { getQueryData: () => ({ info: { capabilities: ['yt'] } }) } }));
vi.mock('@/extension/useYtAuth', () => ({ ytAuthSnapshot: () => ({ signedIn: true }) }));
vi.mock('./innertube', () => ({ getInnertube: vi.fn(), getSignedInnertube: vi.fn() }));
vi.mock('./botguard', () => ({ botguard: { init: async () => {} } }));
vi.mock('./videoDeck', () => ({ followVideo: vi.fn() }));
vi.mock('shaka-player/dist/shaka-player.compiled', () => ({
  default: {
    polyfill: { installAll() {} },
    util: { Error: class extends Error {} },
    Player: class extends EventTarget {
      static isBrowserSupported() { return true; }
      configure() {}
      async attach() {}
      async unload() {}
    },
  },
}));

const challenge = 'Sign in to confirm you’re not a bot';
function refused(reason: string) {
  const execute = vi.fn(async () => ({ data: { playabilityStatus: { status: 'LOGIN_REQUIRED', reason } } }));
  return { actions: { execute }, session: { context: { client: {} } } } as unknown as Innertube;
}

beforeEach(() => {
  onSessionChanged();
  vi.clearAllMocks();
  vi.mocked(getInnertube).mockResolvedValue(refused(challenge));
  vi.mocked(getSignedInnertube).mockResolvedValue(refused(challenge));
  vi.spyOn(console, 'warn').mockImplementation(() => {});
  vi.spyOn(console, 'error').mockImplementation(() => {});
  vi.spyOn(console, 'debug').mockImplementation(() => {});
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('verification with a connected YouTube account', () => {
  it('keeps Automix from switching to the signed-in session for a verification check', async () => {
    await expect(fetchTrackAudio('track')).rejects.toBeInstanceOf(YouTubeVerificationError);
    expect(getSignedInnertube).not.toHaveBeenCalled();
  });

  it('uses the existing signed-in fallback for a genuine age gate and stops if that session needs verification', async () => {
    const visitor = refused('Sign in to confirm your age');
    const signed = refused(challenge);
    vi.mocked(getInnertube).mockResolvedValue(visitor);
    vi.mocked(getSignedInnertube).mockResolvedValue(signed);
    await expect(new YouTubeEngine(new Audio()).load('track')).rejects.toBeInstanceOf(YouTubeVerificationError);
    expect(visitor.actions.execute).toHaveBeenCalledTimes(CLIENT_ATTEMPTS);
    expect(getSignedInnertube).toHaveBeenCalledOnce();
    expect(signed.actions.execute).toHaveBeenCalledOnce();
  });

  it('holds the queue on verification instead of skipping or retrying the next tracks', async () => {
    vi.useFakeTimers();
    usePlayer.setState({ autoplay: false });
    const tracks = ['first', 'second', 'third'].map((videoId) => ({
      videoId, title: videoId, artists: [], album: null, durationSec: 30, explicit: false, thumbnail: null, index: null, plays: null,
    }));
    // The first song has already played. Let the real engine request the next one.
    const load = vi.spyOn(YouTubeEngine.prototype, 'load').mockResolvedValueOnce({ videoId: 'first' } as LoadedTrack);
    await partyPlayer.load(tracks, ['user', 'user', 'user'], 0, 0, true);
    getAudio()!.dispatchEvent(new Event('ended'));
    await vi.waitFor(() => expect(usePlayer.getState().status).toBe('error'));
    await vi.advanceTimersByTimeAsync(60_000);
    expect(usePlayer.getState()).toMatchObject({ index: 1, error: expect.stringMatching(/verification/i) });
    expect(load).toHaveBeenCalledTimes(2);
    expect(getSignedInnertube).not.toHaveBeenCalled();
  });
});
