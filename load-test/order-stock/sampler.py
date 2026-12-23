#!/usr/bin/env python3
# 부하 중 락 대기·커넥션 풀 상태를 INTERVAL초(기본 0.1)마다 csv로 남긴다. SIGTERM/Ctrl+C로 멈춘다 (run.sh가 알아서 멈춘다).
#
# 열: time, lock_waiting, db_active, db_total, hikari_active, hikari_pending, hikari_timeout_total
#   lock_waiting   pg_stat_activity에서 락을 기다리는 세션 수 (wait_event_type = Lock)
#   db_active      쿼리 실행 중(또는 락 대기 중)인 세션 수, db_total은 전체 접속 수
#   hikari_*       market-service /actuator/prometheus. pending이 "커넥션을 기다리는 스레드 수"
#
# DB는 psql 연결 하나를 유지하면서 \watch로 계속 조회한다 (조회마다 docker exec를 새로 부르면 한 번에 0.7초쯤 걸려 짧은 부하를 놓친다).
#
# 사용법: load-test/order-stock/sampler.py OUT_CSV [INTERVAL]
import os
import re
import signal
import subprocess
import sys
import threading
import time
import urllib.request
from datetime import datetime

OUT = sys.argv[1] if len(sys.argv) > 1 else sys.exit('출력 csv 경로를 지정해 주세요')
INTERVAL = float(sys.argv[2]) if len(sys.argv) > 2 else 0.1
PG_CONTAINER = os.environ.get('PG_CONTAINER', 'palette-postgres')
MARKET_URL = os.environ.get('MARKET_URL', 'http://localhost:8082')

QUERY = ("SELECT count(*) FILTER (WHERE wait_event_type = 'Lock'), count(*) FILTER (WHERE state <> 'idle'), count(*) "
         "FROM pg_stat_activity WHERE datname = 'palette' AND pid <> pg_backend_pid()")
PSQL_INPUT = '\n'.join(['\\pset tuples_only on', '\\pset format unaligned', '\\pset fieldsep ,', QUERY, f'\\watch {INTERVAL}']) + '\n'
METRICS = {'hikari_active': 'hikaricp_connections_active', 'hikari_pending': 'hikaricp_connections_pending',
           'hikari_timeout_total': 'hikaricp_connections_timeout_total'}

APP_NAME = 'order-stock-sampler'
latest_db = ('', '', '')
running = True
psql = subprocess.Popen(['docker', 'exec', '-i', '-e', f'PGAPPNAME={APP_NAME}', PG_CONTAINER, 'psql', '-U', 'palette', '-d', 'palette', '-q'],
                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
psql.stdin.write(PSQL_INPUT)
psql.stdin.flush()


def read_db():
    global latest_db
    for line in psql.stdout:
        if re.fullmatch(r'\d+,\d+,\d+', line.strip()):
            latest_db = tuple(line.strip().split(','))


def stop(*_):
    global running
    running = False


signal.signal(signal.SIGTERM, stop)
signal.signal(signal.SIGINT, stop)
threading.Thread(target=read_db, daemon=True).start()


def hikari():
    try:
        with urllib.request.urlopen(f'{MARKET_URL}/actuator/prometheus', timeout=2) as res:
            text = res.read().decode()
    except Exception:
        return {k: '' for k in METRICS}
    out = {}
    for key, metric in METRICS.items():
        m = re.search(rf'^{metric}\{{[^}}]*\}} (\S+)', text, re.M)
        out[key] = m.group(1) if m else ''
    return out


with open(OUT, 'w', buffering=1) as f:
    f.write('time,lock_waiting,db_active,db_total,hikari_active,hikari_pending,hikari_timeout_total\n')
    while running:
        started = time.time()
        h = hikari()
        now = datetime.now().strftime('%H:%M:%S.%f')[:-3]
        f.write(f'{now},{",".join(latest_db)},{h["hikari_active"]},{h["hikari_pending"]},{h["hikari_timeout_total"]}\n')
        time.sleep(max(0, INTERVAL - (time.time() - started)))

psql.terminate()
# docker exec를 끊어도 컨테이너 안의 psql이 \watch를 계속 돌 수 있어서 이름표로 찾아 끊는다
subprocess.run(['docker', 'exec', PG_CONTAINER, 'psql', '-U', 'palette', '-d', 'palette', '-tAc',
                f"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name = '{APP_NAME}'"],
               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
