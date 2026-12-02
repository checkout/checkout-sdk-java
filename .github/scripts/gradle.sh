#!/usr/bin/env bash
# The only way CI runs Gradle: bash .github/scripts/gradle.sh <task or allowed option>...
#
# 1. Arguments: task names and a short list of options. Build scans are never published
#    (--no-scan on every run).
# 2. Early warning (static): gradle/verification-metadata.xml verifies metadata and trusts no
#    artifact or key without a checksum, the wrapper settings are exactly the official download
#    into the Gradle user home with its sha256 and at least the minimum Gradle version, the
#    wrapper jar, the start scripts and a distribution the wrapper would run from the Gradle user
#    home match gradle/wrapper/gradle-distribution.sha256, gradle.properties holds project values
#    only, and no Gradle user home init script, properties file, environment variable or build
#    script changes dependency verification.
#    The Gradle user home checked is the one Gradle uses (GRADLE_USER_HOME, else $HOME/.gradle).
# 3. Probe run: Gradle starts from the wrapper jar. Before settings are evaluated, an init script
#    resolves a probe artifact from a temporary local repository (a coordinate no project uses,
#    so it is never in gradle/verification-metadata.xml); dependency verification must refuse it.
#    The files that run created are removed, then the build runs with the same command line.
#    Both runs start a new Gradle process (--no-daemon, no running daemon is reused) and Gradle
#    unpacks its native libraries again (the Gradle user home's native folder is removed first).
# 4. The working tree is clean before, between and after the runs.
set -euo pipefail

fail() { echo "::error::$1"; exit 1; }
cd "$(git rev-parse --show-toplevel)"

# ---- 1. arguments
previous=""
for arg in "$@"; do
  if [ "$previous" = "-x" ]; then
    [[ "$arg" =~ ^[a-z][A-Za-z0-9]*$ ]] || fail "gradle.sh: -x needs a task name"
  else
    case "$arg" in
      # --no-daemon and --no-scan are kept for existing callers; gradle.sh passes both itself.
      --no-daemon | --no-build-cache | --fail-fast | --no-scan | -q | --quiet | --stacktrace | -x) ;;
      *) [[ "$arg" =~ ^[a-z][A-Za-z0-9]*$ ]] || fail "gradle.sh does not pass $arg to Gradle" ;;
    esac
  fi
  previous="$arg"
done
[ "$previous" != "-x" ] || fail "gradle.sh: -x needs a task name"

# ---- 2. early warning
metadata=gradle/verification-metadata.xml
[ -f "$metadata" ] && [ ! -L "$metadata" ] || fail "$metadata is missing"
grep -qx '      <verify-metadata>true</verify-metadata>' "$metadata" || fail "$metadata must keep <verify-metadata>true</verify-metadata>"
if grep -qiE 'trusted-artifacts|<([a-z0-9_-]+:)?trust[[:space:]>/]|ignored-key|trusted-key|<!DOCTYPE|<!ENTITY' "$metadata"; then
  fail "$metadata must not trust artifacts or keys without a checksum"
fi
# The wrapper settings are exactly the official distribution download into the Gradle user home,
# with its sha256; the current wrapper task also writes a network timeout and URL validation.
wrapper=gradle/wrapper/gradle-wrapper.properties
settings="$(grep -vE '^[[:space:]]*(#|$)' "$wrapper" | LC_ALL=C sort)"
expected_re='^distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionSha256Sum=[0-9a-f]{64}
distributionUrl=https\\://services\.gradle\.org/distributions/gradle-[0-9]+(\.[0-9]+)+-(all|bin)\.zip
(networkTimeout=[1-9][0-9]{0,5}
)?(validateDistributionUrl=true
)?zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists$'
[[ "$settings" =~ $expected_re ]] || fail "$wrapper must hold exactly the official distribution settings"
dist_name="$(sed -n 's#^distributionUrl=.*/\(gradle-[0-9.]*-[a-z]*\)\.zip$#\1#p' "$wrapper")"
# The wrapper's Gradle version is at least the minimum (set below): 9.x has its own, 10 and later
# pass, 8.x and earlier need the 8.x one. Versions are compared number by number.
dist_version="${dist_name#gradle-}"
dist_version="${dist_version%-*}"
version_at_least() {
  local -a have want
  IFS=. read -r -a have <<< "$1"
  IFS=. read -r -a want <<< "$2"
  local i a b
  for ((i = 0; i < ${#have[@]} || i < ${#want[@]}; i++)); do
    a="${have[i]:-0}"
    b="${want[i]:-0}"
    # Bounded so the arithmetic below cannot overflow.
    [[ "$a" =~ ^[0-9]{1,6}$ ]] || return 1
    ((10#$a > 10#$b)) && return 0
    ((10#$a < 10#$b)) && return 1
  done
  return 0
}
case "${dist_version%%.*}" in
  9) minimum=9.9.2 ;;
  [1-9][0-9]*) minimum="${dist_version%%.*}" ;;
  *) minimum=8.14.8 ;;
esac
version_at_least "$dist_version" "$minimum" ||
  fail "$wrapper: Gradle $dist_version is below the minimum version $minimum"
# One Gradle user home: the folder checked here is the folder Gradle uses. It is exported, for
# every process the build starts, and passed to the wrapper with --gradle-user-home (below).
if [ -n "${GRADLE_USER_HOME:-}" ]; then
  gradle_home="$GRADLE_USER_HOME"
elif [ -n "${HOME:-}" ]; then
  gradle_home="$HOME/.gradle"
else
  fail "gradle.sh needs GRADLE_USER_HOME or HOME to find the Gradle user home"
fi
case "$gradle_home" in /*) ;; *) gradle_home="$PWD/$gradle_home" ;; esac
# Without "." or ".." segments, the path the checks below read and the path Gradle opens are the
# same folder.
case "/$gradle_home/" in */./* | */../*) fail "the Gradle user home must not hold . or .. segments: $gradle_home" ;; esac
# Printable ASCII only, so the JVM opens the same path whatever its file name encoding.
[[ "$gradle_home" =~ ^[\ -~]+$ ]] || fail "the Gradle user home path must be printable ASCII"
export GRADLE_USER_HOME="$gradle_home"
# The pin (written by gradle-distribution.sh pin, which checks that this release generates the
# committed wrapper files) names this distribution, and the wrapper jar and start scripts match it.
pin_file=gradle/wrapper/gradle-distribution.sha256
pin_help="run bash .github/scripts/gradle-distribution.sh pin and review the result"
[ -f "$pin_file" ] && [ ! -L "$pin_file" ] || fail "$pin_file is missing: $pin_help"
pin_re="^([0-9a-f]{64})  ${dist_name//./\\.}
([0-9a-f]{64})  gradle/wrapper/gradle-wrapper\\.jar
([0-9a-f]{64})  gradlew
([0-9a-f]{64})  gradlew\\.bat$"
[[ "$(cat "$pin_file")" =~ $pin_re ]] || fail "$pin_file does not pin $dist_name: $pin_help"
pin_sha="${BASH_REMATCH[1]}"
pinned_files=(gradle/wrapper/gradle-wrapper.jar gradlew gradlew.bat)
pinned_shas=("${BASH_REMATCH[2]}" "${BASH_REMATCH[3]}" "${BASH_REMATCH[4]}")
for i in 0 1 2; do
  file="${pinned_files[i]}"
  [ -f "$file" ] && [ ! -L "$file" ] || fail "$file is missing"
  actual="$(bash .github/scripts/gradle-distribution.sh sum "$file")" || fail "$file cannot be read"
  [ "$actual" = "${pinned_shas[i]}" ] || fail "$file does not match $pin_file: $pin_help"
done
# A distribution already in the Gradle user home holds only the wrapper's lock and marker files,
# the zip and the unpacked distribution. The wrapper runs an unpacked distribution only when its
# marker file is there, so that one must match the pin; without the marker, the wrapper deletes
# the folder and unpacks the zip again after checking distributionSha256Sum. A fresh Gradle home
# has nothing here: the wrapper downloads the zip and checks distributionSha256Sum itself.
unexpected() { fail "unexpected entry in the Gradle user home: $1"; }
dists="$gradle_home/wrapper/dists/$dist_name"
# A folder that cannot be listed is refused: its content could not be checked.
readable() { [ -r "$1" ] && [ -x "$1" ] || fail "the Gradle user home folder $1 cannot be read"; }
[ ! -e "$dists" ] || readable "$dists"
for dist in "$dists"/* "$dists"/.[!.]* "$dists"/..?*; do
  [ -e "$dist" ] || [ -L "$dist" ] || continue
  [ -d "$dist" ] && [ ! -L "$dist" ] || unexpected "$dist"
  readable "$dist"
  for entry in "$dist"/* "$dist"/.[!.]* "$dist"/..?*; do
    [ -e "$entry" ] || [ -L "$entry" ] || continue
    case "${entry##*/}" in
      "$dist_name.zip" | "$dist_name.zip.lck" | "$dist_name.zip.ok" | "$dist_name.zip.part")
        [ -f "$entry" ] && [ ! -L "$entry" ] || unexpected "$entry"
        ;;
      "gradle-$dist_version")
        [ -d "$entry" ] && [ ! -L "$entry" ] || unexpected "$entry"
        ;;
      *) unexpected "$entry" ;;
    esac
  done
  unpacked="$dist/gradle-$dist_version"
  if [ -f "$dist/$dist_name.zip.ok" ] && [ -d "$unpacked" ]; then
    actual="$(bash .github/scripts/gradle-distribution.sh hash "$unpacked")" || exit 1
    [ "$actual" = "$pin_sha" ] || fail "$unpacked does not match $pin_file"
  fi
done
if [ -d "$gradle_home/init.d" ] && [ -n "$(ls -A "$gradle_home/init.d")" ]; then
  fail "$gradle_home/init.d holds init scripts"
fi
for script in init.gradle init.gradle.kts; do
  [ ! -e "$gradle_home/$script" ] || fail "$gradle_home/$script exists"
done
# Tracked gradle.properties files hold project values only: plain lowercase keys without dots,
# values without backslashes.
pattern='verification|\\u|disableDependencyVerification'
while IFS= read -r -d '' file; do
  if grep -vE '^[[:space:]]*(#.*)?$' "$file" | grep -qvE '^[a-z][a-z0-9_]*=[^\\]*$'; then
    fail "$file may only hold plain project values (key=value, lowercase key without dots)"
  fi
done < <(git ls-files -z -- '*gradle.properties')
# Backslashes are refused there too, so every key is read as written.
if [ -f "$gradle_home/gradle.properties" ] && grep -qiE "$pattern|org\.gradle\.|systemProp|\\\\" "$gradle_home/gradle.properties"; then
  fail "$gradle_home/gradle.properties holds Gradle settings"
fi
# The environment variables the JVM or Gradle read (GRADLE_OPTS and JAVA_OPTS are not used, see
# below): no dependency verification setting, agent, boot class path, other Java home or native
# library setting.
# Options are compared as the JVM reads them (quotes and backslashes removed).
for variable in JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS JAVA_OPTIONS; do
  value="${!variable:-}"
  value="${value//[\"\'\\]/}"
  if grep -qiE 'verification|-javaagent|-agentpath|-agentlib|-Xbootclasspath|java\.home|org\.gradle\.native' <<< "$value"; then
    fail "$variable sets dependency verification, an agent, the boot class path, the Java home or Gradle's native libraries"
  fi
done
if env | grep -iE '^ORG_GRADLE_' | grep -qiE 'verification'; then
  fail "an ORG_GRADLE_* variable sets dependency verification"
fi
while IFS= read -r -d '' file; do
  if grep -qiE 'DependencyVerification|dependency[._-]?verification' "$file"; then
    fail "$file changes dependency verification"
  fi
done < <(git ls-files -z -- '*.gradle' '*.gradle.kts' 'gradlew' 'gradlew.bat')
[ -z "$(git status --porcelain)" ] || fail "the working tree is not clean before the build"

# ---- 3. probe run, then the build, with the same command line
# Gradle starts from the wrapper jar, which every job validates first
# (gradle/actions/wrapper-validation). A verification failure lasts for the whole invocation, so
# the probe has its own run; both runs use the same command line and the same init script path,
# only the init script's content differs.
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
init="$work/init.gradle"
java_cmd="java"
if [ -n "${JAVA_HOME:-}" ]; then java_cmd="$JAVA_HOME/bin/java"; fi
# The wrapper jar is started directly, so the client JVM options gradlew would read are not used.
for variable in GRADLE_OPTS JAVA_OPTS; do
  if [ -n "${!variable:-}" ]; then
    echo "::warning::$variable is set but not used: gradle.sh starts the wrapper jar directly"
  fi
done
gradle() {
  "$java_cmd" -Xmx64m -Xms64m -Dorg.gradle.appname=gradlew \
    -classpath gradle/wrapper/gradle-wrapper.jar org.gradle.wrapper.GradleWrapperMain \
    --gradle-user-home "$gradle_home" --init-script "$init" --no-scan --no-daemon "$@"
}

# The probe artifact: a coordinate no project uses, served from a temporary local repository.
probe_dir="$work/probe-repository/local/gradle-sh/verification-probe/1"
mkdir -p "$probe_dir"
printf '%s\n' '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion><groupId>local.gradle-sh</groupId><artifactId>verification-probe</artifactId><version>1</version></project>' \
  > "$probe_dir/verification-probe-1.pom"
printf 'probe\n' > "$probe_dir/verification-probe-1.jar"

cat > "$init" <<GRADLE
beforeSettings { settings ->
    settings.buildscript.repositories.maven { url = new File('$work/probe-repository').toURI() }
    def probe = settings.buildscript.configurations.detachedConfiguration(
        settings.buildscript.dependencies.create('local.gradle-sh:verification-probe:1'))
    def refused = false
    try {
        probe.resolve()
    } catch (Exception e) {
        def text = ''
        for (def cause = e; cause != null; cause = cause.cause) { text += String.valueOf(cause.message) + '\\n' }
        if (!text.contains('Dependency verification failed')) {
            throw new GradleException('VERIFICATION-PROBE-ERROR: the probe failed for another reason', e)
        }
        refused = true
    }
    throw new GradleException(refused ? 'VERIFICATION-PROBE-REFUSED' : 'VERIFICATION-PROBE-RESOLVED')
}
GRADLE

# NUL-separated records, so paths with spaces or special characters are compared exactly.
# Ignored and untracked directories are listed once, not file by file.
snapshot() { git status --porcelain=v1 -z --ignored=traditional --untracked-files=normal | od -An -v -tx1 | tr -d ' \n'; }
# Native libraries an earlier run unpacked into the Gradle user home are not reused: Gradle
# unpacks them again from the checked distribution. Only a folder that holds nothing but what
# Gradle puts there (jansi, hash and version folders) is removed; anything else is refused.
native="$gradle_home/native"
if [ -e "$native" ] || [ -L "$native" ]; then
  [ -d "$native" ] && [ ! -L "$native" ] || fail "$native is not a folder Gradle created"
  readable "$native"
  for entry in "$native"/* "$native"/.[!.]* "$native"/..?*; do
    [ -e "$entry" ] || [ -L "$entry" ] || continue
    [[ "${entry##*/}" =~ ^(jansi|[0-9a-f]{64}|[0-9]+(\.[0-9]+)*)$ ]] && [ -d "$entry" ] && [ ! -L "$entry" ] ||
      fail "$native holds $entry, which Gradle does not create: remove it or use another GRADLE_USER_HOME"
  done
  rm -rf -- "$native" 2> /dev/null || true
  [ ! -e "$native" ] || fail "$native could not be removed"
fi
state_before="$(snapshot)"
git status --porcelain=v1 -z --ignored=traditional --untracked-files=normal > "$work/before.z"
out="$(gradle "$@" 2>&1)" && fail "the dependency verification probe did not run"
if grep -q 'VERIFICATION-PROBE-RESOLVED' <<< "$out"; then
  fail "dependency verification is not enforced: an unlisted artifact resolved"
fi
if ! grep -q 'VERIFICATION-PROBE-REFUSED' <<< "$out"; then
  echo "$out" | tail -20
  fail "the dependency verification probe failed for another reason"
fi
echo "Dependency verification is enforced (unlisted artifact refused)"

# Files the probe run added (Gradle's project cache) are removed, so the build run starts from the
# same state.
while IFS= read -r -d '' record; do
  code="${record:0:2}"
  path="${record:3}"
  case "$code" in "??" | "!!") ;; *) fail "the probe run changed a tracked file: $path" ;; esac
  case "$path" in /* | ../* | */../* | "") fail "unexpected path after the probe run: $path" ;; esac
  known=false
  while IFS= read -r -d '' earlier; do
    if [ "$earlier" = "$record" ]; then known=true; break; fi
  done < "$work/before.z"
  if [ "$known" = false ]; then rm -rf -- "./$path"; fi
done < <(git status --porcelain=v1 -z --ignored=traditional --untracked-files=normal)
[ "$(snapshot)" = "$state_before" ] || fail "the probe run changed the working tree"

: > "$init"
status=0
gradle "$@" || status=$?

# ---- 4. nothing tracked changed during the build
if [ -n "$(git status --porcelain)" ]; then
  git status --porcelain | head -20
  fail "the build changed the working tree"
fi
exit "$status"
