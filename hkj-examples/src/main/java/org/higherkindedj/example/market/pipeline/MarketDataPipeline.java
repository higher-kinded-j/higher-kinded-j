// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market.pipeline;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import org.higherkindedj.example.market.aggregation.WindowAggregator;
import org.higherkindedj.example.market.alert.AlertDispatcher;
import org.higherkindedj.example.market.alert.AnomalyDetector;
import org.higherkindedj.example.market.enrichment.TickEnricher;
import org.higherkindedj.example.market.error.MarketError;
import org.higherkindedj.example.market.feed.ExchangeFeed;
import org.higherkindedj.example.market.feed.FeedMerger;
import org.higherkindedj.example.market.model.AggregatedView;
import org.higherkindedj.example.market.model.Alert;
import org.higherkindedj.example.market.model.EnrichedTick;
import org.higherkindedj.example.market.model.PriceTick;
import org.higherkindedj.example.market.model.RiskAssessment;
import org.higherkindedj.example.market.risk.RiskPipeline;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamThrottle;

/**
 * The main market data pipeline that wires together all processing stages.
 *
 * <p>The pipeline processes data through these stages:
 *
 * <pre>{@code
 * Exchange Feeds ──→ Merge ───────────→ Throttle ──→ Enrich ────→ Risk ──────→ Aggregate ───→ Detect ──→ Dispatch
 * (recoverWith)      (VStreamPar.merge) (throttle)   (parEvalMap) (parEvalMap) (windowByTime) (flatMap)  (Scope.allSucceed)
 * }</pre>
 *
 * <p><b>HKJ features demonstrated:</b>
 *
 * <ul>
 *   <li>{@link VStream#take} - Safety valve limiting total ticks processed
 *   <li>{@link VStream#recoverWith} - Ends a feed where its stream fails, before the merge, so the
 *       other feeds go on
 *   <li>{@link VStreamThrottle#throttle} - Rate-limits feed ingestion to a sustainable burst
 * </ul>
 */
public class MarketDataPipeline {

  /** Maximum ticks admitted per throttle window (a small burst to demonstrate rate limiting). */
  private static final int FEED_THROTTLE_BURST = 10;

  private static final Duration FEED_THROTTLE_WINDOW = Duration.ofMillis(1);

  private final List<ExchangeFeed> feeds;
  private final TickEnricher enricher;
  private final RiskPipeline riskPipeline;
  private final AnomalyDetector anomalyDetector;
  private final AlertDispatcher alertDispatcher;
  private final PipelineConfig config;
  private final Consumer<MarketError> onLateTick;

  /** Creates a pipeline that silently drops ticks that arrive after their window has closed. */
  public MarketDataPipeline(
      List<ExchangeFeed> feeds,
      TickEnricher enricher,
      RiskPipeline riskPipeline,
      AnomalyDetector anomalyDetector,
      AlertDispatcher alertDispatcher,
      PipelineConfig config) {
    this(feeds, enricher, riskPipeline, anomalyDetector, alertDispatcher, config, _ -> {});
  }

  /**
   * Creates a pipeline that reports ticks that arrive after their window has closed.
   *
   * @param feeds the exchange feeds to merge
   * @param enricher the enrichment stage
   * @param riskPipeline the risk stage
   * @param anomalyDetector the detection stage
   * @param alertDispatcher the dispatch stage
   * @param config the pipeline's settings
   * @param onLateTick invoked with a {@link MarketError.StaleData} for each tick too late for its
   *     window, as the stream reads that tick, so again each time a stream is run. If it throws,
   *     the stream fails in that tick's place, as {@link WindowAggregator} describes
   */
  public MarketDataPipeline(
      List<ExchangeFeed> feeds,
      TickEnricher enricher,
      RiskPipeline riskPipeline,
      AnomalyDetector anomalyDetector,
      AlertDispatcher alertDispatcher,
      PipelineConfig config,
      Consumer<MarketError> onLateTick) {
    this.feeds = List.copyOf(Objects.requireNonNull(feeds));
    this.enricher = Objects.requireNonNull(enricher);
    this.riskPipeline = Objects.requireNonNull(riskPipeline);
    this.anomalyDetector = Objects.requireNonNull(anomalyDetector);
    this.alertDispatcher = Objects.requireNonNull(alertDispatcher);
    this.config = Objects.requireNonNull(config);
    this.onLateTick = Objects.requireNonNull(onLateTick);
  }

  /**
   * Returns the merged raw tick stream from all feeds, limited by config, with feed resilience and
   * throttling applied on the live path.
   */
  public VStream<PriceTick> mergedTicks() {
    // Resilience goes on each feed, before the merge: a feed that errors ends there, and the others
    // go on. After the merge it would come too late, as a merge stops every source at a failure.
    // Per-task protection (retry, circuit breaking, bulkheads) lives on the core path types —
    // VTaskPath/VResultPath withRetry/withCircuitBreaker/withBulkhead — not on the stream layer.
    List<ExchangeFeed> resilient = feeds.stream().map(MarketDataPipeline::endingAtError).toList();
    VStream<PriceTick> merged = FeedMerger.merge(resilient).take(config.maxTicks());
    // Throttle ingestion to a sustainable burst.
    return VStreamThrottle.throttle(merged, FEED_THROTTLE_BURST, FEED_THROTTLE_WINDOW);
  }

  /** Returns the same feed, except that it ends where it would have failed. */
  private static ExchangeFeed endingAtError(ExchangeFeed feed) {
    return () -> feed.ticks().recoverWith(_ -> VStream.empty());
  }

  /** Returns the enriched tick stream. */
  public VStream<EnrichedTick> enrichedTicks() {
    return enricher.enrich(mergedTicks());
  }

  /** Returns the risk-assessed stream. */
  public VStream<RiskAssessment> assessedTicks() {
    return riskPipeline.assess(enrichedTicks());
  }

  /**
   * Returns the windowed aggregation stream. A tick too late for its window is reported instead.
   */
  public VStream<AggregatedView> aggregatedViews() {
    return WindowAggregator.aggregate(
        assessedTicks(), config.windowSize(), config.watermark(), onLateTick);
  }

  /** Returns the alert stream (anomaly detection applied). */
  public VStream<Alert> alerts() {
    return anomalyDetector.detect(aggregatedViews());
  }

  /** Returns the full pipeline: alerts dispatched to all channels. */
  public VStream<Alert> fullPipeline() {
    return alertDispatcher.dispatch(alerts());
  }
}
