  @Test
  @DisplayName("a generic record mapped at a nullable instantiation")
  void aGenericRecordAtANullableInstantiationPassesTheChecker() {
    Compilation compilation =
        compile(
            configuration,
            List.of(new MappingProcessor(), new CompanionAnnotationProcessor()),
            List.of("-Xep:NullableOptional:ERROR"),
            source(
                "com.example.Generic",
                """
                package com.example;

                import java.util.List;
                import org.higherkindedj.optics.annotations.GenerateMapping;
                import org.higherkindedj.optics.annotations.MappingSpec;
                import org.jspecify.annotations.Nullable;

                public final class Generic {
                  private Generic() {}

                  public record Box<T extends @Nullable Object>(List<T> items, String name) {}

                  public record BoxDto(List<@Nullable String> items, String name) {}

                  @GenerateMapping
                  public interface BoxMapping
                      extends MappingSpec<Box<@Nullable String>, BoxDto> {}
                }
                """));

    assertThat(compilation).succeeded();
  }
