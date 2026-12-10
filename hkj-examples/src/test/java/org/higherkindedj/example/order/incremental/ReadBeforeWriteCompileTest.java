// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Compiles the order workflow with one mistake at a time and reads what javac says.
 *
 * <p>The lens accumulator compiles every one of these mistakes and fails at run time. The staged
 * and phased accumulators must refuse them, and the messages they refuse with are the measure of
 * each encoding: a message that names the missing value and the stage is one a reader can act on.
 */
@DisplayName("A value read before its step is a compile error")
class ReadBeforeWriteCompileTest {

  private static final List<String> IN_ORDER =
      List.of("reservation", "discount", "payment", "shipment", "notification");
  private static final List<String> PAYMENT_BEFORE_DISCOUNT =
      List.of("reservation", "payment", "discount", "shipment", "notification");
  private static final List<String> SHIPMENT_BEFORE_PAYMENT =
      List.of("reservation", "discount", "shipment", "payment", "notification");
  private static final List<String> NO_SHIPMENT =
      List.of("reservation", "discount", "payment", "notification");

  /** How one encoding writes each enrich step: the step itself, then where its result goes. */
  private record Encoding(
      String start, Map<String, String> step, Map<String, String> into, String result) {

    String chain(List<String> order, Map<String, String> replacedSteps) {
      var body = new StringBuilder("        .toState(" + start + ")\n");
      for (String name : order) {
        String call = replacedSteps.getOrDefault(name, step.get(name));
        body.append("        .")
            .append(into.get(name).startsWith("ProcessingStateLenses") ? "fromThen" : "fromInto")
            .append("(s -> ")
            .append(call)
            .append(", ")
            .append(into.get(name))
            .append(")\n");
      }
      return body + "        .yield(Results::" + result + ")";
    }
  }

  private static final Map<String, String> ACCESSOR_STEPS =
      Map.of(
          "reservation", "steps.reserveInventory(s.order())",
          "discount", "steps.applyDiscounts(s.order(), s.customer())",
          "payment", "steps.processPayment(s.order(), s.discount())",
          "shipment", "steps.createShipment(s.order(), s.address())",
          "notification", "steps.sendNotifications(s.order(), s.customer(), s.discount())");

  private static final Encoding LENS =
      new Encoding(
          "(a, c, o) -> ProcessingState.initial(a, c, o)",
          ACCESSOR_STEPS,
          Map.of(
              "reservation", "ProcessingStateLenses.reservation()",
              "discount", "ProcessingStateLenses.discount()",
              "payment", "ProcessingStateLenses.payment()",
              "shipment", "ProcessingStateLenses.shipment()",
              "notification", "ProcessingStateLenses.notification()"),
          "ofRecord");

  private static final Encoding STAGED =
      new Encoding(
          "ProcessingStateStages::start",
          ACCESSOR_STEPS,
          Map.of(
              "reservation", "Start::withReservation",
              "discount", "WithReservation::withDiscount",
              "payment", "WithDiscount::withPayment",
              "shipment", "WithPayment::withShipment",
              "notification", "WithShipment::withNotification"),
          "ofRecord");

  private static final Encoding PHASED =
      new Encoding(
          "PhasedState::start",
          Map.of(
              "reservation", "steps.reserveInventory(s.order())",
              "discount", "steps.applyDiscounts(s.order(), s.customer())",
              "payment", "steps.processPayment(s.order(), discount(s))",
              "shipment", "steps.createShipment(s.order(), s.address())",
              "notification", "steps.sendNotifications(s.order(), s.customer(), discount(s))"),
          Map.of(
              "reservation", "PhasedState::withReservation",
              "discount", "PhasedState::withDiscount",
              "payment", "PhasedState::withPayment",
              "shipment", "PhasedState::withShipment",
              "notification", "PhasedState::withNotification"),
          "ofPhased");

  private static final String RESULTS =
      """
      package probe;

      import org.higherkindedj.example.order.incremental.PhasedState;
      import org.higherkindedj.example.order.incremental.PhasedState.Filled;
      import org.higherkindedj.example.order.model.OrderResult;
      import org.higherkindedj.example.order.workflow.ProcessingState;

      final class Results {
        static OrderResult ofRecord(ProcessingState s) {
          throw new AssertionError();
        }

        static OrderResult ofPhased(PhasedState<?, Filled, Filled, Filled, ?> s) {
          throw new AssertionError();
        }
      }
      """;

  private static final String PROBE =
      """
      package probe;

      import static org.higherkindedj.example.order.incremental.PhasedState.discount;
      import static org.higherkindedj.example.order.incremental.PhasedState.shipment;

      import org.higherkindedj.example.order.incremental.OrderSteps;
      import org.higherkindedj.example.order.incremental.PhasedState;
      import org.higherkindedj.example.order.incremental.ProcessingStateStages;
      import org.higherkindedj.example.order.incremental.ProcessingStateStages.*;
      import org.higherkindedj.example.order.model.OrderResult;
      import org.higherkindedj.example.order.workflow.ProcessingState;
      import org.higherkindedj.example.order.workflow.ProcessingStateLenses;
      import org.higherkindedj.hkt.Kind;
      import org.higherkindedj.hkt.Monad;
      import org.higherkindedj.hkt.TypeArity;
      import org.higherkindedj.hkt.WitnessArity;
      import org.higherkindedj.hkt.expression.For;

      final class %s {
        static <M extends WitnessArity<TypeArity.Unary>> Kind<M, OrderResult> process(
            Monad<M> monad, OrderSteps<M> steps) {
          return For.from(monad, steps.validateAddress())
              .from(address -> steps.lookupCustomer())
              .from(t -> steps.buildOrder(t._1(), t._2()))
      %s;
        }
      }
      """;

  private static final Map<String, String> PROBES = new LinkedHashMap<>();

  static {
    for (var named : Map.of("Lens", LENS, "Staged", STAGED, "Phased", PHASED).entrySet()) {
      String name = named.getKey();
      Encoding encoding = named.getValue();
      String earlyShipment =
          name.equals("Phased")
              ? "{ shipment(s); return steps.processPayment(s.order(), discount(s)); }"
              : "{ s.shipment(); return steps.processPayment(s.order(), s.discount()); }";
      PROBES.put(name + "InOrder", encoding.chain(IN_ORDER, Map.of()));
      PROBES.put(name + "EarlyRead", encoding.chain(IN_ORDER, Map.of("payment", earlyShipment)));
      PROBES.put(name + "PaymentFirst", encoding.chain(PAYMENT_BEFORE_DISCOUNT, Map.of()));
      PROBES.put(name + "ShipmentFirst", encoding.chain(SHIPMENT_BEFORE_PAYMENT, Map.of()));
      PROBES.put(name + "NoShipment", encoding.chain(NO_SHIPMENT, Map.of()));
    }
  }

  /** The error messages javac gave for each probe, by the probe's class name. */
  private static final Map<String, List<String>> ERRORS = new LinkedHashMap<>();

  @BeforeAll
  static void compileEveryProbeOnce(@TempDir Path out) {
    List<JavaFileObject> sources = new ArrayList<>();
    sources.add(source("Results", RESULTS));
    PROBES.forEach(
        (name, chain) -> {
          sources.add(source(name, PROBE.formatted(name, chain)));
          ERRORS.put(name, new ArrayList<>());
        });
    var diagnostics = new DiagnosticCollector<JavaFileObject>();
    ToolProvider.getSystemJavaCompiler()
        .getTask(
            null,
            null,
            diagnostics,
            List.of(
                "-proc:none",
                "-classpath",
                System.getProperty("java.class.path"),
                "-d",
                out.toString()),
            null,
            sources)
        .call();
    for (var diagnostic : diagnostics.getDiagnostics()) {
      if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
        String file = Path.of(diagnostic.getSource().toUri().getPath()).getFileName().toString();
        ERRORS
            .get(file.substring(0, file.length() - ".java".length()))
            .add(asJavacPrints(diagnostic));
      }
    }
  }

  /**
   * The message with the type names as javac prints them on the command line, where a type the
   * source imports is shown by its simple name.
   */
  private static String asJavacPrints(Diagnostic<?> diagnostic) {
    return diagnostic
        .getMessage(Locale.ROOT)
        .replaceAll("\\b(?:[a-z][a-z0-9_]*\\.)+(?=[A-Z])", "")
        .replaceAll("\\b(?:ProcessingStateStages|PhasedState)\\.(?=[A-Z])", "");
  }

  private static JavaFileObject source(String className, String text) {
    return new SimpleJavaFileObject(
        URI.create("string:///probe/" + className + ".java"), JavaFileObject.Kind.SOURCE) {
      @Override
      public CharSequence getCharContent(boolean ignoreEncodingErrors) {
        return text;
      }
    };
  }

  private static List<String> errors(String probe) {
    return ERRORS.get(probe);
  }

  @Nested
  @DisplayName("Lens accumulator: every mistake compiles")
  class Lens {

    @Test
    @DisplayName("compiles in order, and with each mistake")
    void compilesEverything() {
      assertThat(errors("LensInOrder")).isEmpty();
      assertThat(errors("LensEarlyRead")).isEmpty();
      assertThat(errors("LensPaymentFirst")).isEmpty();
      assertThat(errors("LensShipmentFirst")).isEmpty();
      assertThat(errors("LensNoShipment")).isEmpty();
    }
  }

  @Nested
  @DisplayName("Staged accumulator")
  class Staged {

    @Test
    @DisplayName("compiles with the steps in order")
    void compilesInOrder() {
      assertThat(errors("StagedInOrder")).isEmpty();
    }

    @Test
    @DisplayName("an early read names the missing accessor and the stage it was read at")
    void earlyRead() {
      assertThat(errors("StagedEarlyRead"))
          .singleElement()
          .asString()
          .contains("cannot find symbol", "method shipment()", "variable s of type WithDiscount");
    }

    @Test
    @DisplayName("a step ahead of one it depends on names the missing accessor")
    void dependentStepsReordered() {
      assertThat(errors("StagedPaymentFirst"))
          .anySatisfy(
              error ->
                  assertThat(error)
                      .contains("method discount()", "variable s of type WithReservation"));
    }

    @Test
    @DisplayName("steps that do not depend on each other still cannot swap")
    void independentStepsReordered() {
      assertThat(errors("StagedShipmentFirst"))
          .isNotEmpty()
          .allSatisfy(error -> assertThat(error).contains("invalid method reference"));
    }

    @Test
    @DisplayName("a dropped step is refused where the next step expects its stage")
    void droppedStep() {
      assertThat(errors("StagedNoShipment"))
          .isNotEmpty()
          .allSatisfy(
              error -> assertThat(error).contains("withNotification", "found:    WithPayment"));
    }
  }

  @Nested
  @DisplayName("Phased accumulator")
  class Phased {

    @Test
    @DisplayName("compiles with the steps in order")
    void compilesInOrder() {
      assertThat(errors("PhasedInOrder")).isEmpty();
    }

    @Test
    @DisplayName("an early read is refused with the two parameter lists to compare by position")
    void earlyRead() {
      assertThat(errors("PhasedEarlyRead"))
          .anySatisfy(
              error ->
                  assertThat(error)
                      .contains(
                          "PhasedState<Filled,Filled,Empty,Empty,Empty> cannot be converted to"
                              + " PhasedState<?,?,?,Filled,?>"));
    }

    @Test
    @DisplayName("a step ahead of one it depends on is refused the same way")
    void dependentStepsReordered() {
      assertThat(errors("PhasedPaymentFirst"))
          .anySatisfy(
              error ->
                  assertThat(error)
                      .contains(
                          "PhasedState<Filled,Empty,Empty,Empty,Empty> cannot be converted to"
                              + " PhasedState<?,Filled,?,?,?>"));
    }

    @Test
    @DisplayName("steps that do not depend on each other may swap")
    void independentStepsReordered() {
      assertThat(errors("PhasedShipmentFirst")).isEmpty();
    }

    @Test
    @DisplayName("a dropped step is refused where the result needs its value")
    void droppedStep() {
      assertThat(errors("PhasedNoShipment"))
          .singleElement()
          .asString()
          .contains(
              "PhasedState<Filled,Filled,Filled,Empty,Filled> cannot be converted to"
                  + " PhasedState<?,Filled,Filled,Filled,?>");
    }
  }
}
