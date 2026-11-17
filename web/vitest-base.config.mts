import { defineConfig } from 'vitest/config';

// The base Vitest config of every `ng test` target (angular.json, `runnerConfig`).
//
// Node 25 and later define a global `localStorage` of their own, which is `undefined` unless node starts with
// --localstorage-file. It shadows the one jsdom gives the specs. The test workers start without Node's web
// storage, so the specs see jsdom's (same fix as residentialview-web).
export default defineConfig({
  test: {
    execArgv: ['--no-webstorage']
  }
});
