JAVA_HOME := /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
ANDROID_HOME := /opt/homebrew/share/android-commandlinetools
ADB := $(shell which adb || echo /Users/matias/platform-tools/adb)
RELEASE_APK := app/build/outputs/apk/release/app-release.apk
DEBUG_APK := app/build/outputs/apk/debug/app-debug.apk
PACKAGE := app.podcaster

.PHONY: build build-debug install run deploy deploy-debug test clean logs

build:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew :app:assembleRelease

build-debug:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew :app:assembleDebug

install: build
	$(ADB) install -r $(RELEASE_APK)

run:
	$(ADB) shell monkey -p $(PACKAGE) -c android.intent.category.LAUNCHER 1

deploy: install run

deploy-debug: build-debug
	$(ADB) install -r $(DEBUG_APK)
	$(ADB) shell monkey -p $(PACKAGE) -c android.intent.category.LAUNCHER 1

test:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew :app:testDebugUnitTest

logs:
	$(ADB) logcat -s Podcaster:V AndroidRuntime:E

clean:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew clean
