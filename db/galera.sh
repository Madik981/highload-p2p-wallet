#!/bin/sh
set -eu
state=/var/lib/mysql/grastate.dat
# A waiting node holds its file lock only while mariadbd is offline.
# Old position files alone never count as participants in a recovery.
recover_cluster() {
    log=$(mktemp)
    if ! mariadbd --user=mysql --wsrep-on=ON --binlog-format=ROW \
        --wsrep-provider=/usr/lib/galera/libgalera_smm.so \
        --wsrep-cluster-address=gcomm://leader1,leader2,leader3 \
        --log-bin=wallet-bin --server-id="${NODE#leader}" --wsrep-recover >"$log" 2>&1; then
        cat "$log" >&2
        exit 1
    fi
    pos=$(awk '/WSREP: Recovered position:/ {print $NF}' "$log")
    echo "$NODE recovered position: $pos"
    echo "$pos" | grep -Eq '^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}:[0-9]+$' || return 0
    [ "${pos%:*}" != 00000000-0000-0000-0000-000000000000 ] || return 0
    echo "$pos" >"/recovery/$NODE"
    flock -x 9
    for attempt in $(seq 1 15); do
        sleep 1
        flock -x 8
        best=-1
        winner=
        for peer in leader1 leader2 leader3; do
            if [ "$peer" != "$NODE" ]; then
                # Only lock contention (exit 42) proves the peer is waiting.
                rc=0
                flock -n -E 42 "/recovery/$peer" true || rc=$?
                [ "$rc" = 42 ] || { flock -u 8; continue 2; }
            fi
            other=$(cat "/recovery/$peer")
            [ "${other%:*}" = "${pos%:*}" ] || { flock -u 8; continue 2; }
            if [ "${other#*:}" -gt "$best" ]; then
                best=${other#*:}
                winner=$peer
            fi
        done
        if [ "$winner" = "$NODE" ]; then
            echo "Recovering Galera from $NODE at $pos"
            sed -i 's/^safe_to_bootstrap: 0/safe_to_bootstrap: 1/' "$state"
            chown mysql:mysql "$state"
            break
        fi
        flock -u 8
    done
}
if [ -f "$state" ] && grep -q '^safe_to_bootstrap: 0' "$state"; then
    recover_cluster 8>>/recovery/election 9>>"/recovery/$NODE"
fi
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
