// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.vstream;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;

/** {@code windowByTime} against a model that keeps its windows in one map and changes it. */
@Label("VStream.windowByTime Property-Based Tests")
class VStreamWindowByTimePropertyTest {

  @Property(tries = 50)
  @Label("gives what the model gives, for times in any order either side of 1970")
  void agreesWithTheModel(
      @ForAll @Size(max = 60) List<@IntRange(min = -40, max = 40) Integer> times,
      @ForAll @IntRange(min = 1, max = 12) int size,
      @ForAll @IntRange(max = 30) int lateness) {
    List<Windowed<Integer>> given =
        VStream.fromList(times)
            .windowByTime(
                Duration.ofSeconds(size),
                Instant::ofEpochSecond,
                Watermark.boundedLateness(Duration.ofSeconds(lateness)))
            .toList()
            .run();

    assertThat(given).isEqualTo(model(times, size, lateness));
  }

  private static List<Windowed<Integer>> model(List<Integer> times, int size, int lateness) {
    List<Windowed<Integer>> given = new ArrayList<>();
    TreeMap<Integer, List<Integer>> open = new TreeMap<>();
    int watermark = Integer.MIN_VALUE;
    for (int time : times) {
      int start = Math.floorDiv(time, size) * size;
      if (start + size <= watermark) {
        given.add(
            new Windowed.Late<>(
                Instant.ofEpochSecond(start), Instant.ofEpochSecond(start + size), time));
        continue;
      }
      open.computeIfAbsent(start, _ -> new ArrayList<>()).add(time);
      watermark = Math.max(watermark, time - lateness);
      while (open.firstKey() + size <= watermark) {
        given.add(window(open.firstKey(), size, open.pollFirstEntry().getValue()));
      }
    }
    open.forEach((start, elements) -> given.add(window(start, size, elements)));
    return given;
  }

  private static Windowed<Integer> window(int start, int size, List<Integer> elements) {
    return new Windowed.Window<>(
        Instant.ofEpochSecond(start),
        Instant.ofEpochSecond(start + size),
        NonEmptyList.of(elements.getFirst(), elements.subList(1, elements.size())));
  }
}
