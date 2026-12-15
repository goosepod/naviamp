# Sourced by Naviamp's Linux launchers (the packaged app image and the Flatpak) before the JVM
# starts. POSIX sh; safe under `set -eu`.
#
# Java derives sun.jnu.encoding, the charset for file names, from the process locale when it
# starts, and ignores -Dsun.jnu.encoding on the command line. Under C, POSIX, a non-UTF-8 locale,
# or any locale category naming a locale that is not installed, the charset is ASCII and every
# path containing a non-ASCII character throws InvalidPathException.
#
# When that would happen, select an installed UTF-8 character type, replace categories that name
# missing locales, and keep Java's default locale (language and formats) what the session asked
# for. A session that is already valid and UTF-8 is left untouched.

naviamp_locale_categories='LC_COLLATE LC_MESSAGES LC_MONETARY LC_NUMERIC LC_TIME LC_PAPER LC_NAME
    LC_ADDRESS LC_TELEPHONE LC_MEASUREMENT LC_IDENTIFICATION'

naviamp_locale_installed() {
    # True when the C library can load locale name $1.
    case $1 in C | POSIX) return 0 ;; esac
    [ -z "$(LC_ALL=$1 locale 2>&1 >/dev/null)" ] &&
        [ -n "$(LC_ALL=$1 locale charmap 2>/dev/null)" ]
}

naviamp_locale_is_utf8() {
    case $(LC_ALL=$1 locale charmap 2>/dev/null) in UTF-8) return 0 ;; esac
    return 1
}

naviamp_java_locale_options() {
    # Java system properties for the language and country of locale name $1, under each property
    # suffix that follows (empty for the base property, .display or .format). C, POSIX and unset
    # names map to en_US, as Java maps them.
    naviamp_name=${1%%@*}
    naviamp_name=${naviamp_name%%.*}
    shift
    case $naviamp_name in '' | C | POSIX) naviamp_name=en_US ;; esac
    naviamp_language=${naviamp_name%%_*}
    naviamp_country=
    case $naviamp_name in *_*) naviamp_country=${naviamp_name#*_} ;; esac
    case $naviamp_language in *[!A-Za-z]* | ? | ????*) return 0 ;; esac
    case $naviamp_country in *[!A-Za-z0-9]*) naviamp_country= ;; esac
    for naviamp_suffix in "$@"; do
        printf ' -Duser.language%s=%s -Duser.country%s=%s' \
            "$naviamp_suffix" "$naviamp_language" "$naviamp_suffix" "$naviamp_country"
    done
    unset naviamp_suffix
}

naviamp_use_utf8_locale() {
    if ! command -v locale >/dev/null 2>&1; then
        # Without the locale tool no inherited name can be verified, and one missing category makes
        # the C library ignore all of them. Use C.UTF-8, which glibc 2.35+ always provides, for
        # every category, and keep Java's locale what the session asked for.
        naviamp_format=${LC_ALL:-${LC_CTYPE:-${LANG:-}}}
        naviamp_display=${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}
        # shellcheck disable=SC2086
        unset LANG LC_CTYPE $naviamp_locale_categories
        LC_ALL=C.UTF-8
        export LC_ALL
        naviamp_options="$(naviamp_java_locale_options "$naviamp_display" '' .display)$(naviamp_java_locale_options "$naviamp_format" .format)"
        if [ -n "$naviamp_options" ]; then
            JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }${naviamp_options# }"
            export JAVA_TOOL_OPTIONS
        fi
        unset naviamp_format naviamp_display naviamp_options naviamp_name naviamp_language naviamp_country
        return 0
    fi

    # `locale` reports an error when any category names a missing locale; the C library then
    # falls back to C for the whole process.
    if [ -z "$(locale 2>&1 >/dev/null)" ]; then
        case $(locale charmap 2>/dev/null) in UTF-8) return 0 ;; esac
    fi

    # The locales the session asked for; Java formats with LC_CTYPE and displays with LC_MESSAGES.
    naviamp_format=${LC_ALL:-${LC_CTYPE:-${LANG:-}}}
    naviamp_display=${LC_ALL:-${LC_MESSAGES:-${LANG:-}}}

    # Prefer the session's own language with UTF-8, so nothing about Java's locale changes.
    naviamp_base=${naviamp_format%%.*}
    naviamp_base=${naviamp_base%%@*}
    case $naviamp_base in
        '' | C | POSIX) naviamp_candidates='C.UTF-8 en_US.UTF-8' ;;
        *) naviamp_candidates="$naviamp_base.UTF-8 $naviamp_base.utf8 C.UTF-8 en_US.UTF-8" ;;
    esac
    naviamp_target=
    for naviamp_candidate in $naviamp_candidates; do
        if naviamp_locale_installed "$naviamp_candidate" && naviamp_locale_is_utf8 "$naviamp_candidate"; then
            naviamp_target=$naviamp_candidate
            break
        fi
    done
    if [ -z "$naviamp_target" ]; then
        unset naviamp_format naviamp_display naviamp_base naviamp_candidates naviamp_candidate naviamp_target
        return 0
    fi

    if [ -n "${LC_ALL:-}" ]; then
        # LC_ALL overrides LC_CTYPE. Keep its value for every other category through LANG.
        LANG=$LC_ALL
        export LANG
        # shellcheck disable=SC2086
        unset LC_ALL $naviamp_locale_categories
    fi
    # Every category must name an installed locale, or the C library ignores all of them.
    naviamp_replaced=false
    for naviamp_variable in LANG $naviamp_locale_categories; do
        eval "naviamp_value=\${$naviamp_variable:-}"
        if [ -n "$naviamp_value" ] && ! naviamp_locale_installed "$naviamp_value"; then
            eval "$naviamp_variable=\$naviamp_target"
            export "$naviamp_variable"
            naviamp_replaced=true
        fi
    done
    LC_CTYPE=$naviamp_target
    export LC_CTYPE

    # When the UTF-8 character type or a replaced category is in another language, tell Java
    # which locale the session asked for. Command-line locale properties take precedence over
    # the ones Java derives from the C library. C and POSIX sessions already get en_US.
    case $naviamp_base in
        '' | C | POSIX) ;;
        *) case $naviamp_target in "$naviamp_base".*) ;; *) naviamp_replaced=true ;; esac ;;
    esac
    if [ "$naviamp_replaced" = true ]; then
        naviamp_options="$(naviamp_java_locale_options "$naviamp_display" '' .display)$(naviamp_java_locale_options "$naviamp_format" .format)"
        if [ -n "$naviamp_options" ]; then
            JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+$JAVA_TOOL_OPTIONS }${naviamp_options# }"
            export JAVA_TOOL_OPTIONS
        fi
    fi
    unset naviamp_format naviamp_display naviamp_base naviamp_candidates naviamp_candidate naviamp_target \
        naviamp_replaced naviamp_variable naviamp_value naviamp_options naviamp_name naviamp_language \
        naviamp_country
    return 0
}
