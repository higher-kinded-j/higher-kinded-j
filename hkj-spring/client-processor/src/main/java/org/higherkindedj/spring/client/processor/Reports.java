// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.client.processor;

import java.util.ArrayList;
import java.util.List;
import javax.annotation.processing.Messager;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

/**
 * What the processor has to say of one client, kept until the round has decided the client. A
 * client refused only for types a class file names and javac could not resolve may yet have them,
 * as {@link Restating.Refuse} says: its reports are dropped, and the next round reads it afresh.
 */
final class Reports {

  /** What a refusal for a type adds where an error ended the rounds. */
  private static final String CUT_SHORT =
      " If another processor writes it, correct the other errors first: they ended the rounds"
          + " before this processor could see it.";

  /**
   * Why a client is refused.
   *
   * @param message the refusal, as it is reported
   * @param mayCome whether it is for a type a class file names that a later round may bring
   */
  record Refusal(String message, boolean mayCome) {}

  private record Report(Diagnostic.Kind kind, String message, Element at, boolean mayCome) {}

  private final List<Report> reports = new ArrayList<>();

  /** Keeps a report that no later round changes. */
  void add(Diagnostic.Kind kind, String message, Element at) {
    reports.add(new Report(kind, message, at, false));
  }

  /** Keeps a refusal, reported at {@code at} as {@code message} words it there. */
  void refuse(Refusal refusal, String message, Element at) {
    reports.add(new Report(Diagnostic.Kind.ERROR, message, at, refusal.mayCome()));
  }

  /** Whether a type that a later round may bring is among what the client is refused for. */
  boolean refusesForAType() {
    return reports.stream().anyMatch(Report::mayCome);
  }

  /**
   * Whether such types are all the client is refused for, so that a later round may lift every
   * error. Where one stands whatever a round brings, the client is refused at once, with all there
   * is to say of it.
   */
  boolean mayLift() {
    return refusesForAType()
        && reports.stream()
            .filter(report -> report.kind() == Diagnostic.Kind.ERROR)
            .allMatch(Report::mayCome);
  }

  /** Forgets every report kept. */
  void drop() {
    reports.clear();
  }

  /**
   * Hands javac every report kept, in the order they were made, and forgets them.
   *
   * @param cutShort whether an error ended the rounds. The last round shows no type the round
   *     before it brought, so a refusal for a type then says that one may yet come.
   */
  void sendTo(Messager messager, boolean cutShort) {
    reports.forEach(
        report ->
            messager.printMessage(
                report.kind(),
                cutShort && report.mayCome() ? report.message() + CUT_SHORT : report.message(),
                report.at()));
    reports.clear();
  }
}
