// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.http;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.jspecify.annotations.NullMarked;

/**
 * Declares the HTTP status an error type is written with, on the type itself.
 *
 * <p>The status sits on the variant it describes, where a reader sees it and the compiler keeps it
 * with the type through a rename, instead of in a class-name entry in {@code
 * hkj.web.error-status-mappings} or a name chosen to land on a heuristic:
 *
 * <pre>{@code
 * public sealed interface DomainError {
 *   @ErrorStatus(409)
 *   record MfaAlreadyEnrolledError(String userId) implements DomainError {}
 *
 *   @ErrorStatus(503)
 *   record ScheduledMaintenanceError(String until) implements DomainError {}
 * }
 * }</pre>
 *
 * <p>The annotation is found on the error's own class or any of its supertypes, as Spring finds
 * {@code @ResponseStatus} on an exception: the class's own annotation first, then its interfaces',
 * in declaration order and each with its own super-interfaces, then its superclass's. One
 * annotation on a sealed sub-interface therefore covers every variant it permits, and a variant
 * that carries its own annotation overrides it. The annotation also works as a meta-annotation, so
 * a composed {@code @Conflict} annotated {@code @ErrorStatus(409)} carries the same status.
 *
 * <p>When the status depends on the value rather than its type, implement {@link
 * HttpStatusCarrier}; a carrier's status wins over an annotation on the same type. Both are
 * honoured wherever an Effect Path handler writes an error value, and both are read before any
 * {@code ErrorStatusResolver}, the {@code hkj.web.error-status-mappings} table, the class-name
 * heuristic and the handler's configured status. {@link HttpStatusCarrier} lists the handlers and
 * how a collection payload takes its elements' status; {@code ErrorStatusCodeStrategy} gives the
 * whole order for a {@code Left}.
 *
 * <p>This annotation, {@link HttpStatusCarrier} and {@link HttpHeaderCarrier} are in {@code
 * hkj-spring-boot-http}, which depends on nothing from Spring. A shared API module, holding the
 * error types that a service returns and its callers decode, can therefore declare their statuses
 * without the server's auto-configuration, which reads them. A generated {@code @HkjHttpClient}
 * reads this annotation too: where Jackson cannot read a sealed error type itself, a status that
 * exactly one variant declares decodes into that variant.
 *
 * <p>The value must be a three-digit code from 100 to 999. Any other value fails the response it
 * would decide, and the {@link IllegalStateException} names the error type.
 *
 * @see HttpStatusCarrier
 * @see HttpHeaderCarrier
 */
@NullMarked
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ErrorStatus {

  /**
   * The HTTP status code for this error type.
   *
   * @return the status code, from 100 to 999 (e.g. {@code 409})
   */
  int value();
}
