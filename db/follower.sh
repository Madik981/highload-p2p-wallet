#!/bin/bash
set -euo pipefail

docker-entrypoint.sh mariadbd --server-id="10${SOURCE#leader}" --read-only=ON \
    --relay-log=wallet-relay --replicate-do-db=wallet --default-time-zone=+00:00 &
server=$!
trap 'kill -TERM "$server"; wait "$server"' TERM INT
local_sql() {
    mariadb -h127.0.0.1 -uroot -p"$MARIADB_ROOT_PASSWORD" -N -B "$@"
}
until local_sql -e 'SELECT 1' >/dev/null 2>&1; do
    kill -0 "$server"
    sleep 1
done

# After Galera SST the source may have replaced its binary logs.
# Wait for the initial connection before deciding whether a new snapshot is needed.
for attempt in {1..30}; do
    status=$(mariadb -h127.0.0.1 -uroot -p"$MARIADB_ROOT_PASSWORD" -e 'SHOW SLAVE STATUS\G')
    [[ -n "$status" ]] || break
    if grep -Eq 'Last_IO_Errno: 1236$' <<<"$status"; then
        echo "Lost binlog position on $SOURCE, rebuilding read replica"
        local_sql -e 'STOP SLAVE; RESET SLAVE ALL;'
        break
    fi
    grep -q 'Slave_IO_Running: Yes' <<<"$status" && break
    sleep 1
done
if [ -z "$(local_sql -e 'SHOW SLAVE STATUS')" ]; then
    peer=(-h"$SOURCE" -ureplicator -preplica_demo)
    mariadb "${peer[@]}" --quick --raw -NB wallet < /snapshot.sql > /tmp/snapshot
    file=$(sed -n '1p' /tmp/snapshot)
    position=$(sed -n '2p' /tmp/snapshot)
    [[ "$file" =~ ^wallet-bin\.[0-9]+$ && "$position" =~ ^[0-9]+$ ]]
    local_sql -e "CREATE DATABASE IF NOT EXISTS wallet;
        CREATE USER IF NOT EXISTS 'history'@'%' IDENTIFIED BY 'history_demo';
        GRANT SELECT ON wallet.* TO 'history'@'%';"
    # Replace only the local read replica after validating snapshot coordinates.
    # Create referenced tables first, including when upgrading an older replica.
    mariadb-dump "${peer[@]}" --no-data --skip-lock-tables --skip-triggers --no-tablespaces wallet \
        accounts wallet_users user_accounts transfers transfer_reversals ledger_entries outbox | local_sql wallet
    {
        echo 'START TRANSACTION;'
        tail -n +3 /tmp/snapshot
        echo 'COMMIT;'
    } | local_sql wallet
    local_sql -e "CHANGE MASTER TO MASTER_HOST='$SOURCE', MASTER_USER='replicator',
        MASTER_PASSWORD='replica_demo', MASTER_LOG_FILE='$file', MASTER_LOG_POS=$position,
        MASTER_CONNECT_RETRY=2; START SLAVE;"
    : > /tmp/snapshot
fi
wait "$server"
