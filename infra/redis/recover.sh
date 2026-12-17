#!/bin/sh
# One local failover only. No Docker socket or remote fencing.
set -eu
new() { redis-cli -e --raw -h redis-replica "$@"; }
old() { env -u REDISCLI_AUTH redis-cli -e --raw -s /tmp/audit.sock "$@"; }
info() { redis-cli -h "$1" --raw info "$2" | tr -d '\r' | sed -n "s/^$3://p"; }
source_id=$(info redis-primary server run_id)
target_id=$(info redis-replica server run_id)
test "${#source_id}" = 40 && test "${#target_id}" = 40 || exit 1
test "$(info redis-replica replication role)" = slave
test "$(info redis-primary persistence aof_enabled)" = 1
test "$(info redis-primary persistence aof_last_write_status)" = ok
test "$(redis-cli -h redis-primary --raw config get appendfsync | tail -1)" = always
if flock -n /source/primary.lock true; then echo "Primary lock missing"; exit 1; fi
echo "Waiting for promotion of $target_id"
until [ "$(info redis-replica replication role)" = master ]; do sleep 1; done
exec 9>/source/primary.lock
flock -n 9 || { echo "Primary still running, recovery blocked"; exit 1; }
test "$(info redis-replica server run_id)" = "$target_id"
touch /source/fenced
test "$(info redis-replica persistence aof_enabled)" = 1
test "$(info redis-replica persistence aof_last_write_status)" = ok
# Replay the stopped primary's synchronous AOF without exposing a TCP port.
mkdir /tmp/audit
cp -R /source/appendonlydir /tmp/audit/
redis-server --port 0 --unixsocket /tmp/audit.sock --dir /tmp/audit --appendonly yes --aof-load-truncated no --save "" &
pid=$!
until [ "$(old ping 2>/dev/null || true)" = PONG ]; do kill -0 "$pid"; sleep 1; done
echo "Checking source AOF"
old --eval /scripts/audit.lua , "$source_id" > /tmp/source
echo "Checking promoted data"
new --eval /scripts/audit.lua , "$source_id" > /tmp/target
cmp /tmp/source /tmp/target
old shutdown nosave
wait "$pid"
new --eval /scripts/audit.lua , "$source_id" "$target_id" > /tmp/marked
cmp /tmp/source /tmp/marked
echo "Audit passed, starting replacement replica"
exec docker-entrypoint.sh redis-server /scripts/redis.conf --requirepass "$REDISCLI_AUTH" --masterauth "$REDISCLI_AUTH" --replicaof redis-replica 6379
