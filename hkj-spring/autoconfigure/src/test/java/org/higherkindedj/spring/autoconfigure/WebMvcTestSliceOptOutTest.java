// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.spring.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionEvaluationReport;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * The starter joins the {@code @WebMvcTest} slice on the same terms as in the application: Boot's
 * {@code excludeAutoConfiguration} keeps one of its classes out, and a property that switches one
 * off switches it off here too.
 *
 * <p>An absent bean alone would prove nothing, since a slice that never read the starter's imports
 * files lacks it too. So the exclusion check also finds {@link HkjProperties}, which arrives from
 * the same imports file as the excluded class. The property check finds the Jackson
 * auto-configuration's entry in Boot's condition evaluation report, which holds an entry only for a
 * class the slice imported and then tested against its conditions.
 */
@WebMvcTest(
    excludeAutoConfiguration = HkjWebMvcAutoConfiguration.class,
    properties = "hkj.json.custom-serializers-enabled=false")
@DisplayName("A @WebMvcTest slice leaves out what excludeAutoConfiguration or a property drops")
class WebMvcTestSliceOptOutTest {

  @Configuration(proxyBeanMethods = false)
  static class SliceConfiguration {}

  @Autowired private ConfigurableApplicationContext context;

  private ConditionEvaluationReport report() {
    return ConditionEvaluationReport.get(context.getBeanFactory());
  }

  @Test
  @DisplayName("excludeAutoConfiguration drops the return-value handlers, not the properties")
  void excludeDropsWebMvcOnly() {
    assertThat(context.containsBean("hkjWebMvcRegistrations")).isFalse();
    assertThat(context.getBeanNamesForType(HkjProperties.class)).isNotEmpty();
  }

  @Test
  @DisplayName("hkj.json.custom-serializers-enabled=false drops the Jackson module")
  void propertyDropsJacksonModule() {
    assertThat(report().getConditionAndOutcomesBySource())
        .hasEntrySatisfying(
            HkjJacksonAutoConfiguration.class.getName(),
            outcomes -> assertThat(outcomes.isFullMatch()).isFalse());
    assertThat(context.containsBean("hkjJacksonModule")).isFalse();
  }
}
