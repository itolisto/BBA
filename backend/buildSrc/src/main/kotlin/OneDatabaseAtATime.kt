import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * Held by every test task of a run with volume tests, one task at a time (`maxParallelUsages = 1`, test-conventions). Every
 * module's tests share one database container, and a volume test loads a million rows and times its queries: two of them at
 * once measured each other's load (the register's account filter: 15 ms alone, 74 to 98 ms beside the reports', 2026-11-20).
 */
abstract class OneDatabaseAtATime : BuildService<BuildServiceParameters.None>
