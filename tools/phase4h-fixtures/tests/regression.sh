#!/bin/sh
# Regression tests for the Phase 4H.28 hardening of the fixture generator:
#   H1 - no symlink component in the output path is followed (final,
#        direct ancestor, intermediate component, existing subdir through
#        a link, link to an outside location, regular file in place of a
#        directory component) while normal absolute/nested paths work.
#   M1 - option-like tokens are never consumed as option values
#        (--output/--only), missing values and unknown options are
#        rejected before the filesystem is touched.
#
# Everything runs inside a private mktemp sandbox that is removed on exit
# (set KEEP_WORK=1 to keep it). The jar is reused/built at
# ../build/fixtures.jar (override with JAR=...), exactly as run.sh does.
# No network, Gradle, or Android SDK is used.
set -u

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
TOOL_DIR=$(CDPATH= cd -- "$SCRIPT_DIR/.." && pwd)
JAR="${JAR:-$TOOL_DIR/build/fixtures.jar}"

need_build=0
if [ ! -f "$JAR" ]; then
    need_build=1
else
    for src in "$TOOL_DIR"/src/*.kt; do
        if [ "$src" -nt "$JAR" ]; then
            need_build=1
        fi
    done
fi
if [ "$need_build" = "1" ]; then
    mkdir -p "$(dirname -- "$JAR")"
    echo "building $JAR ..."
    kotlinc -J-Xmx512m -include-runtime -d "$JAR" "$TOOL_DIR"/src/*.kt || exit 2
fi

TMPBASE=${TMPDIR:-/tmp}
WORK=$(mktemp -d "$TMPBASE/lumi-phase4h-regression.XXXXXX") || exit 2
LOG="$WORK/run.log"
PASS=0
FAIL=0

cleanup() {
    if [ "${KEEP_WORK:-0}" != "1" ]; then
        case "$WORK" in
            "$TMPBASE"/lumi-phase4h-regression.*) rm -rf -- "$WORK" ;;
        esac
    else
        echo "sandbox kept at $WORK"
    fi
}
trap cleanup 0 1 2 15

gen() {
    java -Xmx128m -jar "$JAR" "$@"
}

gen_in() {
    _dir=$1
    shift
    (cd "$_dir" && gen "$@")
}

ok() {
    PASS=$((PASS + 1))
    echo "PASS $1"
}

bad() {
    FAIL=$((FAIL + 1))
    echo "FAIL $1"
    if [ -f "$LOG" ]; then
        sed 's/^/    | /' "$LOG" | head -20
    fi
}

expect_nonzero() {
    _label=$1
    shift
    "$@" >"$LOG" 2>&1
    _code=$?
    if [ "$_code" -ne 0 ]; then
        ok "$_label (exit $_code)"
    else
        bad "$_label (expected nonzero exit, got 0)"
    fi
}

expect_zero() {
    _label=$1
    shift
    "$@" >"$LOG" 2>&1
    _code=$?
    if [ "$_code" -eq 0 ]; then
        ok "$_label (exit 0)"
    else
        bad "$_label (expected exit 0, got $_code)"
    fi
}

assert_empty() {
    if [ -z "$(ls -A "$2" 2>/dev/null)" ]; then
        ok "$1"
    else
        bad "$1 (directory not empty: $2)"
    fi
}

assert_absent() {
    if [ ! -e "$2" ] && [ ! -L "$2" ]; then
        ok "$1"
    else
        bad "$1 (path exists: $2)"
    fi
}

assert_link_intact() {
    if [ -L "$2" ]; then
        ok "$1"
    else
        bad "$1 (symlink missing or replaced: $2)"
    fi
}

echo "sandbox: $WORK"
echo "jar:     $JAR"

# ---------------------------------------------------------------- H1 symlink

# 1. Output itself is a symlink.
mkdir -p "$WORK/s1-real"
ln -s "$WORK/s1-real" "$WORK/s1-out"
expect_nonzero "S1 final symlink rejected" gen --output "$WORK/s1-out" --only valid.zip
assert_link_intact "S1 symlink intact" "$WORK/s1-out"
assert_empty "S1 nothing written through link" "$WORK/s1-real"

# 2. Direct ancestor is a symlink (target directory does not exist yet).
mkdir -p "$WORK/s2-real"
ln -s "$WORK/s2-real" "$WORK/s2-link"
expect_nonzero "S2 direct ancestor symlink rejected" gen --output "$WORK/s2-link/newdir" --only valid.zip
assert_link_intact "S2 symlink intact" "$WORK/s2-link"
assert_empty "S2 real dir untouched" "$WORK/s2-real"

# 3. Intermediate component is a symlink.
mkdir -p "$WORK/s3-real/sub"
ln -s "$WORK/s3-real" "$WORK/s3-link"
expect_nonzero "S3 intermediate symlink rejected" gen --output "$WORK/s3-link/sub/newout" --only valid.zip
assert_absent "S3 nothing created through link" "$WORK/s3-real/sub/newout"
assert_empty "S3 existing subdir untouched" "$WORK/s3-real/sub"

# 4. Symlink to a directory that already has the target subdir (4H.27 repro).
mkdir -p "$WORK/s4-real/sub"
ln -s "$WORK/s4-real" "$WORK/s4-link"
expect_nonzero "S4 symlink with existing target subdir rejected" gen --output "$WORK/s4-link/sub" --only valid.zip
assert_link_intact "S4 symlink intact" "$WORK/s4-link"
assert_empty "S4 target subdir untouched" "$WORK/s4-real/sub"

# 5. Symlink pointing outside the intended target tree.
mkdir -p "$WORK/outside5/secret/sub"
ln -s "$WORK/outside5" "$WORK/link5"
expect_nonzero "S5 symlink to outside location rejected (existing subdir)" gen --output "$WORK/link5/secret/sub" --only valid.zip
expect_nonzero "S5 symlink to outside location rejected (new subdir)" gen --output "$WORK/link5/newoutside" --only valid.zip
assert_empty "S5 outside subdir untouched" "$WORK/outside5/secret/sub"
assert_absent "S5 nothing created outside" "$WORK/outside5/newoutside"

# 6. Normal nested path that does not exist yet (positive control).
expect_zero "S6 nested nonexistent path works" gen --output "$WORK/a/b/c" --only valid.zip
if [ -f "$WORK/a/b/c/valid.zip" ]; then ok "S6 fixture written"; else bad "S6 fixture missing"; fi

# 7. Absolute valid path (positive control).
expect_zero "S7 absolute path works" gen --output "$WORK/abs/deep/out" --only valid.zip
if [ -f "$WORK/abs/deep/out/valid.zip" ]; then ok "S7 fixture written"; else bad "S7 fixture missing"; fi

# 8. Regular file where a directory component is expected.
printf 'keep me\n' > "$WORK/filecomp"
expect_nonzero "S8 regular file as intermediate component rejected" gen --output "$WORK/filecomp/sub" --only valid.zip
expect_nonzero "S8 regular file as final component rejected" gen --output "$WORK/filecomp" --only valid.zip
if [ "$(cat "$WORK/filecomp")" = "keep me" ]; then ok "S8 user file unchanged"; else bad "S8 user file changed"; fi

# ------------------------------------------------------------------- M1 CLI

mkdir -p "$WORK/cli1" "$WORK/cli2" "$WORK/cli3" "$WORK/cli4"

expect_nonzero "C1 --output --force rejected" gen_in "$WORK/cli1" --output --force
assert_empty "C1 no filesystem change" "$WORK/cli1"

expect_nonzero "C2 --output --only rejected" gen_in "$WORK/cli2" --output --only valid.zip
assert_empty "C2 no filesystem change" "$WORK/cli2"

expect_nonzero "C3 --only --force rejected" gen --output "$WORK/cli3-out" --only --force
assert_absent "C3 output dir not created" "$WORK/cli3-out"
assert_empty "C3 cwd untouched" "$WORK/cli3"

expect_nonzero "C4 --output without value rejected" gen_in "$WORK/cli4" --output
assert_empty "C4 no filesystem change" "$WORK/cli4"

expect_nonzero "C5 --only without value rejected" gen --output "$WORK/cli5-out" --only
assert_absent "C5 output dir not created" "$WORK/cli5-out"

expect_nonzero "C6 unknown option rejected" gen --output "$WORK/cli6-out" --frobnicate
assert_absent "C6 output dir not created" "$WORK/cli6-out"

expect_nonzero "C6b --output=--force rejected" gen_in "$WORK/cli1" --output=--force
assert_empty "C6b no filesystem change" "$WORK/cli1"

expect_nonzero "C6c --output= (empty value) rejected" gen_in "$WORK/cli1" --output=
assert_empty "C6c no filesystem change" "$WORK/cli1"

# 7. Previously supported valid forms still work.
expect_zero "C7 space form --output/--only works" gen --output "$WORK/cli7-space" --only valid.zip
expect_zero "C7 equals form --output=/--only= works" gen --output="$WORK/cli7-eq" --only=valid.zip
if [ -f "$WORK/cli7-eq/valid.zip" ]; then ok "C7 equals-form fixture written"; else bad "C7 equals-form fixture missing"; fi
expect_zero "C7 valid --force rerun works" gen --output "$WORK/cli7-eq" --force --only valid.zip

# 8. Help still works.
expect_zero "C8 --help works" gen --help
if grep -q "Phase 4H deterministic" "$LOG"; then ok "C8 help text present"; else bad "C8 help text missing"; fi

echo "----------------------------------------"
echo "regression: $PASS passed, $FAIL failed"
if [ "$FAIL" -ne 0 ]; then
    exit 1
fi
echo "regression: ALL PASS"
