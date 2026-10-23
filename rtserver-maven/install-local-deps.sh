#!/bin/bash

# Script to install system dependencies to local Maven repository
# This resolves the Maven system dependency warnings

echo "Installing system dependencies to local Maven repository..."

# Install Alt-common
echo "Installing Alt-common..."
mvn install:install-file \
  -Dfile=lib/alt-common-1.0-SNAPSHOT.jar \
  -DgroupId=com.alterante.utils \
  -DartifactId=alt-common \
  -Dversion=1.0 \
  -Dpackaging=jar

# Install Cass-Server
echo "Installing Cass-Server..."
# #3071: install with a POM generated from the CURRENT cass-server pom.xml, only the project version
# rewritten to the 1.0 that rtserver/scrubber depend on. Without -DpomFile, install-file refreshed the
# jar but kept the old ~/.m2 POM, so cass-server dependency changes (e.g. dropping commons-httpclient
# 3.1) never reached rtserver/scrubber and the stale transitive deps kept being shaded into the uber JAR.
GEN_POM="$(mktemp -t cass-server-pom.XXXXXX)"
perl -0pe 's|<version>1\.0\.0</version>|<version>1.0</version>|' ../cass-server-maven/pom.xml > "$GEN_POM"
mvn install:install-file \
  -Dfile=lib/cass-server.jar \
  -DpomFile="$GEN_POM" \
  -Dpackaging=jar
rm -f "$GEN_POM"

echo "System dependencies installed to local Maven repository."
echo "You can now use pom-compatible.xml which references these dependencies properly."
