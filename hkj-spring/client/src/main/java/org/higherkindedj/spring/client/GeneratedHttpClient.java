// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client;

/**
 * Implemented by every client the {@link HkjHttpClient} processor generates, which is how {@link
 * HkjHttpClients#withRetry} reaches one through the interface it is injected as. Call {@code
 * withRetry} rather than this interface's method. Leave it to the processor to implement. A client
 * that does not implement it is one {@code withRetry} gives back as it is, which is what a test
 * double needs.
 *
 * @param <C> the generated client's own class
 */
public interface GeneratedHttpClient<C> {

  /**
   * A copy of this client whose methods repeat their exchange as {@code retry} says, each as it is
   * safe to repeat. This client is left as it is.
   *
   * @param retry how the copy repeats an exchange; must not be null
   * @return the copy, of this client's own class
   */
  C withExchangeRetry(ExchangeRetry retry);
}
