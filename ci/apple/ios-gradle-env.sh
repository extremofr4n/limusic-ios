# GPL-3.0. Source before direct Gradle AND xcodebuild so its Gradle child inherits the policy.
# Append last to override an inherited true value without discarding existing JVM options.
export GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.android.builder.sdkDownload=false"
