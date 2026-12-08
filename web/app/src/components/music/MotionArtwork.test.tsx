// @vitest-environment happy-dom
import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { expect, it, vi } from 'vitest';
import { MotionArtwork } from './MotionArtwork';

vi.mock('hls.js', () => ({ default: { isSupported: () => false } }));

it('starts artwork only in view and pauses without discarding the stream when hidden', async () => {
  let intersect: (visible: boolean) => void = () => undefined;
  const disconnect = vi.fn();
  class Observer {
    constructor(callback: IntersectionObserverCallback) {
      intersect = (visible) => callback([{ isIntersecting: visible } as IntersectionObserverEntry], this as unknown as IntersectionObserver);
    }
    observe() { /* The test supplies visibility changes. */ }
    disconnect = disconnect;
  }
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
  vi.stubGlobal('IntersectionObserver', Observer);
  const play = vi.spyOn(HTMLMediaElement.prototype, 'play').mockResolvedValue(undefined);
  const pause = vi.spyOn(HTMLMediaElement.prototype, 'pause').mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, 'load').mockImplementation(() => undefined);
  vi.spyOn(HTMLMediaElement.prototype, 'canPlayType').mockReturnValue('maybe');
  const host = document.createElement('div');
  document.body.append(host);
  const root = createRoot(host);
  const url = 'https://example.test/artwork.m3u8';
  try {
    await act(async () => { root.render(<MotionArtwork motion={{ url, fallbackUrl: null }} />); });
    const video = host.querySelector('video')!;
    expect(video.hasAttribute('src')).toBe(false);
    expect(play).not.toHaveBeenCalled();

    await act(async () => { intersect(true); });
    await vi.dynamicImportSettled();
    expect(video.src).toBe(url);
    expect(play).toHaveBeenCalledTimes(1);
    pause.mockClear();

    await act(async () => { intersect(false); });
    expect(pause).toHaveBeenCalledTimes(1);
    expect(video.src).toBe(url);

    await act(async () => { intersect(true); });
    expect(play).toHaveBeenCalledTimes(2);

    vi.spyOn(document, 'hidden', 'get').mockReturnValue(true);
    pause.mockClear();
    await act(async () => { document.dispatchEvent(new Event('visibilitychange')); });
    expect(pause).toHaveBeenCalledTimes(1);
    expect(play).toHaveBeenCalledTimes(2);
  } finally {
    await act(async () => { root.unmount(); });
    host.remove();
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
  expect(disconnect).toHaveBeenCalledOnce();
});
