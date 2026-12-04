#!/bin/sh
# Keep one published release after a successful manual upload.
set -eu
REPO=robin994/cloudstream-next
if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
    echo "Usage: sh scripts/keep-one-release.sh KEEP_TAG [--apply]" >&2
    exit 2
fi
KEEP=$1
MODE=${2:---dry-run}
case "$MODE" in --apply|--dry-run) ;; *) exit 2 ;; esac
case "$KEEP" in ''|-*|*[!a-zA-Z0-9._-]*) echo 'Invalid tag' >&2; exit 2 ;; esac
if [ "$(gh repo view "$REPO" --json nameWithOwner --jq .nameWithOwner)" != "$REPO" ]; then
    echo 'Repository verification failed' >&2; exit 1
fi
# Do not prune until the retained release is published and has an uploaded asset.
READY=$(gh release view "$KEEP" -R "$REPO" --json isDraft,assets --jq '(.isDraft == false) and ((.assets | length) > 0) and all(.assets[]; .state == "uploaded")')
[ "$READY" = true ] || { echo 'Retained release is not ready' >&2; exit 1; }
TAGS=$(gh api --paginate "repos/$REPO/releases?per_page=100" --jq '.[].tag_name')
printf '%s\n' "$TAGS" | grep -Fxq "$KEEP" || { echo 'Retained release not found' >&2; exit 1; }
printf '%s\n' "$TAGS" | while IFS= read -r tag; do
    [ -n "$tag" ] || continue
    [ "$tag" != "$KEEP" ] || continue
    case "$tag" in -*|*[!a-zA-Z0-9._-]*) echo 'Unexpected tag; aborting' >&2; exit 1 ;; esac
    if [ "$MODE" = --apply ]; then
        gh release delete "$tag" -R "$REPO" --yes
    else
        printf 'Would remove release %s\n' "$tag"
    fi
done
# Git tags and commits are deliberately preserved.
if [ "$MODE" = --apply ]; then
    REMAIN=$(gh api --paginate "repos/$REPO/releases?per_page=100" --jq '.[].tag_name')
    [ "$REMAIN" = "$KEEP" ] || { echo 'Unexpected remaining releases' >&2; exit 1; }
fi
printf 'Retained release: %s\n' "$KEEP"
