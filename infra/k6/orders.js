// Orders against order-api (ADR-0017):
//   docker compose -f infra/docker-compose.yml --profile load run --rm k6
// Two scenarios run together:
//   bursts: steady load with two peaks, faster than the outbox can publish, so the backlog grows and drains
//           (20 events every 2s and two events per order in order-api, so about 5 orders/s are sustainable)
//   probe:  one order per second, followed until the saga ends, to measure what a customer waits
import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const BASE_RATE = Number(__ENV.BASE_RATE || 2);
const BURST_RATE = Number(__ENV.BURST_RATE || 15);
const SAGA_TIMEOUT_SECONDS = 120;

const PRODUCTS = 20;
const PRODUCT_WITHOUT_STOCK = '00000000-0000-0000-0000-999999999999';

const ordersSent = new Counter('orders_sent');
const sagaDuration = new Trend('saga_duration', true);
const sagaFinished = new Rate('saga_finished');

export const options = {
  scenarios: {
    bursts: {
      executor: 'ramping-arrival-rate',
      exec: 'createOrder',
      startRate: BASE_RATE,
      timeUnit: '1s',
      preAllocatedVUs: 50,
      maxVUs: 200,
      stages: [
        { target: BASE_RATE, duration: '30s' },
        { target: BURST_RATE, duration: '5s' },
        { target: BURST_RATE, duration: '20s' },
        { target: BASE_RATE, duration: '5s' },
        { target: BASE_RATE, duration: '90s' },
        { target: BURST_RATE, duration: '5s' },
        { target: BURST_RATE, duration: '20s' },
        { target: BASE_RATE, duration: '5s' },
      ],
    },
    probe: {
      executor: 'constant-arrival-rate',
      exec: 'followOrder',
      rate: 1,
      timeUnit: '1s',
      duration: '180s',
      preAllocatedVUs: 50,
      maxVUs: 150,
      gracefulStop: `${SAGA_TIMEOUT_SECONDS}s`,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:POST /orders}': ['p(95)<500'],
    saga_finished: ['rate>0.95'],
  },
};

// Each kind of order takes the saga through a different path.
const KINDS = [
  { kind: 'normal', weight: 80 },
  { kind: 'above_limit', weight: 8 }, // refused by the payment gateway: cancels and gives the stock back
  { kind: 'out_of_stock', weight: 8 }, // refused by the inventory: cancels before the payment
  { kind: 'invalid', weight: 4 }, // refused by order-api with 400
];

export function createOrder() {
  sendOrder(pickKind());
}

export function followOrder() {
  const response = sendOrder('normal');
  if (response.status !== 201) {
    sagaFinished.add(false);
    return;
  }

  const id = response.json('id');
  const start = Date.now();
  while (Date.now() - start < SAGA_TIMEOUT_SECONDS * 1000) {
    sleep(0.5);
    const order = http.get(`${BASE_URL}/orders/${id}`, { tags: { name: 'GET /orders/{id}' } });
    if (order.status === 200 && order.json('status') !== 'PENDING') {
      sagaDuration.add(Date.now() - start, { outcome: order.json('status') });
      sagaFinished.add(true);
      return;
    }
  }
  sagaFinished.add(false);
}

function sendOrder(kind) {
  const expected = kind === 'invalid' ? 400 : 201;
  const response = http.post(`${BASE_URL}/orders`, JSON.stringify(orderOf(kind)), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'POST /orders', kind },
    responseCallback: http.expectedStatuses(expected),
  });
  ordersSent.add(1, { kind });
  check(response, { 'expected status': (r) => r.status === expected }, { kind });
  return response;
}

function orderOf(kind) {
  const item = {
    productId: productId(1 + Math.floor(Math.random() * PRODUCTS)),
    quantity: 1 + Math.floor(Math.random() * 3),
    unitPrice: Number((10 + Math.random() * 490).toFixed(2)),
  };
  switch (kind) {
    case 'above_limit':
      item.unitPrice = 12000;
      break;
    case 'out_of_stock':
      item.productId = PRODUCT_WITHOUT_STOCK;
      break;
    case 'invalid':
      item.quantity = 0;
      break;
  }
  return { customerId: crypto.randomUUID(), items: [item] };
}

function productId(number) {
  return `00000000-0000-0000-0000-${String(number).padStart(12, '0')}`;
}

function pickKind() {
  let ticket = Math.random() * 100;
  for (const { kind, weight } of KINDS) {
    ticket -= weight;
    if (ticket < 0) {
      return kind;
    }
  }
  return 'normal';
}
