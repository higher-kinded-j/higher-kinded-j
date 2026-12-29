// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.market;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.nio.channels.ClosedChannelException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.higherkindedj.example.market.aggregation.WindowAggregator;
import org.higherkindedj.example.market.alert.AlertDispatcher;
import org.higherkindedj.example.market.alert.AnomalyDetector;
import org.higherkindedj.example.market.enrichment.InMemoryFxRateService;
import org.higherkindedj.example.market.enrichment.InMemoryReferenceDataService;
import org.higherkindedj.example.market.enrichment.TickEnricher;
import org.higherkindedj.example.market.error.MarketError;
import org.higherkindedj.example.market.feed.ExchangeFeed;
import org.higherkindedj.example.market.feed.FeedMerger;
import org.higherkindedj.example.market.feed.SimulatedExchangeFeed;
import org.higherkindedj.example.market.model.AggregatedView;
import org.higherkindedj.example.market.model.Alert;
import org.higherkindedj.example.market.model.EnrichedTick;
import org.higherkindedj.example.market.model.Exchange;
import org.higherkindedj.example.market.model.Instrument;
import org.higherkindedj.example.market.model.PriceTick;
import org.higherkindedj.example.market.model.RiskAssessment;
import org.higherkindedj.example.market.model.value.Price;
import org.higherkindedj.example.market.model.value.Symbol;
import org.higherkindedj.example.market.model.value.Volume;
import org.higherkindedj.example.market.pipeline.MarketDataPipeline;
import org.higherkindedj.example.market.pipeline.PipelineConfig;
import org.higherkindedj.example.market.risk.RiskCalculator;
import org.higherkindedj.example.market.risk.RiskPipeline;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.Watermark;
import org.higherkindedj.hkt.vtask.VTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** Tests for the Market Data Aggregation Pipeline. */
@DisplayName("Market Data Pipeline")
class MarketDataPipelineTest {

  private static final List<Symbol> SYMBOLS =
      List.of(new Symbol("AAPL"), new Symbol("GOOGL"), new Symbol("MSFT"));

  /** A feed that gives the ticks of one stream. */
  private record StreamFeed(Exchange exchange, VStream<PriceTick> ticks) implements ExchangeFeed {}

  private InMemoryReferenceDataService refData;
  private InMemoryFxRateService fxService;

  @BeforeEach
  void setUp() {
    refData = new InMemoryReferenceDataService(0);
    fxService = new InMemoryFxRateService(0);
  }

  @Nested
  @DisplayName("Feed Generation")
  class FeedGenerationTests {

    @Test
    @DisplayName("generates ticks with valid prices")
    void generatesTicksWithValidPrices() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);

      List<PriceTick> ticks = feed.ticks().take(10).toList().run();

      assertThat(ticks).hasSize(10);
      for (PriceTick tick : ticks) {
        assertThat(tick.bid().toDouble()).isPositive();
        assertThat(tick.ask().toDouble()).isPositive();
        assertThat(tick.ask().toDouble()).isGreaterThanOrEqualTo(tick.bid().toDouble());
        assertThat(tick.exchange()).isEqualTo(Exchange.NYSE);
      }
    }

    @Test
    @DisplayName("cycles through symbols")
    void cyclesThroughSymbols() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);

      List<PriceTick> ticks = feed.ticks().take(6).toList().run();

      // Should cycle: AAPL, GOOGL, MSFT, AAPL, GOOGL, MSFT
      assertThat(ticks.get(0).symbol()).isEqualTo(new Symbol("AAPL"));
      assertThat(ticks.get(1).symbol()).isEqualTo(new Symbol("GOOGL"));
      assertThat(ticks.get(2).symbol()).isEqualTo(new Symbol("MSFT"));
      assertThat(ticks.get(3).symbol()).isEqualTo(new Symbol("AAPL"));
    }

    @Test
    @DisplayName("is deterministic with same seed")
    void isDeterministicWithSameSeed() {
      SimulatedExchangeFeed feed1 =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      SimulatedExchangeFeed feed2 =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);

      List<PriceTick> ticks1 = feed1.ticks().take(5).toList().run();
      List<PriceTick> ticks2 = feed2.ticks().take(5).toList().run();

      assertThat(ticks1).isEqualTo(ticks2);
    }

    @Test
    @DisplayName("gives the same ticks each time one stream is run")
    void givesTheSameTicksOnEveryRun() {
      VStream<PriceTick> ticks =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L).ticks().take(5);

      assertThat(ticks.toList().run()).isEqualTo(ticks.toList().run());
    }

    @Test
    @DisplayName("gives ticks a second apart, however fast they are read")
    void ticksAreASecondApart() {
      List<Instant> times =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L)
              .ticks()
              .take(3)
              .map(PriceTick::timestamp)
              .toList()
              .run();

      Instant opening = times.getFirst();
      assertThat(times).containsExactly(opening, opening.plusSeconds(1), opening.plusSeconds(2));
    }
  }

  @Nested
  @DisplayName("Feed Merging")
  class FeedMergingTests {

    @Test
    @DisplayName("merges ticks from multiple exchanges")
    void mergesFromMultipleExchanges() {
      // Under CI load, a single take() may not schedule both feeds before the limit is reached.
      // Awaitility retries with fresh feeds until both exchanges appear.
      await()
          .atMost(Duration.ofSeconds(5))
          .pollInterval(Duration.ofMillis(100))
          .untilAsserted(
              () -> {
                SimulatedExchangeFeed nyse =
                    new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
                SimulatedExchangeFeed lse =
                    new SimulatedExchangeFeed(Exchange.LSE, SYMBOLS, 150.0, 0.002, 99L);

                List<PriceTick> merged = FeedMerger.merge(nyse, lse).take(100).toList().run();

                assertThat(merged).hasSize(100);
                Set<String> exchanges =
                    merged.stream().map(t -> t.exchange().name()).collect(Collectors.toSet());
                assertThat(exchanges).contains("NYSE", "LSE");
              });
    }

    @Test
    @DisplayName("merges three exchange feeds")
    void mergesThreeFeeds() {
      // Under CI load, a single take() may not schedule all three feeds before the limit is
      // reached. Awaitility retries with fresh feeds until all exchanges appear.
      await()
          .atMost(Duration.ofSeconds(5))
          .pollInterval(Duration.ofMillis(100))
          .untilAsserted(
              () -> {
                SimulatedExchangeFeed nyse =
                    new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
                SimulatedExchangeFeed lse =
                    new SimulatedExchangeFeed(Exchange.LSE, SYMBOLS, 150.0, 0.002, 99L);
                SimulatedExchangeFeed tse =
                    new SimulatedExchangeFeed(Exchange.TSE, SYMBOLS, 150.0, 0.002, 7L);

                List<PriceTick> merged =
                    FeedMerger.merge(List.of(nyse, lse, tse)).take(300).toList().run();

                assertThat(merged).hasSize(300);
                Set<String> exchanges =
                    merged.stream().map(t -> t.exchange().name()).collect(Collectors.toSet());
                assertThat(exchanges).contains("NYSE", "LSE", "TSE");
              });
    }

    @Test
    @DisplayName("reports every feed that fails, when they all do")
    void reportsEveryFailedFeed() {
      List<MarketError> errors = new ArrayList<>();

      List<PriceTick> merged =
          FeedMerger.merge(List.of(failing(Exchange.NYSE), failing(Exchange.LSE)), errors::add)
              .toList()
              .run();

      assertThat(merged).isEmpty();
      assertThat(errors)
          .extracting(error -> error.context().exchange())
          .containsExactlyInAnyOrder("NYSE", "LSE");
    }

    @Test
    @DisplayName("says what failed, for a failure with no message")
    void namesAFailureWithNoMessage() {
      ExchangeFeed closed =
          new StreamFeed(Exchange.NYSE, VStream.fail(new ClosedChannelException()));
      List<MarketError> errors = new ArrayList<>();

      FeedMerger.merge(List.of(closed), errors::add).toList().run();

      assertThat(errors)
          .extracting(MarketError::message)
          .containsExactly("java.nio.channels.ClosedChannelException");
    }

    @Test
    @DisplayName("fails with a feed's error when no handler is given")
    void failsWithoutAHandler() {
      VStream<PriceTick> merged =
          FeedMerger.merge(List.of(failing(Exchange.NYSE), failing(Exchange.NYSE)));

      assertThatThrownBy(() -> merged.toList().run()).hasMessage("NYSE");
    }

    @Test
    @DisplayName("fails when the handler throws")
    void failsWhenTheHandlerThrows() {
      VStream<PriceTick> merged =
          FeedMerger.merge(
              List.of(failing(Exchange.NYSE)),
              _ -> {
                throw new IllegalStateException("no log");
              });

      assertThatThrownBy(() -> merged.toList().run())
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("no log");
    }

    /** A feed that fails to connect, with the exchange's name as its message. */
    private static ExchangeFeed failing(Exchange exchange) {
      return new StreamFeed(exchange, VStream.fail(new RuntimeException(exchange.name())));
    }
  }

  @Nested
  @DisplayName("Enrichment")
  class EnrichmentTests {

    @Test
    @DisplayName("enriches ticks with instrument and FX data")
    void enrichesWithInstrumentAndFx() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4);

      List<EnrichedTick> enriched = enricher.enrich(feed.ticks().take(3)).toList().run();

      assertThat(enriched).hasSize(3);
      for (EnrichedTick et : enriched) {
        assertThat(et.instrument()).isNotNull();
        assertThat(et.fxRate()).isNotNull();
        assertThat(et.midInUsd().toDouble()).isPositive();
      }
    }

    @Test
    @DisplayName("enriches concurrently with bounded parallelism")
    void enrichesConcurrently() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 8);

      List<EnrichedTick> enriched = enricher.enrich(feed.ticks().take(20)).toList().run();

      assertThat(enriched).hasSize(20);
    }

    @Test
    @DisplayName("surfaces a typed MarketError for an unknown symbol and drops the tick")
    void surfacesTypedErrorForUnknownSymbol() {
      var errors = new CopyOnWriteArrayList<MarketError>();
      // "ZZZZ" has no reference data, so every tick fails enrichment with a typed error.
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, List.of(new Symbol("ZZZZ")), 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4, errors::add);

      List<EnrichedTick> enriched = enricher.enrich(feed.ticks().take(3)).toList().run();

      // Failed ticks are reported through the typed channel and dropped, not thrown.
      assertThat(enriched).isEmpty();
      assertThat(errors)
          .hasSize(3)
          .allSatisfy(error -> assertThat(error).isInstanceOf(MarketError.EnrichmentFailed.class));
      assertThat(((MarketError.EnrichmentFailed) errors.getFirst()).symbol())
          .isEqualTo(new Symbol("ZZZZ"));
      assertThat(errors.getFirst().message()).contains("Unknown instrument");
    }
  }

  @Nested
  @DisplayName("Risk Assessment")
  class RiskAssessmentTests {

    @Test
    @DisplayName("produces risk scores in valid range")
    void producesValidRiskScores() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(), 4);

      List<RiskAssessment> assessed =
          riskPipeline.assess(enricher.enrich(feed.ticks().take(10))).toList().run();

      assertThat(assessed).hasSize(10);
      for (RiskAssessment ra : assessed) {
        assertThat(ra.riskScore()).isBetween(0.0, 1.0);
        assertThat(ra.flags()).isNotNull();
      }
    }
  }

  @Nested
  @DisplayName("Windowed Aggregation")
  class AggregationTests {

    private static final Instant TEN = Instant.parse("2026-01-05T10:00:00Z");
    private static final Duration FIVE_SECONDS = Duration.ofSeconds(5);
    private static final Watermark HALF_A_SECOND =
        Watermark.boundedLateness(Duration.ofMillis(500));

    /** An assessed tick for {@code symbol}, some seconds after ten, whose mid-price is as given. */
    private static RiskAssessment tick(String symbol, int seconds, String price, long volume) {
      Price mid = new Price(new BigDecimal(price));
      Symbol traded = new Symbol(symbol);
      return new RiskAssessment(
          new EnrichedTick(
              new PriceTick(
                  traded, mid, mid, Volume.of(volume), Exchange.NYSE, TEN.plusSeconds(seconds)),
              new Instrument(traded, symbol, "EQUITY", 100),
              BigDecimal.ONE),
          0.0,
          List.of());
    }

    @Test
    @DisplayName("gives a VWAP for each symbol in each five seconds, however many ticks they hold")
    void vwapForEachSymbolInEachWindow() {
      List<AggregatedView> views =
          WindowAggregator.aggregate(
                  VStream.of(
                      tick("AAPL", 0, "100", 1),
                      tick("MSFT", 1, "300", 1),
                      tick("AAPL", 4, "110", 3),
                      // Nothing trades for a minute
                      tick("AAPL", 61, "200", 1)),
                  FIVE_SECONDS,
                  HALF_A_SECOND)
              .toList()
              .run();

      assertThat(views)
          .extracting(
              view -> view.symbol().value(),
              AggregatedView::windowStart,
              view -> view.vwap().value().toPlainString(),
              AggregatedView::tickCount)
          .containsExactly(
              tuple("AAPL", TEN, "107.5000", 2),
              tuple("MSFT", TEN, "300.0000", 1),
              tuple("AAPL", TEN.plusSeconds(60), "200.0000", 1));
      assertThat(views.getFirst().windowEnd()).isEqualTo(TEN.plusSeconds(5));
    }

    @Test
    @DisplayName("takes a tick out of order within the lateness, and reports one after it")
    void lateTicks() {
      List<MarketError> late = new ArrayList<>();

      List<AggregatedView> views =
          WindowAggregator.aggregate(
                  VStream.of(
                      tick("AAPL", 6, "100", 1),
                      tick("AAPL", 3, "100", 1),
                      tick("AAPL", 12, "100", 1),
                      tick("MSFT", 4, "300", 1)),
                  FIVE_SECONDS,
                  Watermark.boundedLateness(Duration.ofSeconds(2)),
                  late::add)
              .toList()
              .run();

      assertThat(views)
          .extracting(AggregatedView::windowStart)
          .containsExactly(TEN, TEN.plusSeconds(5), TEN.plusSeconds(10));
      assertThat(late)
          .singleElement()
          .isInstanceOfSatisfying(
              MarketError.StaleData.class,
              error -> {
                assertThat(error.symbol()).isEqualTo(new Symbol("MSFT"));
                assertThat(error.context().exchange()).isEqualTo("NYSE");
              });
    }

    @Test
    @DisplayName("goes on with the next window after a handler that throws, once recovered")
    void lateTickHandlerThatThrows() {
      List<Integer> ticks =
          WindowAggregator.aggregate(
                  VStream.of(
                      tick("AAPL", 6, "100", 1),
                      tick("AAPL", 3, "100", 1),
                      tick("AAPL", 12, "100", 1)),
                  FIVE_SECONDS,
                  Watermark.boundedLateness(Duration.ZERO),
                  _ -> {
                    throw new IllegalStateException("no room for another");
                  })
              .map(AggregatedView::tickCount)
              .recover(_ -> -1)
              .toList()
              .run();

      assertThat(ticks).containsExactly(-1, 1, 1);
    }

    @Test
    @DisplayName("keeps a view's window start before its end")
    void viewWindow() {
      Price price = new Price(new BigDecimal("100"));

      assertThatIllegalArgumentException()
          .isThrownBy(
              () ->
                  new AggregatedView(
                      new Symbol("AAPL"),
                      TEN.plusSeconds(5),
                      TEN,
                      price,
                      price,
                      price,
                      Volume.of(1),
                      1,
                      0.0))
          .withMessageStartingWith("windowStart must be before windowEnd");
    }

    @Test
    @DisplayName("windows a simulated feed's own time, a tick a second")
    void simulatedFeed() {
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(), 4);

      List<AggregatedView> views =
          WindowAggregator.aggregate(
                  riskPipeline.assess(enricher.enrich(feed.ticks().take(10))),
                  FIVE_SECONDS,
                  HALF_A_SECOND)
              .toList()
              .run();

      // Two windows of five ticks, across three symbols
      assertThat(views).extracting(AggregatedView::tickCount).containsExactly(2, 2, 1, 2, 2, 1);
      assertThat(views)
          .allSatisfy(
              view -> {
                assertThat(view.vwap().toDouble()).isPositive();
                assertThat(view.totalVolume().value()).isPositive();
              });
    }
  }

  @Nested
  @DisplayName("Anomaly Detection")
  class AnomalyDetectionTests {

    @Test
    @DisplayName("detects anomalies in views")
    void detectsAnomalies() {
      AnomalyDetector detector = new AnomalyDetector(0.0, 0.0, 0); // Everything triggers

      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(), 4);

      List<Alert> alerts =
          detector
              .detect(
                  WindowAggregator.aggregate(
                      riskPipeline.assess(enricher.enrich(feed.ticks().take(5))),
                      Duration.ofSeconds(5),
                      Watermark.boundedLateness(Duration.ZERO)))
              .toList()
              .run();

      assertThat(alerts).isNotEmpty();
      for (Alert alert : alerts) {
        assertThat(alert.severity()).isNotNull();
        assertThat(alert.message()).isNotBlank();
      }
    }
  }

  @Nested
  @DisplayName("Alert Dispatch")
  class AlertDispatchTests {

    @Test
    @DisplayName("dispatches to all channels")
    void dispatchesToAllChannels() {
      AtomicInteger channel1 = new AtomicInteger();
      AtomicInteger channel2 = new AtomicInteger();

      AlertDispatcher dispatcher =
          new AlertDispatcher(
              List.of(
                  new AlertDispatcher.AlertChannel("ch1", a -> channel1.incrementAndGet()),
                  new AlertDispatcher.AlertChannel("ch2", a -> channel2.incrementAndGet())));

      AnomalyDetector detector = new AnomalyDetector(0.0, 0.0, 0);
      SimulatedExchangeFeed feed =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      TickEnricher enricher = new TickEnricher(refData, fxService, 4);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(), 4);

      VStream<Alert> pipeline =
          dispatcher.dispatch(
              detector.detect(
                  WindowAggregator.aggregate(
                      riskPipeline.assess(enricher.enrich(feed.ticks().take(5))),
                      Duration.ofSeconds(5),
                      Watermark.boundedLateness(Duration.ZERO))));

      List<Alert> alerts = pipeline.toList().run();

      assertThat(alerts).isNotEmpty();
      // Both channels should have received the same number of alerts
      assertThat(channel1.get()).isEqualTo(alerts.size());
      assertThat(channel2.get()).isEqualTo(alerts.size());
    }
  }

  @Nested
  @DisplayName("Recovery")
  class RecoveryTests {

    @Test
    @DisplayName("recovers from feed failure with fallback stream")
    void recoversWithFallback() {
      // A feed that fails to connect fails its first pull, and VStream.recoverWith
      // switches to the fallback stream, which takes over completely.
      VStream<PriceTick> failingFeed =
          VStream.fail(new RuntimeException("NYSE feed: Connection refused"));

      VStream<PriceTick> fallback =
          new SimulatedExchangeFeed(Exchange.LSE, SYMBOLS, 150.0, 0.002, 99L).ticks();

      VStream<PriceTick> resilient = failingFeed.recoverWith(error -> fallback);

      List<PriceTick> ticks = resilient.take(5).toList().run();

      assertThat(ticks).hasSize(5);
      // All ticks from LSE fallback since primary failed on first pull
      assertThat(ticks).allMatch(t -> t.exchange().equals(Exchange.LSE));
    }
  }

  @Nested
  @DisplayName("Full Pipeline Integration")
  class FullPipelineTests {

    @Test
    @DisplayName("runs complete pipeline end-to-end")
    void runsFullPipeline() {
      SimulatedExchangeFeed nyse =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.005, 42L);
      SimulatedExchangeFeed lse =
          new SimulatedExchangeFeed(Exchange.LSE, SYMBOLS, 150.0, 0.005, 99L);

      TickEnricher enricher = new TickEnricher(refData, fxService, 8);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(0.003, 4000), 4);
      AnomalyDetector detector = new AnomalyDetector(0.2, 0.005, 20000);

      AtomicInteger dispatches = new AtomicInteger();
      AlertDispatcher dispatcher =
          new AlertDispatcher(
              List.of(new AlertDispatcher.AlertChannel("test", a -> dispatches.incrementAndGet())));

      PipelineConfig config =
          new PipelineConfig(
              8, 4, Duration.ofSeconds(5), Watermark.boundedLateness(Duration.ofSeconds(20)), 20);
      MarketDataPipeline pipeline =
          new MarketDataPipeline(
              List.of(nyse, lse), enricher, riskPipeline, detector, dispatcher, config);

      // Run the full pipeline
      List<Alert> alerts = pipeline.fullPipeline().toList().run();

      // Pipeline should complete without errors
      assertThat(alerts).isNotNull();
      // Each alert should have been dispatched
      assertThat(dispatches.get()).isEqualTo(alerts.size());
    }

    @Test
    @DisplayName("reports a tick too late for its window to the pipeline's handler")
    void reportsLateTicks() {
      VStream<PriceTick> ticks =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L).ticks();
      VStream<PriceTick> resending = ticks.take(20).concat(ticks.take(1));
      List<MarketError> late = new ArrayList<>();
      MarketDataPipeline pipeline =
          new MarketDataPipeline(
              List.of(new StreamFeed(Exchange.NYSE, resending)),
              new TickEnricher(refData, fxService, 4),
              new RiskPipeline(new RiskCalculator(), 4),
              new AnomalyDetector(),
              new AlertDispatcher(List.of(new AlertDispatcher.AlertChannel("test", _ -> {}))),
              new PipelineConfig(
                  4,
                  4,
                  Duration.ofSeconds(5),
                  Watermark.boundedLateness(Duration.ofMillis(500)),
                  21),
              late::add);

      pipeline.fullPipeline().toList().run();

      assertThat(late).singleElement().isInstanceOf(MarketError.StaleData.class);
    }

    @Test
    @DisplayName("goes on with the other feeds when one fails part-way, and reports it")
    void goesOnWhenOneFeedFails() {
      List<MarketError> errors = new ArrayList<>();
      // The healthy feed waits for the failure, so it still has every tick to give after it
      CountDownLatch failed = new CountDownLatch(1);
      VStream<PriceTick> failing =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L)
              .ticks()
              .take(5)
              .concat(VStream.fail(new RuntimeException("NYSE feed: Connection reset")))
              .onError(_ -> failed.countDown());
      VStream<PriceTick> healthy =
          new SimulatedExchangeFeed(Exchange.LSE, SYMBOLS, 150.0, 0.002, 99L)
              .ticks()
              .take(100)
              .mapTask(
                  tick ->
                      VTask.of(
                          () -> {
                            assertThat(failed.await(5, TimeUnit.SECONDS)).isTrue();
                            return tick;
                          }));
      MarketDataPipeline pipeline =
          new MarketDataPipeline(
              List.of(
                  new StreamFeed(Exchange.NYSE, failing), new StreamFeed(Exchange.LSE, healthy)),
              new TickEnricher(refData, fxService, 4),
              new RiskPipeline(new RiskCalculator(), 4),
              new AnomalyDetector(),
              new AlertDispatcher(List.of(new AlertDispatcher.AlertChannel("test", _ -> {}))),
              new PipelineConfig(
                  4,
                  4,
                  Duration.ofSeconds(5),
                  Watermark.boundedLateness(Duration.ofMillis(500)),
                  200),
              errors::add);

      List<PriceTick> ticks = pipeline.mergedTicks().toList().run();

      assertThat(ticks).filteredOn(t -> t.exchange().equals(Exchange.NYSE)).hasSize(5);
      assertThat(ticks).filteredOn(t -> t.exchange().equals(Exchange.LSE)).hasSize(100);
      assertThat(errors)
          .singleElement()
          .isInstanceOfSatisfying(
              MarketError.FeedDisconnected.class,
              error -> {
                assertThat(error.exchangeName()).isEqualTo("NYSE");
                assertThat(error.message()).endsWith("NYSE feed: Connection reset");
                assertThat(error.context().exchange()).isEqualTo("NYSE");
              });
    }

    @Test
    @DisplayName("merged ticks limited by config maxTicks")
    void mergedTicksLimitedByConfig() {
      SimulatedExchangeFeed nyse =
          new SimulatedExchangeFeed(Exchange.NYSE, SYMBOLS, 150.0, 0.002, 42L);
      PipelineConfig config =
          new PipelineConfig(
              4, 4, Duration.ofSeconds(5), Watermark.boundedLateness(Duration.ofMillis(500)), 15);

      TickEnricher enricher = new TickEnricher(refData, fxService, 4);
      RiskPipeline riskPipeline = new RiskPipeline(new RiskCalculator(), 4);
      AnomalyDetector detector = new AnomalyDetector();
      AlertDispatcher dispatcher =
          new AlertDispatcher(List.of(new AlertDispatcher.AlertChannel("test", a -> {})));

      MarketDataPipeline pipeline =
          new MarketDataPipeline(
              List.of(nyse), enricher, riskPipeline, detector, dispatcher, config);

      List<PriceTick> ticks = pipeline.mergedTicks().toList().run();

      assertThat(ticks).hasSize(15);
    }
  }
}
