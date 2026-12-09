#!/bin/sh
# Points git at the versioned hooks directory.
cd "$(dirname "$0")/../.." && git config core.hooksPath tools/hooks && chmod +x tools/hooks/pre-commit
echo "Git hooks installed (core.hooksPath=tools/hooks)."
