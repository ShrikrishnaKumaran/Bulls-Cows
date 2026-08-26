#!/bin/sh
# Removes users created by the E2E suite, plus any leftover rooms and refresh
# tokens.
#
# Runs mongosh in a container so it needs no local Node or Mongo install — the
# Node backend (and its mongoose dependency) is gone.
#
#   sh src/test/e2e/cleanup.sh
set -e

cd "$(dirname "$0")/../../.."

if [ ! -f .env ]; then
  echo "Backend/.env not found" >&2
  exit 1
fi

MONGO_URI=$(grep '^MONGO_URI=' .env | cut -d= -f2-)
if [ -z "$MONGO_URI" ]; then
  echo "MONGO_URI is not set in Backend/.env" >&2
  exit 1
fi

# Test accounts are all prefixed; real accounts never match these.
docker run --rm mongo:7 mongosh "$MONGO_URI" --quiet --eval '
  const pattern = /^(g_|e2e_|spike_|diag_|q_|ftest_|itest_|live_|uidtest_)/;
  const removed = db.users.deleteMany({ username: pattern }).deletedCount;
  db.refreshtokens.deleteMany({});
  db.rooms.deleteMany({});
  const remaining = db.users.find({}).toArray();
  print("removed " + removed + " test users; " + remaining.length + " remain:");
  print("  " + remaining.map(u => u.username).join(", "));
'
