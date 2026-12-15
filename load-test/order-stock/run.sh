#!/usr/bin/env bash
# 재고 경합 측정 한 번: 정리 → 준비 → (샘플러 + k6 동시 주문) → 정합성 확인 → 요약
# 같은 코드로 여러 번, 또는 코드를 바꿔서(비포/애프터) LABEL만 다르게 줘서 비교한다. 로컬 전용.
#
# 먼저 market(8082)·member(8081)·payment(8083)와 Postgres·Redis를 띄워 둔다. 측정할 코드로 market을 재시작한 뒤 실행한다.
# 사용법: [COUPON_MODE=none|shared|per-buyer] load-test/order-stock/run.sh LABEL [BUYERS] [STOCK] [RUN_ID]   (기본 300, 100, stock)
#   예)   load-test/order-stock/run.sh before-1
# 결과: load-test/results/order-stock/{LABEL}-k6.json, -sampler.csv, -check.txt
set -euo pipefail

LABEL="${1:?LABEL을 지정해 주세요 (예: before-1, after-1)}"
BUYERS="${2:-300}"
STOCK="${3:-100}"
RUN_ID="${4:-stock}"
DIR="$(cd "$(dirname "$0")" && pwd)"
RESULTS="$DIR/../results/order-stock"
PG_CONTAINER="${PG_CONTAINER:-palette-postgres}"
mkdir -p "$RESULTS"

psql_f() { docker exec -i "$PG_CONTAINER" psql -U palette -d palette -v run="$RUN_ID" -v stock="$STOCK" -v option="$OPTION_ID" -f - < "$1"; }
OPTION_ID="${OPTION_ID:-$(docker exec "$PG_CONTAINER" psql -U palette -d palette -tAc \
  "SELECT o.id FROM market.product_option o JOIN market.product p ON p.id = o.product_id WHERE p.status = 'ON_SALE' ORDER BY o.id LIMIT 1")}"
export OPTION_ID

echo "== 1. 이전 측정 주문 정리 (RUN_ID=$RUN_ID, option=$OPTION_ID)"
psql_f "$DIR/cleanup.sql" > /dev/null

echo "== 2. 구매자 ${BUYERS}명·재고 ${STOCK}개 준비 (COUPON_MODE=${COUPON_MODE:-none})"
python3 "$DIR/prepare.py" "$BUYERS" "$STOCK" "$RUN_ID" | tail -3

echo "== 3. 측정 시작 (샘플러 + k6)"
python3 "$DIR/sampler.py" "$RESULTS/${LABEL}-sampler.csv" 0.1 &
SAMPLER_PID=$!
trap 'kill $SAMPLER_PID 2>/dev/null || true' EXIT
sleep 2   # 부하 전 기준값을 몇 개 남긴다

k6 run -q -e RUN_ID="$RUN_ID" --summary-export="$RESULTS/${LABEL}-k6.json" "$DIR/order-create.js" > "$RESULTS/${LABEL}-k6.txt" 2>&1 || true

sleep 2   # 부하가 끝난 뒤 풀이 비워지는 것까지 남긴다
kill $SAMPLER_PID 2>/dev/null || true
wait $SAMPLER_PID 2>/dev/null || true

echo "== 4. 정합성 확인"
psql_f "$DIR/check.sql" | tee "$RESULTS/${LABEL}-check.txt"

echo
python3 "$DIR/summarize.py" "$RESULTS/${LABEL}"
