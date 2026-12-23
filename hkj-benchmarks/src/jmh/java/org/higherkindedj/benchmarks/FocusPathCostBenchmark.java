// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.benchmarks;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.annotations.GenerateFocus;
import org.higherkindedj.optics.each.EachInstances;
import org.higherkindedj.optics.focus.FocusPath;
import org.higherkindedj.optics.focus.TraversalPath;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * What a Focus path costs per call, and per element of a traversal, against the same work written
 * by hand.
 *
 * <p>The {@code Stored} benchmarks use a path built once in set-up. The {@code Inline} ones build
 * the path where they use it, as {@code ParcelFocus.sender().depot().town().get(parcel)} does. The
 * traversal benchmarks read or change a field of every packet in a list of 1,000.
 *
 * <p>A program holds many paths, so the library's methods see many lens and path classes, and the
 * JIT cannot inline through them as it can when one path is all it has seen. Set-up therefore first
 * runs other paths through the same methods, in {@link #runOtherPaths()}, so the figures are those
 * of a path in a program.
 */
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
public class FocusPathCostBenchmark {

  @GenerateFocus
  public record Parcel(Sender sender, List<Packet> packets) {}

  @GenerateFocus
  public record Sender(String name, Depot depot) {}

  @GenerateFocus
  public record Depot(String town, String code) {}

  @GenerateFocus
  public record Packet(String label, int weight) {}

  private FocusPath<Parcel, String> town;
  private TraversalPath<Parcel, Integer> weights;
  private Parcel parcel;
  private Parcel loaded;
  private long otherPaths;

  @Setup
  public void setup() {
    otherPaths = runOtherPaths();
    town = ParcelFocus.sender().depot().town();
    weights = ParcelFocus.packets().weight();
    parcel = new Parcel(new Sender("Ada", new Depot("York", "YO1")), List.of());
    List<Packet> packets = IntStream.range(0, 1_000).mapToObj(i -> new Packet("p" + i, i)).toList();
    loaded = new Parcel(parcel.sender(), packets);
  }

  @Benchmark
  public String getHand() {
    return parcel.sender().depot().town();
  }

  @Benchmark
  public String getStored() {
    return town.get(parcel);
  }

  @Benchmark
  public String getInline() {
    return ParcelFocus.sender().depot().town().get(parcel);
  }

  @Benchmark
  public Parcel setHand() {
    Sender sender = parcel.sender();
    Depot depot = sender.depot();
    return new Parcel(
        new Sender(sender.name(), new Depot("Leeds", depot.code())), parcel.packets());
  }

  @Benchmark
  public Parcel setStored() {
    return town.set("Leeds", parcel);
  }

  @Benchmark
  public Parcel setInline() {
    return ParcelFocus.sender().depot().town().set("Leeds", parcel);
  }

  // String::strip returns the same string when there is nothing to strip, so the function itself
  // allocates nothing and the figures are the path's
  @Benchmark
  public Parcel modifyHand() {
    Sender sender = parcel.sender();
    Depot depot = sender.depot();
    return new Parcel(
        new Sender(sender.name(), new Depot(depot.town().strip(), depot.code())), parcel.packets());
  }

  @Benchmark
  public Parcel modifyStored() {
    return town.modify(String::strip, parcel);
  }

  @Benchmark
  public Parcel modifyInline() {
    return ParcelFocus.sender().depot().town().modify(String::strip, parcel);
  }

  @Benchmark
  public List<Integer> getAllHand() {
    List<Integer> result = new ArrayList<>(loaded.packets().size());
    for (Packet packet : loaded.packets()) {
      result.add(packet.weight());
    }
    return result;
  }

  @Benchmark
  public List<Integer> getAll() {
    return weights.getAll(loaded);
  }

  @Benchmark
  public Parcel modifyAllHand() {
    List<Packet> result = new ArrayList<>(loaded.packets().size());
    for (Packet packet : loaded.packets()) {
      result.add(new Packet(packet.label(), packet.weight() + 1));
    }
    return new Parcel(loaded.sender(), List.copyOf(result));
  }

  @Benchmark
  public Parcel modifyAll() {
    return weights.modifyAll(weight -> weight + 1, loaded);
  }

  /**
   * Runs other paths, stored and built inline, through the methods the benchmarks call. Set-up
   * keeps the result, so the JIT cannot drop the work.
   */
  private static long runOtherPaths() {
    record Tray(String tag, int size) {}
    record Shelf(Tray tray) {}
    record Room(Shelf shelf) {}
    record Store(List<Tray> trays) {}

    Lens<Room, Shelf> shelf = Lens.of(Room::shelf, (room, value) -> new Room(value));
    Lens<Shelf, Tray> tray = Lens.of(Shelf::tray, (old, value) -> new Shelf(value));
    Lens<Tray, String> tag = Lens.of(Tray::tag, (old, value) -> new Tray(value, old.size()));
    Lens<Tray, Integer> size = Lens.of(Tray::size, (old, value) -> new Tray(old.tag(), value));
    Lens<Store, List<Tray>> trays = Lens.of(Store::trays, (store, value) -> new Store(value));
    Room room = new Room(new Shelf(new Tray("t", 1)));
    Store store = new Store(IntStream.range(0, 50).mapToObj(i -> new Tray("t" + i, i)).toList());
    long sink = 0;
    for (int i = 0; i < 40_000; i++) {
      FocusPath<Room, String> tags =
          FocusPath.of(shelf, "shelf")
              .via(FocusPath.of(tray, "tray"))
              .via(FocusPath.of(tag, "tag"));
      FocusPath<Room, Integer> sizes = FocusPath.of(shelf).via(tray).via(size);
      FocusPath<Room, Tray> trayPath = FocusPath.of(shelf, "shelf").via(FocusPath.of(tray, "tray"));
      sink += tags.get(room).length() + sizes.get(room) + trayPath.get(room).size();
      sink += tags.set("u", room).hashCode() + sizes.modify(n -> n + 1, room).hashCode();
      sink += trayPath.modify(t -> t, room).hashCode() + tags.modify(s -> s + "!", room).hashCode();
      sink += tags.segments().size() + trayPath.pathString().length();
      if (i % 20 == 0) {
        TraversalPath<Store, Integer> sizesOfAll =
            FocusPath.of(trays, "trays").each(EachInstances.listEach()).via(FocusPath.of(size));
        TraversalPath<Store, String> tagsOfAll =
            FocusPath.of(trays).each(EachInstances.listEach()).via(tag);
        sink += sizesOfAll.getAll(store).size() + tagsOfAll.getAll(store).size();
        sink += sizesOfAll.modifyAll(n -> n * 2, store).hashCode();
        sink += tagsOfAll.modifyAll(s -> s + "!", store).hashCode();
      }
    }
    return sink;
  }
}
