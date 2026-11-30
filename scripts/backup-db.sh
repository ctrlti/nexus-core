#!/usr/bin/env bash
# Daily database dump on the server, run by cron. Keeps the last 7 days.
set -euo pipefail

BACKUP_DIR="${BACKUP_DIR:-$HOME/backups}"
KEEP_DAYS="${KEEP_DAYS:-7}"
CONTAINER="${CONTAINER:-nexus-postgres}"

mkdir -p "$BACKUP_DIR"
file="$BACKUP_DIR/nexus_db_$(date +%F_%H%M).sql.gz"

docker exec "$CONTAINER" pg_dump -U postgres nexus_db | gzip > "$file.tmp"

# A dump of an empty or broken database is tiny; keep the old backups in that case
if ! gzip -t "$file.tmp" || [ "$(stat -c %s "$file.tmp")" -lt 1000 ]; then
    rm -f "$file.tmp"
    echo "$(date '+%F %T') backup FAILED: dump is empty or corrupt" >&2
    exit 1
fi
mv "$file.tmp" "$file"

find "$BACKUP_DIR" -name 'nexus_db_*.sql.gz' -mtime +"$((KEEP_DAYS - 1))" -delete
echo "$(date '+%F %T') backup ok: $file ($(du -h "$file" | cut -f1)), kept: $(ls "$BACKUP_DIR"/nexus_db_*.sql.gz | wc -l)"
