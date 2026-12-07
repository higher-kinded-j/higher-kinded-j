// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
/**
 * The vocabulary an error type uses to declare the HTTP response the Higher-Kinded-J Spring Boot
 * integration writes for it.
 *
 * <p>{@link org.higherkindedj.spring.http.ErrorStatus @ErrorStatus} fixes the status per type,
 * {@link org.higherkindedj.spring.http.HttpStatusCarrier} reads it off the value, and {@link
 * org.higherkindedj.spring.http.HttpHeaderCarrier} adds headers such as {@code Retry-After}. {@link
 * org.higherkindedj.spring.http.ViewCarrier} names the view a page controller's {@code Left}
 * renders.
 *
 * <p>The package depends on nothing from Spring. A shared API module, holding the error types that
 * a service returns and its callers decode, can therefore use it without the server's
 * auto-configuration, which reads these declarations when it writes a response.
 */
package org.higherkindedj.spring.http;
