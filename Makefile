# The T3 Peer Android app.
#
# `make apk` builds the debug APK, `make apk-test` runs the app's unit tests.
# The build needs a JDK 17 or newer and an Android SDK with platform 35, named
# by ANDROID_HOME. The APK lands in apps/android/app/build/outputs/apk/debug.
#
# The same job can run on a box over ssh, for whoever `REMOTE_HOST` names. The
# box needs the Android SDK, and `REMOTE_SDK` says where it is. Nothing is
# hard-coded: a host that is gone costs every caller a two-minute ssh timeout
# before it says so.
#
#   make apk-remote      REMOTE_HOST=root@<box> REMOTE_SDK=/root/Android/Sdk
#   make apk-test-remote REMOTE_HOST=root@<box> REMOTE_SDK=/root/Android/Sdk

APK := apps/android/app/build/outputs/apk/debug/app-debug.apk

# The box to build on, as user@host. There is no default any more.
REMOTE_HOST ?=
REMOTE_KEY  ?= $(HOME)/.ssh/localinfra
REMOTE_DIR  ?= /root/t3build

# The Android SDK on the remote box. Empty means the box has none, and the
# guard says so at once.
REMOTE_SDK ?=

# The debug keystore the APK is signed with. Android refuses to install an
# update whose signature differs from the installed app's, so a build on
# another box has to sign with the same key this machine uses. It travels to
# the box with the tree.
DEBUG_KEYSTORE ?= $(HOME)/.android/debug.keystore

# The Android SDK on this machine, for the local build. `apk` writes it into
# apps/android/local.properties when that file is absent, so the build finds
# the SDK without the caller exporting ANDROID_HOME. The file is gitignored
# and `sync` never pushes it, because it names one machine's SDK.
LOCAL_SDK ?= $(HOME)/Android/Sdk

# Every ssh call is capped: a box that takes the connection and never sends a
# banner is an error in REMOTE_TIMEOUT seconds, not a hang. The cap has to be
# generous enough for a box under load to answer a trivial command at all.
REMOTE_TIMEOUT ?= 120

# The cap on the tree transfer to the box.
REMOTE_TRANSFER_TIMEOUT ?= 600

# The cap on the whole remote job, in seconds.
REMOTE_BUILD_TIMEOUT ?= 7200

# The scripts read these, so they get the same values the Makefile has.
export REMOTE_HOST REMOTE_KEY REMOTE_DIR REMOTE_SDK REMOTE_TIMEOUT REMOTE_BUILD_TIMEOUT

.PHONY: help apk apk-remote apk-test apk-test-remote apk-clean remote-check sync

help:
	@echo "Targets:"
	@echo "  apk               build the debug APK here"
	@echo "  apk-remote        build it on a box over ssh (REMOTE_HOST, REMOTE_SDK)"
	@echo "  apk-test          run the app's unit tests here"
	@echo "  apk-test-remote   run them on a box over ssh (REMOTE_HOST, REMOTE_SDK)"
	@echo "  remote-check      report what a box over ssh has (REMOTE_HOST)"
	@echo "  sync              push the working tree to a box over ssh (REMOTE_HOST)"

apk:
	@[ -f apps/android/local.properties ] || echo "sdk.dir=$(LOCAL_SDK)" > apps/android/local.properties
	cd apps/android && ./gradlew assembleDebug -PdebugKeystore=$(DEBUG_KEYSTORE)
	@echo "APK: $(APK)"

apk-test:
	cd apps/android && ./gradlew testDebugUnitTest

apk-clean:
	cd apps/android && ./gradlew clean

# What a remote box has, so a new one can be wired up without guessing.
remote-check:
	@scripts/remote-check.sh

# Pushes the peer app's tree to a box over ssh. The build outputs and the
# caches stay behind: the box builds its own, and they are large. The debug
# keystore goes with it, so the box signs the APK with the key this machine
# uses and the result installs over the app already on the phone.
sync:
	@test -n "$(REMOTE_HOST)" || { echo "REMOTE_HOST is not set — name the box."; exit 2; }
	@test -f "$(DEBUG_KEYSTORE)" || { echo "no debug keystore at $(DEBUG_KEYSTORE) — Android needs one to sign the APK."; exit 2; }
	@timeout $(REMOTE_TIMEOUT) ssh -i $(REMOTE_KEY) -o ConnectTimeout=$(REMOTE_TIMEOUT) $(REMOTE_HOST) 'mkdir -p $(REMOTE_DIR)/apps/android'
	@tar -czf - --exclude=./apps/android/app/build --exclude=./apps/android/.gradle \
		--exclude=./apps/android/local.properties --exclude=./node_modules --exclude=./.git \
		./apps/android \
		| timeout $(REMOTE_TRANSFER_TIMEOUT) ssh -i $(REMOTE_KEY) $(REMOTE_HOST) 'tar -xzf - -C $(REMOTE_DIR)'
	@scp -i $(REMOTE_KEY) $(DEBUG_KEYSTORE) $(REMOTE_HOST):$(REMOTE_DIR)/.debug.keystore
	@timeout $(REMOTE_TIMEOUT) ssh -i $(REMOTE_KEY) $(REMOTE_HOST) 'chmod 600 $(REMOTE_DIR)/.debug.keystore'
	@echo "pushed to $(REMOTE_HOST):$(REMOTE_DIR)"

# The debug APK on a box over ssh. The box needs the Android SDK, and
# REMOTE_SDK says where it is: `sync` never pushes apps/android/local.properties,
# because it names one machine's SDK. The keystore travels with the tree, so the
# APK is signed with the key the phone already has the app installed under.
#
# The Kotlin incremental cache is dropped first: the compiler's daemon dies on a
# loaded box, and the cache it leaves behind makes the next build resolve
# symbols that are plainly there.
apk-remote: sdk-guard sync
	@scripts/remote-build.sh apk 'rm -rf apps/android/app/build/kotlin && echo sdk.dir=$(REMOTE_SDK) > apps/android/local.properties && cd apps/android && ./gradlew assembleDebug -PdebugKeystore=$(REMOTE_DIR)/.debug.keystore --no-daemon --console=plain'
	@mkdir -p $(dir $(APK))
	@scp -i $(REMOTE_KEY) $(REMOTE_HOST):$(REMOTE_DIR)/$(APK) $(APK)
	@scripts/verify-apk.sh $(APK) $(REMOTE_HOST) $(REMOTE_KEY) $(REMOTE_DIR)/$(APK)
	@echo "APK: $(APK)"

# The app's unit tests on a box over ssh. The Kotlin incremental cache is
# dropped first, for the reason the APK build gives.
apk-test-remote: sdk-guard sync
	@scripts/remote-build.sh apk-test 'rm -rf apps/android/app/build/kotlin && echo sdk.dir=$(REMOTE_SDK) > apps/android/local.properties && cd apps/android && ./gradlew testDebugUnitTest --no-daemon --console=plain'

# Checked before the tree is pushed, so a box without the SDK is said so at once.
sdk-guard:
	@test -n "$(REMOTE_SDK)" || { echo "REMOTE_SDK is not set — the Android SDK path on the box."; \
		echo "The CI runner has no SDK, so the APK is built here: make apk"; exit 2; }
