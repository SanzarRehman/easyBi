import { formatAgo, formatBytes, formatCount, formatDateTime, formatDuration } from './format';
import { AgoPipe, BytesPipe, CountPipe, DateTimePipe, DurationPipe } from './format.pipes';

describe('format', () => {
  it('counts', () => {
    expect(formatCount(4264)).toBe('4,264');
    expect(formatCount(50831, 'compact')).toBe('50.8K');
    expect(formatCount(null)).toBe('—');
    expect(formatCount(Number.NaN)).toBe('—');
  });

  it('bytes', () => {
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(180224)).toBe('176 KB');
    expect(formatBytes(5 * 1024 * 1024)).toBe('5.0 MB');
    expect(formatBytes(null)).toBe('—');
    expect(formatBytes(-1)).toBe('—');
  });

  it('relative time', () => {
    const now = new Date('2026-12-10T12:00:00Z');
    expect(formatAgo('2026-12-10T11:59:50Z', now)).toBe('just now');
    expect(formatAgo('2026-12-10T11:55:00Z', now)).toBe('5 min ago');
    expect(formatAgo('2026-12-10T09:00:00Z', now)).toBe('3 h ago');
    expect(formatAgo('2026-12-09T12:00:00Z', now)).toBe('1 day ago');
    expect(formatAgo('2026-12-07T12:00:00Z', now)).toBe('3 days ago');
    expect(formatAgo('2026-10-01T12:00:00Z', now)).toContain('2026');
    expect(formatAgo(null)).toBe('—');
    expect(formatAgo('garbage')).toBe('—');
  });

  it('date time and duration', () => {
    expect(formatDateTime('2026-12-10T12:00:00Z')).toContain('2026');
    expect(formatDateTime(null)).toBe('—');
    expect(formatDateTime('nope')).toBe('—');
    expect(formatDuration('2026-12-10T12:00:00.000Z', '2026-12-10T12:00:00.250Z')).toBe('250 ms');
    expect(formatDuration('2026-12-10T12:00:00Z', '2026-12-10T12:00:03.800Z')).toBe('3.8 s');
    expect(formatDuration('2026-12-10T12:00:00Z', '2026-12-10T12:02:05Z')).toBe('2 min 5 s');
    expect(formatDuration(null, null)).toBe('—');
    expect(formatDuration('2026-12-10T12:00:05Z', '2026-12-10T12:00:00Z')).toBe('—');
  });

  it('pipes delegate to the helpers', () => {
    expect(new CountPipe().transform(1000)).toBe('1,000');
    expect(new BytesPipe().transform(2048)).toBe('2.0 KB');
    expect(new AgoPipe().transform(null)).toBe('—');
    expect(new DateTimePipe().transform(null)).toBe('—');
    expect(new DurationPipe().transform(null, null)).toBe('—');
  });
});
