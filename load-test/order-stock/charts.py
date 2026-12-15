#!/usr/bin/env python3
# 측정 결과(results/order-stock)에서 비포/애프터 비교 막대그래프 SVG를 만들고, macOS qlmanage로 PNG로 바꾼다.
# 값은 각 조건 3회의 중앙값이며, 라벨은 compare.py와 같은 방식으로 읽는다.
# 사용법: load-test/order-stock/charts.py [OUT_DIR]   (기본 load-test/results/order-stock/blog-images)
import csv
import json
import os
import statistics as st
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
RESULTS = os.path.join(HERE, '..', 'results', 'order-stock')
OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(RESULTS, 'blog-images')

CONDITIONS = [  # (표시 이름, 비포 라벨들, 애프터 라벨들, [선택] 쿠폰 공유 락 라벨들, [선택] 공유 락 + Bulkhead 라벨들)
    ('쿠폰 없음', ['before-1', 'before-2', 'before-3'], ['after-r1', 'after-r2', 'after-r3']),
    ('쿠폰 분산\n(사람마다 다른 쿠폰)', ['before-per-1', 'before-per-2', 'before-per-3'], ['after-per-1', 'after-per-2', 'after-per-3']),
    ('쿠폰 집중\n(모두 같은 쿠폰)', ['before-shared-1', 'before-shared-2', 'before-shared-3'], ['after-shared-1', 'after-shared-2', 'after-shared-3'],
     ['after2-shared-1', 'after2-shared-2', 'after2-shared-3'],
     ['after3-shared-1', 'after3-shared-2', 'after3-shared-3']),
]


def metric(label, name):
    base = os.path.join(RESULTS, label)
    if name == 'lock':
        rows = list(csv.DictReader(open(f'{base}-sampler.csv')))
        return max(float(r['lock_waiting']) for r in rows if r['lock_waiting'] != '')
    m = json.load(open(f'{base}-k6.json'))['metrics']
    key = {'ok_avg': 'order_created_duration', 'fail_avg': 'order_rejected_duration'}[name]
    v = m[key]
    return (v.get('values', v)).get('avg')


def median(labels, name):
    return st.median(metric(l, name) for l in labels)


CHARTS = [
    ('lock-wait', 'lock', 'DB 락 대기 세션 수 (최대)', '부하 중 락을 기다린 세션 수, 3회 중앙값, 낮을수록 좋음', '개', 1),
    ('success-latency', 'ok_avg', '성공한 주문 요청의 평균 응답 시간', '3회 중앙값, 낮을수록 좋음', 'ms', 0),
    ('reject-latency', 'fail_avg', '재고 부족으로 거절된 요청의 평균 응답 시간', '3회 중앙값, 낮을수록 좋음', 'ms', 0),
]
BEFORE, AFTER, WORSE, TEXT, GRID = '#9AA3AE', '#2F6FEB', '#E5484D', '#1F2933', '#E4E7EB'
LATEST = '#12A594'
BULK = '#7B5FD0'


def esc(t):
    return t.replace('&', '&amp;').replace('<', '&lt;')


def svg(title, subtitle, unit, data):  # data 행: (이름, 비포, 애프터, 공유 락 또는 None, Bulkhead 또는 None)
    """data: [(조건 이름, 비포 값, 애프터 값, 쿠폰 락 개선 후 값 또는 None)]"""
    w, h, left, right, top, bottom = 900, 540, 70, 40, 135, 110
    plot_w, plot_h = w - left - right, h - top - bottom
    peak = max(max(v for v in row[1:] if v is not None) for row in data)
    # 눈금 간격은 1, 2, 5의 10배수 중 눈금이 6개 이하가 되는 가장 작은 값으로 잡는다
    step = next(m * 10 ** e for e in range(-1, 6) for m in (1, 2, 5) if peak * 1.15 / (m * 10 ** e) <= 5)
    ymax = step * (int(peak * 1.15 / step) + 1)
    ticks = [step * i for i in range(int(ymax / step) + 1)]
    scale = lambda v: top + plot_h - v / ymax * plot_h
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{w}" viewBox="0 0 {w} {h}" preserveAspectRatio="xMidYMid meet" '
           f'font-family="Apple SD Gothic Neo, AppleSDGothicNeo, sans-serif">',
           f'<rect width="{w}" height="{h}" fill="#FFFFFF"/>',
           f'<text x="{left}" y="44" font-size="26" font-weight="700" fill="{TEXT}">{esc(title)}</text>',
           f'<text x="{left}" y="72" font-size="15" fill="#616E7C">{esc(subtitle)}</text>']
    for v in ticks:   # 가로 눈금
        y = scale(v)
        out.append(f'<line x1="{left}" x2="{w - right}" y1="{y:.1f}" y2="{y:.1f}" stroke="{GRID}"/>')
        out.append(f'<text x="{left - 10}" y="{y + 5:.1f}" font-size="13" text-anchor="end" fill="#616E7C">{v:,.0f}</text>')
    group_w = plot_w / len(data)
    for gi, (name, before, after, latest, bulk) in enumerate(data):
        cx = left + group_w * (gi + 0.5)
        bars = [(before, BEFORE), (after, AFTER)] + ([(latest, LATEST)] if latest is not None else []) + ([(bulk, BULK)] if bulk is not None else [])
        bar_w = group_w * {2: 0.28, 3: 0.22, 4: 0.2}[len(bars)]
        x0 = cx - (len(bars) * bar_w + (len(bars) - 1) * 4) / 2
        for bi, (val, color) in enumerate(bars):
            x = x0 + bi * (bar_w + 4)
            y = scale(val)
            fill = color   # 막대는 범례 색을 유지하고, 나빠졌는지는 아래 변화율(빨강)로 보인다
            out.append(f'<rect x="{x:.1f}" y="{y:.1f}" width="{bar_w:.1f}" height="{top + plot_h - y:.1f}" rx="4" fill="{fill}"/>')
            out.append(f'<text x="{x + bar_w / 2:.1f}" y="{y - 8:.1f}" font-size="{14 if len(bars) == 4 else 16}" font-weight="700" text-anchor="middle" '
                       f'fill="{TEXT}">{val:,.0f}{unit if unit != "개" else ""}</text>')
        final = bars[-1][0]   # 변화율은 비포 대비 가장 마지막 결과
        change = (final - before) / before * 100 if before else 0
        tag = f'{change:+.0f}%' if before else ''
        color = WORSE if change > 5 else ('#1B7F4B' if change < -5 else '#616E7C')
        out.append(f'<text x="{cx:.1f}" y="{top + plot_h + 24}" font-size="14" font-weight="700" text-anchor="middle" fill="{color}">{tag}</text>')
        for li, line in enumerate(name.split('\n')):
            out.append(f'<text x="{cx:.1f}" y="{top + plot_h + 48 + li * 20}" font-size="{16 if li == 0 else 13}" '
                       f'text-anchor="middle" fill="{TEXT if li == 0 else "#616E7C"}">{esc(line)}</text>')
    for i, (label, color) in enumerate((('비포', BEFORE), ('애프터', AFTER), ('+ 쿠폰 공유 락', LATEST), ('+ Bulkhead', BULK))):   # 범례
        x = left + [0, 70, 150, 270][i]
        out.append(f'<rect x="{x}" y="90" width="14" height="14" rx="3" fill="{color}"/>')
        out.append(f'<text x="{x + 20}" y="102" font-size="14" fill="{TEXT}">{label}</text>')
    out.append('</svg>')
    return '\n'.join(out)


os.makedirs(OUT, exist_ok=True)
for fname, name, title, subtitle, unit, _ in CHARTS:
    data = [(c[0], median(c[1], name), median(c[2], name), median(c[3], name) if len(c) > 3 else None, median(c[4], name) if len(c) > 4 else None) for c in CONDITIONS]
    path = os.path.join(OUT, f'{fname}.svg')
    open(path, 'w').write(svg(title, subtitle, unit, data))
    subprocess.run(['qlmanage', '-t', '-s', '1800', '-o', OUT, path], check=True, capture_output=True)
    png = os.path.join(OUT, f'{fname}.png')
    os.replace(f'{path}.png', png)
    # 1800x1800 썸네일의 가운데(차트가 있는 1080px 띠)만 남긴다
    subprocess.run(['sips', '--cropToHeightWidth', '1080', '1800', png], check=True, capture_output=True)
    print(fname, [(d[0].split('\n')[0], round(d[1], 1), round(d[2], 1), d[3] and round(d[3], 1), d[4] and round(d[4], 1)) for d in data])
