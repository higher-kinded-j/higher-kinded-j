// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.spring.client.HkjHttpClient;
import org.higherkindedj.spring.client.OnStatus;
import org.higherkindedj.spring.http.ErrorStatus;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/** Lookups for {@link MaybeInAnEitherTest}: each can find nothing, and can fail with an error. */
@HttpExchange("/users")
@HkjHttpClient
public interface LookupApi {

  @GetExchange("/1")
  EitherPath<LookupError, Maybe<UserDto>> find();

  @GetExchange("/1")
  VTaskPath<Either<LookupError, Maybe<UserDto>>> findLater();

  /** Asks only whether the user is there. */
  @GetExchange("/1")
  EitherPath<LookupError, Maybe<Unit>> exists();

  @GetExchange("/1")
  VTaskPath<Either<LookupError, Maybe<Unit>>> existsLater();

  /** Says that a 404 is an error of this method. */
  @GetExchange("/1")
  @OnStatus(value = 404, error = LookupError.Missing.class)
  EitherPath<LookupError, Maybe<UserDto>> require();

  /** The status picks the variant, and one of them declares 404. */
  sealed interface LookupError {

    @ErrorStatus(404)
    record Missing(String id) implements LookupError {}

    @ErrorStatus(503)
    record Busy(String queue) implements LookupError {}
  }
}
