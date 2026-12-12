import { describe, expect, it } from 'vitest';
import { exportTone, formatBytes, hasPending } from './backups-rules';

describe('exportTone', () => {
  it('tones each state', () => {
    expect(exportTone('PENDING')).toBe('warning');
    expect(exportTone('READY')).toBe('success');
    expect(exportTone('FAILED')).toBe('danger');
    expect(exportTone('EXPIRED')).toBe('neutral');
  });
});

describe('hasPending', () => {
  it('is true only while one export is being prepared', () => {
    expect(hasPending([{ status: 'READY' }, { status: 'PENDING' }])).toBe(true);
    expect(hasPending([{ status: 'READY' }, { status: 'FAILED' }])).toBe(false);
    expect(hasPending([])).toBe(false);
  });
});

describe('formatBytes', () => {
  it('reads bytes, kilobytes and megabytes', () => {
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(1536)).toBe('1.5 KB');
    expect(formatBytes(5 * 1024 * 1024)).toBe('5 MB');
  });
});
