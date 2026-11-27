---
name: pre-commit-review
description: Review staged git changes before commit for secrets, credentials, debug code and other unwanted content. Use when the user asks to commit, prepare a commit, or check changes before commit. Do not use for reviewing code quality of already-merged code.
---

# Pre-commit review

## Steps
1. Run `git diff --cached --stat`. If nothing is staged, tell the user and stop.
2. Run `scripts/scan_staged.sh`. It runs gitleaks on staged changes and prints findings.
3. Review `git diff --cached` manually for what scanners miss:
   - debug code (console.log, print, debugger, breakpoint())
   - hardcoded URLs/IPs/tokens, internal hostnames
   - committed files: .env, *.pem, *.key, dumps, large binaries
   - commented-out code, TODOs without ticket
4. Report findings as a table: severity (blocker/warning), file:line, issue, suggested fix.

## Rules
- Never print full secret values; mask them (first 4 chars + ****).
- If any blocker is found, do NOT run `git commit`; ask the user what to do.
- If a secret was found, remind the user that removing it from the diff is not
  enough: it must be rotated, and may need cleanup from git history.
- Do not modify files unless the user asks.