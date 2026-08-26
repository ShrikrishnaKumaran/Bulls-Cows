package com.bullscows.game.engine;

import java.util.HashSet;
import java.util.Set;

/**
 * Bulls and Cows scoring, porting {@code utils/gameRules.js}.
 *
 * <p>This is the one piece of the migration where behavior must match the
 * original <b>exactly</b> rather than merely correctly: any divergence silently
 * changes game outcomes. A generated truth table of 17k cases taken from the
 * running JS implementation pins it (see {@code GameRulesParityTest}).
 *
 * <p><b>Note on the cows calculation.</b> The original counts a cow whenever a
 * non-bull guess digit appears anywhere in the secret, without excluding
 * positions already consumed by bulls:
 *
 * <pre>{@code
 * if (secretArray[i] !== guessArray[i] && secretArray.includes(guessArray[i])) cows++;
 * }</pre>
 *
 * <p>For the classic algorithm that would over-count on repeated digits, but
 * both secret and guess are validated to have all-unique digits, so each digit
 * can match at most once and the result is correct. It is reproduced verbatim
 * regardless — "fixing" it would risk changing scores for no benefit.
 */
public final class GameRules {

  private GameRules() {}

  /** Outcome of validating a secret or guess. */
  public record Validation(boolean isValid, String error) {
    public static Validation valid() {
      return new Validation(true, null);
    }

    public static Validation invalid(String error) {
      return new Validation(false, error);
    }
  }

  /**
   * Result of scoring a guess.
   *
   * @param shit digits not present in the secret; named as in the original
   *     payload, which the client reads directly
   * @param error non-null only when an input failed validation
   */
  public record Result(int bulls, int cows, int shit, boolean isWin, String error) {
    static Result failure(String error) {
      return new Result(0, 0, 0, false, error);
    }
  }

  /**
   * Validates a secret or guess.
   *
   * <p>Checks run in the same order as the original so error messages match:
   * required → length → digits-only → uniqueness.
   */
  public static Validation validateInput(String value, int digits) {
    if (value == null || value.isEmpty()) {
      return Validation.invalid("Input is required");
    }
    if (value.length() != digits) {
      return Validation.invalid("Input must be exactly " + digits + " digits");
    }
    for (int i = 0; i < value.length(); i++) {
      if (!Character.isDigit(value.charAt(i))) {
        return Validation.invalid("Input must contain only numbers");
      }
    }
    Set<Character> unique = new HashSet<>();
    for (int i = 0; i < value.length(); i++) {
      unique.add(value.charAt(i));
    }
    if (unique.size() != digits) {
      return Validation.invalid("All digits must be unique");
    }
    return Validation.valid();
  }

  /** Scores {@code guess} against {@code secret}. */
  public static Result calculate(String secret, String guess, int digits) {
    Validation secretValidation = validateInput(secret, digits);
    if (!secretValidation.isValid()) {
      return Result.failure("Invalid secret: " + secretValidation.error());
    }
    Validation guessValidation = validateInput(guess, digits);
    if (!guessValidation.isValid()) {
      return Result.failure("Invalid guess: " + guessValidation.error());
    }

    int bulls = 0;
    for (int i = 0; i < digits; i++) {
      if (secret.charAt(i) == guess.charAt(i)) {
        bulls++;
      }
    }

    int cows = 0;
    for (int i = 0; i < digits; i++) {
      if (secret.charAt(i) != guess.charAt(i) && secret.indexOf(guess.charAt(i)) >= 0) {
        cows++;
      }
    }

    int shit = digits - bulls - cows;
    boolean isWin = bulls == digits;

    return new Result(bulls, cows, shit, isWin, null);
  }
}
