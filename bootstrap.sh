#!/bin/sh
# Builds Compote with itself and checks that the build is reproducible.
#
#   stage 1: Maven compiles Compote (target/classes).
#   stage 2: stage 1 packages every module of Compote; the jars are kept in build/bootstrap/stage2.
#   stage 3: Compote running from the stage 2 jars packages Compote again, into build/bootstrap/stage3.
#
# Stage 2 and stage 3 jars must be byte for byte identical: the same sources built by the same
# tool give the same output. Needs a JDK 25 (JAVA_HOME or java on the PATH) and Maven for stage 1.
set -eu

root=$(cd "$(dirname "$0")" && pwd)
java_cmd=java
if [ -n "${JAVA_HOME:-}" ]; then
  java_cmd="$JAVA_HOME/bin/java"
fi
bootstrap="$root/build/bootstrap"
# The only library of Compote, which Maven downloads in stage 1; its version is compote-cli's.
gson="$HOME/.m2/repository/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar"
# The jars of the modules, one level below the root: examples/ is not part of Compote.
keep_jars() {
  rm -rf "$bootstrap/$1"
  mkdir -p "$bootstrap/$1"
  cp "$root"/*/build/*.jar "$bootstrap/$1/"
}

echo "stage 1: Maven compiles Compote"
(cd "$root" && mvn -B -q compile)

echo "stage 2: Compote built by Maven packages Compote"
"$root/bin/compote" package -C "$root"
keep_jars stage2

echo "stage 3: Compote built by itself packages Compote"
"$java_cmd" --module-path "$bootstrap/stage2:$gson" -m compote.cli package -C "$root"
keep_jars stage3

status=0
if [ "$(ls "$bootstrap/stage2")" != "$(ls "$bootstrap/stage3")" ]; then
  echo "error: stage 2 and stage 3 did not write the same jars" >&2
  status=1
fi
for jar in "$bootstrap/stage2/"*.jar; do
  name=$(basename "$jar")
  if ! cmp -s "$jar" "$bootstrap/stage3/$name"; then
    echo "error: $name differs between stage 2 and stage 3: the build is not reproducible" >&2
    status=1
  fi
done
if [ "$status" -ne 0 ]; then
  exit "$status"
fi
echo "stage 2 and stage 3 jars are identical: $bootstrap/stage3"
