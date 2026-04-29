#!/bin/sh
# Maven Wrapper
MAVEN_WRAPPER_JAR=".mvn/wrapper/maven-wrapper.jar"
if [ -f "$MAVEN_WRAPPER_JAR" ]; then
    exec java -jar "$MAVEN_WRAPPER_JAR" "$@"
else
    exec mvn "$@"
fi
