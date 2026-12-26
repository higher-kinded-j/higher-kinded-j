// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.book;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.MethodModel;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * The library's own classes, for the tests that hold a page's table or diagram to them: which
 * public types a package has, and which methods a type declares, in its source's order.
 */
final class LibraryClasses {

  private LibraryClasses() {}

  /**
   * The public top-level types in {@code member}'s package, in name order, read from the jar or
   * directory it loads from and loaded without being initialised.
   */
  static List<Class<?>> publicTypesBeside(Class<?> member) {
    String packageName = member.getPackageName();
    try {
      Path root = Path.of(member.getProtectionDomain().getCodeSource().getLocation().toURI());
      try (FileSystem jar = Files.isDirectory(root) ? null : FileSystems.newFileSystem(root);
          Stream<Path> files =
              Files.list(
                  (jar == null ? root : jar.getPath("/")).resolve(packageName.replace('.', '/')))) {
        List<Class<?>> types = new ArrayList<>();
        for (String name : files.map(file -> file.getFileName().toString()).sorted().toList()) {
          if (!name.endsWith(".class") || name.contains("$") || name.contains("-")) {
            continue;
          }
          String className = packageName + "." + name.substring(0, name.length() - 6);
          Class<?> type = Class.forName(className, false, member.getClassLoader());
          if (Modifier.isPublic(type.getModifiers())) {
            types.add(type);
          }
        }
        assertThat(types).as("public types found in %s", root).contains(member);
        return types;
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (URISyntaxException | ClassNotFoundException e) {
      throw new IllegalStateException(e);
    }
  }

  /**
   * The names of the methods {@code type} declares that match, each once, in the order its source
   * declares them, which reflection does not promise and the class file keeps.
   */
  static List<String> declaredMethods(Class<?> type, Predicate<MethodModel> matching) {
    try (InputStream in = type.getResourceAsStream(type.getSimpleName() + ".class")) {
      assertThat(in).as("%s's class file on the test classpath", type.getName()).isNotNull();
      return ClassFile.of().parse(in.readAllBytes()).methods().stream()
          .filter(matching)
          .map(method -> method.methodName().stringValue())
          .distinct()
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
