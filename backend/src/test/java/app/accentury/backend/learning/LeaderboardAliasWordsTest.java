package app.accentury.backend.learning;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 순위표 별명의 낱말과 모양 (KAN-387, 명세서 §3.23) - DB 없이 고정한다. 겹침과 다시 뽑기는 {@code LeaderboardApiTest}가 본다. */
class LeaderboardAliasWordsTest {

    private static final Pattern SHAPE = Pattern.compile("^(\\S+) (\\S+) ([1-9][0-9]{2})$");

    @Test
    void 꾸밈말과_이름은_스무_개씩이고_겹치지_않는다() {
        assertEquals(20, LeaderboardAliasWords.MODIFIERS.size());
        assertEquals(20, LeaderboardAliasWords.NAMES.size());
        assertEquals(20, new HashSet<>(LeaderboardAliasWords.MODIFIERS).size(), "같은 꾸밈말이 둘 있으면 조합 수가 준다");
        assertEquals(20, new HashSet<>(LeaderboardAliasWords.NAMES).size(), "같은 이름이 둘 있으면 조합 수가 준다");
    }

    @Test
    void 낱말은_한글만이고_띄어쓰기와_숫자가_없다() {
        // 별명을 「꾸밈말 이름 숫자」로 다시 가를 수 있어야 하고, 낱말에 섞인 공백이나 숫자는 화면에서 모양을 깬다.
        Pattern hangul = Pattern.compile("^[가-힣]+$");
        for (List<String> words : List.of(LeaderboardAliasWords.MODIFIERS, LeaderboardAliasWords.NAMES)) {
            for (String word : words) {
                assertTrue(hangul.matcher(word).matches(), word);
            }
        }
    }

    @Test
    void 별명은_꾸밈말과_이름과_세_자리_숫자를_띄어_쓴다() {
        Random random = new Random(386);
        for (int i = 0; i < 2_000; i++) {
            String alias = LeaderboardAliasWords.random(random);
            var shape = SHAPE.matcher(alias);
            assertTrue(shape.matches(), alias);
            assertTrue(LeaderboardAliasWords.MODIFIERS.contains(shape.group(1)), alias);
            assertTrue(LeaderboardAliasWords.NAMES.contains(shape.group(2)), alias);
            int number = Integer.parseInt(shape.group(3));
            assertTrue(number >= 100 && number <= 999, alias);
        }
    }

    @Test
    void 가장_긴_별명도_열_길이에_들어간다() {
        int longestModifier = LeaderboardAliasWords.MODIFIERS.stream().mapToInt(String::length).max().orElseThrow();
        int longestName = LeaderboardAliasWords.NAMES.stream().mapToInt(String::length).max().orElseThrow();
        // 꾸밈말 + 공백 + 이름 + 공백 + 숫자 세 자리. leaderboard_alias.alias는 varchar(40)이다 (V25).
        assertTrue(longestModifier + 1 + longestName + 1 + 3 <= LeaderboardAliasWords.MAX_LENGTH);
        assertEquals(40, LeaderboardAliasWords.MAX_LENGTH);
    }

    @Test
    void 같은_난수에서는_같은_별명이_나온다() {
        // 겹치는 후보를 다시 뽑는 경로를 테스트가 난수 씨앗으로 재현한다 (LeaderboardApiTest).
        assertEquals(LeaderboardAliasWords.random(new Random(7)), LeaderboardAliasWords.random(new Random(7)));
    }
}
