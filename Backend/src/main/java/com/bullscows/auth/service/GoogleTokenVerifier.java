package com.bullscows.auth.service;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Verifies Google ID tokens, replacing {@code google-auth-library}'s
 * {@code OAuth2Client.verifyIdToken}.
 *
 * <p>This is ID-token verification only — the frontend obtains the token via
 * Google Identity Services and POSTs it to {@code /api/auth/google}. There is
 * no authorization-code exchange and therefore no client secret involved.
 *
 * <p>The audience is pinned to our own client id so a token minted for a
 * different application cannot be replayed here.
 */
@Component
public class GoogleTokenVerifier {

  private final GoogleIdTokenVerifier verifier;

  public GoogleTokenVerifier(@Value("${app.google.client-id:}") String clientId) {
    this.verifier =
        (clientId == null || clientId.isBlank())
            ? null
            : new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), new GsonFactory())
                .setAudience(Collections.singletonList(clientId))
                .build();
  }

  /** Verified subset of the Google payload. */
  public record GoogleUser(String googleId, String email, String name) {}

  /**
   * @return the verified payload, or empty if the token is invalid, expired,
   *     or issued for a different audience.
   */
  public Optional<GoogleUser> verify(String idToken) {
    if (verifier == null || idToken == null || idToken.isBlank()) {
      return Optional.empty();
    }
    try {
      GoogleIdToken token = verifier.verify(idToken);
      if (token == null) {
        return Optional.empty();
      }
      GoogleIdToken.Payload payload = token.getPayload();
      return Optional.of(
          new GoogleUser(
              payload.getSubject(), payload.getEmail(), (String) payload.get("name")));
    } catch (GeneralSecurityException | java.io.IOException e) {
      return Optional.empty();
    } catch (IllegalArgumentException e) {
      // A structurally malformed token (not three base64 segments) makes the
      // Google client throw this from its argument checks rather than a
      // security exception. Treating it as "invalid token" keeps a garbage
      // input a 401 instead of leaking a 500.
      return Optional.empty();
    }
  }
}
