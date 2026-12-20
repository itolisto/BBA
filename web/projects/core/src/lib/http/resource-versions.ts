import { HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { VERSIONED_BY } from '@bba/api';
import { tap } from 'rxjs';

const MAX_DEPTH = 4;

/**
 * The version of every resource the app has seen, by id (backend/API_CONVENTIONS.md, `If-Match`): read from the
 * `version` of any object with an `id` in a response body, a list item or a single resource alike. The highest one seen
 * wins, since versions only grow. Kept in memory and dropped when the session starts or ends.
 */
@Injectable({ providedIn: 'root' })
export class ResourceVersions {
  private readonly versions = new Map<string, number>();

  get(id: string): number | undefined {
    return this.versions.get(id);
  }

  learn(body: unknown, depth = 0): void {
    if (body === null || typeof body !== 'object' || depth > MAX_DEPTH) return;
    if (Array.isArray(body)) {
      for (const item of body) this.learn(item, depth + 1);
      return;
    }
    const object = body as Record<string, unknown>;
    if (typeof object['id'] === 'string' && Number.isInteger(object['version'])) {
      const version = object['version'] as number;
      if (version > (this.versions.get(object['id']) ?? -1)) this.versions.set(object['id'], version);
    }
    for (const value of Object.values(object)) this.learn(value, depth + 1);
  }

  clear(): void {
    this.versions.clear();
  }
}

/**
 * Sends `If-Match` on the requests the generated client tags with a resource id (an operation that declares the header):
 * the version this app last saw for that resource, quoted. A header the caller set itself is left alone, except an empty one: it
 * means "no version" (the first save of a resource that is created by the same `PUT` that replaces it, UC-PRL-036, whose id is the
 * file's, not the draft's) and is removed, so the version of the parent that the app did see is not sent in its place. With no
 * version known nothing is sent, and the API answers `428 VERSION_REQUIRED`.
 *
 * Known edge: it is the newest version the app has seen, not necessarily the one on the user's screen. If another view
 * fetched the same resource after a screen opened it, a save from the stale screen carries the newer version and passes
 * the check. A screen that holds a draft over a long time passes its version explicitly, which wins.
 */
export const resourceVersionInterceptor: HttpInterceptorFn = (request, next) => {
  const versions = inject(ResourceVersions);
  const id = request.context.get(VERSIONED_BY);
  let outgoing = request;
  if (id && request.headers.get('If-Match') === '') {
    outgoing = request.clone({ headers: request.headers.delete('If-Match') });
  } else if (id && !request.headers.has('If-Match')) {
    const version = versions.get(id);
    if (version !== undefined) outgoing = request.clone({ setHeaders: { 'If-Match': `"${version}"` } });
  }
  return next(outgoing).pipe(
    tap((event) => {
      if (event instanceof HttpResponse) versions.learn(event.body);
    })
  );
};
