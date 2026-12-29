# 16. Failures on demand with WireMock and Toxiproxy

Date: 2026-12-29 · Status: Accepted

## Context
The lab has retries, circuit breakers, an outbox and a compensating saga, but the payment gateway and the carrier were
simulated in memory and never failed, and stopping a container only simulates one kind of failure.

## Decision
- The gateway and the carrier are interfaces with two implementations: the simulated one, still the default, and an HTTP
  client used when `PAYMENT_GATEWAY_URL` or `CARRIER_URL` is set.
- **WireMock** plays both over HTTP. Its mappings are also the contract that the integration tests of the clients use.
- **Toxiproxy** sits in front of Postgres, Kafka and Mailpit for what happens below HTTP: latency, connections that hang
  and connections that drop.
- Both are in the Compose profile `chaos`. `infra/chaos.env` enables it and points the services to the proxies.
- Kafka has one more listener, `CHAOS`, that advertises `toxiproxy:9095`. A client uses the address that the broker
  advertises, so without it only the first connection would go through the proxy.
- `infra/chaos/chaos.sh` is the only interface to remember; it calls the APIs of both tools.

## Consequences
- The normal `up` has no proxy and depends on neither tool.
- The clients send an `Idempotency-Key`, since a retry may repeat a request that the server already handled.
- WireMock runs with plain-text HTTP/2 disabled: it resets the upgrade that the JDK client asks for.
- Changing the mode recreates the services, because their addresses are environment variables.
