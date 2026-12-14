-- V23 KAN-382 Refresh 토큰, 게스트 발급 상한, 번역 일일 한도를 Redis(ElastiCache Valkey)에서 PostgreSQL로 옮긴다.
--
-- 옛 prod Redis의 메모리 사용은 최근 14일 최대 6.89MB였다. 이 정도는 이미 있는 RDS가 감당하므로 저장소를 DB로
-- 옮기고 ElastiCache를 없앤다 (2026-12-12 결정). 표를 더하기만 하므로 옛 이미지로 되돌려도 깨지지 않는다 - 옛 이미지는
-- 이 표들을 모르고 Redis를 그대로 쓴다.
--
-- 만료는 expires_at 열이고, backend가 10분마다 지난 행을 지운다 (common 패키지의 ExpiredRowSweeper). Redis TTL이 하던
-- 일이다. refresh_token은 읽을 때도 expires_at이 지난 행을 없는 것으로 본다. 두 카운터 표는 날짜가 키라 하루가 바뀌면 새
-- 행으로 세므로, 지난 날의 행은 읽히지 않고 정리만 기다린다.
--
-- refresh_token - Refresh 토큰 하나가 한 행이다. 원문은 저장하지 않고 SHA-256 해시(hex 64자)만 둔다.
--   family_id   한 로그인에서 회전으로 이어진 토큰의 묶음. 재사용 감지와 로그아웃이 묶음째 지운다.
--   rotated_at  회전된 시각. null이면 아직 쓸 수 있는 토큰이다. 회전된 토큰은 원래 만료까지 남겨, 같은 토큰이 다시 오면
--               「모르는 토큰」(만료)과 「이미 쓴 토큰」(복사본이 있다)을 가른다.
--   user_id     계정. 탈퇴는 계정 행을 지우지 않고(PII만 비운다) 이 표의 행을 지우므로 FK를 건다.
create table refresh_token (
    token_hash varchar(64)                 not null,
    user_id    uuid                        not null,
    family_id  uuid                        not null,
    rotated_at timestamp(6) with time zone,
    expires_at timestamp(6) with time zone not null,
    created_at timestamp(6) with time zone not null,
    constraint pk_refresh_token primary key (token_hash),
    constraint fk_refresh_token_user foreign key (user_id) references app_user (id) on delete cascade
);

-- 재사용 감지와 로그아웃이 묶음째 지운다.
create index ix_refresh_token_family on refresh_token (family_id);
-- 탈퇴가 그 계정의 행을 전부 지우고, 게스트 계정 정리가 살아 있는 행이 있는지 본다.
create index ix_refresh_token_user on refresh_token (user_id);
-- 만료 행 정리가 탄다.
create index ix_refresh_token_expires_at on refresh_token (expires_at);

-- guest_issue_quota - 게스트 계정 발급의 IP당 하루 상한 (KAN-329, 명세서 §3.21). 한 통(IPv4 주소 하나, IPv6 앞 64비트)의
-- 하루 발급 수다. IP 원문은 두지 않는다 - bucket은 Access 서명 키에서 끌어낸 키로 만든 HMAC-SHA256(hex 64자)이다.
-- day는 한국 시각 날짜이고, 행은 다음 날 KST 01시에 만료된다.
create table guest_issue_quota (
    bucket     varchar(64)                 not null,
    day        date                        not null,
    used       integer                     not null,
    expires_at timestamp(6) with time zone not null,
    constraint pk_guest_issue_quota primary key (bucket, day),
    constraint ck_guest_issue_quota_used check (used >= 0)
);

create index ix_guest_issue_quota_expires_at on guest_issue_quota (expires_at);

-- translation_quota - 번역 일일 한도 (KAN-266, KAN-322, 명세서 §3.18). 계정의 그날 성공 칸 수(used)와 LLM 호출
-- 수(calls)다. day는 한국 시각 날짜이고, 행은 다음 날 KST 01시에 만료된다. 탈퇴해도 따로 지우지 않고 만료를 기다리므로
-- (방침 고지) FK를 걸지 않는다.
create table translation_quota (
    user_id    uuid                        not null,
    day        date                        not null,
    used       integer                     not null,
    calls      integer                     not null,
    expires_at timestamp(6) with time zone not null,
    constraint pk_translation_quota primary key (user_id, day),
    constraint ck_translation_quota_counts check (used >= 0 and calls >= 0)
);

create index ix_translation_quota_expires_at on translation_quota (expires_at);
