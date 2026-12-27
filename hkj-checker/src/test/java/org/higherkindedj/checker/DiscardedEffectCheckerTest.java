// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.checker;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import javax.tools.JavaFileObject;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("DiscardedEffectChecker")
class DiscardedEffectCheckerTest {

  private Compilation compile(String pluginArgs, JavaFileObject source) {
    return javac()
        .withOptions(
            "-Xplugin:HKJChecker" + (pluginArgs.isEmpty() ? "" : " " + pluginArgs),
            "--release",
            "25")
        .compile(source);
  }

  private Compilation compile(JavaFileObject source) {
    return compile("", source);
  }

  private static JavaFileObject src(String name, String body) {
    return JavaFileObjects.forSourceString(name, body);
  }

  @Nested
  @DisplayName("flags a discarded lazy effect")
  class TruePositives {

    @Test
    @DisplayName("bare Path chain statement")
    void bareChain() {
      Compilation c =
          compile(
              src(
                  "test.BareChain",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class BareChain {
                      void m() {
                          Path.io(() -> 1).map(x -> x + 1);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("IOPath is built but never used");
      assertThat(c).hadErrorContaining("effect/capabilities.html#discarded-effect");
    }

    @Test
    @DisplayName("bare Path.io statement (classic silent no-op)")
    void bareIo() {
      Compilation c =
          compile(
              src(
                  "test.BareIo",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class BareIo {
                      void m() {
                          Path.io(() -> { System.out.println("fx"); return 1; });
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("IOPath is built but never used");
    }

    @Test
    @DisplayName("bare Ref and Promise calls build discarded tasks")
    void bareRefAndPromiseCalls() {
      Compilation c =
          compile(
              src(
                  "test.BareCells",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Promise;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class BareCells {
                      void m(Ref<Integer> ref, Promise<String> promise) {
                          ref.set(7);
                          ref.update(n -> n + 1);
                          promise.complete("value");
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorCount(3);
      assertThat(c)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Return it, pass it on, or run it (e.g. unsafeRun() or runSafe(), run() on a "
                  + "VTask, or an interpreter). As a bare statement it is a silent no-op.");
    }

    @Test
    @DisplayName("bare VTask chain")
    void bareVTaskChain() {
      Compilation c =
          compile(
              src(
                  "test.BareTask",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class BareTask {
                      void m() {
                          VTask.delay(() -> 1).map(x -> x + 1);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("VTask is built but never used");
    }

    @Test
    @DisplayName("bare FreeApPath chain statement")
    void bareFreeApPathChain() {
      Compilation c =
          compile(
              src(
                  "test.BareFreeAp",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.id.IdMonad;
                  public class BareFreeAp {
                      void m() {
                          Path.freeApPure(1, IdMonad.instance()).map(x -> x + 1);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("FreeApPath is built but never used");
      assertThat(c).hadErrorContaining("effect/capabilities.html#discarded-effect");
    }
  }

  @Nested
  @DisplayName("no false positives")
  class NoFalsePositives {

    @Test
    @DisplayName("effect that is actually run (unsafeRun) compiles")
    void runEffect() {
      Compilation c =
          compile(
              src(
                  "test.RunEffect",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class RunEffect {
                      void m() {
                          Path.io(() -> 1).unsafeRun();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("effect assigned to a variable is consumed, not discarded")
    void assignedEffect() {
      Compilation c =
          compile(
              src(
                  "test.AssignedEffect",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  public class AssignedEffect {
                      private EitherPath<String, Integer> field;
                      void m() {
                          field = Path.<String, Integer>right(1);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("returned effect is consumed, not a statement")
    void returnedEffect() {
      Compilation c =
          compile(
              src(
                  "test.ReturnedEffect",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  public class ReturnedEffect {
                      EitherPath<String, Integer> m() {
                          return Path.<String, Integer>right(1);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("local declared (not run) is the accepted scope boundary, not flagged")
    void declaredLocal() {
      Compilation c =
          compile(
              src(
                  "test.DeclaredLocal",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  public class DeclaredLocal {
                      @SuppressWarnings("unused")
                      void m() {
                          EitherPath<String, Integer> x = Path.<String, Integer>right(1);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("VTask calls compile when the task is run or kept")
    void runOrKeepVTask() {
      Compilation c =
          compile(
              src(
                  "test.RunTask",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class RunTask {
                      VTask<Integer> m(Ref<Integer> ref, VTask<VTask<Integer>> outer) {
                          ref.set(7).run();
                          ref.get().runSafe();
                          outer.run();
                          VTask<Integer> kept = ref.get();
                          return kept;
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("discarded non-HKJ fluent API is not flagged")
    void nonHkjFluent() {
      Compilation c =
          compile(
              src(
                  "test.NonHkjFluent",
                  """
                  package test;
                  public class NonHkjFluent {
                      void m() {
                          new StringBuilder().append("a").append("b");
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("void method call that internally runs effects is not flagged")
    void voidCall() {
      Compilation c =
          compile(
              src(
                  "test.VoidCall",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class VoidCall {
                      void helper() { Path.io(() -> 1).unsafeRun(); }
                      void m() { helper(); }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("interpreted FreeApPath compiles")
    void interpretedFreeApPath() {
      Compilation c =
          compile(
              src(
                  "test.InterpretedFreeAp",
                  """
                  package test;
                  import org.higherkindedj.hkt.Natural;
                  import org.higherkindedj.hkt.effect.Path;
                  import org.higherkindedj.hkt.id.IdMonad;
                  public class InterpretedFreeAp {
                      void m() {
                          Path.freeApPure(1, IdMonad.instance())
                              .map(x -> x + 1)
                              .foldMap(Natural.identity(), IdMonad.instance());
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }
  }

  @Nested
  @DisplayName("configuration")
  class Configuration {

    private static final JavaFileObject DISCARD =
        src(
            "test.Discard",
            """
            package test;
            import org.higherkindedj.hkt.effect.Path;
            public class Discard {
                void m() { Path.io(() -> 1).map(x -> x); }
            }
            """);

    @Test
    @DisplayName("disable=discarded-effect suppresses the diagnostic entirely")
    void disabled() {
      Compilation c = compile("disable=discarded-effect", DISCARD);
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("severity=warn downgrades to a warning, build still succeeds")
    void warn() {
      Compilation c = compile("severity=warn", DISCARD);
      assertThat(c).succeeded();
      assertThat(c).hadWarningContaining("IOPath is built but never used");
    }
  }

  @Nested
  @DisplayName("pass-through calls")
  class PassThrough {

    @Test
    @DisplayName("a requireNonNull guard on an effect is not a discard")
    void requireNonNullGuard_notFlagged() {
      // The guard hands back the effect it was given: nothing was built, and the effect is
      // used on the next line. hkj-core spells its null guards exactly this way.
      Compilation c =
          compile(
              src(
                  "test.Guarded",
                  """
                  package test;
                  import java.util.Objects;
                  import org.higherkindedj.hkt.effect.IOPath;
                  public class Guarded {
                      IOPath<Integer> m(IOPath<Integer> other) {
                          Objects.requireNonNull(other, "other must not be null");
                          return other;
                      }
                  }
                  """));

      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("a local class handing back its enclosing method's type variable is a guard")
    void localClassGuard_notFlagged() {
      // The type variable is neither the class's nor the guard's own, and the argument is a name
      Compilation c =
          compile(
              src(
                  "test.LocalGuard",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class LocalGuard {
                      <T extends VTask<Integer>> void outer(T task) {
                          class Guard { T checked(T given) { return given; } }
                          new Guard().checked(task);
                      }
                  }
                  """));

      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("a local class's guard wrapping a freshly built effect is still flagged")
    void localClassGuardAroundFreshEffect_flagged() {
      Compilation c =
          compile(
              src(
                  "test.LocalGuardFresh",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class LocalGuardFresh {
                      <T extends VTask<Integer>> void outer(T task) {
                          class Guard {
                              T checked(T given) { return given; }
                              T fresh() { return task; }
                          }
                          new Guard().checked(new Guard().fresh());
                      }
                  }
                  """));

      assertThat(c).failed();
      assertThat(c).hadErrorContaining("is built but never used");
    }

    @Test
    @DisplayName("a guard wrapping a freshly built effect is still flagged")
    void guardAroundFreshEffect_flagged() {
      // The guard forwards its argument, and here the argument is the construction: the
      // statement really does build an effect and drop it. Looking through the guard rather
      // than skipping it is what keeps this case visible.
      Compilation c =
          compile(
              "severity=warn",
              src(
                  "test.GuardAroundFresh",
                  """
                  package test;
                  import java.util.Objects;
                  import org.higherkindedj.hkt.effect.Path;
                  public class GuardAroundFresh {
                      void m() {
                          Objects.requireNonNull(Path.io(() -> 1));
                      }
                  }
                  """));

      assertThat(c).succeeded();
      assertThat(c).hadWarningContaining("IOPath is built but never used");
    }

    @Test
    @DisplayName("nested guards unwrap the whole way down")
    void nestedGuards_flagged() {
      Compilation c =
          compile(
              "severity=warn",
              src(
                  "test.NestedGuards",
                  """
                  package test;
                  import java.util.Objects;
                  import org.higherkindedj.hkt.effect.Path;
                  public class NestedGuards {
                      void m() {
                          Objects.requireNonNull(Objects.requireNonNull(Path.io(() -> 1)));
                      }
                  }
                  """));

      assertThat(c).succeeded();
      assertThat(c).hadWarningContaining("IOPath is built but never used");
    }

    @Test
    @DisplayName("a genuine discard beside a guard is still flagged")
    void genuineDiscard_stillFlagged() {
      Compilation c =
          compile(
              "severity=warn",
              src(
                  "test.GuardedAndDiscarded",
                  """
                  package test;
                  import java.util.Objects;
                  import org.higherkindedj.hkt.effect.EitherPath;
                  import org.higherkindedj.hkt.effect.Path;
                  public class GuardedAndDiscarded {
                      void m(EitherPath<String, Integer> other) {
                          Objects.requireNonNull(other, "other must not be null");
                          Path.io(() -> 1).map(x -> x);
                      }
                  }
                  """));

      assertThat(c).succeeded();
      assertThat(c).hadWarningContaining("IOPath is built but never used");
      Assertions.assertThat(
              c.diagnostics().stream()
                  .filter(d -> String.valueOf(d.getMessage(null)).contains("built but never used"))
                  .count())
          .isOne();
    }
  }

  @Nested
  @DisplayName("an effect handed to a method that keeps it")
  class Stored {

    private static final String STORE =
        """
        package test;
        import java.util.List;
        import java.util.Map;
        import java.util.Optional;
        import java.util.concurrent.atomic.AtomicReference;
        import org.higherkindedj.hkt.effect.IOPath;
        import org.higherkindedj.hkt.effect.Path;
        import org.higherkindedj.hkt.vtask.VTask;
        public class Store {
            static VTask<Integer> mk() { return VTask.succeed(1); }
            static void take(Runnable r) {}
            void m(
                Map<String, VTask<Integer>> byName,
                Map<String, IOPath<Integer>> ios,
                List<VTask<Integer>> list,
                AtomicReference<VTask<Integer>> ref) {
                %s
            }
        }
        """;

    private Compilation storing(String statement) {
      return compile(src("test.Store", STORE.formatted(statement)));
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a freshly built effect handed to a method that returns its class's type variable")
    @ValueSource(
        strings = {
          "byName.put(\"a\", mk());",
          "byName.putIfAbsent(\"b\", VTask.succeed(2));",
          "byName.replace(\"a\", mk());",
          "ios.put(\"c\", Path.io(() -> 1));",
          "list.set(0, mk());",
          "ref.getAndSet(mk());",
          "list.forEach(t -> byName.put(\"k\", t.map(x -> x + 1)));",
          "take(() -> byName.put(\"a\", mk()));",
          // No signature tells these from the keepers above, so they go unreported too
          "Optional.of(mk()).orElse(mk());",
          "byName.getOrDefault(\"a\", mk());"
        })
    void stored_notFlagged(String statement) {
      // Each returns its class's own type variable, the value it replaced: what it was given is
      // kept
      assertThat(storing(statement)).succeeded();
    }

    @ParameterizedTest(name = "{0}")
    @DisplayName("a real drop beside the collection is still flagged")
    @ValueSource(strings = {"mk();", "take(() -> mk());", "list.forEach(t -> t.map(x -> x + 1));"})
    void dropped_flagged(String statement) {
      Compilation c = storing(statement);
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }
  }

  @Nested
  @DisplayName("eager paths")
  class EagerPaths {

    @Test
    @DisplayName("a discarded eager chain is not flagged: its work has already happened")
    void eagerDiscard_notFlagged() {
      // MaybePath holds a value that already exists, so map() applies immediately. The
      // statement drops the result, but nothing was deferred and nothing was skipped —
      // "it describes work that has not run" would simply be untrue.
      Compilation c =
          compile(
              src(
                  "test.Eager",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class Eager {
                      void m() {
                          Path.just(1).peek(v -> System.out.println(v));
                          Path.<String, Integer>right(1).map(x -> x + 1);
                          Path.listPathPure(1).map(x -> x + 1);
                      }
                  }
                  """));

      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("CompletableFuturePath is eager: its future is already in flight")
    void completableFuture_notFlagged() {
      Compilation c =
          compile(
              src(
                  "test.InFlight",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.Path;
                  public class InFlight {
                      void m() {
                          Path.futureCompleted(1).map(x -> x + 1);
                      }
                  }
                  """));

      assertThat(c).succeeded();
    }
  }

  @Nested
  @DisplayName("issue #1687 probes")
  class Issue1687Probes {

    @Test
    @DisplayName("probe 1: ref.set(7) is reported")
    void probe01_refSet() {
      Compilation c =
          compile(
              src(
                  "test.Probe01",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe01 {
                      void m(Ref<Integer> ref) {
                          ref.set(7);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }

    @Test
    @DisplayName("probe 2: outer.run() on VTask<VTask<Integer>> is not reported")
    void probe02_outerRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe02",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe02 {
                      void m(VTask<VTask<Integer>> outer) {
                          outer.run();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 3: outer.execute() on VTask<VTask<Integer>> is not reported")
    void probe03_outerExecute() {
      Compilation c =
          compile(
              src(
                  "test.Probe03",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe03 {
                      void m(VTask<VTask<Integer>> outer) throws Throwable {
                          outer.execute();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 4: path.unsafeRun() on VTaskPath<VTask<Integer>> is not reported")
    void probe04_vtaskPathUnsafeRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe04",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.VTaskPath;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe04 {
                      void m(VTaskPath<VTask<Integer>> path) {
                          path.unsafeRun();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 5: io.unsafeRun() on IOPath<IOPath<Integer>> is not reported")
    void probe05_ioPathUnsafeRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe05",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.IOPath;
                  public class Probe05 {
                      void m(IOPath<IOPath<Integer>> io) {
                          io.unsafeRun();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 6: supplier.get() on Supplier<VTask<Integer>> is not reported")
    void probe06_supplierGet() {
      Compilation c =
          compile(
              src(
                  "test.Probe06",
                  """
                  package test;
                  import java.util.function.Supplier;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe06 {
                      void m(Supplier<VTask<Integer>> supplier) {
                          supplier.get();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 7: future.join() on CompletableFuture<VTask<Integer>> is not reported")
    void probe07_futureJoin() {
      Compilation c =
          compile(
              src(
                  "test.Probe07",
                  """
                  package test;
                  import java.util.concurrent.CompletableFuture;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe07 {
                      void m(CompletableFuture<VTask<Integer>> future) {
                          future.join();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 8: either.fold(e -> ref.get(), v -> ref.getAndSet(v)) is reported")
    void probe08_eitherFold() {
      Compilation c =
          compile(
              src(
                  "test.Probe08",
                  """
                  package test;
                  import org.higherkindedj.hkt.either.Either;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe08 {
                      void m(Either<String, Integer> either, Ref<Integer> ref) {
                          either.fold(e -> ref.get(), v -> ref.getAndSet(v));
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }

    @Test
    @DisplayName("probe 9: ref.get().memoize() is reported")
    void probe09_memoize() {
      Compilation c =
          compile(
              src(
                  "test.Probe09",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe09 {
                      void m(Ref<Integer> ref) {
                          ref.get().memoize();
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }

    @Test
    @DisplayName("probe 10: ref.get().memoize().run() is not reported")
    void probe10_memoizeRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe10",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe10 {
                      void m(Ref<Integer> ref) {
                          ref.get().memoize().run();
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 11: plainPath.run() returning VTask is reported")
    void probe11_plainPathRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe11",
                  """
                  package test;
                  import org.higherkindedj.hkt.effect.VTaskPath;
                  public class Probe11 {
                      void m(VTaskPath<Integer> plainPath) {
                          plainPath.run();
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }

    @Test
    @DisplayName("probe 12: anonymous VTask is reported as 'This VTask is built but never used'")
    void probe12_anonymousVTask() {
      Compilation c =
          compile(
              src(
                  "test.Probe12",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class Probe12 {
                      void m() {
                          new VTask<Integer>() {
                              @Override
                              public Integer execute() {
                                  return 1;
                              }
                          };
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This VTask is built but never used");
    }

    @Test
    @DisplayName("probe 13: ids.forEach(x -> ref.set(x)) is reported")
    void probe13_forEachLambda() {
      Compilation c =
          compile(
              src(
                  "test.Probe13",
                  """
                  package test;
                  import java.util.List;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe13 {
                      void m(List<Integer> ids, Ref<Integer> ref) {
                          ids.forEach(x -> ref.set(x));
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Consumer.accept returns nothing, so the VTask is dropped. "
                  + "Run it where it is built (e.g. unsafeRun() or runSafe(), run() on a VTask, "
                  + "or an interpreter), or build one from them all and run that.");
      assertThat(c).hadErrorContaining("effect/capabilities.html#discarded-effect");
    }

    @Test
    @DisplayName("probe 14: ids.forEach(ref::set) is reported")
    void probe14_forEachMethodRef() {
      Compilation c =
          compile(
              src(
                  "test.Probe14",
                  """
                  package test;
                  import java.util.List;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe14 {
                      void m(List<Integer> ids, Ref<Integer> ref) {
                          ids.forEach(ref::set);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Consumer.accept returns nothing, so the VTask is dropped.");
    }

    @Test
    @DisplayName("probe 15: CompletableFuture.runAsync(() -> ref.set(7)) is reported")
    void probe15_runAsyncLambda() {
      Compilation c =
          compile(
              src(
                  "test.Probe15",
                  """
                  package test;
                  import java.util.concurrent.CompletableFuture;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe15 {
                      void m(Ref<Integer> ref) {
                          CompletableFuture.runAsync(() -> ref.set(7));
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Runnable.run returns nothing, so the VTask is dropped.");
    }

    @Test
    @DisplayName("probe 16: executor.submit(() -> ref.set(7)) is not reported")
    void probe16_executorSubmit() {
      Compilation c =
          compile(
              src(
                  "test.Probe16",
                  """
                  package test;
                  import java.util.concurrent.ExecutorService;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe16 {
                      void m(ExecutorService executor, Ref<Integer> ref) {
                          executor.submit(() -> ref.set(7));
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 17: ids.forEach(x -> ref.set(x).run()) is not reported")
    void probe17_forEachLambdaRun() {
      Compilation c =
          compile(
              src(
                  "test.Probe17",
                  """
                  package test;
                  import java.util.List;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class Probe17 {
                      void m(List<Integer> ids, Ref<Integer> ref) {
                          ids.forEach(x -> ref.set(x).run());
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("probe 18: ids.forEach(System.out::println) is not reported")
    void probe18_forEachPrintln() {
      Compilation c =
          compile(
              src(
                  "test.Probe18",
                  """
                  package test;
                  import java.util.List;
                  public class Probe18 {
                      void m(List<Integer> ids) {
                          ids.forEach(System.out::println);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }
  }

  @Nested
  @DisplayName("void callbacks and accepted boundaries")
  class VoidCallbacksAndBoundaries {

    @Test
    @DisplayName("Function<Integer, VTask<Unit>> save = ref::set; save.apply(7); is not reported")
    void functionSaveAndApply_notReported() {
      Compilation c =
          compile(
              src(
                  "test.FunctionSave",
                  """
                  package test;
                  import java.util.function.Function;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.vtask.Ref;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class FunctionSave {
                      void m(Ref<Integer> ref) {
                          Function<Integer, VTask<Unit>> save = ref::set;
                          save.apply(7);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("BiFunction and UnaryOperator behave identically to Function (not reported)")
    void biFunctionAndUnaryOperator_notReported() {
      Compilation c =
          compile(
              src(
                  "test.FunctionalEquivalents",
                  """
                  package test;
                  import java.util.function.BiFunction;
                  import java.util.function.UnaryOperator;
                  import org.higherkindedj.hkt.Unit;
                  import org.higherkindedj.hkt.vtask.Ref;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class FunctionalEquivalents {
                      void m(Ref<Integer> ref) {
                          BiFunction<Ref<Integer>, Integer, VTask<Unit>> saveBi = Ref::set;
                          saveBi.apply(ref, 7);
                          UnaryOperator<VTask<Integer>> wrap = t -> t.map(x -> x + 1);
                          wrap.apply(ref.get());
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("lambda passed to a void target declaring throws Throwable is not reported")
    void voidTargetThrowsThrowable_notReported() {
      Compilation c =
          compile(
              src(
                  "test.ThrowsThrowableTarget",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class ThrowsThrowableTarget {
                      @FunctionalInterface
                      interface ThrowingAction {
                          void run() throws Throwable;
                      }
                      void attempt(ThrowingAction action) {}
                      void m(Ref<Integer> ref) {
                          attempt(() -> ref.set(null));
                          ThrowingAction direct = () -> ref.set(7);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("all.forEach(Supplier::get) over List<Supplier<VTask<Integer>>> is not reported")
    void forEachSupplierGet_notReported() {
      Compilation c =
          compile(
              src(
                  "test.ForEachSupplierGet",
                  """
                  package test;
                  import java.util.List;
                  import java.util.function.Supplier;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class ForEachSupplierGet {
                      void m(List<Supplier<VTask<Integer>>> all) {
                          all.forEach(Supplier::get);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("holders.forEach(Holder::get), whose T is bounded by VTask, is not reported")
    void forEachBoundedHolderGet_notReported() {
      Compilation c =
          compile(
              src(
                  "test.ForEachBoundedHolderGet",
                  """
                  package test;
                  import java.util.List;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class ForEachBoundedHolderGet {
                      interface Holder<T extends VTask<Integer>> { T get(); }
                      void m(List<Holder<VTask<Integer>>> holders) {
                          holders.forEach(Holder::get);
                      }
                  }
                  """));
      assertThat(c).succeeded();
    }

    @Test
    @DisplayName("ref::set assigned to interface Sink extends Consumer<Integer> is reported")
    void inheritedInterfaceSink_reported() {
      Compilation c =
          compile(
              src(
                  "test.InheritedSink",
                  """
                  package test;
                  import java.util.function.Consumer;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class InheritedSink {
                      interface Sink extends Consumer<Integer> {}
                      void m(Ref<Integer> ref) {
                          Sink sink = ref::set;
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Sink.accept returns nothing, so the VTask is dropped.");
    }

    @Test
    @DisplayName("Runnable assertion helper is flagged as the accepted Rule 3a limitation")
    void runnableAssertionHelper_flaggedUnlessSuppressed() {
      Compilation flagged =
          compile(
              src(
                  "test.RunnableHelperFlagged",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class RunnableHelperFlagged {
                      void assertRefused(Runnable action) {}
                      void m(Ref<Integer> ref) {
                          assertRefused(() -> ref.set(null));
                      }
                  }
                  """));
      assertThat(flagged).failed();
      assertThat(flagged)
          .hadErrorContaining(
              "This VTask is built but never used: it describes work that has not run. "
                  + "Runnable.run returns nothing, so the VTask is dropped.");

      Compilation suppressed =
          compile(
              src(
                  "test.RunnableHelperSuppressed",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class RunnableHelperSuppressed {
                      void assertRefused(Runnable action) {}
                      @SuppressWarnings("discarded-effect")
                      void m(Ref<Integer> ref) {
                          assertRefused(() -> ref.set(null));
                      }
                  }
                  """));
      assertThat(suppressed).succeeded();
    }

    @Test
    @DisplayName("anonymous subclass of an abstract VTask uses the superclass simple name")
    void anonymousAbstractSuperclass_namedFromSuperclass() {
      Compilation c =
          compile(
              src(
                  "test.AnonSuperclass",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class AnonSuperclass {
                      abstract static class AbstractTask implements VTask<Integer> {}
                      void m() {
                          new AbstractTask() {
                              @Override
                              public Integer execute() {
                                  return 1;
                              }
                          };
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This AbstractTask is built but never used");
    }

    @Test
    @DisplayName("functional interface with Object, default, static and overridden methods")
    void complexFunctionalInterfaceResolution() {
      Compilation c =
          compile(
              src(
                  "test.ComplexSam",
                  """
                  package test;
                  import org.higherkindedj.hkt.vtask.Ref;
                  public class ComplexSam {
                      interface ThrowingBase {
                          void accept(Integer value) throws Throwable;
                      }
                      interface NarrowedSink extends ThrowingBase {
                          @Override
                          void accept(Integer value);
                          @Override
                          boolean equals(Object other);
                          @Override
                          int hashCode();
                          @Override
                          String toString();
                          default void helper() {}
                          static void noop() {}
                      }
                      void m(Ref<Integer> ref) {
                          NarrowedSink sink = x -> ref.set(x);
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c)
          .hadErrorContaining("NarrowedSink.accept returns nothing, so the VTask is dropped.");
    }

    @Test
    @DisplayName("constructor reference producing a VTask in a void callback is reported")
    void constructorReference_reported() {
      Compilation c =
          compile(
              src(
                  "test.CtorRef",
                  """
                  package test;
                  import java.util.function.Consumer;
                  import org.higherkindedj.hkt.vtask.VTask;
                  public class CtorRef {
                      static final class MyTask implements VTask<Integer> {
                          MyTask(Integer value) {}
                          @Override
                          public Integer execute() {
                              return 1;
                          }
                      }
                      void m() {
                          Consumer<Integer> sink = MyTask::new;
                      }
                  }
                  """));
      assertThat(c).failed();
      assertThat(c).hadErrorContaining("This MyTask is built but never used");
    }
  }
}
