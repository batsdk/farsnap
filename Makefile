# Farsnap — common dev commands. `make` lists them.

ADB := $(or $(ANDROID_HOME),$(HOME)/Library/Android/sdk)/platform-tools/adb
PKG := app.farsnap
APK := android/app/build/outputs/apk/debug/app-debug.apk

# Serial of the first connected Samsung (matched by manufacturer, not model name).
SAMSUNG = $(shell for s in $$($(ADB) devices | awk 'NR>1 && $$2=="device" {print $$1}'); do \
	[ "$$($(ADB) -s $$s shell getprop ro.product.manufacturer | tr -d '\r')" = samsung ] && echo $$s && break; done)
EMULATOR = $(shell $(ADB) devices | awk 'NR>1 && $$2=="device" && $$1 ~ /^emulator-/ {print $$1; exit}')

.PHONY: help build samsung camera emu emulator all link link-rev pair pair-rev p2p relay slow test logs devices clean

help: ## Show commands
	@grep -E '^[a-z0-9-]+:.*## ' $(MAKEFILE_LIST) | awk -F ':.*## ' '{printf "  make %-10s %s\n", $$1, $$2}'

build: ## Build debug APK
	@scripts/dev.sh build

samsung: build ## Build, install and open Farsnap on your Samsung
	@serial="$(SAMSUNG)"; \
	if [ -z "$$serial" ]; then \
		echo "No Samsung found. Plug it in via USB, enable Developer options > USB debugging,"; \
		echo "and tap Allow on the phone. Then run: make samsung"; exit 1; fi; \
	$(ADB) -s $$serial install -r $(APK) >/dev/null && \
	$(ADB) -s $$serial shell am start -n $(PKG)/.MainActivity >/dev/null && \
	echo "Farsnap opened on $$($(ADB) -s $$serial shell getprop ro.product.model | tr -d '\r') ($$serial)"

camera: ## Open Farsnap straight into camera mode on the Samsung
	@$(ADB) -s $(SAMSUNG) shell am start -S -n $(PKG)/.MainActivity --es app.farsnap.route camera >/dev/null && echo "Samsung: camera mode"

emu: ## Boot the emulator
	@scripts/dev.sh emu

emulator: build ## Build, install and open Farsnap on the emulator
	@[ -n "$(EMULATOR)" ] || { echo "Emulator not running. Run: make emu"; exit 1; }
	@scripts/dev.sh install $(EMULATOR)

all: ## Install on Samsung + emulator, open both, and link them (Samsung = camera)
	@scripts/dev.sh install
	@[ -z "$(EMULATOR)" ] || scripts/dev.sh link

link: ## Samsung = camera, emulator = remote (connect to 10.0.2.2:47820)
	@scripts/dev.sh link

link-rev: ## Emulator = camera, Samsung = remote (connect to 127.0.0.1:47820)
	@scripts/dev.sh link-rev

# The emulator can't scan a QR or join Wi-Fi Direct, so hand it the camera's QR link with the
# address swapped for the USB route and the Wi-Fi Direct credentials removed. The camera writes the
# link to its cache (readable with run-as on debug builds); logcat is too noisy on Samsung to rely on.
# `am start -S` cold-starts the remote: right after a reinstall, Android 17 parks a system "app updated"
# screen in the task that swallows the first link delivered to the running app.
PORT ?= 47820
PAIRING_URI = $(ADB) -s $(1) shell run-as $(PKG) cat cache/pairing-uri.txt 2>/dev/null
pair: ## Samsung = camera: send its QR link to the emulator remote (after make all)
	@uri=$$($(call PAIRING_URI,$(SAMSUNG))); \
	[ -n "$$uri" ] || { echo "Open 'Be the camera' on the Samsung first."; exit 1; }; \
	dev=$$(echo "$$uri" | sed -E 's/host=[^&]*/host=10.0.2.2/; s/port=[0-9]*/port=$(PORT)/; s/&(ssid|pass|sec)=[^&]*//g'); \
	$(ADB) -s $(EMULATOR) shell am start -S -n $(PKG)/.MainActivity -a android.intent.action.VIEW -d "'$$dev'" >/dev/null && echo "Emulator remote connecting to the Samsung"

pair-rev: ## Emulator = camera: send its QR link to the Samsung remote (after make link-rev)
	@uri=$$($(call PAIRING_URI,$(EMULATOR))); \
	[ -n "$$uri" ] || { echo "Open 'Be the camera' on the emulator first."; exit 1; }; \
	dev=$$(echo "$$uri" | sed -E 's/host=[^&]*/host=127.0.0.1/; s/&(ssid|pass|sec)=[^&]*//g'); \
	$(ADB) -s $(SAMSUNG) shell am start -S -n $(PKG)/.MainActivity -a android.intent.action.VIEW -d "'$$dev'" >/dev/null && echo "Samsung remote connecting to the emulator"

p2p: ## Two USB phones, real Wi-Fi Direct QR join (CAMERA=… REMOTE=… to pick; NO_INSTALL=1 to skip install)
	@scripts/p2p_check.sh

relay: ## Throttling relay for adaptive-quality tests; then `make pair PORT=47821` and `make slow`
	@python3 -I scripts/slow_relay.py --kbps $(or $(KBPS),600)

slow: ## Toggle the relay between slow and full speed
	@pkill -USR1 -f scripts/slow_relay.py && echo "Relay toggled (see its output)"

test: ## Run JVM unit tests
	@cd android && JAVA_HOME="$${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}" ./gradlew testDebugUnitTest -q --console=plain && echo "Tests passed"

logs: ## Logcat from the Samsung
	@scripts/dev.sh logs $(SAMSUNG)

devices: ## List connected devices
	@scripts/dev.sh devices

clean: ## Delete build outputs
	@cd android && ./gradlew clean -q
