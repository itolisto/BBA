# ADR-0002: Frontend is Angular, not Next.js

- **Status:** Accepted
- **Date:** 2026-11-03
- **Deciders:** Mauricio Flores

## Context
`docs/architecture/arquitectura-tecnica.md` §2 specifies Next.js with a BFF layer. The product is a logged-in ERP with no SEO need, and the team already has Angular conventions, a design system and skills in residentialview-web.

## Options considered
1. Next.js App Router: matches the architecture doc, BFF keeps tokens server-side; adds a Node runtime to operate.
2. React + Vite SPA: simplest static hosting.
3. Angular: reuses residentialview-web patterns and skills.

## Decision
Angular.

## Consequences
- There is no BFF: the browser calls the Spring Boot API through the ALB/CloudFront. Token handling (storage, refresh rotation, CSRF stance) needs its own ADR before auth is designed.
- The architecture doc's presentation layer (§1, §2, §3) was revised in v1.1 (2026-11-03): Angular static files in S3 behind CloudFront, no frontend containers.
- The web design system is adapted from residentialview-web (prototype palette: navy, paper, gold).
