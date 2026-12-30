-- V24 KAN-386 학습 점수 - 세트를 마칠 때마다 쌓이는 누적 점수의 적립 기록과 계정별 총점 (명세서 §3.20, §5.5).
--
-- 학습 점수는 전국 순위(KAN-387)에 쓰는 값이다. 별을 정하는 세트 점수(0~100)와 다르고, 별과 달리 저장한다 - 순위는 모든
-- 계정의 값을 한 번에 줄 세워야 해서 조회 때마다 계정마다 시도 기록을 다시 셀 수 없다. 숫자와 규칙은 backend
-- LearningPointPolicy에만 있고, 이 표들은 그 계산의 결과를 담는다. 값은 시도 기록(word_set_attempt,
-- intonation_learning_attempt)에서 언제든 다시 계산할 수 있다 - backend LearningPoints가 계산한 값이 저장된 값에 없거나
-- 더 클 때만 쓴다. 표를 더하기만 하므로 옛 이미지로 되돌려도 깨지지 않는다 (옛 이미지는 이 표들을 모른다).
--
-- 세 표 모두 app_user에 FK를 건다. 탈퇴는 계정 행을 지우지 않고(V2) 이 표들의 행을 같은 트랜잭션에서 물리 삭제하므로
-- (§3.14, LearningRecords.purge) ON DELETE 규칙은 기본(NO ACTION)이다. 웹 익명 세션은 이 표들에 닿지 않는다.
--
-- learning_point_grant - 세트(억양 코스 또는 단어 세트) 하나의 하루 적립. 같은 세트는 하루에 한 번만 세므로
-- (계정, 발행본, 세트, KST 날짜)가 기본 키다. 발행본이 다르면 세트 id가 같아도 다른 세트다.
--   content_version  억양 발행본 또는 단어 발행본의 버전. 두 발행본 표 가운데 어느 쪽인지는 버전 문자열이 가른다
--                    (in-..., wd-...). 두 표를 함께 가리킬 수 없어 FK는 걸지 않는다 - 값은 FK가 걸린 시도 행에서 온다.
--   set_id           억양은 코스 id, 단어는 세트 id.
--   earned_on        적립 날짜 - 완료 시각을 Asia/Seoul로 바꾼 날 (출석 V16과 같은 경계).
--   level            구간 번호 - 점수 식(구간 x 10 x 별)의 재료를 그대로 남긴다.
--   stars            그날 받은 별 (1~3). 같은 날 별이 늘면 행을 올려 쓴다 - 내리지는 않는다.
--   earned_at        이 점수에 닿은 완료의 시각 - 행을 쓴 시각이 아니다. 소급한 기록도 실제로 마친 순서가 남는다.
create table learning_point_grant (
    user_id         uuid        not null,
    content_version varchar(40) not null,
    set_id          varchar(40) not null,
    earned_on       date        not null,
    level           integer     not null,
    stars           integer     not null,
    points          integer     not null,
    earned_at       timestamp(6) with time zone not null,
    constraint pk_learning_point_grant primary key (user_id, content_version, set_id, earned_on),
    constraint fk_learning_point_grant_user foreign key (user_id) references app_user (id),
    constraint ck_learning_point_grant_values check (stars between 1 and 3 and points > 0)
);

-- learning_point_level_bonus - 구간 완주 보너스. 계정과 구간마다 한 번이라 그 쌍이 기본 키다. 발행본이 바뀌어도 다시
-- 주지 않으므로 발행본은 키에 없다 (2026-12-30 결정).
create table learning_point_level_bonus (
    user_id   uuid    not null,
    level     integer not null,
    points    integer not null,
    earned_at timestamp(6) with time zone not null,
    constraint pk_learning_point_level_bonus primary key (user_id, level),
    constraint fk_learning_point_level_bonus_user foreign key (user_id) references app_user (id),
    constraint ck_learning_point_level_bonus_points check (points > 0)
);

-- learning_point_total - 계정의 총점 1행. 늘 위 두 표의 합이고 같은 트랜잭션에서 함께 고친다. 점수가 없는 계정은 행이 없다.
--   reached_at  이 총점에 닿은 시각 - 두 적립 표에서 가장 늦은 earned_at. 순위(KAN-387)가 동점을 먼저 닿은 순으로 가른다.
-- 순위 조회용 색인은 여기 두지 않는다 - 순위 조회를 만드는 KAN-387이 그 쿼리에 맞춰 더한다.
create table learning_point_total (
    user_id      uuid    not null,
    total_points integer not null,
    reached_at   timestamp(6) with time zone not null,
    constraint pk_learning_point_total primary key (user_id),
    constraint fk_learning_point_total_user foreign key (user_id) references app_user (id),
    constraint ck_learning_point_total_points check (total_points > 0)
);
