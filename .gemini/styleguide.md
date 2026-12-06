# Review guide

How the service works is described in `README.md`. This guide only sets review priorities.

## Priorities

1. Security: API keys, tokens and the admin secret must never reach logs, exception messages or responses.
2. Request parameters used in SVG markup or upstream calls are validated or escaped.
3. Responses keep the right `Cache-Control` headers.
4. A fixed bug comes with a regression test that fails without the fix.

## Sensitive areas

- `src/main/**`: public HTTP service that returns SVG cards. Flag unescaped user input in SVG, unbounded upstream calls and missing error handling for upstream rate limits.
- `src/test/resources/snapshots/**` and `src/test/resources/visual/**`: approved visual snapshots, changed only with an explicit visual approval.
- `**/*.md`: public text describes the subject and the outcome, with no internal process history, planning codes, personal data or local machine paths.

## Comments

Report defects with a concrete failure scenario (input, state, wrong result). Skip formatting preferences already enforced by CI.
