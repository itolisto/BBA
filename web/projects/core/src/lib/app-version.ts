import { InjectionToken } from '@angular/core';

/**
 * The release number the app shows on the sign-in card and at the foot of the side menu ("Versión 0.200.0"). The shell provides it
 * from `web/package.json`, the one place it is written: bump it there by hand at each release.
 */
export const APP_VERSION = new InjectionToken<string>('APP_VERSION');
