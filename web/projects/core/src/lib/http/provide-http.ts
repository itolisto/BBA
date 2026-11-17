import { EnvironmentProviders } from '@angular/core';
import { provideHttpClient, withInterceptors, withXsrfConfiguration } from '@angular/common/http';
import { sessionRenewalInterceptor } from '../session/session-renewal';
import { resourceVersionInterceptor } from './resource-versions';

/**
 * HttpClient as the API expects it (ADR-0006): Angular's XSRF support copies the `XSRF-TOKEN` cookie into `X-XSRF-TOKEN` on every
 * non-GET request to the same origin, a guarded write carries `If-Match` from the version last seen, and a 401 tries one shared
 * renewal. The version interceptor is first, so a request repeated after a renewal keeps its header. Calls use relative URLs, so in development they go
 * through the dev-server proxy and keep the app's `Origin`.
 */
export function provideApiHttp(): EnvironmentProviders {
  return provideHttpClient(
    withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' }),
    withInterceptors([resourceVersionInterceptor, sessionRenewalInterceptor])
  );
}
