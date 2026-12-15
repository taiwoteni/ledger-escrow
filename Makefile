# The same commands as every repo built from repo-starter.

-include .env
export

.PHONY: help up down test lint format smoke bench seed run

help: ## List the commands
	@grep -E '^[a-z]+:.*## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  make %-7s %s\n", $$1, $$2}'

up: ## Build the app, start app and Postgres, wait until healthy
	docker compose up -d --build --wait

down: ## Stop the stack (data is kept; `docker compose down -v` drops it)
	docker compose down

test: ## Unit and integration tests (Testcontainers), format, static analysis, coverage
	./mvnw -B verify

lint: ## Format check plus the Definition of Done check
	./mvnw -B -q spotless:check
	./scripts/check-dod.sh

format: ## Apply the formatter
	./mvnw -B -q spotless:apply

smoke: ## Start the full stack, call the API, stop it
	./scripts/smoke.sh

run: ## Run locally against a throwaway Postgres container
	./mvnw spring-boot:test-run

bench: ## 10,000 transfers from 50 threads over HTTP, then reconciliation (writes target/bench-result.md)
	./mvnw -B test -Dgroups=bench -Dsurefire.excludedGroups= -Djacoco.skip=true

seed: ## Load demo accounts, transfers and escrows through the API (stack must be up)
	./scripts/seed.sh
