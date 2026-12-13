COMPOSE := docker compose
COUNT ?= 1000
CONCURRENCY ?= 32

.PHONY: up infra down status demo load db kafka

up:
	$(COMPOSE) up -d --build

infra:
	$(COMPOSE) stop api relay worker
	$(COMPOSE) -f compose.yaml -f compose.local.yaml up -d primary replica kafka1 kafka2 kafka3 topic

down:
	$(COMPOSE) down

status:
	$(COMPOSE) ps -a

demo:
	$(COMPOSE) run --rm --build checks scenarios

load:
	$(COMPOSE) run --rm --build checks load $(COUNT) $(CONCURRENCY)

db:
	$(COMPOSE) exec -T primary psql -U postgres -d wallet -c "SELECT application_name, state, sync_state FROM pg_stat_replication" -c "SELECT count(*) AS pending FROM outbox WHERE published_at IS NULL"

kafka:
	$(COMPOSE) exec -T kafka1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka1:9092 --describe --topic transfers.v1
