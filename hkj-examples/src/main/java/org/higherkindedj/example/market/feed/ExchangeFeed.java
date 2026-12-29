// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market.feed;

import org.higherkindedj.example.market.model.Exchange;
import org.higherkindedj.example.market.model.PriceTick;
import org.higherkindedj.hkt.vstream.VStream;

/** A source of price ticks from a single exchange. */
public interface ExchangeFeed {

  /** Returns the exchange the ticks come from, which names the feed when it fails. */
  Exchange exchange();

  /**
   * Returns a lazy VStream of price ticks from this exchange.
   *
   * <p>The pipeline puts the ticks of every exchange in windows by their timestamps, so a tick
   * timed far ahead makes the other exchanges' ticks late too. A feed whose clock may be wrong
   * should leave such a tick out, with a {@link VStream#filter}.
   */
  VStream<PriceTick> ticks();
}
