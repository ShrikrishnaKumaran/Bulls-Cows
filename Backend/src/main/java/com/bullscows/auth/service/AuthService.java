package com.bullscows.auth.service;

import com.bullscows.auth.RefreshTokenDocument;
import com.bullscows.auth.RefreshTokenRepository;
import com.bullscows.auth.security.TokenService;
import com.bullscows.common.exception.ApiException;
import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Authentication business logic, porting {@code services/authService.js}.
 *
 * <p>Behavioral parity notes:
 *
 * <ul>
 *   <li>Registration checks email <i>then</i> username, so the error message
 *       for a doubly-taken pair matches the original.
 *   <li>The public {@code uid} is a 4-digit {@code #NNNN} generated with a
 *       collision retry, mirroring the Mongoose {@code pre('save')} hook.
 *   <li>Google sign-in links to an existing local account by email rather than
 *       creating a duplicate, and derives a unique username on first sign-in.
 *   <li>Refresh does <b>not</b> rotate the refresh token — the same 30-day
 *       token stays valid until logout or expiry, exactly as before.
 * </ul>
 */
@Service
public class AuthService {

  /** Matches the Mongoose hook's retry budget for UID generation. */
  private static final int MAX_UID_ATTEMPTS = 10;

  private static final SecureRandom RANDOM = new SecureRandom();

  private final UserRepository userRepository;
  private final RefreshTokenRepository refreshTokenRepository;
  private final PasswordEncoder passwordEncoder;
  private final TokenService tokenService;
  private final GoogleTokenVerifier googleTokenVerifier;

  public AuthService(
      UserRepository userRepository,
      RefreshTokenRepository refreshTokenRepository,
      PasswordEncoder passwordEncoder,
      TokenService tokenService,
      GoogleTokenVerifier googleTokenVerifier) {
    this.userRepository = userRepository;
    this.refreshTokenRepository = refreshTokenRepository;
    this.passwordEncoder = passwordEncoder;
    this.tokenService = tokenService;
    this.googleTokenVerifier = googleTokenVerifier;
  }

  /** A newly authenticated user plus the tokens minted for them. */
  public record AuthResult(UserDocument user, String accessToken, String refreshToken) {}

  // ── Register ────────────────────────────────────────────────────────────

  public AuthResult register(String username, String email, String rawPassword) {
    String normalizedEmail = normalizeEmail(email);

    // Order matters: the Node version reported the email clash first.
    if (userRepository.existsByEmail(normalizedEmail)) {
      throw ApiException.badRequest("An account with this email already exists");
    }
    if (userRepository.existsByUsername(username)) {
      throw ApiException.badRequest("This username is already taken");
    }

    UserDocument user = new UserDocument();
    user.setUsername(username);
    user.setEmail(normalizedEmail);
    user.setPassword(passwordEncoder.encode(rawPassword));
    user.setProvider("local");
    user.setUid(generateUniqueUid());

    return issueTokens(userRepository.save(user));
  }

  // ── Login ───────────────────────────────────────────────────────────────

  public AuthResult login(String email, String rawPassword) {
    // A single generic message for both "no such user" and "wrong password"
    // avoids revealing which emails are registered.
    UserDocument user =
        userRepository
            .findByEmail(normalizeEmail(email))
            .orElseThrow(() -> ApiException.unauthorized("Invalid email or password"));

    if (user.getPassword() == null
        || !passwordEncoder.matches(rawPassword, user.getPassword())) {
      throw ApiException.unauthorized("Invalid email or password");
    }

    return issueTokens(user);
  }

  // ── Google ──────────────────────────────────────────────────────────────

  public AuthResult googleLogin(String idToken) {
    GoogleTokenVerifier.GoogleUser payload =
        googleTokenVerifier
            .verify(idToken)
            .orElseThrow(() -> ApiException.unauthorized("Google login failed. Please try again."));

    if (payload.email() == null || payload.email().isBlank()) {
      throw ApiException.unauthorized("Your Google account must have an email address");
    }

    Optional<UserDocument> byGoogleId = userRepository.findByGoogleId(payload.googleId());
    if (byGoogleId.isPresent()) {
      return issueTokens(byGoogleId.get());
    }

    String email = normalizeEmail(payload.email());

    // Link to an existing local account rather than creating a duplicate.
    Optional<UserDocument> byEmail = userRepository.findByEmail(email);
    if (byEmail.isPresent()) {
      UserDocument existing = byEmail.get();
      existing.setGoogleId(payload.googleId());
      // provider intentionally left as-is: an account with a password stays
      // 'local' so password login keeps working alongside Google.
      return issueTokens(userRepository.save(existing));
    }

    UserDocument user = new UserDocument();
    user.setUsername(deriveUniqueUsername(payload.name(), email));
    user.setEmail(email);
    user.setProvider("google");
    user.setGoogleId(payload.googleId());
    user.setUid(generateUniqueUid());

    return issueTokens(userRepository.save(user));
  }

  // ── Refresh / logout ────────────────────────────────────────────────────

  /**
   * Exchanges a refresh token for a new access token.
   *
   * <p>The stored row is checked in addition to the signature so that logout
   * (which flips {@code isRevoked}) takes effect immediately. Expiry is also
   * re-checked in code because TTL eviction runs on a periodic sweep and is not
   * instantaneous.
   */
  public String refreshAccessToken(String refreshToken) {
    String userId =
        tokenService
            .verifyRefreshToken(refreshToken)
            .orElseThrow(() -> ApiException.unauthorized("Session expired. Please login again."));

    RefreshTokenDocument stored =
        refreshTokenRepository
            .findByToken(refreshToken)
            .orElseThrow(() -> ApiException.unauthorized("Session expired. Please login again."));

    if (stored.isRevoked()) {
      throw ApiException.unauthorized("Session expired. Please login again.");
    }
    if (stored.getExpiresAt() != null && stored.getExpiresAt().isBefore(Instant.now())) {
      refreshTokenRepository.delete(stored);
      throw ApiException.unauthorized("Session expired. Please login again.");
    }
    if (!stored.getUser().toHexString().equals(userId)) {
      throw ApiException.unauthorized("Session expired. Please login again.");
    }

    return tokenService.generateAccessToken(userId);
  }

  /** Revokes the refresh token. Missing/unknown tokens are a no-op, as before. */
  public void logout(String refreshToken) {
    if (refreshToken == null || refreshToken.isBlank()) {
      return;
    }
    refreshTokenRepository
        .findByToken(refreshToken)
        .ifPresent(
            token -> {
              token.setRevoked(true);
              refreshTokenRepository.save(token);
            });
  }

  // ── Helpers ─────────────────────────────────────────────────────────────

  private AuthResult issueTokens(UserDocument user) {
    String userId = user.getId().toHexString();
    String accessToken = tokenService.generateAccessToken(userId);
    String refreshToken = tokenService.generateRefreshToken(userId);

    RefreshTokenDocument stored = new RefreshTokenDocument();
    stored.setUser(user.getId());
    stored.setToken(refreshToken);
    stored.setExpiresAt(Instant.now().plus(tokenService.refreshExpiry()));
    stored.setRevoked(false);
    refreshTokenRepository.save(stored);

    return new AuthResult(user, accessToken, refreshToken);
  }

  private static String normalizeEmail(String email) {
    // Mirrors the Mongoose `lowercase: true` on the email field.
    return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
  }

  /** Generates {@code #NNNN}, retrying on collision like the Mongoose hook. */
  private String generateUniqueUid() {
    for (int attempt = 0; attempt < MAX_UID_ATTEMPTS; attempt++) {
      String uid = "#" + (1000 + RANDOM.nextInt(9000));
      if (userRepository.findByUid(uid).isEmpty()) {
        return uid;
      }
    }
    // Only 9000 possible values exist, so exhaustion is a real (if distant)
    // outcome as the user base grows; fail loudly rather than assigning a
    // duplicate and violating the unique index.
    throw new IllegalStateException("Could not generate unique UID");
  }

  /**
   * Derives a username from the Google display name or email local-part,
   * sanitized to the schema's {@code ^[a-zA-Z0-9_]+$} rule and de-duplicated
   * with a numeric suffix.
   */
  private String deriveUniqueUsername(String name, String email) {
    String base = (name == null || name.isBlank()) ? email.split("@")[0] : name;
    base = base.replaceAll("[^a-zA-Z0-9_]", "_");
    if (base.length() > 20) {
      base = base.substring(0, 20);
    }
    if (base.isBlank()) {
      base = "player";
    }

    String candidate = base;
    int counter = 1;
    while (userRepository.existsByUsername(candidate)) {
      String prefix = base.length() > 16 ? base.substring(0, 16) : base;
      candidate = prefix + "_" + counter++;
    }
    return candidate;
  }

  public UserDocument requireUser(ObjectId id) {
    return userRepository
        .findById(id)
        .orElseThrow(() -> ApiException.notFound("User profile not found"));
  }
}
