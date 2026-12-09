// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.free;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.free.ConsoleProgram.ConsoleOpKindHelper.CONSOLE;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.higherkindedj.example.free.ConsoleProgram.ConsoleOp;
import org.higherkindedj.example.free.ConsoleProgram.ConsoleOpFunctor;
import org.higherkindedj.example.free.ConsoleProgram.ConsoleOpKind;
import org.higherkindedj.example.free.ConsoleProgram.Programs;
import org.higherkindedj.example.free.ConsoleProgram.TestInterpreter;
import org.higherkindedj.example.free.ConsoleProgram.Unit;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.free.Free;
import org.higherkindedj.hkt.laws.FunctorLaws;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("ConsoleProgram's instructions carry a continuation")
class ConsoleProgramTest {

  private final ConsoleOpFunctor functor = new ConsoleOpFunctor();

  @Test
  @DisplayName("the greeting program runs under the test interpreter")
  void greetingProgramRuns() {
    TestInterpreter interpreter = new TestInterpreter(List.of("Alice"));

    interpreter.run(Programs.greetingProgram());

    assertThat(interpreter.getOutput()).containsExactly("What is your name?", "Hello, Alice!");
  }

  @Test
  @DisplayName("the calculator program runs under the test interpreter")
  void calculatorProgramRuns() {
    TestInterpreter interpreter = new TestInterpreter(List.of("10", "32"));

    interpreter.run(Programs.calculatorProgram());

    assertThat(interpreter.getOutput())
        .containsExactly("Enter first number:", "Enter second number:", "Sum: 42");
  }

  @Test
  @DisplayName("map applies its function to the instruction's result")
  void mapAppliesItsFunction() {
    Kind<ConsoleOpKind.Witness, String> read =
        CONSOLE.widen(new ConsoleOp.ReadLine<>(Function.identity()));

    ConsoleOp<Integer> mapped = CONSOLE.narrow(functor.map(String::length, read));

    assertThat(mapped).isInstanceOf(ConsoleOp.ReadLine.class);
    assertThat(((ConsoleOp.ReadLine<Integer>) mapped).k().apply("Alice")).isEqualTo(5);
  }

  @Test
  @SuppressWarnings("migration-nudge") // lifts one instruction by hand, as ConsoleOps does
  @DisplayName("an interpreter hands its result to the instruction's continuation")
  void interpreterHandsItsResultToTheContinuation() {
    Free<ConsoleOpKind.Witness, Integer> nameLength =
        Free.liftF(CONSOLE.widen(new ConsoleOp.ReadLine<>(String::length)), functor);

    assertThat(new TestInterpreter(List.of("Alice")).run(nameLength)).isEqualTo(5);
  }

  @Test
  @DisplayName("ConsoleOpFunctor obeys the functor laws")
  void functorLaws() {
    Kind<ConsoleOpKind.Witness, String> read =
        CONSOLE.widen(new ConsoleOp.ReadLine<>(Function.identity()));
    Kind<ConsoleOpKind.Witness, Unit> print =
        CONSOLE.widen(new ConsoleOp.PrintLine<>("Hi", Function.identity()));
    Function<Unit, String> done = _ -> "done";

    FunctorLaws.assertIdentity(functor, read, ConsoleProgramTest::sameInstruction);
    FunctorLaws.assertIdentity(functor, print, ConsoleProgramTest::sameInstruction);
    FunctorLaws.assertComposition(
        functor, read, String::length, n -> n * 2, ConsoleProgramTest::sameInstruction);
    FunctorLaws.assertComposition(
        functor, print, done, String::length, ConsoleProgramTest::sameInstruction);
  }

  /**
   * Two instructions are equal when they are the same instruction and their continuations give the
   * same value for the same result, since a continuation is a function and cannot be compared.
   */
  private static boolean sameInstruction(
      Kind<ConsoleOpKind.Witness, ?> first, Kind<ConsoleOpKind.Witness, ?> second) {
    return switch (CONSOLE.narrow(first)) {
      case ConsoleOp.PrintLine<?> print ->
          CONSOLE.narrow(second) instanceof ConsoleOp.PrintLine<?> other
              && print.text().equals(other.text())
              && Objects.equals(print.k().apply(Unit.INSTANCE), other.k().apply(Unit.INSTANCE));
      case ConsoleOp.ReadLine<?> read ->
          CONSOLE.narrow(second) instanceof ConsoleOp.ReadLine<?> other
              && Objects.equals(read.k().apply("Alice"), other.k().apply("Alice"));
    };
  }
}
