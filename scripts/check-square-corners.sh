#!/usr/bin/env bash
# House rule: nothing bordered in this app is rounded. Every frame is a hard-edged rule.
# Fails if any rounded shape or hand-drawn rounded rect appears in the UI sources.
set -euo pipefail
cd "$(dirname "$0")/.."
hits=$(grep -rn 'RoundedCornerShape\|drawRoundRect\|CornerRadius(' tool/src/main/kotlin --include='*.kt' || true)
if [ -n "$hits" ]; then
  echo "check-square-corners: rounded corner found (house rule: square only)"
  echo "$hits"
  exit 1
fi
echo "check-square-corners: ok"
