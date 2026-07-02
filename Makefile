.PHONY: up down logs test sim seed clean

up:            ## Build & start postgres, gateway, dashboard
	docker compose up --build -d postgres gateway dashboard

down:          ## Stop everything
	docker compose down

logs:          ## Tail gateway logs
	docker compose logs -f gateway

# make sim SCENARIO=partial-fill   (full-fill|partial-fill|cancel|cancel-reject|reject|soak)
SCENARIO ?= partial-fill
sim:           ## Run a trading scenario against the gateway
	docker compose run --rm sim-client --scenario $(SCENARIO)

test:          ## Gateway unit + integration tests
	cd gateway && mvn verify

clean:         ## Remove volumes and build artifacts
	docker compose down -v
	rm -rf gateway/target gateway/data sim-client/data dashboard/dist dashboard/node_modules
