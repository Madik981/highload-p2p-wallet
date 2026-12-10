#!/bin/sh
set -eu
echo 'host replication standby all scram-sha-256' >> "$PGDATA/pg_hba.conf"
