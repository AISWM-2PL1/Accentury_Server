package app.accentury.backend.learning;

import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 계정의 학습 기록 파기 (명세서 §3.14, §5.5) - 회원 탈퇴가 계정 파기와 같은 트랜잭션에서 부른다.
 * <p>
 * 단어 학습(KAN-265)은 시도를 지우면 답안이 FK {@code on delete cascade}로 따라 지워지고, 오답은 계정에 매달려 있어
 * 따로 지운다. 억양 학습 채점(KAN-267)은 시도 행만 있다 - 음성 버킷에 남은 학습 녹음과 대응표 행은 레벨테스트 음성과
 * 같이 탈퇴 뒤에도 남는다 (§3.19). 레벨테스트 최근 등급(KAN-268, §3.20)은 계정당 1행이라 그 행을 지운다. 출석일
 * (KAN-286, §3.20)도 전부 지운다. 학습 점수의 적립 기록과 총점(KAN-386, §3.20)도 지운다 - 시도 기록에서 나온 값이라
 * 시도가 없으면 뜻이 없다. 순위표 별명(KAN-387, §3.23)도 지운다 - 총점과 함께 지워져 그 순간 순위표에서 빠진다. 발행본은
 * 콘텐츠라 건드리지 않는다.
 */
@Component
public class LearningRecords {

    private final WordSetAttemptRepository wordAttempts;
    private final WordWrongAnswerRepository wrongAnswers;
    private final IntonationAttemptRepository intonationAttempts;
    private final LevelTestRecords levelTestRecords;
    private final LearningAttendance attendance;
    private final LearningPoints points;
    private final LeaderboardAliases aliases;

    LearningRecords(WordSetAttemptRepository wordAttempts, WordWrongAnswerRepository wrongAnswers,
                    IntonationAttemptRepository intonationAttempts, LevelTestRecords levelTestRecords,
                    LearningAttendance attendance, LearningPoints points, LeaderboardAliases aliases) {
        this.wordAttempts = wordAttempts;
        this.wrongAnswers = wrongAnswers;
        this.intonationAttempts = intonationAttempts;
        this.levelTestRecords = levelTestRecords;
        this.attendance = attendance;
        this.points = points;
        this.aliases = aliases;
    }

    /** 파기한 행 수 (단어 시도 + 오답 + 억양 시도 + 최근 등급 + 출석일 + 학습 점수 + 순위표 별명). 호출부에 트랜잭션 필요. */
    public int purge(UUID userId) {
        return wordAttempts.deleteByUserId(userId) + wrongAnswers.deleteByUserId(userId)
                + intonationAttempts.deleteByUserId(userId) + levelTestRecords.purge(userId)
                + attendance.purge(userId) + points.purge(userId) + aliases.purge(userId);
    }
}
