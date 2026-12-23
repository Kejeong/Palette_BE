#!/usr/bin/env python3
# k6 요약 JSON과 샘플러 csv를 읽어 한 번의 측정 결과를 표로 보여준다.
# 사용법: load-test/order-stock/summarize.py RESULT_PREFIX    (예: load-test/results/order-stock/before-1)
#   {prefix}-k6.json, {prefix}-sampler.csv를 읽는다
import csv
import json
import sys

prefix = sys.argv[1] if len(sys.argv) > 1 else sys.exit('RESULT_PREFIX를 지정해 주세요')
metrics = json.load(open(f'{prefix}-k6.json'))['metrics']


def val(name, key):
    m = metrics.get(name)
    if m is None:
        return None
    return m.get('values', m).get(key)


def ms(v):
    return '-' if v is None else f'{v:,.0f}ms'


def count(name):
    return int(val(name, 'count') or 0)


rows = list(csv.DictReader(open(f'{prefix}-sampler.csv')))


def col(name):
    out = []
    for r in rows:
        try:
            out.append(float(r[name]))
        except (KeyError, ValueError):
            pass
    return out


lock, active, pending, hactive, timeouts = (col(c) for c in
                                            ('lock_waiting', 'db_active', 'hikari_pending', 'hikari_active', 'hikari_timeout_total'))

print(f'== 결과: {prefix}')
print('[응답 결과]')
for label, name in (('201 성공', 'result_201_created'), ('400 재고 부족', 'result_400_out_of_stock'),
                    ('409 락 대기 초과', 'result_409_lock_timeout'), ('503 커넥션 못 받음', 'result_503_busy'),
                    ('응답 없음', 'result_no_response'), ('기타', 'result_other')):
    print(f'  {label:<16}{count(name):>5}건')
print('[응답 시간]            avg      p95      max')
for label, name in (('성공(201)', 'order_created_duration'), ('실패', 'order_rejected_duration')):
    print(f'  {label:<12}{ms(val(name, "avg")):>12}{ms(val(name, "p(95)")):>9}{ms(val(name, "max")):>9}')
print(f'  가장 느린 요청: {ms(val("http_req_duration", "max"))}, 샘플러 기록 {len(rows)}개')
print('[부하 중 최대값]')
print(f'  DB 락 대기 세션 수      {max(lock, default=0):.0f}')
print(f'  DB 활성 세션 수         {max(active, default=0):.0f}')
print(f'  Hikari 활성 커넥션      {max(hactive, default=0):.0f}')
print(f'  Hikari 커넥션 대기 스레드 {max(pending, default=0):.0f}')
print(f'  Hikari 타임아웃 증가    {(timeouts[-1] - timeouts[0]) if timeouts else 0:.0f}건')
