#!/usr/bin/env bash
#
# Which lane does a backend test class belong to, and which shard runs it (#1051).
#
# WHY NOT BY NAME. Three database-backed classes are not called *IntegrationTest --
# DeadEndOutputInvariantTest, EveryPhraseKeywordNamesItsOwnMaterialTest and
# ConcentrationSiteInvariantTest -- so selecting on the filename would have quietly dropped the
# catalogue's own standing guards out of CI. The ticket says so explicitly, and it is right.
#
# WHY NOT BY HAND-TAGGING EITHER. 481 of the 559 test classes are database-backed. Adding @Tag to
# each would be a 481-file diff across every area of the suite, it would collide with every open
# branch, and a new class would silently fall into the wrong lane the first time someone forgot.
#
# SO IT IS ASKED OF THE SOURCE. A class needs a database if it names one of the three things that
# bring one up. That is the same question CI's own "a class that ran nothing fails the job" check
# asks, it cannot drift from the truth, and a new class is classified correctly the moment it is
# written. Shard assignment is a hash of the class name, so a new class also lands SOMEWHERE
# without anybody editing a list -- the deterministic fallback the ticket asks for.
#
# usage:
#   test-lanes.sh inventory          every database-backed class
#   test-lanes.sh unit               every class that needs no database
#   test-lanes.sh shard <i> <of>     the database-backed classes belonging to shard i of N (1-based)
#   test-lanes.sh includes <lane...> the same, as a Surefire includesFile on stdout
#   test-lanes.sh audit <of>         prove the shards partition the inventory exactly
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tests="$here/backend/src/test/java"

[ -d "$tests" ] || { echo "no test sources at $tests" >&2; exit 1; }

# Surefire's default includes, so this inventory is exactly the set of classes it would run.
eligible() {
  find "$tests" \( -name 'Test*.java' -o -name '*Test.java' -o -name '*Tests.java' \
                   -o -name '*TestCase.java' \) -type f | sort
}

# DraugrDatabase is in this list because of #1051. Classes used to be spotted by the container they
# declared; since they share one, 502 of them no longer mention PostgreSQLContainer at all. Nearly all
# still carry @SpringBootTest and were classified right anyway -- but WorldEventArchiveIntegrationTest
# drives raw JDBC with no Spring context, so it quietly fell into the no-database lane and tried to
# start a container there. The lane guard caught it by name. Whatever asks DraugrDatabase for a
# database needs a database, which is the honest thing to key on now.
#
# The annotations/types that stand a PostgreSQL container or a Spring context up. Asked of
# every file in ONE grep rather than one grep per file: the per-file loop spawned 559 processes per
# call and three calls per audit, which took three quarters of a minute.
#
# `|| true` because grep exits 1 when nothing matched, and an empty answer is a legitimate one --
# under `set -e` it would otherwise report a healthy run as a broken script.
needing_a_database() {
  eligible | tr '\n' '\0' \
    | xargs -0 grep -lE '@SpringBootTest|@Testcontainers|PostgreSQLContainer|DraugrDatabase' 2>/dev/null || true
}

classes_of() { sed -e 's#.*/##' -e 's#\.java$##' | sort; }

inventory() { needing_a_database | classes_of; }

# Everything Surefire would run, less everything that needs a database. Set subtraction rather than
# a second grep, so the two lanes cannot both claim a class or both disown it.
unit() { comm -23 <(eligible | classes_of) <(inventory); }

# A stable, portable hash, computed for the whole list in ONE awk pass.
#
# The obvious `cksum` per class spawns two processes per class per shard -- four thousand of them
# for an audit -- which took minutes. awk's integer arithmetic is exact below 2^53 and the modulus
# keeps it far under that, so the number is identical on every runner: a class keeps its shard
# between runs, and nobody maintains an assignment table.
#
# reads class names on stdin, prints "<shard> <class>".
#
# The alphabet is built in BEGIN and holds only what a Java class name can contain, so there is no
# quoting or escape-sequence hazard in getting it into awk -- a backslash in an -v assignment is
# interpreted, and that is exactly the kind of silent difference this has to not have.
hash_lanes() {
  awk -v of="$1" '
    BEGIN { alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_$" }
    { h = 0
      for (i = 1; i <= length($0); i++) h = (h * 31 + index(alpha, substr($0, i, 1))) % 1000000007
      print (h % of) + 1, $0 }'
}

shard() {
  local want="$1" of="$2"
  inventory | hash_lanes "$of" | awk -v w="$want" '$1 == w { print $2 }'
}

# Surefire reads one include pattern per line from --includesFile. Classes, not paths, so a class
# that moves package keeps working.
includes() { local c; while read -r c; do [ -n "$c" ] && echo "**/$c.java"; done; }

# Prove the shards PARTITION the inventory: their union is the whole of it and no class is in two
# of them. A hash cannot normally break either condition, but a change to this script can, and a
# class that silently belongs to no shard is a test that silently stopped running -- the exact
# failure mode that let #845 merge on a green that had run 416 of 1340 tests.
#
# One pass, and every number it prints is counted rather than assumed.
audit() {
  local of="${1:-4}" assigned
  assigned=$(mktemp)
  inventory | hash_lanes "$of" | sort -k1,1n -k2,2 > "$assigned"

  awk -v of="$of" '{ n[$1]++ } END { for (i = 1; i <= of; i++) printf "shard %d of %d: %d classes\n", i, of, n[i] }' "$assigned"

  local total union distinct units
  total=$(inventory | wc -l | tr -d ' ')
  union=$(wc -l < "$assigned" | tr -d ' ')
  distinct=$(awk '{ print $2 }' "$assigned" | sort -u | wc -l | tr -d ' ')
  units=$(unit | wc -l | tr -d ' ')
  rm -f "$assigned"
  echo "inventory $total | assigned $union | distinct $distinct | unit $units | all $(( total + units ))"

  [ "$union"    = "$total" ] || { echo "::error::the shards do not cover the inventory: $union of $total" >&2; exit 1; }
  [ "$distinct" = "$total" ] || { echo "::error::a class is assigned to more than one shard" >&2; exit 1; }
  echo "the shards partition the inventory exactly"
}

case "${1:-}" in
  inventory) inventory ;;
  unit)      unit ;;
  shard)     shard "${2:?shard index}" "${3:?shard count}" ;;
  includes)  shift; "$@" | includes ;;
  audit)     audit "${2:-4}" ;;
  *) sed -n '/^# usage:/,/^set -euo/p' "${BASH_SOURCE[0]}" | sed '$d' >&2; exit 2 ;;
esac
