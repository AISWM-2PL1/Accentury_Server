#!/usr/bin/env python3
"""Valkey(ElastiCache)의 Refresh 토큰과 하루 한도 카운터를 PostgreSQL로 한 번 옮긴다 (KAN-382, 일회성).

KAN-382 이미지(V23)는 Refresh 토큰과 한도 카운터를 DB 표(refresh_token, guest_issue_quota, translation_quota)에서만
읽는다. 배포 직후 Valkey에 남은 키를 그대로 옮겨, 배포 전에 로그인한 사용자가 다시 로그인하지 않고 살아 있는 게스트
계정이 정리 잡(기동 65분 뒤 첫 회차)에 파기되지 않게 한다. ElastiCache를 지운 뒤에는 쓸 일이 없다.

언제 돌리나:
  배포 전   dry-run으로 한 번 돌려 두 접속과 건수를 확인한다. V23이 아직 없으면 그렇다고 알리고 세기만 한다.
  배포 직후 Release 배포가 끝나 옛 태스크가 내려간 직후, 가능한 한 빨리 dry-run 한 번과 --apply 한 번. 그 전에는 옛 태스크가
            Valkey에 계속 쓰고, 새 태스크가 뜬 뒤 이 스크립트가 끝날 때까지 refresh한 사용자는 401로 로그아웃될 수 있다
            (2026-12-14 사용자 결정으로 감수).
  50분 규칙 새 태스크 기동 뒤 50분 안에 --apply를 끝내지 못하면 옛 이미지로 롤백한다. 게스트 정리 잡의 첫 회차(기동 65분
            뒤)는 Refresh 행이 없는 게스트를 되돌릴 수 없게 파기하는데, 이전 전에는 살아 있는 게스트도 행이 없다. ElastiCache를
            지우는 인프라 apply 전이라 롤백할 수 있다.

옮기는 것:
  rt:{해시}        Refresh 토큰 한 행. 남은 수명(PTTL)으로 expires_at을 정한다. 회전된 토큰(s=U)은 rotated_at을 지금으로
                   찍는다 - 값 자체는 쓰이지 않고 "회전됨"만 뜻한다. 자기 패밀리 집합(rtfam)에 없는 토큰은 옛 이미지도
                   무효로 보므로 옮기지 않는다. 계정 행이 없는 토큰은 FK를 지킬 수 없어 건너뛴다.
  gq:{HMAC}:{날짜}  게스트 발급 카운터. 키의 HMAC과 날짜를 그대로 행의 키로 쓴다(서명 키에서 끌어낸 같은 HMAC이다).
  trq:, trc:       번역 성공 칸과 LLM 호출 수. 같은 계정과 날짜의 두 키를 한 행으로 합친다.
  rtfam, rtuser    옮기지 않는다 - 패밀리와 계정은 rt 키의 필드에 있다.

--apply는 한 번만 돌리고 다시 돌리지 않는다. 카운터는 이미 새 이미지가 센 값에 더하므로(on conflict 덧셈) 두 번 돌리면
그날 카운터가 두 번 더해진다. 토큰도 그사이 DB에서 지운 패밀리(로그아웃, 재사용 폐기, 탈퇴)를 다시 넣는다. 첫 실행에도 같은
틈이 있다 - 배포 뒤 이전 전에 새 이미지에서 한 로그아웃은 DB에 그 토큰이 없어 아무것도 지우지 못하고, 이전이 그 패밀리를
넣어 다시 살린다. 몇 분짜리 틈이라 감수하고, 그래서 배포 직후 바로 돌린다. 기본은 dry-run이라 세기만 하고 쓰지 않는다.

출력에는 건수만 남긴다. 토큰 해시, 계정 id, IP HMAC은 찍지 않는다.

준비 (운영자 맥, 이 스크립트 밖에서):
  1. 의존성: python3 -m venv /tmp/kan382-venv && /tmp/kan382-venv/bin/pip install 'redis>=5,<7' 'psycopg[binary]>=3.2,<4'
  2. 접속 경로: docs/ops/rds-flyway.md의 DB 접속과 같다 - AI 호스트를 거치는 SSM 포트 포워딩 두 개(RDS 5432, Valkey 6379)와
     그 동안만 여는 임시 보안 그룹 규칙(rds-sg와 redis-sg에 ai-sg 출처). 끝나면 규칙을 바로 닫는다.
  3. 비밀값은 환경 변수로만 넘긴다(명령 인자와 화면에 남기지 않는다):
       VALKEY_PASSWORD  SSM /accentury/prod/SPRING_DATA_REDIS_PASSWORD (SecureString)
       PGPASSWORD       RDS 마스터 시크릿(Secrets Manager)의 password
     Valkey는 전송 암호화를 켜 두었으므로 TLS로 붙는다. 포트 포워딩이라 인증서의 호스트 이름이 맞지 않아 이름 검사만 끈다 -
     구간은 SSM 세션이 이미 암호화한다.

실행:
  /tmp/kan382-venv/bin/python scripts/valkey-to-postgres.py --valkey-port 16379 --pg-port 15432 --pg-user <마스터 사용자>
  /tmp/kan382-venv/bin/python scripts/valkey-to-postgres.py --valkey-port 16379 --pg-port 15432 --pg-user <마스터 사용자> --apply
"""

import argparse
import datetime as dt
import os
import sys
import uuid
from collections import defaultdict

import psycopg
import redis

KST = dt.timezone(dt.timedelta(hours=9))
TTL = dt.timedelta(days=30)


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--valkey-host", default="127.0.0.1")
    parser.add_argument("--valkey-port", type=int, required=True)
    parser.add_argument("--pg-host", default="127.0.0.1")
    parser.add_argument("--pg-port", type=int, required=True)
    parser.add_argument("--pg-user", required=True)
    parser.add_argument("--pg-db", default="accentury")
    parser.add_argument("--apply", action="store_true", help="DB에 쓴다. 없으면 세기만 한다 (dry-run).")
    return parser.parse_args()


def scan(valkey, pattern):
    return sorted(valkey.scan_iter(match=pattern, count=1000))


def expires_at(now, pttl_ms, fallback):
    """남은 수명으로 만료 시각을 정한다. 키가 사라졌으면(-2) None, 만료가 없으면(-1) fallback이다."""
    if pttl_ms == -2:
        return None
    if pttl_ms == -1:
        return fallback
    return now + dt.timedelta(milliseconds=pttl_ms)


def next_day_one_am(day):
    return dt.datetime.combine(day + dt.timedelta(days=1), dt.time(1, 0), KST)


def collect_tokens(valkey, now):
    rows, stats = [], defaultdict(int)
    for key in scan(valkey, "rt:*"):
        token_hash = key.split(":", 1)[1]
        fields = valkey.hgetall(key)
        user_id, family_id, state = fields.get("u"), fields.get("f"), fields.get("s")
        if not user_id or not family_id or state not in ("A", "U"):
            stats["모양이 틀린 토큰 키"] += 1
            continue
        if not valkey.sismember("rtfam:" + family_id, token_hash):
            stats["패밀리에 없어 옛 이미지도 무효로 보는 토큰"] += 1
            continue
        expiry = expires_at(now, valkey.pttl(key), now + TTL)
        if expiry is None:
            stats["읽는 사이 만료된 토큰"] += 1
            continue
        rows.append((token_hash, uuid.UUID(user_id), uuid.UUID(family_id), now if state == "U" else None,
                     expiry, expiry - TTL))
        stats["회전된 토큰" if state == "U" else "쓸 수 있는 토큰"] += 1
    return rows, stats


def collect_guest_quotas(valkey, now):
    rows = []
    for key in scan(valkey, "gq:*"):
        _, bucket, day_text = key.split(":")
        day = dt.datetime.strptime(day_text, "%Y%m%d").date()
        used = int(valkey.get(key) or 0)
        expiry = expires_at(now, valkey.pttl(key), next_day_one_am(day))
        if expiry is not None and used > 0:
            rows.append((bucket, day, used, expiry))
    return rows


def collect_translation_quotas(valkey, now):
    counts = {}
    for prefix, index in (("trq", 0), ("trc", 1)):
        for key in scan(valkey, prefix + ":*"):
            _, user_id, day_text = key.split(":")
            day = dt.datetime.strptime(day_text, "%Y%m%d").date()
            value = int(valkey.get(key) or 0)
            row = counts.setdefault((uuid.UUID(user_id), day), [0, 0, next_day_one_am(day)])
            row[index] = value
    return [(user_id, day, used, calls, expiry) for (user_id, day), (used, calls, expiry) in counts.items()
            if expiry > now and (used > 0 or calls > 0)]


def main():
    args = parse_args()
    for name in ("VALKEY_PASSWORD", "PGPASSWORD"):
        if not os.environ.get(name):
            sys.exit(f"환경 변수 {name}가 비어 있다. 값은 화면에 찍지 않는다.")

    valkey = redis.Redis(host=args.valkey_host, port=args.valkey_port, password=os.environ["VALKEY_PASSWORD"],
                         ssl=True, ssl_check_hostname=False, decode_responses=True, socket_timeout=10)
    valkey.ping()
    now = dt.datetime.now(dt.timezone.utc)

    tokens, token_stats = collect_tokens(valkey, now)
    guest_quotas = collect_guest_quotas(valkey, now)
    translation_quotas = collect_translation_quotas(valkey, now)

    print(f"Valkey 키 수 {valkey.dbsize()}")
    for label, count in sorted(token_stats.items()):
        print(f"  {label}: {count}")
    print(f"  게스트 발급 카운터 행: {len(guest_quotas)}")
    print(f"  번역 한도 카운터 행: {len(translation_quotas)}")

    with psycopg.connect(host=args.pg_host, port=args.pg_port, user=args.pg_user, dbname=args.pg_db,
                         sslmode="require") as conn:
        with conn.cursor() as cur:
            cur.execute("select version from flyway_schema_history where version = '23' and success")
            migrated = cur.fetchone() is not None
            if not migrated:
                if args.apply:
                    sys.exit("V23이 적용되지 않았다 - KAN-382 이미지가 아직 뜨지 않았다.")
                print("V23이 아직 없다 - 배포 전 사전 점검으로 세기만 한다.")
            cur.execute("select id from app_user where id = any(%s)", ([row[1] for row in tokens],))
            known_users = {row[0] for row in cur.fetchall()}
            missing = [row for row in tokens if row[1] not in known_users]
            tokens = [row for row in tokens if row[1] in known_users]
            print(f"  계정 행이 없어 건너뛸 토큰: {len(missing)}")

            if not args.apply:
                print("dry-run이라 쓰지 않았다. 숫자를 확인한 뒤 배포 직후 --apply로 한 번만 돌린다.")
                return

            cur.executemany("""
                insert into refresh_token (token_hash, user_id, family_id, rotated_at, expires_at, created_at)
                values (%s, %s, %s, %s, %s, %s)
                on conflict (token_hash) do nothing
                """, tokens)
            cur.executemany("""
                insert into guest_issue_quota (bucket, day, used, expires_at) values (%s, %s, %s, %s)
                on conflict (bucket, day) do update set used = guest_issue_quota.used + excluded.used
                """, guest_quotas)
            cur.executemany("""
                insert into translation_quota (user_id, day, used, calls, expires_at) values (%s, %s, %s, %s, %s)
                on conflict (user_id, day) do update
                    set used = translation_quota.used + excluded.used, calls = translation_quota.calls + excluded.calls
                """, translation_quotas)
            cur.execute("select count(*) from refresh_token where expires_at > now()")
            live = cur.fetchone()[0]
        conn.commit()
    print(f"옮겼다. DB의 살아 있는 토큰 행은 {live}개다(새 이미지가 그사이 발급한 것 포함).")


if __name__ == "__main__":
    main()
