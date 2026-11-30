package com.fungame.songquiz.domain.quiz;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public final class SongAnswerNormalizer {

    private static final String DECORATIVE_PUNCTUATION = ".,'’′‘\"“”!?~·…-–—()[]{}:;";
    private static final String STORED_ANSWER_DELIMITER = ",";
    private static final int MAX_STORED_ANSWERS_LENGTH = 255;
    private static final int MAX_HINT_LENGTH = 100;
    private static final char FIRST_CONSONANT = 'ㄱ';
    private static final char LAST_CONSONANT = 'ㅎ';

    private SongAnswerNormalizer() {
    }

    public static List<String> normalizeForStorage(String title, List<String> candidates) {
        if (title == null || title.isBlank()) {
            return List.of();
        }

        List<String> stored = new ArrayList<>();
        stored.add(title);
        int storedLength = title.length();

        List<String> allCandidates = new ArrayList<>();
        allCandidates.add(title);
        if (candidates != null) {
            allCandidates.addAll(candidates);
        }

        for (String candidate : allCandidates) {
            if (candidate == null || candidate.isBlank()) {
                continue;
            }
            Optional<String> typed = typedForm(candidate);
            if (typed.isEmpty()) {
                continue;
            }

            String answer = typed.get();
            boolean redundant = answer.isEmpty() || stored.contains(answer);
            int lengthWithAnswer = storedLength + STORED_ANSWER_DELIMITER.length() + answer.length();
            if (redundant || lengthWithAnswer > MAX_STORED_ANSWERS_LENGTH) {
                continue;
            }

            stored.add(answer);
            storedLength = lengthWithAnswer;
        }

        return List.copyOf(stored);
    }

    public static Optional<String> normalizeHint(String rawHint) {
        if (rawHint == null || rawHint.isBlank()) {
            return Optional.empty();
        }

        String normalized = Choseong.of(rawHint.strip());
        if (normalized.isEmpty() || normalized.length() > MAX_HINT_LENGTH) {
            return Optional.empty();
        }

        boolean hasHangulInitial = false;
        for (char ch : normalized.toCharArray()) {
            if (isHangulInitial(ch)) {
                hasHangulInitial = true;
            } else if (Character.isLetter(ch)) {
                return Optional.empty();
            }
        }

        return hasHangulInitial ? Optional.of(normalized) : Optional.empty();
    }

    private static Optional<String> typedForm(String text) {
        StringBuilder typed = new StringBuilder();
        for (int codePoint : text.codePoints().toArray()) {
            if (isDropped(codePoint)) {
                continue;
            }
            if (!Character.isLetterOrDigit(codePoint)) {
                return Optional.empty();
            }
            typed.appendCodePoint(Character.toLowerCase(codePoint));
        }

        return Optional.of(typed.toString());
    }

    private static boolean isDropped(int codePoint) {
        return Character.isWhitespace(codePoint)
                || Character.isSpaceChar(codePoint)
                || DECORATIVE_PUNCTUATION.indexOf(codePoint) >= 0;
    }

    private static boolean isHangulInitial(char ch) {
        return ch >= FIRST_CONSONANT && ch <= LAST_CONSONANT;
    }
}
