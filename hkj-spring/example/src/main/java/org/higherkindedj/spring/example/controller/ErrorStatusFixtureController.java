// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.example.controller;

import java.util.Map;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.spring.web.returnvalue.ErrorStatus;
import org.higherkindedj.spring.web.returnvalue.HttpHeaderCarrier;
import org.higherkindedj.spring.web.returnvalue.HttpStatusCarrier;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Canonical {@code @WebMvcTest} fixture controller for asserting error → HTTP status mapping
 * end-to-end. Adopters can copy this verbatim (or import it via {@code @ContextConfiguration}) to
 * drive a slice test that exercises every status code their domain emits.
 *
 * <p>The endpoint {@code /api/error-status-fixture/{kind}} returns one variant per {@code kind},
 * covering:
 *
 * <ul>
 *   <li>Each built-in heuristic ({@code not-found}, {@code validation}, {@code invalid}, {@code
 *       forbidden}, {@code authorization}, {@code authentication}, {@code unauthorized})
 *   <li>A status declared on the variant's type with {@link ErrorStatus @ErrorStatus} ({@code gone}
 *       → 410)
 *   <li>A status read off the value through {@link HttpStatusCarrier} ({@code rejected-forbidden} →
 *       403, {@code rejected-conflict} → 409)
 *   <li>Status codes placed by explicit {@code hkj.web.error-status-mappings} entries ({@code
 *       conflict} → 409, {@code unprocessable} → 422)
 *   <li>A status chosen by an {@code ErrorStatusResolver} bean from a field, with a {@code
 *       Retry-After} header via {@link HttpHeaderCarrier} ({@code throttled} → 429, {@code
 *       throttled-long} → 503); the bean is in {@code ErrorStatusFixtureConfig}
 *   <li>A no-match variant that should fall through to the configured default ({@code unmapped})
 * </ul>
 *
 * <p>The endpoint {@code /api/error-status-fixture/batch} returns a {@code NonEmptyList} of errors
 * whose every element declares 410, so the collection is written with 410.
 *
 * <p>See {@code ErrorStatusFixtureSliceTest} for the matching assertions and {@code
 * application-error-status-fixture.yml}-style property bindings.
 */
@RestController
@RequestMapping("/api/error-status-fixture")
public class ErrorStatusFixtureController {

  /** Creates an ErrorStatusFixtureController. */
  public ErrorStatusFixtureController() {}

  /**
   * Returns one error variant per {@code kind} so a single slice test can assert every
   * status-mapping rule the project depends on.
   *
   * @param kind the variant to emit (see class Javadoc)
   * @return an {@code Either} whose {@code Left} encodes the requested error variant
   */
  @GetMapping("/{kind}")
  public Either<DomainError, String> raise(@PathVariable String kind) {
    return Either.left(
        switch (kind) {
          case "not-found" -> new DomainError.UserNotFoundError("123");
          case "validation" -> new DomainError.ValidationError("missing field");
          case "invalid" -> new DomainError.MfaCodeInvalidError("E_BAD_CODE");
          case "forbidden" -> new DomainError.ForbiddenAction("delete");
          case "authorization" -> new DomainError.AuthorizationError("scope");
          case "authentication" -> new DomainError.AuthenticationError("missing token");
          case "unauthorized" -> new DomainError.UnauthorizedAccess("expired");
          case "gone" -> new DomainError.AccountClosedError("acct-1");
          case "rejected-forbidden" -> new DomainError.Rejected(403, "not the owner");
          case "rejected-conflict" -> new DomainError.Rejected(409, "edited since read");
          case "conflict" -> new DomainError.MfaAlreadyEnrolledError("user-1");
          case "unprocessable" -> new DomainError.PaymentDeclinedError("insufficient funds");
          case "throttled" -> new DomainError.MfaThrottledError(30);
          case "throttled-long" -> new DomainError.MfaThrottledError(90);
          case "unmapped" -> new DomainError.UnmappedError("opaque");
          default -> throw new IllegalArgumentException("Unknown kind: " + kind);
        });
  }

  /**
   * Returns a collection of errors whose every element declares the same status, so the collection
   * is written with it.
   *
   * @return an {@code Either} whose {@code Left} is two closed-account errors
   */
  @GetMapping("/batch")
  public Either<NonEmptyList<DomainError>, String> batch() {
    return Either.left(
        NonEmptyList.of(
            new DomainError.AccountClosedError("acct-1"),
            new DomainError.AccountClosedError("acct-2")));
  }

  /** Sealed domain-error hierarchy that exercises every supported mapping rule. */
  public sealed interface DomainError {

    /**
     * Heuristic match → 404.
     *
     * @param userId the missing user identifier
     */
    record UserNotFoundError(String userId) implements DomainError {}

    /**
     * Heuristic match → 400.
     *
     * @param field the invalid field name
     */
    record ValidationError(String field) implements DomainError {}

    /**
     * Heuristic match (token "Invalid") → 400.
     *
     * @param code the invalid MFA code
     */
    record MfaCodeInvalidError(String code) implements DomainError {}

    /**
     * Heuristic match → 403.
     *
     * @param action the forbidden action
     */
    record ForbiddenAction(String action) implements DomainError {}

    /**
     * Heuristic match → 403.
     *
     * @param reason the authorisation failure reason
     */
    record AuthorizationError(String reason) implements DomainError {}

    /**
     * Heuristic match → 401.
     *
     * @param reason the authentication failure reason
     */
    record AuthenticationError(String reason) implements DomainError {}

    /**
     * Heuristic match → 401.
     *
     * @param reason the unauthorized access reason
     */
    record UnauthorizedAccess(String reason) implements DomainError {}

    /**
     * Declares 410 on its type, so no mapping or heuristic is consulted.
     *
     * @param accountId the closed account identifier
     */
    @ErrorStatus(410)
    record AccountClosedError(String accountId) implements DomainError {}

    /**
     * Carries a status decided per value: the {@code httpStatus} component implements {@link
     * HttpStatusCarrier#httpStatus()}.
     *
     * @param httpStatus the HTTP status this rejection is written with
     * @param reason why the request was rejected
     */
    record Rejected(int httpStatus, String reason) implements DomainError, HttpStatusCarrier {}

    /**
     * Placed by an explicit mapping → 409.
     *
     * @param userId the already-enrolled user identifier
     */
    record MfaAlreadyEnrolledError(String userId) implements DomainError {}

    /**
     * Placed by an explicit mapping → 422.
     *
     * @param reason the payment decline reason
     */
    record PaymentDeclinedError(String reason) implements DomainError {}

    /**
     * Placed by an {@code ErrorStatusResolver} bean (429, or 503 for a wait over the configured
     * escalation threshold) and surfaces a {@code Retry-After} header by implementing {@link
     * HttpHeaderCarrier}.
     *
     * @param retryAfterSeconds the number of seconds to wait before retrying
     */
    record MfaThrottledError(int retryAfterSeconds) implements DomainError, HttpHeaderCarrier {
      @Override
      public Map<String, String> headers() {
        return Map.of("Retry-After", Integer.toString(retryAfterSeconds));
      }
    }

    /**
     * No heuristic, no mapping → falls back to the configured default.
     *
     * @param detail the opaque error detail
     */
    record UnmappedError(String detail) implements DomainError {}
  }
}
