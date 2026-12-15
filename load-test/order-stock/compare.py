#!/usr/bin/env python3
# 여러 회차의 측정 결과를 묶어서 중앙값(범위)으로 비교한다.
# 사용법: load-test/order-stock/compare.py 이름1=라벨,라벨,라벨 이름2=라벨,라벨,라벨 ...
#   예) compare.py 비포=before-1,before-2,before-3 애프터=after-r1,after-r2,after-r3
import csv
import json
import os
import statistics as st
import sys

RESULTS = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'results', 'order-stock')


def load(label):
    base = os.path.join(RESULTS, label)
    m = json.load(open(f'{base}-k6.json'))['metrics']

    def g(name, key):
        v = m.get(name)
        return 0 if v is None else (v.get('values', v) or {}).get(key, 0)

    rows = list(csv.DictReader(open(f'{base}-sampler.csv')))
    col = lambda c: [float(r[c]) for r in rows if r[c] != '']
    check = open(f'{base}-check.txt').read()
    return {
        '성공(201)': g('result_201_created', 'count'), '재고부족(400)': g('result_400_out_of_stock', 'count'),
        '락타임아웃(409)': g('result_409_lock_timeout', 'count'), '503': g('result_503_busy', 'count'),
        '응답없음': g('result_no_response', 'count'), '정합성 FAIL': check.count('FAIL'),
        '성공 avg(ms)': g('order_created_duration', 'avg'), '성공 p95(ms)': g('order_created_duration', 'p(95)'),
        '실패 avg(ms)': g('order_rejected_duration', 'avg'), '실패 p95(ms)': g('order_rejected_duration', 'p(95)'),
        '가장 느린 요청(ms)': g('http_req_duration', 'max'),
        'DB 락대기 최대': max(col('lock_waiting'), default=0), '락대기>0 샘플': sum(1 for v in col('lock_waiting') if v > 0),
        'Hikari 대기 최대': max(col('hikari_pending'), default=0),
    }


groups = {}
for arg in sys.argv[1:]:
    name, labels = arg.split('=', 1)
    groups[name] = [load(l) for l in labels.split(',')]
if not groups:
    sys.exit('사용법: compare.py 이름=라벨,라벨 ...')

keys = list(next(iter(groups.values()))[0].keys())
print(f'{"":<18}' + ''.join(f'{n:>22}' for n in groups))
for k in keys:
    cells = []
    for runs in groups.values():
        v = [r[k] for r in runs]
        cells.append(f'{st.median(v):>9.0f} ({min(v):.0f}~{max(v):.0f})')
    print(f'{k:<18}' + ''.join(f'{c:>22}' for c in cells))
