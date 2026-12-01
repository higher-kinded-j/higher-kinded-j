// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

/**
 * Mix-in implemented by error values that add HTTP headers to the response an Effect Path handler
 * writes.
 *
 * @deprecated Implement {@link org.higherkindedj.spring.http.HttpHeaderCarrier} instead, which this
 *     type extends. It is in {@code hkj-spring-boot-http}, which depends on nothing from Spring, so
 *     a shared API module can implement it. A type that implements this one is honoured until it is
 *     removed in 0.7.0. The {@code MigrateDeprecationsTo0_7_0} recipe changes the import.
 */
@Deprecated(since = "0.6.0", forRemoval = true)
public interface HttpHeaderCarrier extends org.higherkindedj.spring.http.HttpHeaderCarrier {}
