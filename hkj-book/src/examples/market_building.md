# Building the Pipeline

> *"The trick to forgetting the big picture is to look at everything close-up."*
>
> — Martin Amis, *The Information*

That's exactly the plan. The previous page laid out the full architecture: nine stages,
fourteen features, three exchange feeds converging into alerts. Now we forget all that and
zoom in, one operator at a time, trusting that the composition will hold the big picture
together when we're done.

~~~admonish info title="What You'll Build"
In this chapter you'll build the first five stages of the market data pipeline, from raw
tick generation through to windowed aggregation. Each stage introduces one or two HKJ
features, with architecture notes explaining *why* each choice was made.
~~~

---

## Step 1: Generate Ticks with `VStream.unfold` {#step-1}

**Problem:** We need a realistic stream of price ticks that simulates a live exchange feed.
Each tick depends on the previous price (random walk), so generation is inherently stateful.

**HKJ feature:** `VStream.unfold(seed, f)`: creates an infinite stream from a seed state
and a function that produces the next element plus the next state.

<!-- verify -->
```java
public VStream<PriceTick> ticks() {
    double[] initialPrices = new double[symbols.size()];
    Arrays.fill(initialPrices, basePrice);

    return VStream.unfold(
        new FeedState(initialPrices, 0, seed, OPENING),
        state -> VTask.of(() -> {
            Random random = new Random(state.seed());
            int idx = state.index();
            Symbol symbol = symbols.get(idx);
            double currentPrice = state.prices()[idx];

            // Random walk: price changes by up to ±volatility%
            double change = (random.nextGaussian() * volatility) * currentPrice;
            double newPrice = Math.max(0.01, currentPrice + change);

            // Generate bid/ask with realistic spread
            double spreadBps = 5 + random.nextDouble() * 10;
            double halfSpread = newPrice * spreadBps / 20000.0;
            Price bid = Price.of(newPrice - halfSpread);
            Price ask = Price.of(newPrice + halfSpread);

            PriceTick tick = new PriceTick(symbol, bid, ask,
                Volume.of(100 + random.nextInt(9900)),
                exchange, state.time());

            // Advance state: update price, cycle to next symbol, move on a second
            double[] updated = state.prices().clone();
            updated[idx] = newPrice;
            int nextIndex = (idx + 1) % symbols.size();

            return Optional.of(new VStream.Seed<>(
                tick, new FeedState(updated, nextIndex, random.nextLong(),
                    state.time().plus(BETWEEN_TICKS))));
        }));
}
```

```
  unfold(seed₀, f)
  ════════════════

  seed₀ ──▶ f ──▶ (tick₁, seed₁) ──▶ f ──▶ (tick₂, seed₂) ──▶ f ──▶ ...
                     │                         │
                     ▼                         ▼
               Emit(tick₁)              Emit(tick₂)
```

Key points:
- The stream is **infinite**, so use `.take(n)` to limit consumption
- The function returns `Optional<Seed<A, S>>`; returning `Optional.empty()` ends the stream
- The `VTask` wrapper means each tick is generated only when the stream is pulled, and may block or fail
- Each tick is stamped a second after the last, in the exchange's own time, however fast the stream is read
- Each tick comes from the state alone, so a stream gives the same ticks each time it runs, and tests are reproducible

<!-- verify -->
```java
List<PriceTick> ticks = feed.ticks().take(5).toList().run();
```

~~~admonish note title="Design Decision: Why unfold?"
`unfold` is the dual of `fold`: where `fold` collapses a stream into a value, `unfold`
*expands* a value into a stream. For price feeds, this is natural: each tick depends on
the previous state (price, RNG), and the stream is conceptually infinite. Alternatives
considered:
- **`VStream.fromList`**: no good for infinite or dynamic data
- **`VStream.iterate`**: works for `A → A`, but we need `S → (A, S)` where the state
  type differs from the output type (we emit `PriceTick` but thread `FeedState`)
- **External push**: would require a backpressure protocol; pull-based unfold is simpler
~~~

---

## Step 2: Merge Exchange Feeds with `VStreamPar.merge` {#step-2}

**Problem:** Ticks arrive from multiple exchanges. We need a single unified stream that
interleaves ticks as they arrive, not round-robin but in true arrival order.

**HKJ feature:** `VStreamPar.merge(streams)`: merges multiple streams concurrently, each
consumed on its own virtual thread. Elements are emitted as soon as any source produces one.

<!-- verify -->
```java
public static VStream<PriceTick> merge(List<ExchangeFeed> feeds) {
    List<VStream<PriceTick>> tickStreams = feeds.stream()
        .map(ExchangeFeed::ticks)
        .toList();
    return VStreamPar.merge(tickStreams);
}
```

<div class="pipeline-diagram">
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-green">NYSE</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">push</span>
    <span class="pipeline-arrow">↘</span>
  </div>
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-blue">LSE</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">push</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-node pn-grey">Shared Queue</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">pull</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-node pn-red">Merged Stream</span>
  </div>
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-orange">TSE</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">push</span>
    <span class="pipeline-arrow">↗</span>
  </div>
</div>

Each exchange runs on its own **virtual thread**. Elements arrive in the shared queue in
true **arrival order**.

How it works internally:
1. Each source stream is consumed on its own virtual thread within one scope
2. Elements are pushed to a shared `LinkedBlockingQueue`
3. The consumer pulls from the queue, getting elements in true arrival order
4. If any source fails, the error propagates immediately and other sources are cancelled.
   [Step 8](market_alerts.md#step-8) shows how to keep them going
5. When the consumer is done (e.g. via `take()`), producers are cancelled via `close()`

<!-- verify -->
```java
SimulatedExchangeFeed nyse = new SimulatedExchangeFeed(
    Exchange.NYSE, symbols, 150.0, 0.002, 42L);
SimulatedExchangeFeed lse = new SimulatedExchangeFeed(
    Exchange.LSE,  symbols, 150.0, 0.002, 99L);

List<PriceTick> merged = FeedMerger.merge(nyse, lse).take(10).toList().run();
// Contains ticks from both exchanges, interleaved by arrival order
```

~~~admonish warning title="Cancellation and Resource Safety"
When the consumer terminates early (e.g. `take(20)`), `take` closes the run's merged stream, which
sets a cancellation flag and interrupts the producer, which stops the threads reading each
feed. The producer then closes every feed that had not finished, so a feed's own finalisers
run. Without this, producers would continue pushing into the queue indefinitely, a classic
resource leak with concurrent streams. The *structured concurrency* design principle ensures
this cleanup happens automatically.
~~~

~~~admonish warning title="One exchange's wrong clock makes the others late"
[Step 5](#step-5) puts the merged ticks in windows by their own timestamps. A tick timed far ahead
closes the windows before it for every exchange, so ticks from the others are then too late. The
simulated feeds keep the same time. A live `ExchangeFeed` should refuse such a tick before the
merge, with a `filter` as in [Choosing the lateness](../monads/vstream_parallel.md#choosing-the-lateness).
~~~

~~~admonish note title="Design Decision: Why merge over concat or interleave?"
Three options for combining streams:
- **`concat`** (sequential): drains stream A completely, then stream B. Unusable for
  live feeds because you would never see LSE ticks until NYSE disconnects.
- **`interleave`** (alternating): takes one from A, one from B, one from A, and so on. Gives
  equal airtime but does not reflect real arrival patterns.
- **`merge`** (concurrent): each source runs on its own thread and elements arrive in
  natural order. This is the only option that faithfully models real-time data.
~~~

---

## Step 3: Concurrent Enrichment with `Par.map2` + `VStreamPar.parEvalMap` {#step-3}

**Problem:** Each raw tick needs two pieces of supplementary data: instrument metadata and
an FX conversion rate. These lookups are independent and can run in parallel. Across the
stream, we want bounded concurrency (don't open 10,000 connections at once).

**HKJ features:**
- `Par.map2(taskA, taskB, combiner)`: runs two VTasks concurrently on virtual threads and
  combines their results
- `VStreamPar.parEvalMap(stream, concurrency, f)`: applies an effectful function to each
  element with bounded concurrency, preserving input order

<!-- verify -->
```java
// Per-tick: fetch instrument + FX rate in parallel; a failed lookup becomes a typed error.
public VTask<Either<MarketError, EnrichedTick>> enrichOne(PriceTick tick) {
    VTask<Instrument> instrumentTask = refData.lookup(tick.symbol());
    VTask<BigDecimal> fxTask = fxService.rateToUsd(tick.exchange().currency());

    return Par.map2(instrumentTask, fxTask,
            (instrument, fxRate) ->
                Either.<MarketError, EnrichedTick>right(
                    new EnrichedTick(tick, instrument, fxRate)))
        // An unknown instrument/currency is recovered into a typed EnrichmentFailed (carrying
        // the tick's symbol) instead of propagating as an exception.
        .recover(error ->
            Either.left(
                MarketError.EnrichmentFailed.of(
                    tick.symbol(), error.toString())));
}

// Across the stream: bounded concurrent enrichment. Failed ticks are reported through the
// typed-error channel and dropped, so one bad symbol can't abort the feed.
public VStream<EnrichedTick> enrich(VStream<PriceTick> ticks) {
    return VStreamPar.parEvalMap(ticks, concurrency, this::enrichOne)
        .peek(result -> result.ifLeft(onEnrichmentError))
        .flatMap(result -> result.fold(_ -> VStream.empty(), VStream::of));
}
```

`enrichOne` returns `VTask<Either<MarketError, EnrichedTick>>`: the `MarketError` channel makes a
lookup miss a *value*, not a thrown exception, so the pipeline filters failures instead of crashing.
The enrichment also creates two levels of concurrency that compose naturally:

```
   ┌──────────────── parEvalMap (across stream, 8 concurrent) ──────────────┐
   │                                                                        │
   │  ┌── Par.map2 ──────────────────────────────┐  (×8 in parallel)        │
   │  │                                          │                          │
   │  │  tick₁ ──┬── refData.lookup(AAPL)  ──┐   │                          │
   │  │          │                           ├──▶ EnrichedTick₁             │
   │  │          └── fxService.rate(USD) ────┘   │                          │
   │  │                                          │                          │
   │  └──────────────────────────────────────────┘                          │
   │                                                                        │
   │  Total in-flight tasks: up to 16 (8 ticks × 2 lookups each)            │
   └────────────────────────────────────────────────────────────────────────┘
```

~~~admonish tip title="The Imperative Alternative"
Without HKJ, the equivalent code typically looks like this:

<!-- verify -->
```java
// Imperative: manual thread management, manual error propagation
ExecutorService pool = Executors.newFixedThreadPool(16);
List<EnrichedTick> results = new ArrayList<>();
Semaphore semaphore = new Semaphore(8);

for (PriceTick tick : mergedTicks) {
    semaphore.acquire();
    pool.submit(() -> {
        try {
            Future<Instrument> instrFuture =
                pool.submit(() -> refData.lookup(tick.symbol()).run());
            Future<BigDecimal> fxFuture =
                pool.submit(() -> fxService.rateToUsd(tick.exchange().currency()).run());
            Instrument instrument = instrFuture.get();   // blocks platform thread
            BigDecimal fxRate = fxFuture.get();
            synchronized (results) {
                results.add(new EnrichedTick(tick, instrument, fxRate));
            }
        } catch (Exception e) {
            // What do we do here? Log and swallow? Rethrow? Cancel others?
        } finally {
            semaphore.release();
        }
    });
}
pool.shutdown();
pool.awaitTermination(30, TimeUnit.SECONDS);
// results are in completion order, not input order
// error handling is ad-hoc, resource cleanup is manual
```

The HKJ version, `VStreamPar.parEvalMap(ticks, 8, this::enrichOne)`, handles all of
this: bounded concurrency, input-order preservation, error propagation, and
automatic resource cleanup.
~~~

~~~admonish note title="Design Decision: Why Par.map2 over sequential flatMap?"
`Par.map2` runs both lookups **simultaneously** on separate virtual threads.
The alternative, `instrumentTask.flatMap(inst -> fxTask.map(...))`,
runs them **sequentially**: the FX lookup waits for the instrument lookup to complete.
For two 50ms API calls, `Par.map2` takes ~50ms total vs ~100ms sequential.

The same pattern is available within for-comprehensions via `ForPath.par()`. For example, `ForPath.par(vtask1, vtask2).yield(...)` uses `Par.map2` under the hood for VTaskPath. See [ForPath Parallel Composition](../effect/forpath_comprehension.md#forpath-parallel-composition) for the full API.
~~~

---

## Step 4: Parallel Risk Assessment with `parEvalMap` {#step-4}

**Problem:** Each enriched tick needs a risk score. The calculations are independent of one
another, but the results feed straight into `windowByTime`, which waits only so long for a tick
that arrives out of order. A stage that shuffles the ticks uses up that allowance.

**HKJ feature:** `VStreamPar.parEvalMap(stream, concurrency, f)`: applies an effectful
function to each element with bounded concurrency while **preserving input order**.

<!-- verify -->
```java
public VStream<RiskAssessment> assess(VStream<EnrichedTick> enrichedTicks) {
    return VStreamPar.parEvalMap(
        enrichedTicks, concurrency, calculator::assess);
}
```

The risk calculator checks for:
- **Wide spreads** (above threshold), indicating possible liquidity issues
- **Volume spikes**, indicating unusual activity
- **Bid-ask inversions**, indicating data anomalies
- Returns a `VTask<RiskAssessment>` with a score (0.0–1.0) and descriptive flags

| Variant | Order | Latency | Best For |
|---------|-------|---------|----------|
| `parEvalMap` | Input order preserved | Waits for slowest in batch | Ordered data required downstream |
| `parEvalMapUnordered` | Completion order | Emits as each completes | Order irrelevant, throughput matters |

Both variants:
- Run up to `concurrency` tasks at once: `parEvalMap` a batch at a time, and `parEvalMapUnordered` starting the next as each result is taken
- Fork each element's VTask onto a virtual thread of its own
- Make an element whose task fails a failure in its place, as `mapTask` does, so a `recover` after either carries on with the next element

~~~admonish note title="Design Decision: Why ordered for risk?"
Risk assessment feeds into `windowByTime()`, which puts each tick in a window by its own
timestamp. Order never decides *which* window a tick belongs to. It decides whether the tick
gets there in time, since a window closes once a tick arrives whose time is past the window's end
by the lateness or more.

`parEvalMap` keeps the assessments in arrival order, so the lateness has to cover only the
exchanges running ahead of one another. The unordered variant emits in completion order, so a
slow assessment for tick₃ could come out after a tick much later than it, and miss its window.
Keeping the order costs the per-batch "wait for the slowest", in exchange for a lateness you can choose
from the feeds alone.
~~~

---

## Step 5: Windowed Aggregation with `VStream.windowByTime` {#step-5}

**Problem:** Individual ticks are too granular for anomaly detection. We need to aggregate
the ticks of each five seconds and compute summary statistics like VWAP (Volume-Weighted
Average Price). The exchanges run at their own pace, so ticks arrive out of order.

**HKJ features:**
- `VStream.windowByTime(size, timeOf, watermark)`: groups elements by their own time, and gives each window once the watermark says it is complete. [Windows over time](../monads/vstream_parallel.md#windows-over-time) says more
- `Windowed`: a sealed type, so a `switch` handles a `Window` and a `Late` tick, and the compiler checks that it handles both
- `VStream.mapTask(f)`: runs a task for each element, so reporting a late tick is an effect in its place in the stream
- `VStream.flatMap(f)`: expands per-symbol groups into individual views

<!-- verify -->
```java
static VStream<AggregatedView> aggregate(
        VStream<RiskAssessment> assessed,
        Duration size,
        Watermark watermark,
        Consumer<MarketError> onLateTick) {
    return assessed
        .windowByTime(
            size,
            assessment -> assessment.tick().tick().timestamp(),
            watermark)
        .mapTask(windowed -> switch (windowed) {
            case Windowed.Window<RiskAssessment> window ->
                VTask.succeed(computeViewsBySymbol(window));
            case Windowed.Late<RiskAssessment> late ->
                VTask.exec(() -> onLateTick.accept(
                        staleData(late.element().tick().tick())))
                    .map(_ -> List.<AggregatedView>of());
        })
        .flatMap(VStream::fromList);
}
```

<div class="pipeline-diagram">
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-blue">14:30:00 to 14:30:05, five ticks</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">computeView()</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-node pn-green">a view for each symbol</span>
  </div>
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-blue">14:30:05 to 14:30:10, two ticks</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">computeView()</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-node pn-green">a view for each symbol</span>
  </div>
  <div class="pipeline-row pipeline-row-center">
    <span class="pipeline-node pn-orange">a tick from 14:30:03, too late</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-label">onLateTick</span>
    <span class="pipeline-arrow">→</span>
    <span class="pipeline-node pn-red">StaleData</span>
  </div>
</div>

The `computeView` function computes:
- **VWAP**: `Sum(price_i × volume_i) / Sum(volume_i)`, the volume-weighted fair price
- **Best Bid**: highest bid in window
- **Best Ask**: lowest ask in window
- **Total Volume**: sum of volumes
- **Max Risk Score**: highest risk score in window

Five seconds with no ticks give no window. Each view keeps its window's `start` and `end`, so a
reader can tell which five seconds a VWAP is for.

~~~admonish note title="Design Decision: Why windows by time, not chunks?"
`chunk(5)` also groups ticks, and needs no lateness. But five ticks can span a second in a busy
market and an hour in a quiet one, so a VWAP over five ticks is for no set period. It also
depends on the order the ticks arrive in, which differs between runs once feeds are merged.

`windowByTime` reads no clock. It works from the ticks' own timestamps, so the same ticks in the
same order give the same windows in a test as in production. In another order, only a tick later
than the lateness allows can change which ticks a window holds. Use `chunk` for a bulk call, where
the number is the point.
~~~

~~~admonish note title="Design Decision: How much lateness?"
A longer lateness waits for slower feeds, and gives each window later. The simulated feeds run as
fast as they are read, so one can be all its ticks ahead of another, and
`PipelineConfig.defaults()` allows a minute. For a live feed, choose it from how far out of
order the ticks are, and watch the `StaleData` errors `onLateTick` reports.
~~~

---

## Try It Yourself

~~~admonish example title="Exercises"
1. **Add a fourth exchange.** Create a `SimulatedExchangeFeed` for HKEX (Hong Kong),
   merge it with the others, and verify that ticks from all four exchanges appear in the
   merged stream.

2. **Tune concurrency.** Change the enrichment concurrency from 8 to 2, then to 16.
   Run the demo and observe the timing. What's the sweet spot for your machine?

3. **Custom risk flag.** Add a new risk check to `RiskCalculator` that flags ticks where
   the volume exceeds 5,000. Verify it appears in the `RiskAssessment` flags list.

4. **Window size and lateness.** Aggregate one feed's 50 ticks in windows of 3 seconds instead
   of 5. How does this affect the number of `AggregatedView` outputs? Then merge two feeds, set
   the lateness to zero, and count the ticks `onLateTick` reports.
~~~

---

~~~admonish tip title="See Also"
- [VStream](../monads/vstream.md): core pull-based streaming type
- [VStream Parallel Operations](../monads/vstream_parallel.md): deep dive on `parEvalMap`, `windowByTime` and `merge`
- [VTask](../monads/vtask_monad.md): virtual thread effect type
- [Structured Concurrency](../monads/vtask_scope.md): `Scope` and `Par`
~~~

---

**Previous:** [Market Data Pipeline](examples_market_data.md)
**Next:** [Alerts and Resilience](market_alerts.md)
