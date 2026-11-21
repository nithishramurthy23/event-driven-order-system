#!/usr/bin/env bash
#
# Walks through the three saga outcomes against the running stack.
# Start everything first:   docker compose up --build -d
# Then run:                 ./scripts/demo.sh
#
# Needs curl. jq is optional but makes the output much easier to read.

set -euo pipefail

GATEWAY=${GATEWAY:-http://localhost:8080}

pretty() {
  if command -v jq > /dev/null; then jq .; else cat; echo; fi
}

# Places an order and prints the response. $1 = description, $2 = JSON body
place_order() {
  local key
  key=$(uuidgen 2> /dev/null || cat /proc/sys/kernel/random/uuid)
  echo
  echo "=== $1"
  echo "--> POST /api/orders  (Idempotency-Key: $key)"
  curl -s -X POST "$GATEWAY/api/orders" \
       -H "Content-Type: application/json" \
       -H "Idempotency-Key: $key" \
       -d "$2" | tee /tmp/last-order.json | pretty
}

# Polls the order until it reaches a final state (CONFIRMED or CANCELLED).
wait_for_final_status() {
  local id status
  id=$(sed -E 's/.*"id":"([^"]+)".*/\1/' /tmp/last-order.json)
  for _ in $(seq 1 20); do
    status=$(curl -s "$GATEWAY/api/orders/$id" | sed -E 's/.*"status":"([^"]+)".*/\1/')
    if [[ "$status" == "CONFIRMED" || "$status" == "CANCELLED" ]]; then
      echo "<-- final state after the saga ran:"
      curl -s "$GATEWAY/api/orders/$id" | pretty
      return
    fi
    sleep 0.5
  done
  echo "Order $id is still $status after 10s. Check the logs: docker compose logs -f"
}

echo "Stock before:"
curl -s "$GATEWAY/api/inventory" | pretty

place_order "1. Happy path: 1 laptop, should be CONFIRMED" \
  '{"customerId":"akshay","items":[{"sku":"LAPTOP-001","quantity":1,"unitPrice":899.00}]}'
wait_for_final_status

place_order "2. Out of stock: keyboards have 0 stock, should be CANCELLED by inventory" \
  '{"customerId":"akshay","items":[{"sku":"KEYBOARD-001","quantity":1,"unitPrice":49.00}]}'
wait_for_final_status

place_order "3. Payment declined: over the 5000 limit, stock is reserved then RELEASED" \
  '{"customerId":"akshay","items":[{"sku":"MONITOR-001","quantity":3,"unitPrice":2500.00}]}'
wait_for_final_status

echo
echo "Stock after (laptop down by 1, monitor back to where it was):"
curl -s "$GATEWAY/api/inventory" | pretty

echo
echo "Now open Grafana (http://localhost:3000) and Kafka UI (http://localhost:8090) to see what happened."
