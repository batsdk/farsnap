# Farsnap — common dev commands. `make` lists them.

ADB := $(or $(ANDROID_HOME),$(HOME)/Library/Android/sdk)/platform-tools/adb
PKG := app.farsnap
APK := android/app/build/outputs/apk/debug/app-debug.apk

# Serial of the first connected Samsung (matched by manufacturer, not model name).
SAMSUNG = $(shell for s in $$($(ADB) devices | awk 'NR>1 && $$2=="device" {print $$1}'); do \
	[ "$$($(ADB) -s $$s shell getprop ro.product.manufacturer | tr -d '\r')" = samsung ] && echo $$s && break; done)
EMULATOR = $(shell $(ADB) devices | awk 'NR>1 && $$2=="device" && $$1 ~ /^emulator-/ {print $$1; exit}')

.PHONY: help build samsung emu emulator all link link-rev logs devices clean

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

logs: ## Logcat from the Samsung
	@scripts/dev.sh logs $(SAMSUNG)

devices: ## List connected devices
	@scripts/dev.sh devices

clean: ## Delete build outputs
	@cd android && ./gradlew clean -q
