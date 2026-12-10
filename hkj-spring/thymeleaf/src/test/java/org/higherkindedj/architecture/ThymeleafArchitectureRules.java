// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;

/**
 * The architecture rules for hkj-spring-boot-thymeleaf, which the autoconfigure module's rules
 * cannot see, since they import only that module's classpath.
 */
@DisplayName("Thymeleaf Architecture Rules")
class ThymeleafArchitectureRules {

  private static JavaClasses classes;

  @BeforeAll
  static void setup() {
    classes =
        new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("org.higherkindedj.spring.thymeleaf");
  }

  @Test
  @DisplayName("AutoConfiguration classes should be in an autoconfigure package")
  void autoconfiguration_classes_should_be_in_autoconfigure_package() {
    classes()
        .that()
        .haveSimpleNameEndingWith("AutoConfiguration")
        .or()
        .areAnnotatedWith(AutoConfiguration.class)
        .should()
        .resideInAPackage("..autoconfigure..")
        .check(classes);
  }

  @Test
  @DisplayName("Expression objects should be final and hold no state, as every template shares one")
  void expression_objects_should_be_final_and_stateless() {
    classes()
        .that()
        .haveSimpleNameEndingWith("Expressions")
        .should()
        .haveModifier(JavaModifier.FINAL)
        .check(classes);
    fields()
        .that()
        .areDeclaredInClassesThat()
        .haveSimpleNameEndingWith("Expressions")
        .should()
        .beStatic()
        .andShould()
        .beFinal()
        .allowEmptyShould(true)
        .check(classes);
  }
}
