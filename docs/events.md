# Events and saga

The services do not call each other. Each one reacts to events, changes its own data and publishes what happened.
No component coordinates the order: this is a choreographed saga.

## An order that works

```mermaid
sequenceDiagram
    actor C as Client
    participant O as order-api
    participant I as inventory-ms
    participant P as payment-ms
    participant D as delivery-ms
    participant N as notification-ms
    C->>O: POST /orders
    O-->>C: 201, PENDING
    O->>I: OrderCreated
    I->>P: StockReserved
    P->>D: PaymentApproved
    D->>O: DeliveryScheduled
    Note over O: CONFIRMED
    O->>N: OrderConfirmed
    N->>C: e-mail
```

## An order that fails

Whatever fails, order-api cancels the order and publishes `OrderCancelled`. The other services undo their own part.

| What fails | Event | What is undone |
|------------|-------|----------------|
| Not enough stock | `StockRejected` | Nothing was done yet |
| Payment refused, or no total to charge | `PaymentRefused` | inventory-ms releases the stock on `OrderCancelled` |
| Carrier refuses the address | `DeliveryFailed` | payment-ms refunds and publishes `PaymentRefunded`; inventory-ms releases the stock on `OrderCancelled` |

A refusal is a business answer. An *error*, such as a gateway that is down, does not cancel the order: the event is
retried and then becomes a [dead letter](#when-an-event-cannot-be-processed).

## Topics

One topic per aggregate, with three partitions. The key is the order id, so the events of one order in one topic stay
in order.

| Topic | Published by | Events | Read by |
|-------|--------------|--------|---------|
| `order-events` | order-api | `OrderCreated`, `OrderConfirmed`, `OrderCancelled` | inventory-ms (created, cancelled), notification-ms (confirmed, cancelled) |
| `inventory-events` | inventory-ms | `StockReserved`, `StockRejected` | payment-ms (reserved), order-api (rejected) |
| `payment-events` | payment-ms | `PaymentApproved`, `PaymentRefused`, `PaymentRefunded` | delivery-ms (approved), order-api (refused) |
| `delivery-events` | delivery-ms | `DeliveryScheduled`, `DeliveryFailed` | order-api (both), payment-ms (failed) |
| `dead-letters` | every service | Events that could not be processed | order-api |

Consumers ignore event types they do not know, so a new type breaks nobody.

## Headers

| Header | Content |
|--------|---------|
| `eventId` | Id of the outbox row. The consumer stores it in its inbox to ignore repeated events |
| `eventType` | Name of the event |
| `traceparent` | W3C trace context of the request that created the order |

## Content

The value is JSON. Every event has `orderId` and `occurredAt`, plus:

| Event | Fields |
|-------|--------|
| `OrderCreated` | `customerId`, `total`, `items[]` with `productId`, `quantity`, `unitPrice` |
| `OrderConfirmed` | `customerId` |
| `OrderCancelled` | `customerId`, `reason` |
| `StockReserved` | `total`, `items[]` with `productId`, `quantity` |
| `StockRejected` | `reason` |
| `PaymentApproved`, `PaymentRefunded` | `paymentId`, `amount` |
| `PaymentRefused` | `paymentId`, `amount`, `reason`. The first two are null when the event that asked for the payment had no total |
| `DeliveryScheduled` | `deliveryId`, `address` |
| `DeliveryFailed` | `deliveryId`, `address`, `reason` |

## Why no event is lost or applied twice

- **Outbox.** A service saves its data and the event in the same transaction. A scheduled task publishes the pending
  events every two seconds, 20 at a time, and marks them as sent once Kafka confirms. If Kafka is down, they wait.
- **Inbox.** Kafka may deliver an event again. The consumer saves the `eventId` in the transaction that applies the
  event, and skips the ones it already has.

The batch size limits each service to about 10 events per second. An order takes two events of order-api, so the lab
sustains about 5 orders per second. Change it with `OUTBOX_BATCH_SIZE` in `infra/.env`.

## When an event cannot be processed

It is retried three times, after 1, 2 and 4 seconds. Invalid events skip the retries. Then it goes to `dead-letters`,
order-api stores it, and the order stays `PENDING` until someone decides:

```bash
curl -s 'localhost:8081/dead-letters?status=PENDING'
curl -s -X POST localhost:8081/dead-letters/<id>/reprocess   # sends it to its topic again
curl -s -X POST localhost:8081/dead-letters/<id>/discard
```

Reprocessing is safe for the services that had already handled the event: their inbox ignores it.
Reasons in [ADR 14](adr/0014-dead-letters.md).
