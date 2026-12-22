#!/bin/sh
# Extracts the v3 files listed in carried.txt, unchanged, into legacy/carried.
set -eu
cd "$(dirname "$0")/.."
rm -rf legacy/carried
mkdir -p legacy/carried
git archive e0a0fb9c -- $(cat legacy/carried.txt) | tar -x -C legacy/carried
