// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market.feed;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.higherkindedj.example.market.error.MarketError;
import org.higherkindedj.example.market.model.PriceTick;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamPar;

/**
 * Merges price tick streams from multiple exchanges into a single unified stream.
 *
 * <p><b>HKJ features demonstrated:</b>
 *
 * <ul>
 *   <li>{@link VStreamPar#merge(List)} - Concurrent stream merging with virtual threads
 *   <li>{@link VStream#recoverWith} - Ends a feed where it fails, with the failure as its last
 *       value
 *   <li>{@link VStream#peek} - Reports that failure as a typed {@link MarketError}, before it is
 *       left out of the merged stream
 * </ul>
 *
 * <p>Each exchange feed runs on its own virtual thread. Elements are emitted as soon as any
 * exchange produces a tick, providing true real-time interleaving.
 */
public interface FeedMerger {

  /**
   * Merges multiple exchange feeds into a single stream, which fails when any of them does.
   *
   * @param feeds the exchange feeds to merge
   * @return a single VStream containing ticks from all feeds, interleaved by arrival order
   */
  static VStream<PriceTick> merge(List<ExchangeFeed> feeds) {
    Objects.requireNonNull(feeds, "feeds must not be null");
    List<VStream<PriceTick>> tickStreams = feeds.stream().map(ExchangeFeed::ticks).toList();
    return VStreamPar.merge(tickStreams);
  }

  /**
   * Merges multiple exchange feeds into a single stream, which goes on with the others when one of
   * them fails.
   *
   * <p>{@link VStreamPar#merge(List)} stops every source at the first failure, so a feed that fails
   * gives its failure as a last value, before the merge. After it, the failure is reported to the
   * error handler and left out.
   *
   * @param feeds the exchange feeds to merge
   * @param onFeedError invoked with a {@link MarketError.FeedDisconnected} for each feed that
   *     fails, as the stream reads that far, so again each time a stream is run. If it throws, the
   *     stream fails
   * @return a single VStream containing ticks from all feeds, interleaved by arrival order
   */
  static VStream<PriceTick> merge(List<ExchangeFeed> feeds, Consumer<MarketError> onFeedError) {
    Objects.requireNonNull(feeds, "feeds must not be null");
    Objects.requireNonNull(onFeedError, "onFeedError must not be null");
    return VStreamPar.merge(feeds.stream().map(FeedMerger::ticksThenFailure).toList())
        .peek(result -> result.ifLeft(onFeedError))
        .flatMap(result -> result.fold(_ -> VStream.empty(), VStream::of));
  }

  /**
   * Merges two exchange feeds into a single stream, which fails when either of them does.
   *
   * @param first the first feed
   * @param second the second feed
   * @return a merged stream
   */
  static VStream<PriceTick> merge(ExchangeFeed first, ExchangeFeed second) {
    return VStreamPar.merge(first.ticks(), second.ticks());
  }

  /** Returns the feed's ticks and, if it fails, its failure as the last value. */
  private static VStream<Either<MarketError, PriceTick>> ticksThenFailure(ExchangeFeed feed) {
    return feed.ticks()
        .map(Either::<MarketError, PriceTick>right)
        .recoverWith(
            error ->
                VStream.of(
                    Either.left(
                        MarketError.FeedDisconnected.of(
                            feed.exchange().name(), error.toString()))));
  }
}
