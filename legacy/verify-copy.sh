#!/bin/sh
# Compares legacy/v3 with the v3 commit it was copied from. Prints nothing but the summary when they are equal.
set -eu
cd "$(dirname "$0")/.."
commit=e0a0fb9c
status=0
for module in codec-java core-java core engine server; do
  want=$(git ls-tree -r "$commit" -- "$module/src/test" "$module/src/testFixtures" | awk '{print $3, $4}' | sort)
  have=$(find "legacy/v3/$module" -type f | sort | while read -r file; do echo "$(git hash-object --no-filters "$file") ${file#legacy/v3/}"; done | sort)
  if [ "$want" = "$have" ]; then
    echo "$module: $(echo "$want" | wc -l | tr -d ' ') files, no difference"
  else
    echo "$module: differs"; status=1
  fi
done
while read -r file; do
  [ "$(git rev-parse "$commit:$file")" = "$(git hash-object --no-filters "legacy/carried/$file")" ] || { echo "carried $file: differs"; status=1; }
done < legacy/carried.txt
echo "carried: $(wc -l < legacy/carried.txt | tr -d ' ') files checked"
exit $status
