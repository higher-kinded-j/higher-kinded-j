// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.processing;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import com.google.testing.compile.JavaFileObjects;
import javax.tools.JavaFileObject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The spec route reads a getter the JavaBeans way, {@code geteMail}, as it reads {@code getEMail}.
 */
@DisplayName("@ImportOptics spec route and a JavaBeans-spelt getter")
class SpecJavaBeansSpellingTest {

  private static final String IMPORTS =
      """
      import org.higherkindedj.optics.Lens;
      import org.higherkindedj.optics.Traversal;
      import org.higherkindedj.optics.annotations.ImportOptics;
      import org.higherkindedj.optics.annotations.OpticsSpec;
      import org.higherkindedj.optics.annotations.ThroughField;
      import org.higherkindedj.optics.annotations.ViaConstructor;
      import org.higherkindedj.optics.annotations.Wither;
      import com.external.Contact;
      import java.util.List;
      """;

  private static JavaFileObject source(String name, String body) {
    return JavaFileObjects.forSourceString(name, body);
  }

  @Test
  @DisplayName("@ViaConstructor with no parameterOrder matches a parameter eMail to geteMail()")
  void viaConstructorMatchesParameterToBeanGetter() {
    var contact =
        source(
            "com.external.Contact",
            """
            package com.external;
            public final class Contact {
                private final String eMail;
                private final String name;
                public Contact(String eMail, String name) { this.eMail = eMail; this.name = name; }
                public String geteMail() { return eMail; }
                public String name() { return name; }
            }
            """);
    var spec =
        source(
            "com.test.ContactSpec",
            "package com.test;\n"
                + IMPORTS
                + """
                @ImportOptics
                public interface ContactSpec extends OpticsSpec<Contact> {
                    @ViaConstructor
                    Lens<Contact, String> name();
                }
                """);

    assertThat(javac().withProcessors(new ImportOpticsProcessor()).compile(contact, spec))
        .succeeded();
  }

  @Test
  @DisplayName("@ThroughField finds the field behind a lens whose getter is geteMails()")
  void throughFieldFindsBeanGetter() {
    var contact =
        source(
            "com.external.Contact",
            """
            package com.external;
            import java.util.List;
            public final class Contact {
                private final List<String> eMails;
                public Contact(List<String> eMails) { this.eMails = eMails; }
                public List<String> geteMails() { return eMails; }
                public Contact witheMails(List<String> e) { return new Contact(e); }
            }
            """);
    var spec =
        source(
            "com.test.ContactOpticsSpec",
            "package com.test;\n"
                + IMPORTS
                + """
                @ImportOptics
                public interface ContactOpticsSpec extends OpticsSpec<Contact> {
                    @Wither(value = "witheMails", getter = "geteMails")
                    Lens<Contact, List<String>> eMails();

                    @ThroughField(field = "eMails")
                    Traversal<Contact, String> eachMail();
                }
                """);

    assertThat(javac().withProcessors(new ImportOpticsProcessor()).compile(contact, spec))
        .succeeded();
  }

  @Test
  @DisplayName("@ThroughField with no lens for a field read by geteMails() asks for the lens")
  void throughFieldWithoutLensFindsBeanGetter() {
    var contact =
        source(
            "com.external.Contact",
            """
            package com.external;
            import java.util.List;
            public final class Contact {
                private final List<String> eMails;
                public Contact(List<String> eMails) { this.eMails = eMails; }
                public List<String> geteMails() { return eMails; }
            }
            """);
    var spec =
        source(
            "com.test.ContactOpticsSpec",
            "package com.test;\n"
                + IMPORTS
                + """
                @ImportOptics
                public interface ContactOpticsSpec extends OpticsSpec<Contact> {
                    @ThroughField(field = "eMails")
                    Traversal<Contact, String> eachMail();
                }
                """);

    var compilation = javac().withProcessors(new ImportOpticsProcessor()).compile(contact, spec);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "composes through a lens named 'eMails', which the spec does not declare");
  }

  @Test
  @DisplayName("a parameterOrder that leaves out a parameter eMail warns, naming geteMail()")
  void orderLeavingOutBeanGetterWarns() {
    var contact =
        source(
            "com.external.Contact",
            """
            package com.external;
            public final class Contact {
                private final String eMail;
                private final String name;
                public Contact(String name) { this("", name); }
                public Contact(String eMail, String name) { this.eMail = eMail; this.name = name; }
                public String geteMail() { return eMail; }
                public String name() { return name; }
            }
            """);
    var spec =
        source(
            "com.test.ContactSpec",
            "package com.test;\n"
                + IMPORTS
                + """
                @ImportOptics
                public interface ContactSpec extends OpticsSpec<Contact> {
                    @ViaConstructor(parameterOrder = {"name"})
                    Lens<Contact, String> name();
                }
                """);

    var compilation = javac().withProcessors(new ImportOpticsProcessor()).compile(contact, spec);

    assertThat(compilation).succeeded();
    assertThat(compilation).hadWarningContaining("passes nothing for 'geteMail()'");
  }

  @Test
  @DisplayName("a refusal offers geteMail for eMail")
  void refusalOffersBeanGetter() {
    var contact =
        source(
            "com.external.Contact",
            """
            package com.external;
            public final class Contact {
                private final String eMail;
                public Contact(String eMail) { this.eMail = eMail; }
                public String geteMail() { return eMail; }
            }
            """);
    var spec =
        source(
            "com.test.ContactSpec",
            "package com.test;\n"
                + IMPORTS
                + """
                @ImportOptics
                public interface ContactSpec extends OpticsSpec<Contact> {
                    @ViaConstructor
                    Lens<Contact, String> eMail();
                }
                """);

    var compilation = javac().withProcessors(new ImportOpticsProcessor()).compile(contact, spec);

    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("Did you mean 'geteMail'?");
  }
}
