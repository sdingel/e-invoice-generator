#!/usr/bin/env bash
# Version checks and release notes for .github/workflows/build.yml. See "Releasing" in README.md and
# "Releases" in docs/architecture.md.
#
#   release.sh version   Checks the version and writes the version to build (version=...) to $GITHUB_OUTPUT.
#                        Every build: the revision in pom.xml is X.Y.Z-SNAPSHOT, and X.Y.Z is greater than
#                        the newest release tag. A tag build (GITHUB_REF_TYPE=tag) also: the tag is vX.Y.Z,
#                        the tagged commit is on main, and X.Y.Z is the revision without -SNAPSHOT.
#   release.sh notes     Prints the release notes: the section "Unreleased" of CHANGELOG.md, plus the line
#                        "Updated libraries" if a Dependabot pull request was merged since the previous
#                        release tag. Fails if the section is empty.
#
# Needs the complete history with all tags and origin/main (actions/checkout with fetch-depth: 0).
set -euo pipefail

RELEASE_TAG='^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$'

fail() {
    echo "::error::$*" >&2
    exit 1
}

# The tag of this build, if it is a tag build
current_tag() {
    if [[ "${GITHUB_REF_TYPE:-}" == tag ]]; then
        echo "$GITHUB_REF_NAME"
    fi
}

# The newest release tag vX.Y.Z other than the tag of this build, empty if there is none
previous_release_tag() {
    git tag --list 'v*' | grep -E "$RELEASE_TAG" | grep -vxF "$(current_tag)" | sort -V | tail -n 1 || true
}

version() {
    local revision base newest version
    revision=$(sed -n 's:^ *<revision>\(.*\)</revision>.*:\1:p' pom.xml)
    [[ "$revision" =~ ^([0-9]+\.[0-9]+\.[0-9]+)-SNAPSHOT$ ]] \
        || fail "The revision in pom.xml must be X.Y.Z-SNAPSHOT, but is '$revision'"
    base=${BASH_REMATCH[1]}

    version=$revision
    if [[ "${GITHUB_REF_TYPE:-}" == tag ]]; then
        local tag=$GITHUB_REF_NAME
        [[ "$tag" =~ $RELEASE_TAG ]] || fail "A release tag must be named vX.Y.Z, but is '$tag'"
        git merge-base --is-ancestor "$GITHUB_SHA" origin/main \
            || fail "The tagged commit $GITHUB_SHA is not on main"
        [[ "$tag" == "v$base" ]] || fail "The tag $tag does not match version $revision in pom.xml"
        version=$base
    fi

    newest=$(previous_release_tag)
    if [[ -n "$newest" ]]; then
        local greatest
        greatest=$(printf '%s\n' "${newest#v}" "$base" | sort -V | tail -n 1)
        if [[ "$base" == "${newest#v}" || "$greatest" != "$base" ]]; then
            fail "Version $revision in pom.xml must be greater than the newest release $newest: raise it to the next" \
                "SNAPSHOT (see \"Releasing\" in README.md)"
        fi
    fi

    echo "Version: $version"
    echo "version=$version" >> "${GITHUB_OUTPUT:-/dev/null}"
}

notes() {
    local unreleased previous
    # The lines between "## Unreleased" and the next heading of the same level, without leading empty lines
    # (the command substitution removes the trailing ones)
    unreleased=$(awk '/^## / { if (found) exit; found = /^## Unreleased[[:space:]]*$/; next } found' CHANGELOG.md \
        | sed '/./,$!d')
    [[ -n "${unreleased//[[:space:]]/}" ]] \
        || fail "The section \"Unreleased\" of CHANGELOG.md is empty: describe the changes of this release"
    printf '%s\n' "$unreleased"

    previous=$(previous_release_tag)
    if [[ -n "$previous" ]] && git log --merges --format=%s "$previous..${GITHUB_SHA:-HEAD}" \
        | grep -qE '^Merge pull request #[0-9]+ from [^/ ]+/dependabot/'; then
        printf '\n- Updated libraries\n'
    fi
}

case "${1:-}" in
    version) version ;;
    notes) notes ;;
    *) fail "Usage: $0 version|notes" ;;
esac
