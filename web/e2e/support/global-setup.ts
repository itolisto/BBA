// Fails early, with the reason, when the stack the specs need is not there.
export default async function globalSetup(): Promise<void> {
  if (!process.env['BBA_DEMO_PASSWORD']) {
    throw new Error('Set BBA_DEMO_PASSWORD to the demo password written in db/seeds/README.md ("Demo users").');
  }
  try {
    const answer = await fetch('http://localhost:8080/api/v1/me');
    if (answer.status !== 401) throw new Error(`GET /api/v1/me answered ${answer.status}`);
  } catch (error) {
    throw new Error(
      `The API is not running on http://localhost:8080 (backend: ./gradlew :app:bootRun --args='--spring.profiles.active=dev'): ${String(error)}`
    );
  }
}
