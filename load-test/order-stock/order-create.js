// 재고 경합 측정: 구매자 BUYERS명이 같은 옵션을 동시에 주문한다 (POST /api/v1/orders)
// 재고가 STOCK개면 STOCK건만 201이고 나머지는 재고 부족이어야 한다
//
// 실행 예:
//   k6 run -e RUN_ID=stock -e VUS=300 --summary-export=load-test/results/order-stock/before-1.json load-test/order-stock/order-create.js
//
// 환경 변수
//   RUN_ID   prepare.py와 같은 값 (buyers-{RUN_ID}.csv를 읽는다)
//   VUS      동시 사용자 수 (기본: csv의 구매자 수 전체)
//   MEMBER_URL·MARKET_URL  서비스 주소 (기본 8081·8082)
import http from 'k6/http';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';

const RUN_ID = __ENV.RUN_ID || 'stock';
const MEMBER_URL = __ENV.MEMBER_URL || 'http://localhost:8081';
const MARKET_URL = __ENV.MARKET_URL || 'http://localhost:8082';

// csv 첫 줄은 헤더: buyerIndex,memberId,cartItemId,couponId,expectedTotalPrice (couponId가 비어 있으면 쿠폰 없이 주문)
const buyers = open(`../results/order-stock/buyers-${RUN_ID}.csv`).trim().split('\n').slice(1).map((line) => {
  const [buyerIndex, memberId, cartItemId, couponId, expectedTotalPrice] = line.split(',');
  return { buyerIndex, memberId, cartItemId: Number(cartItemId), couponId: couponId ? Number(couponId) : null,
    expectedTotalPrice: Number(expectedTotalPrice) };
});
const VUS = Number(__ENV.VUS || buyers.length);

// 결과를 응답 코드(resultCode)별로 센다. k6 메트릭은 시작 전에 선언해야 해서 아는 코드만 따로 두고 나머지는 other로 센다
const counters = {
  '201-1': new Counter('result_201_created'),                  // 주문 성공
  '400-OUT_OF_STOCK': new Counter('result_400_out_of_stock'),  // 재고 부족
  '409-LOCK_CONFLICT': new Counter('result_409_lock_timeout'), // 락 대기 시간 초과
  '503-SERVICE_BUSY': new Counter('result_503_busy'),          // 커넥션 풀에서 커넥션을 못 받음
  NO_RESPONSE: new Counter('result_no_response'),              // 응답 없음(k6 타임아웃)
};
const other = new Counter('result_other');
function countCode(code) {
  (counters[code] || other).add(1);
}
const created = new Trend('order_created_duration', true);   // 성공(201) 요청의 응답 시간
const rejected = new Trend('order_rejected_duration', true); // 실패한 요청의 응답 시간

export const options = {
  scenarios: {
    order: { executor: 'shared-iterations', vus: VUS, iterations: buyers.length, maxDuration: '5m' },
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

// 구매자마다 한 번만 로그인한다. 동시에 많이 하면 느려서 50명씩 나눠서 보낸다
export function setup() {
  const tokens = {};
  const json = { headers: { 'Content-Type': 'application/json' } };
  for (let start = 0; start < buyers.length; start += 50) {
    const chunk = buyers.slice(start, start + 50);
    const responses = http.batch(chunk.map((b) => ['POST', `${MEMBER_URL}/api/v1/auth/login`,
      JSON.stringify({ email: `load-${RUN_ID}-${b.buyerIndex}@test.com`, password: 'Load1234!' }), json]));
    responses.forEach((res, idx) => { tokens[chunk[idx].buyerIndex] = res.json('data.accessToken'); });
  }
  const missing = buyers.filter((b) => !tokens[b.buyerIndex]).length;
  if (missing > 0) throw new Error(`로그인 실패 ${missing}명. 서비스·prepare.py 결과를 확인해 주세요`);
  return { tokens };
}

export default function (data) {
  // 반복 번호(0부터)로 구매자를 나눠 맡아서 같은 구매자가 두 번 주문하지 않는다
  const buyer = buyers[exec.scenario.iterationInTest];
  const body = {
    cartItemIds: [buyer.cartItemId],
    expectedTotalPrice: buyer.expectedTotalPrice,
    shippingAddress: { receiverName: 'k6', receiverPhone: '01012345678', zipCode: '12345', address: 'Seoul' },
  };
  if (buyer.couponId) body.cartCouponId = buyer.couponId;
  const res = http.post(`${MARKET_URL}/api/v1/orders`, JSON.stringify(body), {
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${data.tokens[buyer.buyerIndex]}`,
      'Idempotency-Key': `order-stock-${RUN_ID}-${buyer.buyerIndex}-${Date.now()}`,
    },
    tags: { name: 'order_create' },
    timeout: '60s',
  });

  if (res.status === 0) {
    countCode('NO_RESPONSE');
    return;
  }
  let code = `HTTP_${res.status}`;
  try { code = res.json('resultCode'); } catch (e) { /* 본문이 JSON이 아니면 HTTP 상태로 센다 */ }
  countCode(code);
  (res.status === 201 ? created : rejected).add(res.timings.duration);
}
