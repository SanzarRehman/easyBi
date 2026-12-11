import { Pipe, PipeTransform } from '@angular/core';
import { formatAgo, formatBytes, formatCount, formatDateTime, formatDuration } from './format';

@Pipe({ name: 'ebCount' })
export class CountPipe implements PipeTransform {
  transform(value: number | null | undefined, style: 'full' | 'compact' = 'full'): string {
    return formatCount(value, style);
  }
}

@Pipe({ name: 'ebBytes' })
export class BytesPipe implements PipeTransform {
  transform(value: number | null | undefined): string {
    return formatBytes(value);
  }
}

/** Relative time. Impure-free: re-evaluates when the input changes, which is enough for screens that reload. */
@Pipe({ name: 'ebAgo' })
export class AgoPipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    return formatAgo(value);
  }
}

@Pipe({ name: 'ebDateTime' })
export class DateTimePipe implements PipeTransform {
  transform(value: string | null | undefined): string {
    return formatDateTime(value);
  }
}

@Pipe({ name: 'ebDuration' })
export class DurationPipe implements PipeTransform {
  transform(start: string | null | undefined, end: string | null | undefined): string {
    return formatDuration(start, end);
  }
}
