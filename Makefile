JAVA_HOME := /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
ANDROID_HOME := /opt/homebrew/share/android-commandlinetools
ADB := $(shell which adb || echo /Users/matias/platform-tools/adb)
APK := app/build/outputs/apk/debug/app-debug.apk
PACKAGE := app.podcaster

.PHONY: build install run deploy test clean logs

build:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew :app:assembleDebug

install: build
	$(ADB) install -r $(APK)

run:
	$(ADB) shell monkey -p $(PACKAGE) -c android.intent.category.LAUNCHER 1

deploy: install run

test:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew :app:testDebugUnitTest

logs:
	$(ADB) logcat -s Podcaster:V AndroidRuntime:E

clean:
	JAVA_HOME=$(JAVA_HOME) ANDROID_HOME=$(ANDROID_HOME) ./gradlew clean
