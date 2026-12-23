#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
abi=${1:-arm64-v8a}
case "$abi" in arm64-v8a|x86_64) ;; *) exit 2 ;; esac
project=.tmp/ps2-probe-$abi
main=$project/app/src/main
mkdir -p "$main"/{java,assets,jniLibs/"$abi"}
cp settings.gradle build.gradle gradle.properties "$project"
cp -r gradle "$project/"
cp .tmp/ps2/"$abi"/libplay_libretro_android.so "$main/jniLibs/$abi/"
cp .tmp/ps2/License.txt "$main/assets/"
cp scripts/ps2/Probe.kt "$main/java/"
python3 scripts/ps2/probe.py "$main/assets/probe.elf"
cat > "$main/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:label="BitCaster PS2 Probe" android:allowBackup="false"
        android:theme="@android:style/Theme.Material.NoActionBar.Fullscreen">
        <activity android:name=".Probe" android:exported="true" android:screenOrientation="landscape">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
XML
cat > "$project/app/build.gradle" <<'GRADLE'
plugins {
    id 'com.android.application'
    id 'org.jetbrains.kotlin.android'
}
android {
    namespace 'dev.bitcaster.ps2probe'
    compileSdk 36
    defaultConfig {
        minSdk 29
        targetSdk 36
        ndk { abiFilters project.property("probeAbi") }
    }
    compileOptions {
        sourceCompatibility JavaVersion.VERSION_17
        targetCompatibility JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(21) }
    kotlinOptions { jvmTarget = '17' }
}
dependencies {
    implementation 'com.github.Swordfish90:LibretroDroid:0.14.0'
    implementation 'androidx.activity:activity-ktx:1.10.1'
    implementation 'androidx.lifecycle:lifecycle-runtime-ktx:2.9.1'
}
GRADLE
./gradlew -p "$project" -PprobeAbi="$abi" :app:assembleDebug
cp "$project/app/build/outputs/apk/debug/app-debug.apk" .tmp/ps2/"$abi"/BitCaster-PS2-Probe.apk
