# ADR-0003: Backend is Kotlin on Spring Boot

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
The architecture doc says Spring Boot (Java). ResidentialView's backend is Kotlin with templates, skills and agents that can be ported.

## Decision
Kotlin on Spring Boot, Gradle multi-module with convention plugins, mirroring residentialview-backend.

## Consequences
- ResidentialView's `add-entity`, `add-endpoint`, `write-tests` and `troubleshoot-schema` skills can be ported with small edits.
- The architecture doc's "Java, JVM" wording was revised to Kotlin in v1.1 (2026-11-03).
