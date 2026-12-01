#!/usr/bin/env bash
# Tests for gradle.sh: bash .github/scripts/gradle-sh-test.sh
#
# Each case runs this directory's gradle.sh in a throwaway git repository with a stand-in Java
# (JAVA_HOME) that records the Gradle user home the wrapper would use (resolved the way the
# wrapper resolves it) and answers the dependency verification probe, so no Gradle runs and
# nothing is downloaded.
#
# GRADLE_SH_TEST_REAL=1 also runs the real wrapper on a copy of this repository's working tree,
# in a fresh Gradle home, then in the same home again: needs network and a JDK, and takes a few
# minutes.
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source_root="$(cd "$here/../.." && pwd)"
work="$(mktemp -d)"
trap 'chmod -R u+rwx "$work" 2> /dev/null; rm -rf "$work"' EXIT
passed=0
failed=0
ok() { passed=$((passed + 1)); echo "ok   $1"; }
ko() { failed=$((failed + 1)); echo "FAIL $1"; [ -z "${2:-}" ] || sed 's/^/     | /' <<< "$2" | tail -5; }
# Permission cases need a user that file modes restrict; root is not.
if [ "$(id -u)" = 0 ]; then as_root=true; else as_root=false; fi
skip() { echo "skip $1 (running as root, file modes do not apply)"; }
sha256() { if command -v sha256sum > /dev/null 2>&1; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }

# ---- the stand-in Java
mkdir -p "$work/jdk/bin"
cat > "$work/jdk/bin/java" <<'JAVA'
#!/usr/bin/env bash
option="" property="" init="" previous=""
for arg in ${JAVA_TOOL_OPTIONS:-} ${JDK_JAVA_OPTIONS:-} ${_JAVA_OPTIONS:-} "$@"; do
  case "$previous" in
    --gradle-user-home | -g) option="$arg" ;;
    --init-script) init="$arg" ;;
  esac
  case "$arg" in -Dgradle.user.home=*) property="${arg#-Dgradle.user.home=}" ;; esac
  previous="$arg"
done
if [ -n "$option" ]; then home="$option"
elif [ -n "$property" ]; then home="$property"
elif [ -n "${GRADLE_USER_HOME+set}" ]; then home="$GRADLE_USER_HOME"
else home="ACCOUNT-HOME/.gradle"
fi
echo "$home" >> "$FAKE_JAVA_LOG"
daemon="daemon allowed"
for arg in "$@"; do [ "$arg" != "--no-daemon" ] || daemon="no daemon"; done
echo "$daemon" >> "$FAKE_JAVA_LOG.flags"
if [ -s "$init" ]; then echo "VERIFICATION-PROBE-REFUSED"; exit 1; fi
exit 0
JAVA
chmod +x "$work/jdk/bin/java"

# ---- a stand-in distribution, its zip and its pin
mkdir -p "$work/dist/gradle-8.14.8/lib/plugins" "$work/dist/gradle-8.14.8/bin"
echo "core" > "$work/dist/gradle-8.14.8/lib/gradle-core.jar"
echo "plugin" > "$work/dist/gradle-8.14.8/lib/plugins/gradle-plugin.jar"
echo "start" > "$work/dist/gradle-8.14.8/bin/gradle"
(cd "$work/dist" && zip -qr -X "$work/gradle-8.14.8-all.zip" gradle-8.14.8)
dist_sha="$(sha256 "$work/gradle-8.14.8-all.zip" | cut -d' ' -f1)"
echo "not the distribution" > "$work/other.zip"
tree_sha="$(bash "$here/gradle-distribution.sh" hash "$work/dist/gradle-8.14.8")"

properties() {
  printf '%s\n' \
    "distributionBase=GRADLE_USER_HOME" \
    "distributionPath=wrapper/dists" \
    "distributionSha256Sum=$dist_sha" \
    'distributionUrl=https\://services.gradle.org/distributions/gradle-8.14.8-all.zip' \
    "$@" \
    "zipStoreBase=GRADLE_USER_HOME" \
    "zipStorePath=wrapper/dists"
}

# new_repo [extra properties lines...]: a repository holding this gradle.sh and a pin for the
# stand-in distribution, committed.
new_repo() {
  repo="$work/case-$((passed + failed))"
  rm -rf "$repo"
  mkdir -p "$repo/.github/scripts" "$repo/gradle/wrapper"
  cp "$here/gradle.sh" "$repo/.github/scripts/"
  cp "$here/gradle-distribution.sh" "$repo/.github/scripts/"
  cp "$source_root/gradle/verification-metadata.xml" "$repo/gradle/"
  echo "jar" > "$repo/gradle/wrapper/gradle-wrapper.jar"
  echo "start script" > "$repo/gradlew"
  echo "start script for Windows" > "$repo/gradlew.bat"
  properties "$@" > "$repo/gradle/wrapper/gradle-wrapper.properties"
  echo "version=1.0.0" > "$repo/gradle.properties"
  git -C "$repo" init -q
  write_pin
  git -C "$repo" add -A
  git -C "$repo" -c user.name=t -c user.email=t@example.com commit -qm init
}

# write_pin: the pin for the stand-in distribution and this repository's wrapper files.
write_pin() {
  local file
  {
    printf '%s  gradle-8.14.8-all\n' "$tree_sha"
    for file in gradle/wrapper/gradle-wrapper.jar gradlew gradlew.bat; do
      printf '%s  %s\n' "$(sha256 "$repo/$file" | cut -d' ' -f1)" "$file"
    done
  } > "$repo/gradle/wrapper/gradle-distribution.sha256"
}

commit_repo() { git -C "$repo" add -A && git -C "$repo" -c user.name=t -c user.email=t@example.com commit -q --allow-empty -m change; }

# run_gradle_sh: runs gradle.sh help in $repo with a clean environment plus the given
# VAR=value pairs; sets $out, $status and $homes (the homes the stand-in saw, one per run).
run_gradle_sh() {
  local log="$work/java.log"
  : > "$log"
  : > "$log.flags"
  out="$(cd "$repo" && env -i PATH="$PATH" JAVA_HOME="$work/jdk" FAKE_JAVA_LOG="$log" "$@" \
    bash .github/scripts/gradle.sh help 2>&1)"
  status=$?
  homes="$(sort -u "$log")"
  flags="$(sort -u "$log.flags")"
}

# unpacked <home> [zip]: the layout the wrapper leaves after unpacking (markers, no zip unless
# given).
unpacked() {
  local dir="$1/wrapper/dists/gradle-8.14.8-all/3cc0wa1vaaf2m4b1ck6bwnhm0"
  mkdir -p "$dir"
  (cd "$dir" && unzip -q "$work/gradle-8.14.8-all.zip")
  : > "$dir/gradle-8.14.8-all.zip.lck"
  : > "$dir/gradle-8.14.8-all.zip.ok"
  [ -z "${2:-}" ] || cp "$2" "$dir/gradle-8.14.8-all.zip"
  dist_dir="$dir"
}

expect_home() { # name, expected home
  if [ "$status" -eq 0 ] && [ "$homes" = "$2" ]; then ok "$1"; else ko "$1 (exit $status, Gradle user home '$homes', expected '$2')" "$out"; fi
}
expect_refused() { # name, message part
  if [ "$status" -ne 0 ] && [ -z "$homes" ] && grep -qF -- "$2" <<< "$out"; then ok "$1"; else ko "$1 (exit $status, Gradle ran: '${homes:-no}', expected a refusal naming '$2')" "$out"; fi
}

# ---- the Gradle user home gradle.sh checks is the one Gradle uses
new_repo
run_gradle_sh HOME="$work/home-a"
expect_home "HOME elsewhere, GRADLE_USER_HOME unset: Gradle uses HOME/.gradle" "$work/home-a/.gradle"

run_gradle_sh HOME="$work/home-a" GRADLE_USER_HOME="$work/home-b"
expect_home "GRADLE_USER_HOME set: Gradle uses it" "$work/home-b"

run_gradle_sh HOME="$work/home-a" GRADLE_USER_HOME=""
expect_home "GRADLE_USER_HOME empty: Gradle uses HOME/.gradle" "$work/home-a/.gradle"

run_gradle_sh HOME="$work/home-a" GRADLE_USER_HOME="relative-home"
expect_home "GRADLE_USER_HOME relative: Gradle uses it from the repository root" "$(git -C "$repo" rev-parse --show-toplevel)/relative-home"

run_gradle_sh HOME="$work/home-a" JAVA_TOOL_OPTIONS="-Dgradle.user.home=$work/home-c"
expect_home "JVM options in JAVA_TOOL_OPTIONS: Gradle uses the checked home" "$work/home-a/.gradle"

run_gradle_sh HOME="$work/home-a" JDK_JAVA_OPTIONS="-Dgradle.user.home=$work/home-c"
expect_home "JVM options in JDK_JAVA_OPTIONS: Gradle uses the checked home" "$work/home-a/.gradle"

run_gradle_sh
expect_refused "HOME and GRADLE_USER_HOME unset: refused" "GRADLE_USER_HOME"

mkdir -p "$work/home-m/link-target" "$work/home-m/.gradle" && ln -s "$work/home-m/link-target" "$work/home-m/link"
run_gradle_sh HOME="$work/home-m/link/.."
expect_refused "Gradle user home path from HOME that is not the folder Gradle opens: refused" "must not hold . or .. segments"
run_gradle_sh GRADLE_USER_HOME="$work/home-m/./.gradle"
expect_refused "Gradle user home path from GRADLE_USER_HOME that is not the folder Gradle opens: refused" "must not hold . or .. segments"

mkdir -p "$work/home-n/.gradle" && printf 'org.gra\\\ndle.jvmargs=-Xmx1g\n' > "$work/home-n/.gradle/gradle.properties"
run_gradle_sh HOME="$work/home-n"
expect_refused "Gradle user home gradle.properties with a backslash: refused" "holds Gradle settings"
printf 'org.gradle.caching=true\n' > "$work/home-n/.gradle/gradle.properties"
run_gradle_sh HOME="$work/home-n"
expect_refused "Gradle user home gradle.properties with a Gradle setting: refused" "holds Gradle settings"

mkdir -p "$work/home-p/.gradle/native/jansi/1.18" "$work/home-p/.gradle/native/0.2.7" && echo "library" > "$work/home-p/.gradle/native/0.2.7/libnative.so"
run_gradle_sh HOME="$work/home-p"
if [ "$status" -eq 0 ] && [ "$flags" = "no daemon" ] && [ "$(wc -l < "$work/java.log.flags" | tr -d ' ')" = 2 ]; then ok "both runs start a new Gradle process (no daemon reused)"; else ko "both runs start a new Gradle process (no daemon reused) (exit $status, '$flags')" "$out"; fi
if [ "$status" -eq 0 ] && [ ! -e "$work/home-p/.gradle/native" ]; then ok "native libraries from an earlier run: removed before Gradle runs"; else ko "native libraries from an earlier run: removed before Gradle runs" "$out"; fi

mkdir -p "$work/home-q/.gradle/native/mine"
run_gradle_sh HOME="$work/home-q"
expect_refused "native folder holding something Gradle does not create: refused, not removed" "which Gradle does not create"
[ -d "$work/home-q/.gradle/native/mine" ] && ok "native folder holding something else: left in place" || ko "native folder holding something else: left in place"

run_gradle_sh HOME="$work/home-a" JAVA_TOOL_OPTIONS="-Dorg.gradle.native.dir=$work/elsewhere"
expect_refused "native library folder set in JAVA_TOOL_OPTIONS: refused" "native libraries"
case_number=0
for value in "-Dorg.gradle.nati've'.dir=$work/elsewhere" '-java"agent":agent.jar' "-java\\agent:agent.jar"; do
  for variable in JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS; do
    run_gradle_sh HOME="$work/home-a" "$variable=$value"
    case_number=$((case_number + 1))
    expect_refused "JVM options in $variable compared as the JVM reads them (case $case_number): refused" "$variable sets dependency verification, an agent"
  done
done

if $as_root; then skip "native folder that cannot be removed"; else
  mkdir -p "$work/home-r/.gradle/native/0.2.7/x" && echo "library" > "$work/home-r/.gradle/native/0.2.7/x/lib.so"
  chmod 555 "$work/home-r/.gradle/native/0.2.7/x"
  run_gradle_sh HOME="$work/home-r"
  expect_refused "native folder that cannot be removed: refused" "could not be removed"
  chmod 755 "$work/home-r/.gradle/native/0.2.7/x"
fi

run_gradle_sh HOME="$work/hom$(printf '\303\251')"
expect_refused "Gradle user home with a non-ASCII name: refused" "printable ASCII"

if $as_root; then skip "pinned file that cannot be read"; else
  new_repo
  chmod 000 "$repo/gradlew"
  run_gradle_sh HOME="$work/home-f"
  expect_refused "pinned file that cannot be read: refused" "gradlew cannot be read"
  chmod 644 "$repo/gradlew"
fi

mkdir -p "$work/home-d/.gradle/init.d" && echo "// init" > "$work/home-d/.gradle/init.d/a.gradle"
run_gradle_sh HOME="$work/home-d"
expect_refused "init script in the HOME Gradle uses: refused" "init.d holds init scripts"

# ---- wrapper settings
new_repo "networkTimeout=10000" "validateDistributionUrl=true"
run_gradle_sh HOME="$work/home-e"
expect_home "settings written by the current wrapper task: accepted" "$work/home-e/.gradle"

for bad in "validateDistributionUrl=false" "networkTimeout=abc" "networkTimeout=1234567" "networkTimeout=" "unknownKey=1"; do
  new_repo "$bad"
  run_gradle_sh HOME="$work/home-e"
  expect_refused "settings with $bad: refused" "gradle-wrapper.properties must hold exactly the official distribution settings"
done

# ---- the distribution pin
new_repo
rm "$repo/gradle/wrapper/gradle-distribution.sha256" 2> /dev/null; commit_repo
run_gradle_sh HOME="$work/home-f"
expect_refused "pin missing: refused" "gradle-distribution.sha256"

new_repo
printf '%s  gradle-8.14.3-all\n' "$(printf 'a%.0s' {1..64})" > "$repo/gradle/wrapper/gradle-distribution.sha256"; commit_repo
run_gradle_sh HOME="$work/home-f"
expect_refused "pin for another distribution: refused" "gradle-distribution.sha256"

new_repo
echo "not a pin" > "$repo/gradle/wrapper/gradle-distribution.sha256"; commit_repo
run_gradle_sh HOME="$work/home-f"
expect_refused "malformed pin: refused" "gradle-distribution.sha256"

for file in gradle/wrapper/gradle-wrapper.jar gradlew gradlew.bat; do
  new_repo
  echo "changed" >> "$repo/$file"; commit_repo
  run_gradle_sh HOME="$work/home-f"
  expect_refused "$file that differs from the pin: refused" "$file does not match"
done

new_repo
head -1 "$repo/gradle/wrapper/gradle-distribution.sha256" > "$work/one-line.pin"
cp "$work/one-line.pin" "$repo/gradle/wrapper/gradle-distribution.sha256"; commit_repo
run_gradle_sh HOME="$work/home-f"
expect_refused "pin without the wrapper files: refused" "gradle-distribution.sha256"

# ---- a distribution already unpacked in the Gradle user home
new_repo
run_gradle_sh HOME="$work/home-g"
expect_home "fresh Gradle home: accepted" "$work/home-g/.gradle"

unpacked "$work/home-h/.gradle"
run_gradle_sh HOME="$work/home-h"
expect_home "reused home, zip removed by the wrapper, distribution unchanged: accepted" "$work/home-h/.gradle"
run_gradle_sh HOME="$work/home-h"
expect_home "reused home, second run: accepted" "$work/home-h/.gradle"

unpacked "$work/home-i/.gradle" "$work/gradle-8.14.8-all.zip"
run_gradle_sh HOME="$work/home-i"
expect_home "reused home with its zip, distribution unchanged: accepted" "$work/home-i/.gradle"

mkdir -p "$work/home-j/.gradle/wrapper/dists/gradle-8.14.8-all/abc"
: > "$work/home-j/.gradle/wrapper/dists/gradle-8.14.8-all/abc/gradle-8.14.8-all.zip.lck"
run_gradle_sh HOME="$work/home-j"
expect_home "interrupted download (lock file only): accepted, the wrapper downloads again" "$work/home-j/.gradle"

unpacked "$work/home-k/.gradle" "$work/other.zip"
run_gradle_sh HOME="$work/home-k"
expect_home "zip that differs next to an unchanged distribution: accepted, the wrapper does not use it" "$work/home-k/.gradle"

unpacked "$work/home-l/.gradle" "$work/gradle-8.14.8-all.zip"
rm "$dist_dir/gradle-8.14.8-all.zip.ok" "$dist_dir/gradle-8.14.8/lib/gradle-core.jar"
echo "partial" > "$dist_dir/gradle-8.14.8/lib/plugins/gradle-plugin.jar"
run_gradle_sh HOME="$work/home-l"
expect_home "interrupted unpack (no marker): accepted, the wrapper unpacks the zip again" "$work/home-l/.gradle"

tamper() { # name, command run in the unpacked distribution, expected message part [, zip]
  local home="$work/home-t$((passed + failed))/.gradle"
  unpacked "$home" "${4:-}"
  (cd "$dist_dir" && eval "$2")
  run_gradle_sh HOME="${home%/.gradle}"
  expect_refused "$1" "$3"
}
tamper "changed file: refused" "echo changed > gradle-8.14.8/lib/gradle-core.jar" "does not match"
tamper "added file: refused" "echo extra > gradle-8.14.8/lib/plugins/extra.jar" "does not match"
tamper "removed file: refused" "rm gradle-8.14.8/lib/plugins/gradle-plugin.jar" "does not match"
tamper "added directory: refused" "mkdir gradle-8.14.8/lib/extra" "does not match"
tamper "symbolic link in the distribution: refused" "ln -s /etc gradle-8.14.8/lib/link" "neither a file nor a directory"
tamper "second top-level directory: refused" "mkdir gradle-other" "unexpected"
tamper "unexpected top-level file: refused" "echo x > init.gradle" "unexpected"
tamper "distribution directory is a symbolic link: refused" "mv gradle-8.14.8 ../moved && ln -s ../moved gradle-8.14.8" "unexpected"
tamper "marker is a directory: refused" "rm gradle-8.14.8-all.zip.ok && mkdir gradle-8.14.8-all.zip.ok" "unexpected"
tamper "changed distribution with its zip: refused" "echo changed > gradle-8.14.8/bin/gradle" "does not match" "$work/gradle-8.14.8-all.zip"
tamper "zip as a directory: refused" "mkdir gradle-8.14.8-all.zip" "unexpected"
tamper "name with a newline in the distribution: refused" "touch gradle-8.14.8/lib/\$'a\nb'" "control character"
if $as_root; then
  skip "folder in the distribution that cannot be read"; skip "distribution folder that cannot be listed"
else
  tamper "folder in the distribution that cannot be read: refused" "chmod 000 gradle-8.14.8/lib/plugins" "cannot be read"

  unreadable_home="$work/home-o/.gradle"
  unpacked "$unreadable_home"
  chmod 111 "$unreadable_home/wrapper/dists/gradle-8.14.8-all"
  run_gradle_sh HOME="$work/home-o"
  expect_refused "distribution folder that cannot be listed: refused" "cannot be read"
  chmod 755 "$unreadable_home/wrapper/dists/gradle-8.14.8-all"
fi

# ---- the real wrapper (optional)
if [ "${GRADLE_SH_TEST_REAL:-}" = "1" ]; then
  real="$work/real"
  mkdir -p "$real"
  (cd "$source_root" && git ls-files -z --cached --others --exclude-standard | tar --null -T - -cf -) | tar -xf - -C "$real"
  git -C "$real" init -q && git -C "$real" add -A && git -C "$real" -c user.name=t -c user.email=t@example.com commit -qm copy
  real_run() { (cd "$real" && env -i PATH="$PATH" JAVA_HOME="${JAVA_HOME:-}" "$@" bash .github/scripts/gradle.sh --no-daemon help 2>&1); }
  real_dist() { find "$1/wrapper/dists" -mindepth 2 -maxdepth 2 -type d 2> /dev/null | head -1; }
  for round in 1 2; do
    if out="$(real_run HOME="$work/real-home")"; then ok "real wrapper, HOME elsewhere, run $round"; else ko "real wrapper, HOME elsewhere, run $round" "$out"; fi
  done
  d="$(real_dist "$work/real-home/.gradle")"
  if [ -n "$d" ] && [ -z "$(ls "$d"/*.zip 2> /dev/null)" ]; then ok "real wrapper unpacked into HOME/.gradle and removed the zip"; else ko "real wrapper unpacked into HOME/.gradle and removed the zip (dist: '$d')"; fi
  top="$(basename "$(ls -d "$d"/gradle-*/ 2> /dev/null | head -1)")"
  pin="$(head -1 "$real/gradle/wrapper/gradle-distribution.sha256" | cut -d' ' -f1)"
  if [ -n "$top" ] && [ "$(bash "$here/gradle-distribution.sh" hash "$d/$top")" = "$pin" ]; then ok "the distribution the wrapper unpacked matches the pin"; else ko "the distribution the wrapper unpacked matches the pin"; fi
  if out="$(real_run HOME="$work/real-home" JAVA_TOOL_OPTIONS="-Dgradle.user.home=$work/real-other")" && [ ! -e "$work/real-other" ]; then
    ok "real wrapper uses the checked home with JVM options set"
  else
    ko "real wrapper uses the checked home with JVM options set" "$out"
  fi
  jars=("$d/$top"/lib/*.jar)
  cp "$real/gradle/wrapper/gradle-distribution.sha256" "$work/committed.pin"
  if out="$(cd "$real" && bash .github/scripts/gradle-distribution.sh pin 2>&1)" && cmp -s "$work/committed.pin" "$real/gradle/wrapper/gradle-distribution.sha256"; then
    ok "pin: the committed wrapper files are the ones the release generates, pin unchanged"
  else
    ko "pin: the committed wrapper files are the ones the release generates, pin unchanged" "$out"
  fi
  printf '#!/usr/bin/env sh\n' > "$real/gradlew"
  if out="$(cd "$real" && bash .github/scripts/gradle-distribution.sh pin 2>&1)"; then ko "pin: a start script the release does not generate: refused" "$out"
  elif grep -q "gradlew is not the file" <<< "$out"; then ok "pin: a start script the release does not generate: refused"
  else ko "pin: a start script the release does not generate: refused" "$out"; fi
  (cd "$real" && git checkout -q -- gradlew gradle/wrapper/gradle-distribution.sha256)
  echo changed >> "${jars[0]}"
  if out="$(real_run HOME="$work/real-home")"; then ko "real wrapper, changed distribution: refused" "$out"; elif grep -q "does not match" <<< "$out"; then ok "real wrapper, changed distribution: refused"; else ko "real wrapper, changed distribution: refused" "$out"; fi
fi

echo "passed $passed, failed $failed"
[ "$failed" -eq 0 ]
