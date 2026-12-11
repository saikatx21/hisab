# Worker Session Expiry Debug Report — 2026-12-12

- **Symptom:** Android restored the saved account token, but company data reads failed after the app had been unused for a long period. The user had to sign in again.
- **Root cause:** `worker/src/userauth.js` created sessions with a fixed 12-hour expiry. `resolveSession` correctly rejected expired tokens. Android's encrypted session restoration does not refresh tokens, and no Worker refresh endpoint exists.
- **Fix:** New sessions now expire after 30 days. Expiry, revocation, disabled-user, role, and tenant checks remain active. No migration or API response-shape change was made.
- **Regression test:** `worker/test/auth-session-http.test.js` checks a new session's lifetime, resolution at day 20, and rejection at day 31.
- **Evidence:** Focused auth HTTP suite passes 24/24; `npm run test:unit` passes 765/765; `node --check worker/src/userauth.js` and scoped `git diff --check` pass.
- **Deployment:** commit `a686b5d` was pushed to `feat/p6-secure-onboarding`; Wrangler dry-run passed; production `pos-api` deployed as version `06e05f39-f2df-42b0-bcbe-df9c706d7c00`. Anonymous `/auth/me` returned the expected 401 after deployment.
- **Status:** DONE — implementation, regression tests, push, and production deployment are complete. Existing tokens keep their stored 12-hour expiry; sign in once after deployment to mint a session that expires 30 days from sign-in (fixed lifetime, not sliding). No APK update is needed.
