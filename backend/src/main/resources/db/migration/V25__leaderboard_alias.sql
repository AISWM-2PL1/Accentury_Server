-- V25 KAN-387 전국 순위 - 순위표에 보이는 자동 별명과 순위 조회용 색인 (명세서 §3.23, §5.5).
--
-- 순위표는 학습 점수 총점(V24 learning_point_total)으로 계정을 한 줄로 세운다. 다른 이용자에게 보이는 첫 값이라 이름은
-- 서버가 지은 별명만 쓴다 - 로그인 제공자가 준 닉네임(app_user.nickname)은 본명일 수 있고 구글과 애플은 주지 않는다.
-- 이용자가 직접 입력하지 않으므로 욕설 필터와 신고 기능이 필요 없다 (2026-12-30 결정). 표와 색인을 더하기만 하므로 옛
-- 이미지로 되돌려도 깨지지 않는다.
--
-- leaderboard_alias - 계정당 별명 1행. 학습 점수가 처음 적립될 때 같은 트랜잭션에서 만들고, 점수가 없는 계정은 순위를 처음
-- 조회하거나 별명을 다시 뽑을 때 만든다 (backend LeaderboardAliases).
--   alias          꾸밈말 + 이름 + 세 자리 숫자 (예: 씩씩한 갈매기 482). 낱말 목록은 backend LeaderboardAliasWords에 있다.
--                  계정끼리 겹치지 않는다 - 유일 제약이 막고, 겹치는 후보가 나오면 backend가 다른 후보를 뽑는다.
--   rerolled_on    마지막으로 다시 뽑은 날짜 (Asia/Seoul). 한 번도 다시 뽑지 않았으면 null이다.
--   reroll_count   그날 다시 뽑은 횟수 - 하루 한도(5번)를 이 행에서 세어 태스크 수와 무관하게 한다. 날짜가 바뀌면 1부터다.
--
-- app_user에 FK를 건다. 탈퇴는 계정 행을 지우지 않고(V2) 이 행을 같은 트랜잭션에서 물리 삭제하므로(§3.14,
-- LearningRecords.purge) ON DELETE 규칙은 기본(NO ACTION)이다. 탈퇴하면 총점과 별명이 함께 지워져 그 순간 순위표에서 빠진다.
create table leaderboard_alias (
    user_id      uuid        not null,
    alias        varchar(40) not null,
    rerolled_on  date,
    reroll_count integer     not null default 0,
    created_at   timestamp(6) with time zone not null,
    updated_at   timestamp(6) with time zone not null,
    constraint pk_leaderboard_alias primary key (user_id),
    constraint fk_leaderboard_alias_user foreign key (user_id) references app_user (id),
    constraint ux_leaderboard_alias_alias unique (alias),
    constraint ck_leaderboard_alias_reroll_count check (reroll_count >= 0)
);

-- 순위 조회 - 총점이 높은 순, 동점이면 그 총점에 먼저 닿은 순, 그것도 같으면 계정 id 순 (§3.23). 상위 100명은 이 색인의
-- 앞에서 100행을 읽고, 내 순위는 나보다 앞선 구간의 행 수를 센다.
create index ix_learning_point_total_rank on learning_point_total (total_points desc, reached_at, user_id);
