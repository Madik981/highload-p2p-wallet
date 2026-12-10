#!/bin/sh
set -eu
if [ ! -s "$PGDATA/PG_VERSION" ]; then
    staging=$(mktemp -d /var/lib/postgresql/data/base.XXXXXX)
    pg_basebackup -d "host=primary user=standby application_name=wallet_replica password=standby_demo" -D "$staging" -R -X stream
    mv "$staging" "$PGDATA"
fi
exec postgres -D "$PGDATA"
