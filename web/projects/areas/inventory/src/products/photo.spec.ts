import { linkExpired, photoTypeAllowed, thumbnailSize } from './photo';

describe('thumbnailSize', () => {
  it('fits the longest side to 240 and keeps the proportions', () => {
    expect(thumbnailSize(4000, 3000)).toEqual({ width: 240, height: 180 });
    expect(thumbnailSize(1080, 1920)).toEqual({ width: 135, height: 240 });
  });

  it('never enlarges a small picture and never answers zero', () => {
    expect(thumbnailSize(100, 50)).toEqual({ width: 100, height: 50 });
    expect(thumbnailSize(10000, 1)).toEqual({ width: 240, height: 1 });
  });
});

describe('photoTypeAllowed', () => {
  it('takes JPEG, PNG and WebP only', () => {
    expect(['image/jpeg', 'image/png', 'image/webp'].map(photoTypeAllowed)).toEqual([true, true, true]);
    expect(['image/gif', 'image/svg+xml', 'text/html', ''].map(photoTypeAllowed)).toEqual([false, false, false, false]);
  });
});

describe('linkExpired', () => {
  it('counts a link with less than 30 seconds left as expired', () => {
    const now = Date.parse('2026-12-04T16:00:00Z');
    expect(linkExpired('2026-12-04T16:00:29Z', now)).toBe(true);
    expect(linkExpired('2026-12-04T16:00:31Z', now)).toBe(false);
  });
});
