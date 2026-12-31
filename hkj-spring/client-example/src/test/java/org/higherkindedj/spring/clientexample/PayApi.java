// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.clientexample;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.spring.client.ClientErrorResponse;
import org.higherkindedj.spring.client.HkjHttpClient;
import org.higherkindedj.spring.client.OnUndecodable;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/** A payment gateway for {@link RetryByDecodedErrorTest}: two calls to repeat by, and one POST. */
@HttpExchange("/pay")
@HkjHttpClient
public interface PayApi {

  @GetExchange("/status")
  EitherPath<PaymentError, String> status();

  @GetExchange("/status")
  VTaskPath<Either<PaymentError, String>> statusLater();

  @PostExchange("/init")
  EitherPath<PaymentError, String> init();

  /** Declares one variant of the wider error type. */
  @GetExchange("/status")
  EitherPath<PaymentError.GatewayBusy, String> busyStatus();

  /** Its error type answers for a body it cannot decode. */
  @GetExchange("/status")
  EitherPath<TolerantError, String> tolerantStatus();

  /** Declares an error type of its own. */
  @GetExchange("/ledger")
  EitherPath<LedgerError, String> ledger();

  /** Has no error type, and so no decoder. */
  @GetExchange("/find")
  MaybePath<String> find();

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes({
    @JsonSubTypes.Type(value = PaymentError.Declined.class, name = "declined"),
    @JsonSubTypes.Type(value = PaymentError.GatewayBusy.class, name = "busy")
  })
  sealed interface PaymentError {

    boolean isTransient();

    record Declined(String reason) implements PaymentError {
      @Override
      public boolean isTransient() {
        return false;
      }
    }

    record GatewayBusy(String queue) implements PaymentError {
      @Override
      public boolean isTransient() {
        return true;
      }
    }
  }

  @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
  @JsonSubTypes(@JsonSubTypes.Type(value = TolerantError.Busy.class, name = "busy"))
  sealed interface TolerantError {

    boolean isTransient();

    @OnUndecodable
    static TolerantError unread(ClientErrorResponse response) {
      return new Unread(response.statusValue());
    }

    record Busy(String queue) implements TolerantError {
      @Override
      public boolean isTransient() {
        return true;
      }
    }

    record Unread(int status) implements TolerantError {
      @Override
      public boolean isTransient() {
        return status == 503;
      }
    }
  }

  record LedgerError(String code) {}
}
