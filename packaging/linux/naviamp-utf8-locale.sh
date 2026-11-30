# Sourced by Naviamp's Linux launchers (the packaged app image and the Flatpak) before the JVM
# starts. POSIX sh; safe under `set -eu`.
#
# Java derives sun.jnu.encoding, the charset for file names, from the process LC_CTYPE when it
# starts, and ignores -Dsun.jnu.encoding on the command line. Under C, POSIX or another
# non-UTF-8 locale every path containing a non-ASCII character then throws
# InvalidPathException. When the session's character type is not UTF-8, select a UTF-8 one and
# leave every other locale category (language, formats, messages) as the session set it.

naviamp_utf8_charmap() {
    # Prints the character map a locale name resolves to on this system.
    LC_ALL=$1 locale charmap 2>/dev/null || true
}

naviamp_use_utf8_locale() {
    naviamp_ctype=${LC_ALL:-${LC_CTYPE:-${LANG:-}}}
    if command -v locale >/dev/null 2>&1; then
        naviamp_has_locale=true
        naviamp_current=$(locale charmap 2>/dev/null || true)
    else
        naviamp_has_locale=false
        naviamp_current=$naviamp_ctype
    fi
    case $naviamp_current in
        *[Uu][Tt][Ff]-8* | *[Uu][Tt][Ff]8*)
            unset naviamp_ctype naviamp_has_locale naviamp_current
            return 0
            ;;
    esac

    # Prefer the session's own language with UTF-8, so Java's format locale is unchanged.
    naviamp_base=${naviamp_ctype%%.*}
    naviamp_base=${naviamp_base%%@*}
    case $naviamp_base in
        '' | C | POSIX) naviamp_candidates='C.UTF-8 en_US.UTF-8' ;;
        *) naviamp_candidates="$naviamp_base.UTF-8 C.UTF-8 en_US.UTF-8" ;;
    esac
    naviamp_target=
    for naviamp_candidate in $naviamp_candidates; do
        if [ "$naviamp_has_locale" = false ]; then
            # Without the locale tool nothing can be checked; glibc 2.35+ always provides C.UTF-8.
            naviamp_target=C.UTF-8
            break
        fi
        case $(naviamp_utf8_charmap "$naviamp_candidate") in
            UTF-8)
                naviamp_target=$naviamp_candidate
                break
                ;;
        esac
    done

    if [ -n "$naviamp_target" ]; then
        if [ -n "${LC_ALL:-}" ]; then
            # LC_ALL overrides LC_CTYPE. Keep its value for every other category through LANG.
            LANG=$LC_ALL
            export LANG
            unset LC_ALL LC_COLLATE LC_MESSAGES LC_MONETARY LC_NUMERIC LC_TIME LC_PAPER LC_NAME \
                LC_ADDRESS LC_TELEPHONE LC_MEASUREMENT LC_IDENTIFICATION
        fi
        LC_CTYPE=$naviamp_target
        export LC_CTYPE
    fi
    unset naviamp_ctype naviamp_has_locale naviamp_current naviamp_base naviamp_target \
        naviamp_candidates naviamp_candidate
    return 0
}
