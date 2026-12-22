#!/bin/sh
# Builds the Compote plugin for IntelliJ against an installed IDE, runs its tests, and writes
# build/compote-intellij.zip: install it with Settings | Plugins | gear | Install Plugin from Disk.
#
#   IDEA_HOME  the IDE's Contents directory (default: ~/Applications/IntelliJ IDEA.app/Contents)
#   JAVA_HOME  a JDK 21 or later (default: java on the PATH)
#
# The plugin is compiled against the IDE's own jars, so that no SDK download is needed; JUnit
# comes from ~/.m2, where building Compote puts it, at the version of Compote's pom.xml.
set -eu

here=$(cd "$(dirname "$0")" && pwd)
idea=${IDEA_HOME:-"$HOME/Applications/IntelliJ IDEA.app/Contents"}
bin=${JAVA_HOME:+$JAVA_HOME/bin/}
if [ ! -d "$idea/lib" ]; then
  echo "error: no IntelliJ IDEA at $idea; set IDEA_HOME to its Contents directory" >&2
  exit 1
fi
platform="$idea/lib/*:$idea/plugins/java/lib/*:$idea/plugins/java/lib/modules/*"

# The plugin has Compote's version, which plugin.xml leaves out: IntelliJ would show its own build number.
version=$(sed -n 's|^  <version>\(.*\)</version>$|\1|p' "$here/../pom.xml" | head -n 1)
junit_version=$(sed -n 's|.*<junit.version>\(.*\)</junit.version>.*|\1|p' "$here/../pom.xml")
m2="$HOME/.m2/repository"
junit="$m2/org/junit/jupiter/junit-jupiter-api/$junit_version/junit-jupiter-api-$junit_version.jar"
junit="$junit:$m2/org/junit/jupiter/junit-jupiter-engine/$junit_version/junit-jupiter-engine-$junit_version.jar"
for artifact in commons engine launcher console; do
  junit="$junit:$m2/org/junit/platform/junit-platform-$artifact/$junit_version/junit-platform-$artifact-$junit_version.jar"
done
junit="$junit:$m2/org/opentest4j/opentest4j/1.3.0/opentest4j-1.3.0.jar:$m2/org/apiguardian/apiguardian-api/1.1.2/apiguardian-api-1.1.2.jar"

build="$here/build"
rm -rf "$build"
mkdir -p "$build/classes" "$build/test-classes" "$build/plugin/compote-intellij/lib"

echo "compiling the plugin"
"${bin}javac" --release 21 -encoding UTF-8 -Xlint:all,-processing,-serial -d "$build/classes" -cp "$platform" \
  $(find "$here/src/main/java" -name '*.java' | sort)
cp -R "$here/src/main/resources/." "$build/classes/"
sed "s|</name>|</name>\n  <version>$version</version>|" "$here/src/main/resources/META-INF/plugin.xml" \
  > "$build/classes/META-INF/plugin.xml"

echo "testing it"
"${bin}javac" --release 21 -encoding UTF-8 -d "$build/test-classes" -cp "$build/classes:$platform:$junit" \
  $(find "$here/src/test/java" -name '*.java' | sort)
"${bin}java" -cp "$build/test-classes:$build/classes:$platform:$junit" org.junit.platform.console.ConsoleLauncher \
  execute --scan-class-path "$build/test-classes" --disable-banner --details=summary

echo "packaging it"
"${bin}jar" --create --file "$build/plugin/compote-intellij/lib/compote-intellij.jar" -C "$build/classes" .
"${bin}jar" --create --no-manifest --file "$build/compote-intellij.zip" -C "$build/plugin" compote-intellij
echo "plugin $version -> $build/compote-intellij.zip"
