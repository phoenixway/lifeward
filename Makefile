.DEFAULT_GOAL := install-release

ADB ?= adb
GRADLEW ?= ./gradlew
SERIAL ?= $(ANDROID_SERIAL)
export SERIAL

RELEASE_APK := app/build/outputs/apk/release/app-release.apk

.PHONY: release-apk install-release sign-cloud-release

sign-cloud-release:
	sh tools/sign-cloud-release.sh "$(RUN_ID)"

release-apk:
	sh tools/release-signing.sh
	$(GRADLEW) :app:assembleRelease
	@test -s "$(RELEASE_APK)" || { printf '%s\n' 'Підписаний release APK не знайдено.' >&2; exit 1; }

install-release: release-apk
	@sh tools/install-release.sh "$(RELEASE_APK)" $(ADB)
