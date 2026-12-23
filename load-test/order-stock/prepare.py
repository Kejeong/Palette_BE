#!/usr/bin/env python3
# 재고 경합 측정 준비: 구매자 BUYERS명이 같은 옵션 1개를 장바구니에 담아 둔다. 재고는 STOCK개로 맞춘다.
# 구매자는 load-{RUN_ID}-{번호}@test.com (비밀번호 Load1234!)이고, 이미 가입돼 있으면 그대로 쓴다.
#
# - 로컬 전용. 대상 옵션 한 개의 재고만 바꾼다 (다른 옵션은 건드리지 않음)
# - 같은 옵션을 이미 담아 둔 구매자는 다시 담지 않고 그 장바구니 항목을 쓴다 (수량이 합쳐지지 않게)
# - 주문 생성 요청은 k6가 보낸다. 여기서는 장바구니 항목 번호만 csv로 남긴다
#
# 사용법: load-test/order-stock/prepare.py [BUYERS] [STOCK] [RUN_ID]   (기본 300, 100, stock)
# 환경 변수: OPTION_ID(기본: 판매 중인 첫 옵션), MEMBER_URL, MARKET_URL, PG_CONTAINER
#   COUPON_MODE  none(기본, 쿠폰 없이 주문) | shared(모두 같은 장바구니 쿠폰 1개) | per-buyer(구매자마다 쿠폰 1개)
#                쿠폰은 최소 주문 10,000원 이상이면 2,000원 할인, 수량 무제한이다. 이름이 k6-{RUN_ID}-... 라서 cleanup.sql이 지운다
# 결과: load-test/results/order-stock/buyers-{RUN_ID}.csv (buyerIndex,memberId,cartItemId,couponId,expectedTotalPrice)
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BUYERS = int(sys.argv[1]) if len(sys.argv) > 1 else 300
STOCK = int(sys.argv[2]) if len(sys.argv) > 2 else 100
RUN_ID = sys.argv[3] if len(sys.argv) > 3 else 'stock'
MEMBER_URL = os.environ.get('MEMBER_URL', 'http://localhost:8081')
MARKET_URL = os.environ.get('MARKET_URL', 'http://localhost:8082')
PG_CONTAINER = os.environ.get('PG_CONTAINER', 'palette-postgres')
COUPON_MODE = os.environ.get('COUPON_MODE', 'none')
COUPON_DISCOUNT = 2000
COUPON_MIN_ORDER = 10000
REDIS_HOST = os.environ.get('REDIS_HOST', 'localhost')
REDIS_PORT = os.environ.get('REDIS_PORT', '6379')
ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
OUT = os.path.join(ROOT, 'load-test', 'results', 'order-stock', f'buyers-{RUN_ID}.csv')


def sql(query):
    out = subprocess.run(['docker', 'exec', PG_CONTAINER, 'psql', '-U', 'palette', '-d', 'palette', '-tAc', query],
                         check=True, capture_output=True, text=True).stdout
    return [line.split('|') for line in out.strip().splitlines() if line]


def call(method, url, token=None, body=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['Authorization'] = f'Bearer {token}'
    req = urllib.request.Request(url, method=method, headers=headers,
                                 data=json.dumps(body).encode() if body is not None else None)
    try:
        with urllib.request.urlopen(req, timeout=60) as res:
            return json.load(res)
    except urllib.error.HTTPError as e:
        return json.load(e)


def email(i):
    return f'load-{RUN_ID}-{i}@test.com'


def signup(i):
    res = call('POST', f'{MEMBER_URL}/api/v1/auth/signup', body={
        'email': email(i), 'password': 'Load1234!', 'name': '재고부하', 'verificationToken': f'load-{RUN_ID}-{i}'})
    return res.get('resultCode', '')   # 이미 가입돼 있으면 409


def prepare_cart(i, option_id):
    login = call('POST', f'{MEMBER_URL}/api/v1/auth/login', body={'email': email(i), 'password': 'Load1234!'})
    if 'data' not in login or not login['data']:
        raise SystemExit(f'구매자 {i} 로그인 실패: {login}')
    token = login['data']['accessToken']

    def find_item():
        cart = call('GET', f'{MARKET_URL}/api/v1/cart', token)['data']
        return next((it for it in cart['items'] if it['optionId'] == option_id), None)

    item = find_item()
    if item is None:
        added = call('POST', f'{MARKET_URL}/api/v1/cart/items', token, {'optionId': option_id, 'quantity': 1})
        if added.get('resultCode') != '200-1':
            raise SystemExit(f'구매자 {i} 장바구니 담기 실패: {added}')
        item = find_item()
    return i, item['itemId'], item['lineAmount']


def create_coupons():
    """COUPON_MODE에 맞게 장바구니 쿠폰을 만들고 {구매자 번호: 쿠폰 id}를 돌려준다"""
    if COUPON_MODE == 'none':
        return {}
    if COUPON_MODE not in ('shared', 'per-buyer'):
        sys.exit(f'COUPON_MODE는 none|shared|per-buyer 중 하나여야 합니다: {COUPON_MODE}')
    names = [f'k6-{RUN_ID}-shared'] if COUPON_MODE == 'shared' else [f'k6-{RUN_ID}-{i}' for i in range(BUYERS)]
    values = ','.join(f"('{n}')" for n in names)
    sql(f"""WITH c AS (
          INSERT INTO market.coupon (quantity_limited, created_at, issuer_id, updated_at, valid_from, valid_until,
                                     coupon_type, issuer_type, status, name)
          SELECT false, now(), 1, now(), now() - interval '1 day', now() + interval '30 days', 'CART', 'ADMIN', 'ACTIVE', v.name
          FROM (VALUES {values}) AS v(name) RETURNING id)
        INSERT INTO market.cart_coupon_tier (coupon_id, created_at, discount_amount, min_order_amount, updated_at)
        SELECT id, now(), {COUPON_DISCOUNT}, {COUPON_MIN_ORDER}, now() FROM c""")
    ids = {r[1]: int(r[0]) for r in sql(f"SELECT id, name FROM market.coupon WHERE name IN ({','.join(repr(n) for n in names)})")}
    if COUPON_MODE == 'shared':
        return {i: ids[names[0]] for i in range(BUYERS)}
    return {i: ids[f'k6-{RUN_ID}-{i}'] for i in range(BUYERS)}


def main():
    option_id = int(os.environ['OPTION_ID']) if 'OPTION_ID' in os.environ else int(sql(
        "SELECT o.id FROM market.product_option o JOIN market.product p ON p.id = o.product_id "
        "WHERE p.status = 'ON_SALE' ORDER BY o.id LIMIT 1")[0][0])

    # 1) 이메일 인증을 건너뛰는 토큰을 Redis에 넣고 가입시킨다
    # 앱이 접속하는 Redis(REDIS_HOST:REDIS_PORT, 기본 localhost:6379)에 직접 넣는다. docker exec로 넣으면
    # 이 Mac처럼 호스트 Redis와 Docker Redis가 같은 포트에 둘 다 떠 있을 때 앱이 못 본다
    commands = ''.join(f'SET member:email-verified:load-{RUN_ID}-{i} {email(i)} EX 3600\n' for i in range(BUYERS))
    subprocess.run(['redis-cli', '-h', REDIS_HOST, '-p', REDIS_PORT], input=commands, check=True,
                   capture_output=True, text=True)
    print(f'인증 토큰 {BUYERS}개 준비 ({REDIS_HOST}:{REDIS_PORT})')
    with ThreadPoolExecutor(10) as pool:
        codes = list(pool.map(signup, range(BUYERS)))
    created = sum(1 for c in codes if c.startswith('2'))
    print(f'가입 결과: 새로 가입 {created}명, 이미 있음/기타 {len(codes) - created}명 (코드 {sorted(set(codes))})')

    # 2) 대상 옵션 재고를 맞춘다
    sql(f'UPDATE market.option_stock SET stock = {STOCK} WHERE option_id = {option_id}')
    print(f'옵션 {option_id} 재고 = {STOCK}')

    # 3) 구매자마다 같은 옵션 1개를 장바구니에 담는다
    with ThreadPoolExecutor(10) as pool:
        results = list(pool.map(lambda i: prepare_cart(i, option_id), range(BUYERS)))

    coupons = create_coupons()
    print(f'쿠폰 모드: {COUPON_MODE}' + (f' (쿠폰 {len(set(coupons.values()))}개)' if coupons else ''))

    members = {row[1]: int(row[0]) for row in sql(
        f"SELECT id, email FROM member.member WHERE email LIKE 'load-{RUN_ID}-%@test.com'")}
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, 'w') as f:
        f.write('buyerIndex,memberId,cartItemId,couponId,expectedTotalPrice\n')
        for i, item_id, line_amount in sorted(results):
            expected = line_amount - COUPON_DISCOUNT if i in coupons else line_amount   # 쿠폰을 쓰면 할인 후 금액
            f.write(f'{i},{members[email(i)]},{item_id},{coupons.get(i, "")},{expected}\n')
    print(f'구매자 {len(results)}명 준비 완료 (RUN_ID={RUN_ID}, optionId={option_id}) → {OUT}')


if __name__ == '__main__':
    main()
