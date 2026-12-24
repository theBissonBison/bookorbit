# App Attestation

Upstream BookOrbit answers some routes only for a genuine copy of its official iOS and Android apps, verified with Apple App Attest or Android Key Attestation, and refuses every API key on them. **This version does not.** Those routes answer any signed-in session or API key, with the same permission and library checks as every other route.

**What this opens.** The notebook, reading activity, dashboard widgets, book journal, year in review, achievement celebrations, annotation colors, smart scope books, captioned text-to-speech, Watch downloads, text location, cover and shelf matching, photo scans, reading help, story edits, and story guides.

**The official apps keep working.** They can still register their attestation keys under `/api/v1/app-attest`, and the assertion headers they send are ignored.

**For contributors.** Routes keep upstream's `@RequireAppAttest()` decorator, which here only marks them. That way a route merged from upstream opens without another change. `pnpm run e2e:run -- mobile-app-routes` checks that a key gets the same answer as a session on each of them.

Upstream explains its reasons for attestation in its [own copy of this page](https://github.com/bookorbit/bookorbit/blob/main/docs/APP_ATTESTATION.md), which also invites anyone who wants these features elsewhere to fork the project.
