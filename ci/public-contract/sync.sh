#!/usr/bin/env bash
# Run from a workspace with clean "source" and "docs" checkouts. Only docs can be written.
set -euo pipefail
export GIT_TERMINAL_PROMPT=0
src=outputs/Gee-Operating-Contract.md
dst=contract/Gee-Operating-Contract.md
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

# Use committed blobs only. A missing file, symlink or submodule must never be followed.
read_main() {
  git -C "$1" fetch -q --no-tags --depth=1 origin refs/heads/main || return 1
  git -C "$1" rev-parse --verify FETCH_HEAD
}
regular_blob() {
  local row
  row=$(git -C "$1" ls-tree "$2" -- "$3")
  [[ $row == '100644 blob '* ]] || { echo "Expected a regular file at $3" >&2; return 1; }
  git -C "$1" rev-parse --verify "$2:$3"
}

# A queued run or a replay must use the latest main, never revert a newer push.
for attempt in 1 2 3; do
  source_rev=$(read_main source)
  original=$(regular_blob source "$source_rev" "$src")
  git -C source cat-file blob "$original" > "$tmp/contract"
  version=$(sed -n '3p' "$tmp/contract")
  if [[ $(head -n 1 "$tmp/contract") != '# Gee operating contract' ||
        ! $version =~ ^v\ [0-9]+([.][0-9]+)+$ ||
        $(tail -n 1 "$tmp/contract") != "**End of Gee operating contract · $version**" ]]; then
    echo 'Check the contract title, version and closing line. No publication.' >&2
    exit 1
  fi

  parent=$(read_main docs)
  current=$(regular_blob docs "$parent" "$dst")
  if [[ $original == "$current" ]]; then
    echo "Verified $version at docs $parent. Identical Git blob $original."
    exit 0
  fi

  # Build the exact next tree in a throwaway index. Do not stage working files,
  # apply checkout filters, or run code from the documentation repository.
  export GIT_INDEX_FILE="$tmp/index"
  git -C docs read-tree "$parent"
  copied=$(git -C docs hash-object -w --stdin < "$tmp/contract")
  [[ $copied == "$original" ]]
  git -C docs update-index --cacheinfo "100644,$copied,$dst"
  tree=$(git -C docs write-tree)
  [[ $(git -C docs diff-tree --no-renames --name-only -r "$parent" "$tree") == "$dst" ]]
  commit=$(git -C docs -c user.name='github-actions[bot]' \
    -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit-tree "$tree" -p "$parent" -m "Sync Gee operating contract $version" \
    -m "Source: https://github.com/Project-Gee-MH-Advocacy/GeeBackendService/commit/$source_rev")

  # A normal fast-forward push leaves concurrent edits intact. Retry a competing
  # commit or a newer source on fresh heads, and verify both remote blobs.
  latest=$(read_main source)
  [[ $(regular_blob source "$latest" "$src") == "$original" ]] || continue
  if git -C docs push origin "$commit:refs/heads/main"; then
    published=$(read_main docs)
    latest=$(read_main source)
    if [[ $(regular_blob docs "$published" "$dst") == "$original" &&
          $(regular_blob source "$latest" "$src") == "$original" ]]; then
      echo "Published $version at docs $published. Verified identical Git blob $original."
      exit 0
    fi
  fi
done
echo 'Could not verify a matching contract after three attempts.' >&2
exit 1
