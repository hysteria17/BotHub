#!/usr/bin/env bash
set -euo pipefail

if ! command -v gitleaks >/dev/null; then
  echo "gitleaks not installed (brew install gitleaks)"; exit 2
fi

# scan of staged-changes
gitleaks git --staged --redact --no-banner -v