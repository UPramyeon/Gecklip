#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
classes=$(mktemp -d .check.XXXXXXXX)
trap 'rm -rf "$classes"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$classes" app/src/main/java/io/gecklip/browser/TabNavigation.java checks/NavigationCheck.java app/src/main/java/io/gecklip/browser/ScrollBars.java checks/ScrollCheck.java app/src/main/java/io/gecklip/browser/FeatureRules.java checks/FeatureCheck.java app/src/main/java/io/gecklip/browser/UrlPolicy.java checks/SecurityCheck.java app/src/main/java/io/gecklip/browser/SniPacketCodec.java checks/SniBypassCheck.java app/src/main/java/io/gecklip/browser/MediaRules.java checks/MediaCheck.java
java -ea -cp "$classes" io.gecklip.browser.NavigationCheck
java -ea -cp "$classes" io.gecklip.browser.ScrollCheck
java -ea -cp "$classes" io.gecklip.browser.FeatureCheck
java -ea -cp "$classes" io.gecklip.browser.SecurityCheck
java -ea -cp "$classes" io.gecklip.browser.SniBypassCheck
java -ea -cp "$classes" io.gecklip.browser.MediaCheck
