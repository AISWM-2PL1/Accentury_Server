package app.accentury.backend.learning;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * 순위표 자동 별명의 낱말과 모양 (KAN-387, 명세서 §3.23) - 낱말은 여기에만 둔다.
 * <p>
 * 별명은 꾸밈말 하나, 이름 하나, 세 자리 숫자를 띄어 쓴다 (예: 씩씩한 갈매기 482). 이용자가 직접 입력하지 않고 서버가
 * 무작위로 짓는다 - 본명이 드러나지 않고 욕설 필터가 필요 없다 (2026-12-30 결정).
 * <p>
 * <b>낱말을 고르는 기준.</b> 꾸밈말은 칭찬으로만 읽히는 말이다. 이름은 바다와 자연에서 고르되 사람을 놀리는 데 쓰이는
 * 동물(돼지, 곰, 여우, 뱀 같은 것)과 속된 뜻이 있는 말은 넣지 않는다. 어느 꾸밈말과 어느 이름을 붙여도 놀림이나 비하로
 * 읽히지 않아야 한다 - 낱말을 더할 때 모든 조합을 그 눈으로 다시 본다.
 * <p>
 * 조합은 꾸밈말 수 x 이름 수 x 900개다. 지금 20 x 20 x 900 = 360,000개다. 계정 수가 이 수의 절반에 가까워지면 겹치는
 * 후보가 잦아지므로 낱말을 늘린다. 낱말을 빼거나 바꿔도 이미 지은 별명은 그대로 남는다 (별명은 문자열로 저장한다).
 */
final class LeaderboardAliasWords {

    /** 꾸밈말 - 사람을 좋게 이르는 말만. */
    static final List<String> MODIFIERS = List.of(
            "씩씩한", "느긋한", "반가운", "든든한", "야무진",
            "다정한", "용감한", "부지런한", "명랑한", "차분한",
            "슬기로운", "재빠른", "꿋꿋한", "포근한", "상냥한",
            "당찬", "유쾌한", "너그러운", "산뜻한", "반짝이는");

    /** 이름 - 바다와 자연. */
    static final List<String> NAMES = List.of(
            "갈매기", "돌고래", "수달", "거북이", "고래",
            "백로", "두루미", "다람쥐", "사슴", "동백",
            "매화", "벚꽃", "유자", "소나무", "대나무",
            "파도", "등대", "노을", "별빛", "조약돌");

    /** 숫자는 세 자리다 - 100부터 999. */
    static final int NUMBER_FROM = 100;
    static final int NUMBER_TO = 999;

    /** 가장 긴 별명도 {@code leaderboard_alias.alias} 열(40자)에 들어가야 한다 - 테스트가 고정한다. */
    static final int MAX_LENGTH = 40;

    private LeaderboardAliasWords() {
    }

    /** 무작위 별명 하나. 이미 쓰이는지는 모른다 - 겹치면 부르는 쪽이 다시 뽑는다 ({@link LeaderboardAliases}). */
    static String random(RandomGenerator random) {
        return MODIFIERS.get(random.nextInt(MODIFIERS.size())) + " "
                + NAMES.get(random.nextInt(NAMES.size())) + " "
                + random.nextInt(NUMBER_FROM, NUMBER_TO + 1);
    }
}
