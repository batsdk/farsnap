# Farsnap — common dev commands. `make` lists them.

ADB := $(or $(ANDROID_HOME),$(HOME)/Library/Android/sdk)/platform-tools/adb
PKG := app.farsnap
APK := android/app/build/outputs/apk/debug/app-debug.apk

# Serial of the first connected Samsung (matched by manufacturer, not model name).
SAMSUNG = $(shell for s in $$($(ADB) devices | awk 'NR>1 && $$2=="device" {print $$1}'); do \
	[ "$$($(ADB) -s $$s shell getprop ro.product.manufacturer | tr -d '\r')" = samsung ] && echo $$s && break; done)
EMULATOR = $(shell $(ADB) devices | awk 'NR>1 && $$2=="device" && $$1 ~ /^emulator-/ {print $$1; exit}')

.PHONY: help build samsung emu emulator all link link-rev pair pair-rev logs devices clean

help: ## Show commands
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F ':.*## ' '{printf "  make %-10s %s\n", $$1, $$2}'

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
# address swapped for the USB route and the Wi-Fi Direct credentials removed.
pair: ## Samsung = camera: send its QR link to the emulator remote (after make all)
	@uri=$$($(ADB) -s $(SAMSUNG) logcat -d -s FarsnapCamera:I | grep -o 'farsnap://pair[^ ]*' | tail -1); \
	[ -n "$$uri" ] || { echo "Open 'Be the camera' on the Samsung first."; exit 1; }; \
	dev=$$(echo "$$uri" | sed -E 's/host=[^&]*/host=10.0.2.2/; s/&(ssid|pass|sec)=[^&]*//g'); \
	$(ADB) -s $(EMULATOR) shell am start -a android.intent.action.VIEW -d "'$$dev'" >/dev/null && echo "Emulator remote connecting to the Samsung"

pair-rev: ## Emulator = camera: send its QR link to the Samsung remote (after make link-rev)
	@uri=$$($(ADB) -s $(EMULATOR) logcat -d -s FarsnapCamera:I | grep -o 'farsnap://pair[^ ]*' | tail -1); \
	[ -n "$$uri" ] || { echo "Open 'Be the camera' on the emulator first."; exit 1; }; \
	dev=$$(echo "$$uri" | sed -E 's/host=[^&]*/host=127.0.0.1/; s/&(ssid|pass|sec)=[^&]*//g'); \
	$(ADB) -s $(SAMSUNG) shell am start -a android.intent.action.VIEW -d "'$$dev'" >/dev/null && echo "Samsung remote connecting to the emulator"

logs: ## Logcat from the Samsung
	@scripts/dev.sh logs $(SAMSUNG)

devices: ## List connected devices
	@scripts/dev.sh devices

clean: ## Delete build outputs
	@cd android && ./gradlew clean -q
