#!/usr/bin/env bash
#
# find_ui_string.sh — map a piece of UI text (from a QC screenshot or report) to the
# localisation key that defines it, every locale that defines it, and every code site
# that uses it.
#
#   ~/.claude/skills/bug-audit/scripts/find_ui_string.sh "Boost now"
#   ~/.claude/skills/bug-audit/scripts/find_ui_string.sh "Tăng tốc" /path/to/repo
#
# Handles the common resource formats — Android strings.xml, Flutter .arb, JSON/YAML
# i18n bundles, .properties, iOS .strings, gettext .po — and falls back to searching
# source files when the text is hard-coded rather than localised.
#
# Section 1 matches the *value* side of an entry, not the key name and not a comment —
# searching for "Settings" must not return every key called settings_*. With no value
# match it retries unfiltered and says so, since the reporter may have quoted a key.
#
# Output is capped, because a common word otherwise buries the answer:
#   CAP=n       lines per section          (default 25)
#   KEY_CAP=n   keys carried into §2, §3   (default 6)
#   SITE_CAP=n  code sites per key         (default 10)
#
# Read-only. Exits 0 even when nothing is found; "not found" is itself a finding.

set -uo pipefail

NEEDLE=${1:-}
ROOT=${2:-.}
CAP=${CAP:-25}
KEY_CAP=${KEY_CAP:-6}
SITE_CAP=${SITE_CAP:-10}

if [ -z "$NEEDLE" ]; then
  echo "usage: find_ui_string.sh <ui text> [repo root]" >&2
  exit 2
fi

cd "$ROOT" 2>/dev/null || { echo "no such directory: $ROOT" >&2; exit 2; }

PRUNE='-name .git -o -name node_modules -o -name build -o -name out -o -name dist
       -o -name target -o -name vendor -o -name Pods -o -name .gradle -o -name .idea
       -o -name __pycache__ -o -name .next -o -name .venv'

EXCL='--exclude-dir=.git --exclude-dir=node_modules --exclude-dir=build
      --exclude-dir=out --exclude-dir=dist --exclude-dir=target --exclude-dir=vendor
      --exclude-dir=Pods --exclude-dir=.gradle'

RES_FILES=$(find . \( $PRUNE \) -prune -o -type f \
  \( -name 'strings*.xml' -o -name '*.arb' -o -name '*.properties' \
     -o -name '*.strings' -o -name '*.stringsdict' -o -name '*.po' -o -name '*.pot' \
     -o -name '*.json' -o -name '*.yml' -o -name '*.yaml' \) -print 2>/dev/null \
  | grep -Ei 'strings|locale|lang|i18n|intl|translat|messages|\.arb$|/values(-[A-Za-z0-9_+-]+)?/' )

TMP=$(mktemp -t qcstring) || exit 1
trap 'rm -f "$TMP" "$TMP.keys" "$TMP.res" "$TMP.hits"' EXIT

[ -n "$RES_FILES" ] && printf '%s\n' "$RES_FILES" > "$TMP.res"

lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }
NEEDLE_LC=$(lower "$NEEDLE")

# case-insensitive substring test; the quotes keep glob chars in the needle literal
has_needle() {
  case "$(lower "$1")" in *"$NEEDLE_LC"*) return 0 ;; *) return 1 ;; esac
}

key_of() {  # $1 file, $2 line text
  case "$1" in
    *.xml)                   printf '%s' "$2" | sed -n 's/.*name="\([^"]*\)".*/\1/p' ;;
    *.strings|*.stringsdict) printf '%s' "$2" | sed -n 's/^[[:space:]]*"\([^"]*\)".*/\1/p' ;;
    *.po|*.pot)              printf '%s' "$2" | sed -n 's/^msgid[[:space:]]*"\(.*\)"$/\1/p' ;;
    *.properties)            printf '%s' "$2" | sed -n 's/^[[:space:]]*\([A-Za-z0-9_.-]*\)[[:space:]]*=.*/\1/p' ;;
    *)                       printf '%s' "$2" | sed -n 's/^[[:space:]]*"\{0,1\}\([A-Za-z0-9_.@-]*\)"\{0,1\}[[:space:]]*:.*/\1/p' ;;
  esac
}

value_of() {  # $1 file, $2 line text — empty output means "could not tell", caller falls back
  case "$1" in
    *.xml)                   printf '%s' "$2" | sed -e 's/.*name="[^"]*"[^>]*>//' -e 's|</string>.*||' -e 's|</item>.*||' ;;
    *.strings|*.stringsdict) printf '%s' "$2" | sed -n 's/^[^=]*=[[:space:]]*\(.*\)$/\1/p' ;;
    *.po|*.pot)              printf '%s' "$2" | sed -n 's/^msg[a-z]*[[:space:]]*"\(.*\)"$/\1/p' ;;
    *.properties)            printf '%s' "$2" | sed -n 's/^[^=]*=[[:space:]]*\(.*\)$/\1/p' ;;
    *)                       printf '%s' "$2" | sed -n 's/^[^:]*:[[:space:]]*\(.*\)$/\1/p' ;;
  esac
}

# $1 = value | any. Prints the hits, appends every key found to $TMP.keys.
scan_resources() {
  local mode=$1 f hit line text key value shown
  while IFS= read -r f; do
    shown=0
    while IFS= read -r hit; do
      line=${hit%%:*}
      text=${hit#*:}
      value=$(value_of "$f" "$text")
      [ -n "$value" ] || value=$text
      value=$(printf '%s' "$value" | sed 's/^[[:space:]]*//;s/[[:space:]]*$//')
      if [ "$mode" = value ]; then
        case "$f" in *.xml) case "$text" in *'<!--'*|*'-->'*) continue ;; esac ;; esac
        has_needle "$value" || continue
      fi
      [ "$shown" = 0 ] && { echo "  $f"; shown=1; }
      key=$(key_of "$f" "$text")
      if [ -n "$key" ]; then
        printf '    %s:%s  key=%s\n' "$f" "$line" "$key"
        # rank 0 = the value IS the reported string; then shortest value first, so
        # KEY_CAP never cuts away the exact match in favour of a sentence containing it
        rank=1; [ "$(lower "$value")" = "$NEEDLE_LC" ] && rank=0
        printf '%s\t%s\t%s\n' "$rank" "${#value}" "$key" >> "$TMP.keys"
      else
        printf '    %s:%s  %s\n' "$f" "$line" "$(printf '%s' "$text" | cut -c1-100)"
      fi
    done < <(grep -in -F -- "$NEEDLE" "$f" 2>/dev/null)
  done < "$TMP"
}

# keys, best match first, deduplicated
keylist() {
  sort -k1,1n -k2,2n "$TMP.keys" 2>/dev/null | cut -f3 | awk 'NF && !seen[$0]++'
}

print_capped() {  # $1 file, $2 cap, $3 indent for the truncation note
  local n
  n=$(wc -l < "$1" | tr -d ' ')
  head -n "$2" "$1"
  [ "$n" -gt "$2" ] && printf '%s… %s more line(s) — narrow the string, or re-run with CAP=%s\n' "$3" "$((n - $2))" "$n"
  return 0
}

echo "=== 1. Resource definitions whose value matches: $NEEDLE"
echo

: > "$TMP.keys"
if [ -n "$RES_FILES" ]; then
  printf '%s\n' "$RES_FILES" | tr '\n' '\0' \
    | xargs -0 grep -Iinl -F -- "$NEEDLE" 2>/dev/null > "$TMP" || true
fi

FALLBACK=0
if [ -s "$TMP" ]; then
  scan_resources value > "$TMP.hits"
  if [ ! -s "$TMP.hits" ]; then
    : > "$TMP.keys"
    scan_resources any > "$TMP.hits"
    [ -s "$TMP.hits" ] && FALLBACK=1
  fi
else
  : > "$TMP.hits"
fi

if [ ! -s "$TMP.hits" ]; then
  echo "  (no localisation resource contains this text)"
else
  [ "$FALLBACK" = 1 ] && echo "  (no entry whose VALUE matches — showing key-name and comment matches instead)"
  print_capped "$TMP.hits" "$CAP" "    "
fi

echo
echo "=== 2. Every locale defining the keys found"
echo

if [ -s "$TMP.keys" ]; then
  NKEYS=$(keylist | wc -l | tr -d ' ')
  keylist | head -n "$KEY_CAP" | while IFS= read -r key; do
    [ -n "$key" ] || continue
    echo "  key: $key"
    # the shapes a key is *defined* in — a bare word match would also hit the key
    # spelled inside another entry's sentence
    printf '%s\n' "$RES_FILES" | tr '\n' '\0' \
      | xargs -0 grep -In -F -e "\"$key\"" -e "$key:" -e "$key=" -e "$key =" 2>/dev/null \
      | head -n "$CAP" | sed 's/^/    /' | cut -c1-160
    echo
  done
  [ "$NKEYS" -gt "$KEY_CAP" ] && echo "  … $((NKEYS - KEY_CAP)) more key(s) not shown (KEY_CAP=$KEY_CAP)"
else
  echo "  (no keys extracted — nothing to cross-check)"
fi

echo "=== 3. Code sites using those keys"
echo

# fixed-string patterns, so a key containing . or - stays literal; the loose word
# match is a labelled fallback, never mixed in with the exact references
src_grep() {
  grep -rIn $EXCL --exclude='*.po' --exclude='*.pot' "$@" . 2>/dev/null \
    | { if [ -s "$TMP.res" ]; then grep -v -F -f "$TMP.res"; else cat; fi; }
}

if [ -s "$TMP.keys" ]; then
  keylist | head -n "$KEY_CAP" | while IFS= read -r key; do
    [ -n "$key" ] || continue
    echo "  key: $key"
    hits=$(src_grep -F -e "R.string.$key" -e "@string/$key" -e "\"$key\"" -e "'$key'")
    if [ -z "$hits" ]; then
      hits=$(src_grep -w -F -e "$key")
      [ -n "$hits" ] && echo "    (no exact key reference — loose word matches:)"
    fi
    if [ -n "$hits" ]; then
      printf '%s\n' "$hits" | head -n "$SITE_CAP" | sed 's/^/    /' | cut -c1-160
    else
      echo "    (defined but never referenced — that may itself be the finding)"
    fi
    echo
  done
else
  echo "  (skipped)"
fi

echo "=== 4. Hard-coded occurrences in source"
echo

grep -rIn $EXCL \
  --exclude='*.xml' --exclude='*.arb' --exclude='*.po' --exclude='*.pot' \
  --exclude='*.json' --exclude='*.properties' --exclude='*.strings' \
  -F -- "$NEEDLE" . 2>/dev/null | head -n "$CAP" | sed 's/^/  /' | cut -c1-160

echo
echo "Nothing in section 1 or 4 means the text is built at runtime — treat it as a logic issue."
