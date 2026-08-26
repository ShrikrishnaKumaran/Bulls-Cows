package com.bullscows.auth.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

/**
 * Injects the authenticated {@code UserDocument} into a controller method,
 * the equivalent of reading {@code req.user} in the Express handlers.
 *
 * <pre>{@code
 * @GetMapping("/profile")
 * public ProfileResponse profile(@CurrentUser UserDocument user) { ... }
 * }</pre>
 */
@Target({ElementType.PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@AuthenticationPrincipal
public @interface CurrentUser {}
