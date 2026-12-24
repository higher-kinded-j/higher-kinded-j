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

  /** Whether a later round may lift an error kept. */
  boolean anyMayLift() {
    return reports.stream().anyMatch(Report::mayCome);
  }

  /**
   * Whether a later round may lift every error kept. Where one stands whatever a round brings, the
   * client is refused at once, with all there is to say of it.
   */
  boolean allMayLift() {
    return reports.stream()
        .filter(report -> report.kind() == Diagnostic.Kind.ERROR)
        .allMatch(Report::mayCome);
  }

  /** Forgets every report kept. */
  void drop() {
    reports.clear();
  }

  /** Hands javac every report kept, in the order they were made, and forgets them. */
  void sendTo(Messager messager) {
    reports.forEach(report -> messager.printMessage(report.kind(), report.message(), report.at()));
    reports.clear();
  }
}
