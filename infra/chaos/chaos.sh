#!/usr/bin/env bash
# Breaks, one at a time, what the services depend on (ADR-0016). Needs the stack started with infra/chaos.env.
set -euo pipefail

TOXIPROXY=${TOXIPROXY_URL:-http://localhost:8474}
WIREMOCK=${WIREMOCK_URL:-http://localhost:8089}

usage() {
  cat <<'USAGE'
Usage: infra/chaos/chaos.sh <target> <failure> [milliseconds]

  payment | carrier           WireMock, over HTTP
    slow [ms]                 answers late, but before the client gives up (default 1500)
    timeout                   answers after 30s, long after the client gave up
    error                     answers 500
    decline                   refuses every request
    ok                        back to normal

  postgres | kafka | mailpit  Toxiproxy, over TCP
    latency [ms]              delays every packet (default 500)
    stuck                     connections stay open, but nothing goes through
    down                      closes the connections and refuses new ones
    ok                        back to normal

  status                      what is broken now
  reset                       everything back to normal
USAGE
}

fail() {
  echo "$1" >&2
  usage >&2
  exit 2
}

api() {
  curl --fail --silent --show-error -X "$1" "$2" -H 'Content-Type: application/json' ${3:+-d "$3"} > /dev/null
}

wiremock_fix() {
  curl --silent --output /dev/null -X DELETE "$WIREMOCK/__admin/mappings/$1"
}

wiremock_break() {
  local failure=$1 id=$2 paths=$3 accepted=$4 declined=$5 delay=${6:-1500} response
  case "$failure" in
    slow)    response="{\"status\": 200, \"fixedDelayMilliseconds\": $delay, \"jsonBody\": $accepted}" ;;
    timeout) response="{\"status\": 200, \"fixedDelayMilliseconds\": 30000, \"jsonBody\": $accepted}" ;;
    error)   response='{"status": 500}' ;;
    decline) response="{\"status\": 200, \"jsonBody\": $declined}" ;;
    ok)      wiremock_fix "$id"; return ;;
    *)       fail "Unknown failure: $failure" ;;
  esac
  response="${response%\}}, \"headers\": {\"Content-Type\": \"application/json\"}}"
  wiremock_fix "$id"
  api POST "$WIREMOCK/__admin/mappings" \
    "{\"id\": \"$id\", \"name\": \"chaos: $failure\", \"priority\": 1,
      \"request\": {\"method\": \"POST\", \"urlPathPattern\": \"$paths\"}, \"response\": $response}"
}

toxiproxy_fix() {
  curl --silent --output /dev/null -X DELETE "$TOXIPROXY/proxies/$1/toxics/chaos"
  api POST "$TOXIPROXY/proxies/$1" '{"enabled": true}'
}

toxiproxy_break() {
  local proxy=$1 failure=$2 delay=${3:-500}
  case "$failure" in
    latency|stuck|down|ok) toxiproxy_fix "$proxy" ;;
    *) fail "Unknown failure: $failure" ;;
  esac
  case "$failure" in
    latency) api POST "$TOXIPROXY/proxies/$proxy/toxics" \
               "{\"name\": \"chaos\", \"type\": \"latency\", \"attributes\": {\"latency\": $delay, \"jitter\": $((delay / 5))}}" ;;
    stuck)   api POST "$TOXIPROXY/proxies/$proxy/toxics" \
               '{"name": "chaos", "type": "timeout", "attributes": {"timeout": 0}}' ;;
    down)    api POST "$TOXIPROXY/proxies/$proxy" '{"enabled": false}' ;;
  esac
}

payment() {
  wiremock_break "$1" 00000000-0000-0000-0000-0000000000c1 '/(payments|refunds)' \
    '{"approved": true, "reason": "Approved"}' '{"approved": false, "reason": "Declined by chaos.sh"}' "${2:-}"
}

carrier() {
  wiremock_break "$1" 00000000-0000-0000-0000-0000000000c2 '/shipments' \
    '{"scheduled": true, "reason": "Scheduled"}' '{"scheduled": false, "reason": "Declined by chaos.sh"}' "${2:-}"
}

target=${1:-help}
failure=${2:-}
delay=${3:-}
[[ -z "$delay" || "$delay" =~ ^[0-9]+$ ]] || fail "Not a number of milliseconds: $delay"

case "$target" in
  payment|carrier)
    [[ -n "$failure" ]] || fail "What should happen to $target?"
    "$target" "$failure" "$delay"
    echo "$target: $failure" ;;
  postgres|kafka|mailpit)
    [[ -n "$failure" ]] || fail "What should happen to $target?"
    toxiproxy_break "$target" "$failure" "$delay"
    echo "$target: $failure" ;;
  status)
    echo "WireMock:"
    curl --fail --silent "$WIREMOCK/__admin/mappings" | grep -oE '"chaos: [a-z]+"|"urlPathPattern" : "[^"]+"' || echo "  normal"
    echo "Toxiproxy:"
    curl --fail --silent "$TOXIPROXY/proxies"
    echo ;;
  reset)
    payment ok
    carrier ok
    api POST "$TOXIPROXY/reset"
    echo "Everything is back to normal" ;;
  help|-h|--help) usage ;;
  *) fail "Unknown target: $target" ;;
esac
