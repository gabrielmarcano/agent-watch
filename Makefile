.PHONY: build bridge relay relay-linux app install-app app-test dist-mac restart test vet fmt check check-versions clean
.PHONY: config configure-bridge deploy-relay publish-android pull-reports clear-reports watchos-config _need-bridge-env _need-deploy-env _need-watchos-env

# ── Component versions: VERSIONS ──────────────────────────────────────────
# The rules are in VERSIONS. A value given on the command line wins, e.g.
# make bridge BRIDGE_VERSION=0.0.0-test.
-include VERSIONS
need-version = $(if $(strip $($(1))),,$(error $(1) is not set: VERSIONS is missing or incomplete))
BRIDGE_LDFLAGS = -s -w -X main.version=$(BRIDGE_VERSION)
RELAY_LDFLAGS = -s -w -X main.version=$(RELAY_VERSION)
UNAME_S := $(shell uname -s)

# ── Shared configuration: agent-watch.env ─────────────────────────────────
# The one file a deployment edits (agent-watch.env.example documents it).
# Included for the guards below only: recipes never expand AW_HOST_TOKEN,
# the programs they run read it from the file themselves.
AW_ENV_FILE ?= agent-watch.env
-include $(AW_ENV_FILE)
AWENV := tools/config/awenv.sh
WATCHOS_XCCONFIG ?= watchos-app/Config.generated.xcconfig

need-env = $(if $(wildcard $(AW_ENV_FILE)),,$(error $(AW_ENV_FILE) not found: run `make config` first))
need-key = $(if $(strip $($(1))),,$(error $(1) is not set in $(AW_ENV_FILE)))
need-domain = $(call need-key,AW_RELAY_DOMAIN)$(if $(filter relay.example.com,$(strip $(AW_RELAY_DOMAIN))),$(error AW_RELAY_DOMAIN in $(AW_ENV_FILE) is still the example value: set your relay's host name))

build: bridge relay

bridge:
	@:$(call need-version,BRIDGE_VERSION)
	CGO_ENABLED=0 go build -ldflags "$(BRIDGE_LDFLAGS)" -o bin/agent-watch-bridge ./cmd/bridge

relay:
	@:$(call need-version,RELAY_VERSION)
	CGO_ENABLED=0 go build -ldflags "$(RELAY_LDFLAGS)" -o bin/agent-watch-relay ./cmd/relay

relay-linux:
	@:$(call need-version,RELAY_VERSION)
	CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -ldflags "$(RELAY_LDFLAGS)" -o bin/agent-watch-relay-linux-amd64 ./cmd/relay

# Unified macOS Bridge app bundle ("bin/Agent Watch Bridge.app"), universal
# UI + embedded universal bridge helper, stamped with BRIDGE_VERSION.
app:
ifeq ($(UNAME_S),Darwin)
	@:$(call need-version,BRIDGE_VERSION)
	BRIDGE_VERSION=$(BRIDGE_VERSION) ./cmd/bridge/macos/build.sh
else
	@echo "app: Agent Watch Bridge.app only builds on macOS" >&2; exit 1
endif

# Build and install Agent Watch Bridge.app to /Applications and relaunch it.
install-app: app
ifeq ($(UNAME_S),Darwin)
	@pkill -TERM -f "Agent Watch Bridge.app/Contents/MacOS/Agent Watch Bridge" 2>/dev/null || true
	@for i in 1 2 3 4 5 6 7 8 9 10; do \
		pgrep -f "Agent Watch Bridge.app/Contents/MacOS/Agent Watch Bridge" >/dev/null || break; \
		sleep 0.5; \
	done
	rm -rf "/Applications/Agent Watch Bridge.app"
	cp -R "bin/Agent Watch Bridge.app" "/Applications/Agent Watch Bridge.app"
	open "/Applications/Agent Watch Bridge.app"
else
	@echo "install-app: only supported on macOS" >&2; exit 1
endif

# Packages Agent Watch Bridge.app into both .zip and .dmg in bin/.
dist-mac: app
ifeq ($(UNAME_S),Darwin)
	@:$(call need-version,BRIDGE_VERSION)
	./cmd/bridge/macos/package.sh "bin/Agent Watch Bridge.app" bin
else
	@echo "dist-mac: packaging only runs on macOS" >&2; exit 1
endif

# Tests the macOS app's decision logic (cmd/bridge/macos/BarLogic.swift) with a
# swiftc-built harness. Runs the freshly built CLI with HOME set to an empty
# temp dir: never launches the app or reads the real home.
ifeq ($(UNAME_S),Darwin)
app-test:
	@tmp="$$(mktemp -d)"; trap 'rm -rf "$$tmp"' EXIT; \
	mkdir "$$tmp/home" && \
	CGO_ENABLED=0 go build -o "$$tmp/agent-watch-bridge" ./cmd/bridge && \
	swiftc -swift-version 6 -framework AppKit -framework SwiftUI cmd/bridge/macos/BarLogic.swift cmd/bridge/macos/SettingsWindow.swift cmd/bridge/macos/Tests/main.swift -o "$$tmp/apptests" && \
	"$$tmp/apptests" "$$tmp/agent-watch-bridge" "$$tmp/home"
else
app-test:
	@echo "app-test: Agent Watch Bridge.app tests only run on macOS" >&2; exit 1
endif

# Rebuild and restart the bridge: on macOS rebuilds and reinstalls
# /Applications/Agent Watch Bridge.app; on Linux rebuilds bin/agent-watch-bridge
# and restarts the systemd --user service.
ifeq ($(UNAME_S),Darwin)
restart: install-app
else
restart: bridge
	./bin/agent-watch-bridge restart
endif

# Create agent-watch.env from the example (mode 0600) and generate
# AW_HOST_TOKEN if it is empty. Safe to re-run: it never replaces a token.
config:
	@$(AWENV) init $(AW_ENV_FILE) agent-watch.env.example
	@echo "next: set AW_RELAY_DOMAIN and AW_RELAY_SSH in $(AW_ENV_FILE) (docs/GUIDE.md, Setup Guide)"

# Write the bridge config (relay URL + host token) from agent-watch.env, then
# `make restart`. configure rewrites the whole config.toml: pass the optional
# settings again, e.g. make configure-bridge ARGS="--claude-config-dir ~/work/claude-profile".
configure-bridge: _need-bridge-env bridge
	./bin/agent-watch-bridge configure --env-file $(AW_ENV_FILE) $(ARGS)

_need-bridge-env:
	@:$(call need-env)$(call need-domain)$(call need-key,AW_HOST_TOKEN)

# Deploy the relay to AW_RELAY_SSH (with AW_RELAY_SSH_OPTS). ARGS=--sync-env
# also copies the relay keys of agent-watch.env into the server's env file.
deploy-relay: _need-deploy-env
	AW_ENV_FILE=$(AW_ENV_FILE) deploy/relay/deploy.sh $(ARGS)

_need-deploy-env:
	@:$(call need-env)$(call need-key,AW_RELAY_SSH)

# Build both Android release APKs and publish them to the relay's
# AW_UPDATE_DIR (docs/GUIDE.md § Android updates; keystore.properties is the
# owner's git-ignored release key).
publish-android: _need-deploy-env
	AW_ENV_FILE=$(AW_ENV_FILE) deploy/relay/publish-android.sh

# Pull private mobile bug reports from the relay into .scratch/bug-reports/.
pull-reports: _need-deploy-env
	AW_ENV_FILE=$(AW_ENV_FILE) deploy/relay/pull-reports.sh

# Clear resolved bug reports on the relay (pass REPORT=<id> for one, or omit for all).
clear-reports: _need-deploy-env
	AW_ENV_FILE=$(AW_ENV_FILE) deploy/relay/pull-reports.sh --clear $(REPORT)

# Generate the git-ignored watchOS xcconfig (relay URL, bundle id):
# docs/reference/contracts.md §7.
watchos-config: _need-watchos-env
	@$(AWENV) xcconfig $(AW_ENV_FILE) $(WATCHOS_XCCONFIG)
	@echo "wrote $(WATCHOS_XCCONFIG)"

_need-watchos-env:
	@:$(call need-env)$(call need-domain)

test:
	go test -race ./...

vet:
	go vet ./...

fmt:
	gofmt -l -w cmd pkg

# VERSIONS is well formed. Also part of `make test`.
check-versions:
	go test -count=1 -run 'TestVersionsFile' ./pkg/buildinfo/

check: fmt vet check-versions test

clean:
	rm -rf bin
