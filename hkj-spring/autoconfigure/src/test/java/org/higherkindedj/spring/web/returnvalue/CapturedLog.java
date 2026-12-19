// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.web.returnvalue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.slf4j.LoggerFactory;

/**
 * Collects what one class logs at WARN or above, for the length of one test.
 *
 * <p>The handlers log on the thread that writes the response, which for an async handler is not the
 * test's own, so a test should await the event rather than read it straight after the call.
 */
final class CapturedLog implements AutoCloseable {

  private final Logger logger;
  private final Level previousLevel;
  private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

  private CapturedLog(Class<?> type) {
    this.logger = (Logger) LoggerFactory.getLogger(type);
    this.previousLevel = logger.getLevel();
    appender.start();
    logger.addAppender(appender);
    logger.setLevel(Level.WARN);
  }

  /**
   * Starts collecting the log of {@code type}.
   *
   * @param type the class whose logger to collect
   * @return the collector, to close when the test ends
   */
  static CapturedLog of(Class<?> type) {
    return new CapturedLog(type);
  }

  /**
   * Returns the events collected so far, in the order they were written.
   *
   * @return the events
   */
  List<ILoggingEvent> events() {
    // The appender writes holding its own monitor
    synchronized (appender) {
      return List.copyOf(appender.list);
    }
  }

  @Override
  public void close() {
    logger.detachAppender(appender);
    logger.setLevel(previousLevel);
  }
}
