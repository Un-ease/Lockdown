#!/bin/sh
root=$(dirname "$0")
jdk=${JAVA_HOME:-}
if [ -z "$jdk" ] && [ -f "$root/local.properties" ]; then
    jdk=$(awk -F= '/^jdk.dir=/{print $2;exit}' "$root/local.properties")
fi
exec "${jdk:+$jdk/bin/}java" -classpath "$root/gradle/wrapper/gradle-wrapper.jar" org.gradle.wrapper.GradleWrapperMain "$@"
