// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market.aggregation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.higherkindedj.example.market.error.MarketError;
import org.higherkindedj.example.market.error.MarketErrors;
import org.higherkindedj.example.market.model.AggregatedView;
import org.higherkindedj.example.market.model.PriceTick;
import org.higherkindedj.example.market.model.RiskAssessment;
import org.higherkindedj.example.market.model.value.Price;
import org.higherkindedj.example.market.model.value.Symbol;
import org.higherkindedj.example.market.model.value.Volume;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.Watermark;
import org.higherkindedj.hkt.vstream.Windowed;

/**
 * Aggregates risk-assessed ticks into windowed views, by when each tick happened.
 *
 * <p><b>HKJ features demonstrated:</b>
 *
 * <ul>
 *   <li>{@link VStream#windowByTime} - Groups ticks into windows by their own timestamps
 *   <li>{@link Windowed} - A {@code switch} decides what a window gives, and what a late tick does
 *   <li>{@link VStream#flatMap} - Expands per-symbol groups into individual views
 * </ul>
 *
 * <p>Each window produces one {@link AggregatedView} per symbol, containing VWAP, best bid/ask,
 * total volume, and maximum risk score.
 */
public interface WindowAggregator {

  /**
   * Aggregates ticks into windows on a per-symbol basis, leaving out the ticks that arrive after
   * their window has closed.
   *
   * @param assessed the stream of risk assessments
   * @param size how long each window is
   * @param watermark how far a tick may be behind the latest one, and still be sure of its window
   * @return a stream of aggregated views, one per symbol per window
   */
  static VStream<AggregatedView> aggregate(
      VStream<RiskAssessment> assessed, Duration size, Watermark watermark) {
    return aggregate(assessed, size, watermark, _ -> {});
  }

  /**
   * Aggregates ticks into windows on a per-symbol basis, reporting the ticks that arrive after
   * their window has closed.
   *
   * <p>Each window is grouped by symbol before aggregation, ensuring that VWAP and other metrics
   * are computed correctly for each symbol rather than mixing ticks from different symbols.
   *
   * @param assessed the stream of risk assessments
   * @param size how long each window is
   * @param watermark how far a tick may be behind the latest one, and still be sure of its window
   * @param onLateTick invoked, on each run of the stream, with a {@link MarketError.StaleData} for
   *     each tick left out because its window had already closed
   * @return a stream of aggregated views, one per symbol per window
   */
  static VStream<AggregatedView> aggregate(
      VStream<RiskAssessment> assessed,
      Duration size,
      Watermark watermark,
      Consumer<MarketError> onLateTick) {
    Objects.requireNonNull(onLateTick, "onLateTick must not be null");
    return assessed
        .windowByTime(size, assessment -> assessment.tick().tick().timestamp(), watermark)
        .flatMap(
            windowed ->
                switch (windowed) {
                  case Windowed.Window<RiskAssessment> window ->
                      VStream.fromList(computeViewsBySymbol(window));
                  case Windowed.Late<RiskAssessment> late -> {
                    onLateTick.accept(staleData(late.element().tick().tick()));
                    yield VStream.empty();
                  }
                });
  }

  private static MarketError staleData(PriceTick tick) {
    return MarketErrors.staleData(tick.symbol())
        .editContext(ctx -> ctx.symbol(tick.symbol()).exchange(tick.exchange().name()));
  }

  /**
   * Groups a window of assessments by symbol and computes an aggregated view for each group.
   *
   * @param window the window, which always holds at least one assessment
   * @return a list of aggregated views, one per symbol present in the window
   */
  private static List<AggregatedView> computeViewsBySymbol(Windowed.Window<RiskAssessment> window) {
    Map<Symbol, List<RiskAssessment>> bySymbol = new LinkedHashMap<>();
    for (RiskAssessment ra : window.elements()) {
      bySymbol.computeIfAbsent(ra.tick().tick().symbol(), k -> new ArrayList<>()).add(ra);
    }
    List<AggregatedView> views = new ArrayList<>();
    for (List<RiskAssessment> group : bySymbol.values()) {
      views.add(computeView(window, group));
    }
    return views;
  }

  /**
   * Computes an aggregated view from one symbol's assessments in a window.
   *
   * <p>Calculates VWAP (Volume-Weighted Average Price):
   *
   * <pre>
   * VWAP = Sum(price_i * volume_i) / Sum(volume_i)
   * </pre>
   */
  private static AggregatedView computeView(
      Windowed.Window<RiskAssessment> window, List<RiskAssessment> group) {
    var first = group.getFirst();
    var firstSymbol = first.tick().tick().symbol();

    // VWAP is accumulated in BigDecimal and best bid/ask are tracked via Price.compareTo, so the
    // headline analytics keep the precision of the underlying Price type instead of round-tripping
    // through double. best bid/ask are seeded from the first tick rather than
    // Double.MIN_VALUE/MAX_VALUE: Double.MIN_VALUE is the smallest *positive* double, so a genuine
    // bid below it could never win the running max — the sentinel approach hid a latent bug.
    BigDecimal totalVolumeWeightedPrice = BigDecimal.ZERO;
    long totalVol = 0;
    Price bestBid = first.tick().tick().bid();
    Price bestAsk = first.tick().tick().ask();
    double maxRisk = 0.0;

    for (RiskAssessment ra : group) {
      Price mid = ra.tick().midInUsd();
      long vol = ra.tick().tick().volume().value();

      totalVolumeWeightedPrice =
          totalVolumeWeightedPrice.add(mid.value().multiply(BigDecimal.valueOf(vol)));
      totalVol += vol;

      Price bid = ra.tick().tick().bid();
      Price ask = ra.tick().tick().ask();

      if (bid.compareTo(bestBid) > 0) {
        bestBid = bid;
      }
      if (ask.compareTo(bestAsk) < 0) {
        bestAsk = ask;
      }
      if (ra.riskScore() > maxRisk) {
        maxRisk = ra.riskScore();
      }
    }

    Price vwap =
        totalVol > 0
            ? new Price(
                totalVolumeWeightedPrice.divide(
                    BigDecimal.valueOf(totalVol), 4, RoundingMode.HALF_UP))
            : new Price(BigDecimal.ZERO.setScale(4, RoundingMode.HALF_UP));

    return new AggregatedView(
        firstSymbol,
        window.start(),
        window.end(),
        vwap,
        bestBid,
        bestAsk,
        Volume.of(totalVol),
        group.size(),
        maxRisk);
  }
}
