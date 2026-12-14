# GNU Make and POSIX sh (Git for Windows provides sh.exe).
ifeq ($(OS),Windows_NT)
SHELL := C:/Program Files/Git/bin/sh.exe
export MSYS_NO_PATHCONV := 1
else
SHELL := /bin/sh
endif
.SHELLFLAGS := -eu -c
.ONESHELL:
.NOTPARALLEL:

COMPOSE := docker compose
COUNT ?= 1000
CONCURRENCY ?= 32

.PHONY: up infra down status demo consistency audit load db kafka help build-checks auth defense replication quorum galera-quorum
CHECKS := $(COMPOSE) run --rm -T checks
WALLET := mariadb -uwallet -pwallet_demo wallet
FOLLOWER := mariadb -uroot -pfollower_demo
NEW_KEY := $(COMPOSE) exec -T leader1 $(WALLET) -Nse "SELECT UUID()"

up:
	$(COMPOSE) up -d --build

infra:
	$(COMPOSE) stop api relay worker
	$(COMPOSE) -f compose.yaml -f compose.local.yaml up -d leader1 leader2 leader3 follower1 follower2 follower3 relay-db worker-db kafka1 kafka2 kafka3 topic

down:
	$(COMPOSE) down

status:
	$(COMPOSE) ps -a

build-checks:
	$(COMPOSE) --profile checks build -q checks

demo: build-checks
	$(CHECKS) scenarios

auth consistency audit: build-checks
	$(CHECKS) $@

load: build-checks
	$(CHECKS) load $(COUNT) $(CONCURRENCY)

db:
	$(COMPOSE) exec -T leader1 mariadb -uwallet -pwallet_demo wallet -e "SHOW GLOBAL STATUS LIKE 'wsrep_cluster_size'; SELECT count(*) AS pending FROM outbox WHERE dispatched_at IS NULL"
	$(COMPOSE) exec -T relay-db psql -U postgres -d relay -c "SELECT count(*) AS pending FROM deliveries WHERE published_at IS NULL"
	$(COMPOSE) exec -T worker-db psql -U postgres -d worker -c "SELECT count(*) AS received FROM notifications"

kafka:
	$(COMPOSE) exec -T kafka1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka1:9092 --describe --topic transfers.v1

help:
	@echo 'make up | infra | down | status | db | kafka'
	echo 'make auth | defense | demo | consistency | audit | load COUNT=1000 CONCURRENCY=32'
	echo 'make replication | quorum | galera-quorum'

# One UUID links the three HTTP requests and all three databases.
defense: build-checks
	@key=$$($(NEW_KEY))
	$(CHECKS) defense "$$key"
	echo 'Galera: receipt and ledger on leader3'
	$(COMPOSE) exec -T leader3 $(WALLET) -e "SELECT id, sender_id, recipient_id, amount_minor FROM transfers WHERE id='$$key'; SELECT account_id, id AS account_seq, delta_minor FROM ledger_entries WHERE transfer_id='$$key' ORDER BY account_id;"
	echo 'Outbox and relay: compare payloads in hex'
	$(COMPOSE) exec -T leader1 $(WALLET) -e "SELECT transfer_id, dispatched_at, LOWER(HEX(payload)) AS protobuf FROM outbox WHERE transfer_id='$$key';"
	$(COMPOSE) exec -T relay-db psql -U postgres -d relay -c "SELECT transfer_id, published_at, encode(payload,'hex') AS protobuf FROM deliveries WHERE transfer_id='$$key'"
	echo 'Worker: consumed partition, offset and result'
	$(COMPOSE) exec -T worker-db psql -U postgres -d worker -c "SELECT transfer_id, recipient_id, amount_minor, needs_review, review_reason, reviewed_at, partition_id, kafka_offset FROM notifications WHERE transfer_id='$$key'"

# Use one shell per recipe so the cleanup trap survives failed checks.
replication: build-checks
	@for n in 1 2 3; do
		status=$$($(COMPOSE) exec -T follower$$n $(FOLLOWER) -e 'SHOW SLAVE STATUS\G')
		for field in "Master_Host: leader$$n" 'Slave_IO_Running: Yes' 'Slave_SQL_Running: Yes'; do
			echo "$$status" | grep -Eq "^[[:space:]]*$$field[[:space:]]*$$" || {
				echo "follower$$n: expected $$field" >&2
				exit 1
			}
		done
		echo "leader$$n -> follower$$n: IO and SQL running"
	done
	key=$$($(NEW_KEY))
	resume() { $(COMPOSE) exec -T follower2 $(FOLLOWER) -e 'START SLAVE SQL_THREAD'; }
	trap 'exit 1' HUP INT TERM
	trap resume EXIT
	$(COMPOSE) exec -T follower2 $(FOLLOWER) -e 'STOP SLAVE SQL_THREAD'
	$(CHECKS) replica-lag "$$key"
	resume
	trap - EXIT
	$(CHECKS) replica-caught-up "$$key"

quorum: build-checks
	@key=$$($(NEW_KEY))
	restore() { $(COMPOSE) start kafka2 kafka3; }
	trap 'exit 1' HUP INT TERM
	trap restore EXIT
	$(COMPOSE) stop kafka2 kafka3
	$(CHECKS) kafka-pending "$$key"
	restore
	trap - EXIT
	$(CHECKS) kafka-delivered "$$key"

# Everything below runs in a separate project, even during cleanup.
galera-quorum:
	@project="wallet-test-$$(date +%s)-$$$$"
	echo "Disposable cluster: $$project"
	cluster() { $(COMPOSE) -p "$$project" "$$@"; }
	sql() { cluster exec -T leader1 $(WALLET) -Nse "$$1"; }
	cleanup() {
		cluster unpause leader2 leader3 >/dev/null 2>&1 || true
		cluster down --volumes
	}
	wait_state() {
		deadline=$$(($$(date +%s) + 90))
		while [ "$$(date +%s)" -lt "$$deadline" ]; do
			if status=$$(sql "SHOW GLOBAL STATUS WHERE Variable_name IN ('wsrep_cluster_status','wsrep_cluster_size','wsrep_ready')") &&
				echo "$$status" | grep -Eiq "wsrep_cluster_status[[:space:]]+$$1[[:space:]]*$$" &&
				echo "$$status" | grep -Eq "wsrep_cluster_size[[:space:]]+$$2[[:space:]]*$$"; then
				echo "$$status"
				return 0
			fi
			sleep 1
		done
		echo "Expected $$1 component of size $$2" >&2
		return 1
	}
	probe='START TRANSACTION; UPDATE accounts SET balance_minor=balance_minor-1 WHERE id=1; SELECT ROW_COUNT(); ROLLBACK'
	trap 'exit 1' HUP INT TERM
	trap cleanup EXIT
	cluster up -d --wait --wait-timeout 160 leader1 leader2 leader3
	wait_state Primary 3
	test "$$(sql "$$probe")" = 1
	cluster pause leader2 leader3
	wait_state non-Primary 1
	if error=$$(sql "$$probe" 2>&1); then
		echo 'Unexpected successful transaction on an isolated leader' >&2
		exit 1
	fi
	echo "$$error"
	echo "$$error" | grep -Eiq 'WSREP|1047'
	echo 'PASS isolated leader rejected the write'
	cluster unpause leader2 leader3
	wait_state Primary 3
	test "$$(sql "$$probe")" = 1
	echo 'PASS writes available again after recovery'
