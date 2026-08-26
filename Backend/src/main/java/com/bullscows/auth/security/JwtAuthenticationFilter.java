package com.bullscows.auth.security;

import com.bullscows.user.UserDocument;
import com.bullscows.user.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests from the {@code Authorization: Bearer <jwt>} header,
 * replacing {@code middleware/authMiddleware.js}'s {@code protect}.
 *
 * <p>Like the original it loads the full user document and attaches it to the
 * request, so handlers can read the caller via {@link CurrentUser} the same way
 * Express handlers read {@code req.user}. Loading the user (rather than
 * trusting the token alone) also means a deleted account stops authenticating
 * immediately, which is the behavior the Node version had.
 *
 * <p>Deliberate change: the original logged the raw failing token
 * ({@code console.error('Token that failed:', token)}). That leaks a live
 * credential into logs, so it is not reproduced.
 *
 * <p>This filter never rejects a request itself — it either establishes
 * authentication or leaves the context empty and lets the filter chain decide.
 * That keeps the 401 body in one place ({@link RestAuthenticationEntryPoint}).
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

  private static final String BEARER_PREFIX = "Bearer ";

  private final TokenService tokenService;
  private final UserRepository userRepository;

  public JwtAuthenticationFilter(TokenService tokenService, UserRepository userRepository) {
    this.tokenService = tokenService;
    this.userRepository = userRepository;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {

    extractToken(request)
        .flatMap(tokenService::verifyAccessToken)
        .flatMap(this::loadUser)
        .ifPresent(
            user -> {
              var authentication =
                  new PreAuthenticatedAuthenticationToken(user, null, List.of());
              authentication.setDetails(user);
              SecurityContextHolder.getContext().setAuthentication(authentication);
            });

    filterChain.doFilter(request, response);
  }

  private Optional<String> extractToken(HttpServletRequest request) {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header == null || !header.startsWith(BEARER_PREFIX)) {
      return Optional.empty();
    }
    String token = header.substring(BEARER_PREFIX.length()).trim();
    return token.isEmpty() ? Optional.empty() : Optional.of(token);
  }

  private Optional<UserDocument> loadUser(String userId) {
    if (!ObjectId.isValid(userId)) {
      return Optional.empty();
    }
    return userRepository.findById(new ObjectId(userId));
  }
}
