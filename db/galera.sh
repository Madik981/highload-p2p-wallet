#!/bin/sh
set -eu
state=/var/lib/mysql/grastate.dat
# Only the initial seed or the last node of a clean shutdown may form a component.
if [ ! -d /var/lib/mysql/mysql ] && [ "$NODE" = leader1 ]; then
    set -- --wsrep-new-cluster
elif [ -f "$state" ] && grep -q '^safe_to_bootstrap: 1' "$state"; then
    set -- --wsrep-new-cluster
else
    set --
fi
exec docker-entrypoint.sh mariadbd \
    --wsrep-on=ON --wsrep-provider=/usr/lib/galera/libgalera_smm.so \
    --wsrep-cluster-name=wallet --wsrep-cluster-address=gcomm://leader1,leader2,leader3 \
    --wsrep-node-name="$NODE" --wsrep-node-address="$NODE" \
    --server-id="${NODE#leader}" --log-bin=wallet-bin --log-slave-updates=ON \
    --sync-binlog=1 --expire-logs-days=7 --wsrep-provider-options=gcache.recover=yes \
    --wsrep-sst-method=rsync --wsrep-sync-wait=1 --wsrep-slave-threads=4 \
    --binlog-format=ROW --innodb-autoinc-lock-mode=2 --default-storage-engine=InnoDB \
    --default-time-zone=+00:00 "$@"
