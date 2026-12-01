#!/usr/bin/env bash
# Launches a Linux Naviamp app image's entry point under non-UTF-8 locales and requires the JVM
# behind it to create, list and read a file with a non-ASCII name.
#
# Usage: check-utf8-file-names.sh <app image directory>  (for example the .deb's /opt/naviamp)
#
# The app image's bin/Naviamp and lib/naviamp-utf8-locale.sh run unchanged. The native jpackage
# launcher is replaced by a stub that starts a JDK (JAVA_HOME, Java 21 in CI) with the
# java-options from the image's launcher configuration and runs Utf8FileNameProbe instead of
# the application.
set -euo pipefail
image=$(realpath "${1:?app image directory}")
here=$(cd "$(dirname "$0")" && pwd)
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
java=$(command -v "$java")
"$java" -version 2>&1 | head -n 1

config=$image/lib/app/Naviamp-jvm.cfg
require() {
  if ! test "$@"; then
    echo "FAIL: $image is not a UTF-8 launcher image (test $* failed). Contents:" >&2
    ls -la "$image/bin" "$image/lib" "$image/lib/app" >&2 || true
    exit 1
  fi
}
require -x "$image/bin/Naviamp"
require -x "$image/bin/Naviamp-jvm"
require -f "$config"
require -f "$image/lib/naviamp-utf8-locale.sh"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# The options the packaged launcher passes to the JVM, as a Java argument file.
sed -n 's/^java-options=//p' "$config" | sed 's|\$APPDIR|'"$image/lib/app"'|g' > "$work/jvm-options"
grep -qx -- '-Dfile.encoding=UTF-8' "$work/jvm-options"
echo "Launcher JVM options:"; sed 's/^/  /' "$work/jvm-options"

mkdir -p "$work/image/bin" "$work/image/lib"
cp "$image/bin/Naviamp" "$work/image/bin/Naviamp"
cp "$image/lib/naviamp-utf8-locale.sh" "$work/image/lib/"
cat > "$work/image/bin/Naviamp-jvm" <<STUB
#!/bin/sh
exec "$java" @"$work/jvm-options" "$here/Utf8FileNameProbe.java" "\$@"
STUB
chmod +x "$work/image/bin/Naviamp" "$work/image/bin/Naviamp-jvm"

failures=0
clean_env() { env -i PATH=/usr/bin:/bin HOME="$work/home" "$@"; }

# Without the entry point, the system properties alone do not choose the file-name charset.
echo "== Direct JVM, LC_ALL=C, -Dsun.jnu.encoding=UTF-8 -Dfile.encoding=UTF-8 (expected to fail)"
if clean_env LC_ALL=C "$java" @"$work/jvm-options" -Dsun.jnu.encoding=UTF-8 -Dfile.encoding=UTF-8 \
    "$here/Utf8FileNameProbe.java" "$work/direct" > "$work/direct.log" 2>&1; then
  cat "$work/direct.log"
  echo "FAIL: the JVM accepted the file name without a UTF-8 locale; this check no longer reproduces #700." >&2
  failures=$((failures + 1))
else
  cat "$work/direct.log"
  grep -q 'InvalidPathException' "$work/direct.log" || { echo "FAIL: unexpected direct-launch error" >&2; failures=$((failures + 1)); }
fi

check_launch() {
  local label=$1 expected_locale=$2; shift 2
  echo "== bin/Naviamp, $label"
  if clean_env "$@" "$work/image/bin/Naviamp" "$work/files-$RANDOM" > "$work/launch.log" 2>&1; then
    cat "$work/launch.log"
    if ! grep -qx 'sun.jnu.encoding=UTF-8' "$work/launch.log"; then
      echo "FAIL: file names are not UTF-8 under $label" >&2; failures=$((failures + 1))
    fi
    if [ -n "$expected_locale" ] && ! grep -qx "locale=$expected_locale" "$work/launch.log"; then
      echo "FAIL: Java's default locale changed under $label (expected $expected_locale)" >&2; failures=$((failures + 1))
    fi
  else
    cat "$work/launch.log"
    echo "FAIL: bin/Naviamp could not handle a non-ASCII file name under $label" >&2
    failures=$((failures + 1))
  fi
}

check_launch "LC_ALL=C" en_US/en_US LC_ALL=C
check_launch "LANG=C LC_ALL=C" en_US/en_US LANG=C LC_ALL=C
check_launch "LANG=C" en_US/en_US LANG=C
check_launch "LANG=POSIX" en_US/en_US LANG=POSIX
check_launch "no locale variables" en_US/en_US
check_launch "LANG=C LC_MESSAGES=C LC_CTYPE=POSIX" en_US/en_US LANG=C LC_MESSAGES=C LC_CTYPE=POSIX
# A UTF-8 session is left exactly as it is.
check_launch "LANG=C.UTF-8" "" LANG=C.UTF-8
grep -qx 'LC_ALL=null LC_CTYPE=null LANG=C.UTF-8' "$work/launch.log" || {
  echo "FAIL: the entry point changed an already UTF-8 session" >&2; failures=$((failures + 1)); }

# A category naming a locale that is not installed makes the C library ignore every category,
# so the inherited value must not survive. Java keeps the locale the session asked for.
missing=fr_FR.ISO-8859-1
if [ -n "$(LC_ALL=$missing locale 2>&1 >/dev/null)" ]; then
  check_launch "LC_ALL=$missing (not installed)" fr_FR/fr_FR LC_ALL=$missing
  check_launch "LANG=$missing (not installed)" fr_FR/fr_FR LANG=$missing
  check_launch "LANG=C LC_TIME=$missing (not installed)" en_US/en_US LANG=C LC_TIME=$missing
else
  echo "FAIL: $missing is installed on this host; the missing-locale cases cannot run" >&2
  failures=$((failures + 1))
fi

# Without the locale utility nothing can be verified, so every category must still be loadable.
# PATH holds only what bin/Naviamp itself runs.
mkdir -p "$work/no-locale-tool"
for tool in sh dirname readlink; do ln -s "$(command -v "$tool")" "$work/no-locale-tool/$tool"; done
no_tool=PATH=$work/no-locale-tool
check_launch "no locale utility, LC_ALL=$missing" fr_FR/fr_FR "$no_tool" LC_ALL=$missing
check_launch "no locale utility, LANG=$missing" fr_FR/fr_FR "$no_tool" LANG=$missing
check_launch "no locale utility, LANG=C LC_TIME=$missing" en_US/en_US "$no_tool" LANG=C LC_TIME=$missing
check_launch "no locale utility, LC_ALL=C" en_US/en_US "$no_tool" LC_ALL=C
check_launch "no locale utility, no locale variables" en_US/en_US "$no_tool"

# An installed legacy locale without a UTF-8 variant: file names switch to UTF-8 while Java's
# format and display locales stay German. The locale is compiled privately through LOCPATH.
legacy=de_DE.ISO-8859-1
locales=$work/locales
mkdir -p "$locales"
if command -v localedef >/dev/null 2>&1 && [ -f /usr/share/i18n/locales/de_DE ]; then
  # localedef exits non-zero for harmless compliance warnings; the compiled directory decides.
  localedef -i de_DE -f ISO-8859-1 "$locales/$legacy" > /dev/null 2>&1 || true
fi
if [ -d "$locales/$legacy" ]; then
  if [ -n "$(LOCPATH=$locales LC_ALL=de_DE.UTF-8 locale 2>&1 >/dev/null)" ]; then
    echo "== $legacy has no installed UTF-8 variant here; the C.UTF-8 fallback is exercised"
  fi
  clean_env LOCPATH="$locales" LC_ALL=$legacy "$java" @"$work/jvm-options" \
    "$here/Utf8FileNameProbe.java" "$work/legacy-direct" > "$work/legacy-direct.log" 2>&1 || true
  grep '^locale=\|^sun.jnu' "$work/legacy-direct.log"
  if ! grep -qx 'locale=de_DE/de_DE' "$work/legacy-direct.log"; then
    echo "FAIL: the private $legacy locale did not load" >&2; failures=$((failures + 1))
  fi
  check_launch "LC_ALL=$legacy (installed)" de_DE/de_DE LOCPATH="$locales" LC_ALL=$legacy
  check_launch "LANG=$legacy (installed)" de_DE/de_DE LOCPATH="$locales" LANG=$legacy
  check_launch "no locale utility, LC_ALL=$legacy (installed)" de_DE/de_DE LOCPATH="$locales" "$no_tool" LC_ALL=$legacy
elif [ "${NAVIAMP_REQUIRE_LEGACY_LOCALE:-}" = true ]; then
  echo "FAIL: could not compile $legacy (needs localedef and the de_DE locale source)" >&2
  failures=$((failures + 1))
else
  echo "== SKIP: cannot compile $legacy here"
fi

if [ "$failures" -ne 0 ]; then
  echo "$failures UTF-8 file-name check(s) failed." >&2
  exit 1
fi
echo "Non-ASCII file names work through bin/Naviamp under every tested locale."
