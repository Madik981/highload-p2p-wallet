COMPOSE := docker compose
COUNT ?= 1000
CONCURRENCY ?= 32

.PHONY: up infra down status demo consistency audit load db kafka

up:
	$(COMPOSE) up -d --build

infra:
	$(COMPOSE) stop api relay worker
	$(COMPOSE) -f compose.yaml -f compose.local.yaml up -d leader1 leader2 leader3 follower1 follower2 follower3 relay-db worker-db kafka1 kafka2 kafka3 topic

down:
	$(COMPOSE) down

status:
	$(COMPOSE) ps -a

demo:
	$(COMPOSE) run --rm --build checks scenarios

consistency audit:
	$(COMPOSE) run --rm --build checks $@

load:
	$(COMPOSE) run --rm --build checks load $(COUNT) $(CONCURRENCY)

db:
	$(COMPOSE) exec -T leader1 mariadb -uwallet -pwallet_demo wallet -e "SHOW GLOBAL STATUS LIKE 'wsrep_cluster_size'; SELECT count(*) AS pending FROM outbox WHERE dispatched_at IS NULL"
	$(COMPOSE) exec -T relay-db psql -U postgres -d relay -c "SELECT count(*) AS pending FROM deliveries WHERE published_at IS NULL"
	$(COMPOSE) exec -T worker-db psql -U postgres -d worker -c "SELECT count(*) AS received FROM notifications"

kafka:
	$(COMPOSE) exec -T kafka1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka1:9092 --describe --topic transfers.v1
