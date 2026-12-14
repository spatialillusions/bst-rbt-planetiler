#!/usr/bin/env bash
set -euo pipefail

# Maven writes pom.properties using the JVM line separator.
# Match the CRLF used in the published Windows thin JAR.
archive_separator=$'-Dline.separator="\r\n"'
export JDK_JAVA_OPTIONS="${JDK_JAVA_OPTIONS:+$JDK_JAVA_OPTIONS }$archive_separator"
exec mvn "$@" package
