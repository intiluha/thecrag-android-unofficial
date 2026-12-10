# theCrag task runner. Run `just` (no args) to list recipes.
# Run everything from inside `nix-shell` (see README): it provides JDK 17, Gradle, the Android SDK, adb, gh and just itself.

# App name: keystore alias and the last segment of the applicationId
app := "thecrag"
# applicationId of the release build; the debug build adds a suffix so both install side by side
pkg := "xyz.intiluha." + app
debug_pkg := pkg + ".dev"
activity := pkg + ".ui.MainActivity"
debug_apk := "app/build/outputs/apk/debug/app-debug.apk"
release_apk := "app/build/outputs/apk/release/app-release.apk"
# Git remote of the forge, where tags are made; its push mirror feeds GitHub
forge := "hades"

# Show available recipes
default:
    @just --list --unsorted

# Fail early with a hint when a toolchain recipe is run outside nix-shell
[private]
nix-check:
    @test -n "${IN_NIX_SHELL:-}" || { echo "Run this inside nix-shell (see README)" >&2; exit 1; }

# Resolve Gradle scripts and dependencies (CLI analog of Studio's "Sync Project")
sync: nix-check
    gradle help

# Force re-download of all dependencies (use after major version bumps)
sync-fresh: nix-check
    gradle --refresh-dependencies help

# Run JVM unit tests (no device required)
test: nix-check
    gradle :app:testDebugUnitTest

# Run Android Lint
lint: nix-check
    gradle :app:lintDebug

# Run lint + unit tests
check: lint test

# Re-render the README screenshots in docs/screenshots from the real screens (no device; see ScreenshotTest)
screenshots: nix-check
    gradle :app:testDebugUnitTest -Pscreenshots --tests '*ScreenshotTest'

# Build the debug APK ("theCrag Dev", installs beside the release build)
build: nix-check
    gradle :app:assembleDebug

# Build + install the debug APK on the USB-connected device
install: build
    adb install -r {{debug_apk}}

# Install, then launch the debug app
run: install
    adb shell am start -n {{debug_pkg}}/{{activity}}

# One-time: generate ./release.p12 with keytool; it prompts for a password, which `just release` will ask for again
keystore: nix-check
    test ! -e release.p12 || { echo "release.p12 already exists; refusing to overwrite the signing key" >&2; exit 1; }
    keytool -genkeypair -storetype PKCS12 -keystore release.p12 -alias {{app}} -keyalg RSA -keysize 4096 -validity 10000 -dname "CN={{app}}"

# Build the signed release APK. Keystore at ./release.p12 (committed); prompts for its password unless KEYSTORE_PASSWORD is set.
release tag="": nix-check
    #!/usr/bin/env bash
    set -euo pipefail
    if [ -z "${KEYSTORE_PASSWORD:-}" ]; then
        read -rsp "release.p12 password: " KEYSTORE_PASSWORD; echo
        export KEYSTORE_PASSWORD
    fi
    gradle :app:assembleRelease -PappVersion="{{tag}}"
    echo "APK at {{release_apk}}"

# Build + install the release APK on the USB-connected device
release-install: release
    adb install -r {{release_apk}}

# A release tag may exist already (a publish that failed halfway), but only at HEAD
[private]
tag-free tag:
    #!/usr/bin/env bash
    set -euo pipefail
    at=$(git rev-parse -q --verify "refs/tags/{{tag}}^{commit}") || exit 0
    test "$at" = "$(git rev-parse HEAD)" || { echo "Tag {{tag}} exists at $at, which is not HEAD" >&2; exit 1; }

# Build the release APK, tag HEAD, and publish a GitHub Release at that tag (needs `gh auth login`).
# The tag goes to the forge, whose mirror carries it to GitHub: a tag made on GitHub alone is
# deleted by the mirror's next sync, and the release page hides a release without its tag.
publish tag: (tag-free tag) (release tag)
    #!/usr/bin/env bash
    set -euo pipefail
    head=$(git rev-parse HEAD)
    git rev-parse -q --verify "refs/tags/{{tag}}" >/dev/null || git tag "{{tag}}"
    git push {{forge}} "refs/tags/{{tag}}"
    echo "Waiting for the mirror to bring {{tag}} to GitHub…"
    for _ in $(seq 60); do
        at=$(gh api "repos/{owner}/{repo}/git/ref/tags/{{tag}}" --jq .object.sha 2>/dev/null) && break
        at=""; sleep 5
    done
    test -n "$at" || { echo "{{tag}} has not reached GitHub: sync the mirror on the forge, then run this again" >&2; exit 1; }
    test "$at" = "$head" || { echo "GitHub has {{tag}} at $at, not at HEAD ($head)" >&2; exit 1; }
    gh release create "{{tag}}" {{release_apk}} --title "{{tag}}" --generate-notes --verify-tag

# Delete build outputs and Gradle/Kotlin caches (everything the build regenerates)
clean:
    rm -rf .gradle .kotlin build app/build
